package com.example.game

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.BluetoothAudioHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

sealed interface GameRecordEvent {
    data class MessageRes(val resId: Int, val arg: String? = null) : GameRecordEvent
    data class VideoSaved(val fileName: String, val autoSavedLowStorage: Boolean = false) : GameRecordEvent
}

/**
 * Foreground Service (foregroundServiceType="mediaProjection|microphone") orchestrating:
 * - GameRecordEngine (video + dual audio mix)
 * - FloatingControlOverlay (draggable bubble, edge snap, idle fade)
 * - FacecamOverlay (optional circular front-camera bubble)
 * - BluetoothAudioHelper (seamless mid-recording BT disconnect -> phone mic -> reconnect swap)
 * - DeviceHealthMonitor watchdog (low storage warning + auto-save, low battery, overheat warning)
 */
class GameRecordService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notificationManager: NotificationManager
    private lateinit var mediaRepository: GameMediaRepository
    private lateinit var bluetoothHelper: BluetoothAudioHelper
    private lateinit var engine: GameRecordEngine
    private var floatingOverlay: FloatingControlOverlay? = null
    private var facecamOverlay: FacecamOverlay? = null

    private var watchdogJob: Job? = null
    private var lastNotifUpdateSec = -1L

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mediaRepository = GameMediaRepository(applicationContext)
        bluetoothHelper = BluetoothAudioHelper(applicationContext)
        createNotificationChannel()

        engine = GameRecordEngine(
            context = applicationContext,
            scope = serviceScope,
            mediaRepository = mediaRepository,
            onStateTick = { elapsedMs, micLvl, gameLvl, usingBt, micName, gameCaptured ->
                val updated = _state.value.copy(
                    elapsedMillis = elapsedMs,
                    micLevelNormalized = micLvl,
                    gameLevelNormalized = gameLvl,
                    usingBluetoothMic = usingBt,
                    activeMicName = micName,
                    gameAudioCaptured = gameCaptured,
                )
                _state.value = updated
                floatingOverlay?.updateState(updated)
                val sec = elapsedMs / 1000L
                if (sec != lastNotifUpdateSec) {
                    lastNotifUpdateSec = sec
                    refreshNotification(updated)
                }
            },
            onError = { resId ->
                emitMessage(resId)
            },
        )

        floatingOverlay = FloatingControlOverlay(
            context = applicationContext,
            onStartOrStop = {
                if (_state.value.isActive) {
                    stopRecordingAndSave(autoSavedStorage = false)
                } else {
                    GameRecordActivity.launch(applicationContext)
                }
            },
            onTogglePause = { togglePauseResume() },
            onToggleMic = { toggleMicMute() },
            onScreenshot = { takeScreenshot() },
        )
        facecamOverlay = FacecamOverlay(applicationContext)

        setupBluetoothHotSwap()
        bluetoothHelper.startMonitoring()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        when (action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -999)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                val presetLabel = intent.getStringExtra(EXTRA_PRESET_LABEL)
                if (resultData != null) {
                    startSession(resultCode, resultData, presetLabel)
                } else {
                    stopSelf()
                }
            }

            ACTION_STOP -> stopRecordingAndSave(autoSavedStorage = false)
            ACTION_PAUSE_RESUME -> togglePauseResume()
            ACTION_TOGGLE_MIC -> toggleMicMute()
            ACTION_SCREENSHOT -> takeScreenshot()
            ACTION_UPDATE_CONFIG -> {
                engine.updateLiveControls(_config.value)
                syncOverlaysVisibility()
            }

            ACTION_SHOW_BUBBLE_ONLY -> {
                val shown = floatingOverlay?.show() == true
                _state.value = _state.value.copy(bubbleVisible = shown)
                if (!_state.value.isActive && !shown) stopSelf()
            }

            ACTION_HIDE_BUBBLE_ONLY -> {
                floatingOverlay?.hide()
                _state.value = _state.value.copy(bubbleVisible = false)
                if (!_state.value.isActive) stopSelf()
            }

            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        floatingOverlay?.hide()
        facecamOverlay?.hide()
        if (_state.value.isActive) {
            engine.stopAndSave()
        }
        bluetoothHelper.onActiveDeviceDisconnected = null
        bluetoothHelper.onBluetoothDeviceAdded = null
        bluetoothHelper.stopMonitoring()
        _state.value = GameRecordState()
        requestTileRefresh()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun setupBluetoothHotSwap() {
        bluetoothHelper.onActiveDeviceDisconnected = {
            if (_state.value.isActive) {
                Log.i(TAG, "BT disconnected mid-recording -> hot-swapping to phone mic")
                engine.switchMicDevice(null)
                emitMessage(R.string.msg_game_bt_switched_phone)
            }
        }

        bluetoothHelper.onBluetoothDeviceAdded = { added ->
            if (_state.value.isActive) {
                Log.i(TAG, "BT reconnected mid-recording (${added.name}) -> hot-swapping back to earbuds")
                serviceScope.launch {
                    delay(400L)
                    if (_state.value.isActive) {
                        engine.switchMicDevice(added)
                        emitMessage(R.string.msg_game_bt_switched_back)
                    }
                }
            }
        }
    }

    private fun startSession(resultCode: Int, resultData: Intent, presetLabel: String?) {
        val cfg = _config.value
        val notif = buildNotification(
            title = getString(R.string.game_notif_title_starting),
            body = cfg.qualityBadge,
            isPaused = false,
        )
        promoteToForeground(notif)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching {
            projectionManager?.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            emitMessage(R.string.msg_game_start_failed)
            stopForegroundAndSelf()
            return
        }

        _state.value = _state.value.copy(phase = GamePhase.PREPARING)
        val initialBt = bluetoothHelper.refreshDevices().firstOrNull()
        val result = engine.start(
            projection = projection,
            config = cfg,
            initialBtDevice = initialBt,
            presetLabel = presetLabel,
        )

        if (!result.success) {
            emitMessage(R.string.msg_game_start_failed)
            stopForegroundAndSelf()
            return
        }

        val updatedState = GameRecordState(
            phase = GamePhase.RECORDING,
            elapsedMillis = 0L,
            activeResolution = result.resolvedResolution,
            activeFps = result.resolvedFps,
            activeCodec = result.resolvedCodec,
            activeBitrateMbps = result.resolvedBitrateMbps,
            micMuted = cfg.micMuted,
            usingBluetoothMic = initialBt != null,
            activeMicName = initialBt?.name ?: "Phone Mic",
        )
        _state.value = updatedState
        lastNotifUpdateSec = 0L
        syncOverlaysVisibility()
        refreshNotification(updatedState)
        requestTileRefresh()
        startHealthWatchdog()
    }

    private fun togglePauseResume() {
        val current = _state.value
        if (current.phase == GamePhase.RECORDING) {
            engine.pause()
            val paused = current.copy(phase = GamePhase.PAUSED)
            _state.value = paused
            floatingOverlay?.updateState(paused)
            refreshNotification(paused)
            requestTileRefresh()
        } else if (current.phase == GamePhase.PAUSED) {
            engine.resume()
            val resumed = current.copy(phase = GamePhase.RECORDING)
            _state.value = resumed
            floatingOverlay?.updateState(resumed)
            refreshNotification(resumed)
            requestTileRefresh()
        }
    }

    private fun toggleMicMute() {
        val nextMuted = !_config.value.micMuted
        _config.value = _config.value.copy(micMuted = nextMuted)
        engine.setMicMuted(nextMuted)
        val updated = _state.value.copy(micMuted = nextMuted)
        _state.value = updated
        floatingOverlay?.updateState(updated)
    }

    private fun takeScreenshot() {
        engine.captureScreenshot { ok ->
            emitMessage(
                if (ok) R.string.msg_game_screenshot_saved else R.string.msg_game_screenshot_failed,
            )
        }
    }

    private fun stopRecordingAndSave(autoSavedStorage: Boolean) {
        if (!_state.value.isActive) return
        watchdogJob?.cancel()
        _state.value = _state.value.copy(phase = GamePhase.SAVING)
        val savedName = engine.stopAndSave()

        floatingOverlay?.hide()
        facecamOverlay?.hide()

        _state.value = GameRecordState(
            phase = GamePhase.IDLE,
            lastFileName = savedName,
        )
        requestTileRefresh()

        if (savedName != null) {
            _events.tryEmit(GameRecordEvent.VideoSaved(savedName, autoSavedStorage))
            if (autoSavedStorage) {
                emitMessage(R.string.msg_game_autosaved_storage, savedName)
            } else {
                emitMessage(R.string.msg_game_saved, savedName)
            }
        }
        stopForegroundAndSelf()
    }

    private fun syncOverlaysVisibility() {
        val cfg = _config.value
        val bubbleOk = if (cfg.floatingBubbleEnabled) {
            floatingOverlay?.show() == true
        } else {
            floatingOverlay?.hide()
            false
        }
        val camOk = if (cfg.facecamEnabled && _state.value.isActive) {
            facecamOverlay?.show() == true
        } else {
            facecamOverlay?.hide()
            false
        }
        _state.value = _state.value.copy(
            bubbleVisible = bubbleOk,
            facecamVisible = camOk,
        )
        floatingOverlay?.updateState(_state.value)
    }

    private fun startHealthWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (isActive && _state.value.isActive) {
                val snap = DeviceHealthMonitor.snapshot(applicationContext)
                _health.value = snap
                if (snap.isCriticalStorage) {
                    Log.w(TAG, "Critical low storage (${snap.formattedFreeStorage}) -> auto-saving recording")
                    stopRecordingAndSave(autoSavedStorage = true)
                    break
                }
                delay(2000L)
            }
        }
    }

    private fun promoteToForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, types)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to promote GameRecordService to foreground", e)
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun refreshNotification(state: GameRecordState) {
        val title = if (state.phase == GamePhase.PAUSED) {
            getString(R.string.game_notif_title_paused)
        } else {
            getString(R.string.game_notif_title_recording, formatClock(state.elapsedMillis))
        }
        val body = getString(
            R.string.game_notif_body_format,
            state.activeResolution.shortLabel,
            state.activeFps,
            state.activeCodec.shortLabel,
        )
        notificationManager.notify(NOTIFICATION_ID, buildNotification(title, body, state.phase == GamePhase.PAUSED))
    }

    private fun buildNotification(title: String, body: String, isPaused: Boolean): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pausePending = PendingIntent.getService(
            this,
            31,
            Intent(this, GameRecordService::class.java).setAction(ACTION_PAUSE_RESUME),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val shotPending = PendingIntent.getService(
            this,
            32,
            Intent(this, GameRecordService::class.java).setAction(ACTION_SCREENSHOT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPending = PendingIntent.getService(
            this,
            33,
            Intent(this, GameRecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_game_record_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp)
            .addAction(
                if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                getString(if (isPaused) R.string.game_notif_action_resume else R.string.game_notif_action_pause),
                pausePending,
            )
            .addAction(android.R.drawable.ic_menu_camera, getString(R.string.game_notif_action_shot), shotPending)
            .addAction(R.drawable.ic_game_record_tile, getString(R.string.game_notif_action_stop), stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.game_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.game_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(ch)
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                applicationContext,
                ComponentName(applicationContext, GameRecordTileService::class.java),
            )
        }
    }

    private fun formatClock(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
    }

    companion object {
        private const val TAG = "GameRecordService"
        private const val CHANNEL_ID = "game_record_channel"
        private const val NOTIFICATION_ID = 4301

        const val ACTION_START = "com.example.action.GAME_RECORD_START"
        const val ACTION_STOP = "com.example.action.GAME_RECORD_STOP"
        const val ACTION_PAUSE_RESUME = "com.example.action.GAME_RECORD_PAUSE_RESUME"
        const val ACTION_TOGGLE_MIC = "com.example.action.GAME_RECORD_TOGGLE_MIC"
        const val ACTION_SCREENSHOT = "com.example.action.GAME_RECORD_SCREENSHOT"
        const val ACTION_UPDATE_CONFIG = "com.example.action.GAME_RECORD_UPDATE_CONFIG"
        const val ACTION_SHOW_BUBBLE_ONLY = "com.example.action.GAME_SHOW_BUBBLE"
        const val ACTION_HIDE_BUBBLE_ONLY = "com.example.action.GAME_HIDE_BUBBLE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_PRESET_LABEL = "extra_preset_label"

        private val _state = MutableStateFlow(GameRecordState())
        val state: StateFlow<GameRecordState> = _state.asStateFlow()

        private val _config = MutableStateFlow(GameRecordConfig())
        val config: StateFlow<GameRecordConfig> = _config.asStateFlow()

        private val _health = MutableStateFlow(DeviceHealthSnapshot())
        val health: StateFlow<DeviceHealthSnapshot> = _health.asStateFlow()

        private val _events = MutableSharedFlow<GameRecordEvent>(extraBufferCapacity = 12)
        val events: SharedFlow<GameRecordEvent> = _events.asSharedFlow()

        fun updateConfig(context: Context, newConfig: GameRecordConfig) {
            _config.value = newConfig
            if (_state.value.isActive) {
                runCatching {
                    context.startService(
                        Intent(context, GameRecordService::class.java).setAction(ACTION_UPDATE_CONFIG),
                    )
                }
            }
        }

        fun startRecording(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            presetLabel: String? = null,
        ) {
            val intent = Intent(context, GameRecordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                if (!presetLabel.isNullOrBlank()) {
                    putExtra(EXTRA_PRESET_LABEL, presetLabel)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopRecording(context: Context) {
            runCatching {
                context.startService(Intent(context, GameRecordService::class.java).setAction(ACTION_STOP))
            }
        }

        fun togglePauseResume(context: Context) {
            runCatching {
                context.startService(Intent(context, GameRecordService::class.java).setAction(ACTION_PAUSE_RESUME))
            }
        }

        fun toggleMicMute(context: Context) {
            runCatching {
                context.startService(Intent(context, GameRecordService::class.java).setAction(ACTION_TOGGLE_MIC))
            }
        }

        fun requestScreenshot(context: Context) {
            runCatching {
                context.startService(Intent(context, GameRecordService::class.java).setAction(ACTION_SCREENSHOT))
            }
        }

        fun emitMessage(resId: Int, arg: String? = null) {
            _events.tryEmit(GameRecordEvent.MessageRes(resId, arg))
        }
    }
}
