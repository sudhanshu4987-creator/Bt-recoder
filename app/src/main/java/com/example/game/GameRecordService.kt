package com.example.game

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.BluetoothAudioHelper
import com.example.data.UserPreferencesRepository
import com.example.service.AppShutdownController
import com.example.service.RecorderService
import com.example.service.SystemMicService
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
 * - Single-use armed MediaProjection consent (arm on START -> user taps Record on bubble)
 * - GameRecordEngine (video + dual audio mix, live game sound & mic mute)
 * - FloatingControlOverlay (full expandable menu, red dot + timer, 40% idle fade, edge snap, drag-to-close ✕)
 * - FacecamOverlay (optional circular front-camera bubble toggleable anytime)
 * - BluetoothAudioHelper (seamless mid-recording BT disconnect -> phone mic -> reconnect swap)
 * - DeviceHealthMonitor watchdog (low storage auto-save)
 */
class GameRecordService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var notificationManager: NotificationManager
    private lateinit var mediaRepository: GameMediaRepository
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var bluetoothHelper: BluetoothAudioHelper
    private lateinit var engine: GameRecordEngine
    private var floatingOverlay: FloatingControlOverlay? = null
    private var facecamOverlay: FacecamOverlay? = null

    private var armedProjection: MediaProjection? = null
    private var armedPresetLabel: String? = null
    private var watchdogJob: Job? = null
    private var lastNotifUpdateSec = -1L

    private val armedProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "Armed MediaProjection revoked/stopped externally")
            armedProjection = null
            _state.value = _state.value.copy(hasProjectionConsent = false)
            pushOverlayState()
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mediaRepository = GameMediaRepository(applicationContext)
        prefsRepository = UserPreferencesRepository(applicationContext)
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
                floatingOverlay?.updateState(updated, _config.value, SystemMicService.state.value.isMasterEnabled)
                val sec = elapsedMs / 1000L
                if (sec != lastNotifUpdateSec) {
                    lastNotifUpdateSec = sec
                    refreshNotification(updated)
                }
            },
            onError = { resId ->
                emitMessage(resId)
                showToast(resId)
            },
        )

        floatingOverlay = FloatingControlOverlay(
            context = applicationContext,
            onStartOrStop = { handleBubbleRecordOrStop() },
            onTogglePause = { togglePauseResume() },
            onToggleBtMic = { toggleBtMicFromBubble() },
            onToggleGameSound = { toggleGameSoundMute() },
            onScreenshot = { takeScreenshot() },
            onToggleFacecam = { toggleFacecamFromBubble() },
            onSelectResolution = { res -> updateResolutionFromBubble(res) },
            onSelectFps = { fps -> updateFpsFromBubble(fps) },
            onOpenRecordings = { openRecordingsLibrary() },
            onCloseAll = { performFullShutdown(fromOtherService = false) },
        )
        facecamOverlay = FacecamOverlay(applicationContext)

        serviceScope.launch {
            SystemMicService.state.collect {
                pushOverlayState()
            }
        }

        setupBluetoothHotSwap()
        bluetoothHelper.startMonitoring()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        when (action) {
            ACTION_ARM -> {
                AppShutdownController.clearClosedFlag(applicationContext)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -999)
                val resultData = extractResultIntent(intent)
                val presetLabel = intent.getStringExtra(EXTRA_PRESET_LABEL)
                if (resultData != null) {
                    armProjectionForLater(resultCode, resultData, presetLabel)
                } else {
                    stopSelf()
                }
            }

            ACTION_START -> {
                AppShutdownController.clearClosedFlag(applicationContext)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -999)
                val resultData = extractResultIntent(intent)
                val presetLabel = intent.getStringExtra(EXTRA_PRESET_LABEL)
                if (resultData != null) {
                    startSessionFromFreshConsent(resultCode, resultData, presetLabel)
                } else {
                    stopSelf()
                }
            }

            ACTION_STOP -> stopRecordingAndSave(autoSavedStorage = false, keepBubbleVisible = false)
            ACTION_PAUSE_RESUME -> togglePauseResume()
            ACTION_TOGGLE_MIC -> toggleMicMute()
            ACTION_TOGGLE_GAME_SOUND -> toggleGameSoundMute()
            ACTION_SCREENSHOT -> takeScreenshot()
            ACTION_FACECAM_PERM_GRANTED -> enableFacecamNow()
            ACTION_UPDATE_CONFIG -> {
                engine.updateLiveControls(_config.value)
                syncOverlaysVisibility(forceBubble = _state.value.bubbleVisible)
            }

            ACTION_SHOW_BUBBLE_ONLY -> {
                val shown = floatingOverlay?.show() == true
                _state.value = _state.value.copy(bubbleVisible = shown)
                pushOverlayState()
                if (!_state.value.isActive && armedProjection == null && !shown) stopSelf()
            }

            ACTION_HIDE_BUBBLE_ONLY -> {
                floatingOverlay?.hide()
                _state.value = _state.value.copy(bubbleVisible = false)
                if (!_state.value.isActive && armedProjection == null) stopSelf()
            }

            AppShutdownController.ACTION_SHUTDOWN_ALL -> {
                val fromOther = intent.getBooleanExtra(AppShutdownController.EXTRA_FROM_SHUTDOWN, false)
                performFullShutdown(fromOtherService = fromOther)
            }

            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "App swiped from Recents -> saving active recording and shutting down all services")
        performFullShutdown(fromOtherService = false)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        releaseArmedProjection()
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

    private fun extractResultIntent(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    private fun setupBluetoothHotSwap() {
        bluetoothHelper.onActiveDeviceDisconnected = {
            if (_state.value.isActive) {
                Log.i(TAG, "BT disconnected mid-recording -> hot-swapping to phone mic")
                engine.switchMicDevice(null)
                emitMessage(R.string.msg_game_bt_switched_phone)
                showToast(R.string.msg_game_bt_switched_phone)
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
                        showToast(R.string.msg_game_bt_switched_back)
                    }
                }
            }
        }
    }

    /**
     * Arms the single-use MediaProjection consent token inside a mediaProjection|microphone FGS
     * (required on Android 14+) and displays the floating button WITHOUT starting recording yet.
     */
    private fun armProjectionForLater(resultCode: Int, resultData: Intent, presetLabel: String?) {
        releaseArmedProjection()
        val notif = buildNotification(
            title = getString(R.string.game_notif_title_armed),
            body = getString(R.string.game_notif_body_armed),
            isPaused = false,
            isArmedOnly = true,
        )
        promoteToForeground(notif)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching {
            projectionManager?.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            emitMessage(R.string.msg_game_start_failed)
            showToast(R.string.msg_game_start_failed)
            stopForegroundAndSelf()
            return
        }

        runCatching { projection.registerCallback(armedProjectionCallback, mainHandler) }
        armedProjection = projection
        armedPresetLabel = presetLabel

        val bubbleShown = floatingOverlay?.show() == true
        val camShown = if (_config.value.facecamEnabled) facecamOverlay?.show() == true else false

        _state.value = _state.value.copy(
            phase = GamePhase.IDLE,
            elapsedMillis = 0L,
            hasProjectionConsent = true,
            gameAudioMuted = _config.value.gameAudioMuted,
            micMuted = _config.value.micMuted,
            bubbleVisible = bubbleShown,
            facecamVisible = camShown,
        )
        pushOverlayState()
        requestTileRefresh()
    }

    private fun startSessionFromFreshConsent(resultCode: Int, resultData: Intent, presetLabel: String?) {
        releaseArmedProjection()
        val cfg = _config.value
        val notif = buildNotification(
            title = getString(R.string.game_notif_title_starting),
            body = cfg.qualityBadge,
            isPaused = false,
            isArmedOnly = false,
        )
        promoteToForeground(notif)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching {
            projectionManager?.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            emitMessage(R.string.msg_game_start_failed)
            showToast(R.string.msg_game_start_failed)
            stopForegroundAndSelf()
            return
        }

        beginRecordingWithProjection(projection, presetLabel)
    }

    private fun beginRecordingWithProjection(projection: MediaProjection, presetLabel: String?) {
        val cfg = _config.value
        runCatching { projection.unregisterCallback(armedProjectionCallback) }
        _state.value = _state.value.copy(
            phase = GamePhase.PREPARING,
            hasProjectionConsent = false,
        )

        val initialBt = bluetoothHelper.refreshDevices().firstOrNull()
        val result = engine.start(
            projection = projection,
            config = cfg,
            initialBtDevice = initialBt,
            presetLabel = presetLabel,
        )

        if (!result.success) {
            runCatching { projection.stop() }
            emitMessage(R.string.msg_game_start_failed)
            showToast(R.string.msg_game_start_failed)
            stopRecordingAndSave(autoSavedStorage = false, keepBubbleVisible = _state.value.bubbleVisible)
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
            gameAudioMuted = cfg.gameAudioMuted,
            hasProjectionConsent = false,
            usingBluetoothMic = initialBt != null,
            activeMicName = initialBt?.name ?: "Phone Mic",
            bubbleVisible = _state.value.bubbleVisible,
            facecamVisible = _state.value.facecamVisible,
        )
        _state.value = updatedState
        lastNotifUpdateSec = 0L
        syncOverlaysVisibility(forceBubble = true)
        refreshNotification(updatedState)
        requestTileRefresh()
        startHealthWatchdog()
    }

    private fun handleBubbleRecordOrStop() {
        if (_state.value.isActive) {
            stopRecordingAndSave(autoSavedStorage = false, keepBubbleVisible = true)
            return
        }

        val readyProjection = armedProjection
        if (readyProjection != null) {
            // Consume the single-use consent token immediately for this one recording
            armedProjection = null
            val preset = armedPresetLabel
            armedPresetLabel = null
            beginRecordingWithProjection(readyProjection, preset)
        } else {
            // Consent already consumed or never granted: ask again for the next recording
            AppShutdownController.clearClosedFlag(applicationContext)
            GameRecordActivity.launch(
                context = applicationContext,
                presetLabel = null,
                autoStart = true,
                minimizeApp = false,
            )
        }
    }

    private fun togglePauseResume() {
        val current = _state.value
        if (current.phase == GamePhase.RECORDING) {
            engine.pause()
            val paused = current.copy(phase = GamePhase.PAUSED)
            _state.value = paused
            pushOverlayState()
            refreshNotification(paused)
            requestTileRefresh()
        } else if (current.phase == GamePhase.PAUSED) {
            engine.resume()
            val resumed = current.copy(phase = GamePhase.RECORDING)
            _state.value = resumed
            pushOverlayState()
            refreshNotification(resumed)
            requestTileRefresh()
        }
    }

    private fun toggleBtMicFromBubble() {
        if (_state.value.isActive) {
            val nextMuted = !_config.value.micMuted
            updateConfigAndPersist(_config.value.copy(micMuted = nextMuted))
            engine.setMicMuted(nextMuted)
            _state.value = _state.value.copy(micMuted = nextMuted)
            pushOverlayState()
        } else {
            AppShutdownController.clearClosedFlag(applicationContext)
            val btDevices = bluetoothHelper.refreshDevices()
            if (!SystemMicService.state.value.isMasterEnabled && btDevices.isEmpty()) {
                emitMessage(R.string.msg_game_bt_mic_no_earbuds)
                showToast(R.string.msg_game_bt_mic_no_earbuds)
                return
            }
            SystemMicService.toggle(applicationContext)
        }
    }

    private fun toggleMicMute() {
        val nextMuted = !_config.value.micMuted
        updateConfigAndPersist(_config.value.copy(micMuted = nextMuted))
        engine.setMicMuted(nextMuted)
        _state.value = _state.value.copy(micMuted = nextMuted)
        pushOverlayState()
    }

    private fun toggleGameSoundMute() {
        val nextMuted = !_config.value.gameAudioMuted
        updateConfigAndPersist(_config.value.copy(gameAudioMuted = nextMuted))
        engine.setGameAudioMuted(nextMuted)
        _state.value = _state.value.copy(gameAudioMuted = nextMuted)
        pushOverlayState()
    }

    private fun takeScreenshot() {
        if (!_state.value.isActive) {
            emitMessage(R.string.msg_game_screenshot_record_first)
            showToast(R.string.msg_game_screenshot_record_first)
            return
        }
        engine.captureScreenshot { ok ->
            val resId = if (ok) R.string.msg_game_screenshot_saved else R.string.msg_game_screenshot_failed
            emitMessage(resId)
            showToast(resId)
        }
    }

    private fun toggleFacecamFromBubble() {
        val nextEnabled = !_config.value.facecamEnabled
        if (!nextEnabled) {
            updateConfigAndPersist(_config.value.copy(facecamEnabled = false))
            facecamOverlay?.hide()
            _state.value = _state.value.copy(facecamVisible = false)
            pushOverlayState()
            return
        }

        val hasCamera = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCamera) {
            GameRecordActivity.launchForCameraPermission(applicationContext)
            return
        }
        enableFacecamNow()
    }

    private fun enableFacecamNow() {
        updateConfigAndPersist(_config.value.copy(facecamEnabled = true))
        val shown = facecamOverlay?.show() == true
        _state.value = _state.value.copy(facecamVisible = shown)
        pushOverlayState()
    }

    private fun updateResolutionFromBubble(res: VideoResolution) {
        if (_state.value.isActive) {
            emitMessage(R.string.msg_game_quality_locked)
            showToast(R.string.msg_game_quality_locked)
            return
        }
        val current = _config.value
        val nextBitrate = maxOf(current.bitrateMbps, res.defaultBitrateMbps).coerceIn(4, 100)
        updateConfigAndPersist(
            current.copy(
                resolution = res,
                bitrateMbps = nextBitrate,
                activePresetId = null,
            ),
        )
        pushOverlayState()
    }

    private fun updateFpsFromBubble(fps: Int) {
        if (_state.value.isActive) {
            emitMessage(R.string.msg_game_quality_locked)
            showToast(R.string.msg_game_quality_locked)
            return
        }
        updateConfigAndPersist(
            _config.value.copy(
                fps = fps,
                activePresetId = null,
            ),
        )
        pushOverlayState()
    }

    private fun openRecordingsLibrary() {
        AppShutdownController.clearClosedFlag(applicationContext)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_LIBRARY_TAB, true)
        }
        runCatching { startActivity(openIntent) }
    }

    private fun updateConfigAndPersist(newConfig: GameRecordConfig) {
        _config.value = newConfig
        serviceScope.launch(Dispatchers.IO) {
            runCatching { prefsRepository.saveGameConfig(newConfig) }
        }
    }

    private fun releaseArmedProjection() {
        val proj = armedProjection
        armedProjection = null
        armedPresetLabel = null
        if (proj != null) {
            runCatching { proj.unregisterCallback(armedProjectionCallback) }
            runCatching { proj.stop() }
        }
    }

    private fun performFullShutdown(fromOtherService: Boolean) {
        AppShutdownController.setClosedByUser(applicationContext, true)
        watchdogJob?.cancel()

        // 1. Save active MP4 recording first before removing notifications or stopping services
        var savedName: String? = null
        if (_state.value.isActive) {
            _state.value = _state.value.copy(phase = GamePhase.SAVING)
            savedName = engine.stopAndSave()
            if (savedName != null) {
                _events.tryEmit(GameRecordEvent.VideoSaved(savedName, false))
                emitMessage(R.string.msg_game_saved, savedName)
                showToastText(getString(R.string.msg_game_saved, savedName))
            }
        }

        // 2. Release any unused single-use MediaProjection consent token
        releaseArmedProjection()

        // 3. Remove floating bubble and facecam overlay immediately
        floatingOverlay?.hide()
        facecamOverlay?.hide()
        _state.value = GameRecordState(
            phase = GamePhase.IDLE,
            lastFileName = savedName ?: _state.value.lastFileName,
            hasProjectionConsent = false,
            bubbleVisible = false,
            facecamVisible = false,
        )

        // 4. Shut down all other services (if WAV RecorderService is busy, it saves then clears notifs)
        val wavBusy = RecorderService.state.value.isBusy
        if (!fromOtherService) {
            AppShutdownController.shutdownOtherServices(
                applicationContext,
                excluding = AppShutdownController.SERVICE_GAME,
            )
        }

        // 5. Turn off Bluetooth SCO and restore MODE_NORMAL (unless WAV service is still finalizing)
        if (!wavBusy) {
            AppShutdownController.releaseScoAndRestoreNormal(applicationContext)
        }

        // 6. Clear notifications and stop this service
        requestTileRefresh()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!wavBusy) {
            AppShutdownController.cancelAllNotifications(applicationContext)
        }
        stopSelf()
    }

    private fun stopRecordingAndSave(autoSavedStorage: Boolean, keepBubbleVisible: Boolean) {
        watchdogJob?.cancel()
        val wasActive = _state.value.isActive
        var savedName: String? = null
        if (wasActive) {
            _state.value = _state.value.copy(phase = GamePhase.SAVING)
            savedName = engine.stopAndSave()
        }

        val bubbleOk = if (keepBubbleVisible && Settings.canDrawOverlays(applicationContext)) {
            floatingOverlay?.show() == true
        } else {
            floatingOverlay?.hide()
            false
        }
        val camOk = if (keepBubbleVisible && _config.value.facecamEnabled) {
            facecamOverlay?.show() == true
        } else {
            facecamOverlay?.hide()
            false
        }

        _state.value = GameRecordState(
            phase = GamePhase.IDLE,
            lastFileName = savedName ?: _state.value.lastFileName,
            hasProjectionConsent = false, // Consent token consumed permanently for this recording
            gameAudioMuted = _config.value.gameAudioMuted,
            micMuted = _config.value.micMuted,
            bubbleVisible = bubbleOk,
            facecamVisible = camOk,
        )
        pushOverlayState()
        requestTileRefresh()

        if (savedName != null) {
            _events.tryEmit(GameRecordEvent.VideoSaved(savedName, autoSavedStorage))
            if (autoSavedStorage) {
                emitMessage(R.string.msg_game_autosaved_storage, savedName)
                showToastText(getString(R.string.msg_game_autosaved_storage, savedName))
            } else {
                emitMessage(R.string.msg_game_saved, savedName)
                showToastText(getString(R.string.msg_game_saved, savedName))
            }
        }

        // Release mediaProjection foreground type now that the projection is stopped
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!keepBubbleVisible) {
            stopSelf()
        }
    }

    private fun syncOverlaysVisibility(forceBubble: Boolean = false) {
        val cfg = _config.value
        val bubbleOk = if (forceBubble || cfg.floatingBubbleEnabled || _state.value.isActive) {
            floatingOverlay?.show() == true
        } else {
            floatingOverlay?.hide()
            false
        }
        val camOk = if (cfg.facecamEnabled) {
            facecamOverlay?.show() == true
        } else {
            facecamOverlay?.hide()
            false
        }
        _state.value = _state.value.copy(
            bubbleVisible = bubbleOk,
            facecamVisible = camOk,
            gameAudioMuted = cfg.gameAudioMuted,
            micMuted = cfg.micMuted,
        )
        pushOverlayState()
    }

    private fun pushOverlayState() {
        floatingOverlay?.updateState(
            state = _state.value,
            config = _config.value,
            systemBtMicOn = SystemMicService.state.value.isMasterEnabled,
        )
    }

    private fun startHealthWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (isActive && _state.value.isActive) {
                val snap = DeviceHealthMonitor.snapshot(applicationContext)
                _health.value = snap
                if (snap.isCriticalStorage) {
                    Log.w(TAG, "Critical low storage (${snap.formattedFreeStorage}) -> auto-saving recording")
                    stopRecordingAndSave(autoSavedStorage = true, keepBubbleVisible = _state.value.bubbleVisible)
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
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(title, body, isPaused = state.phase == GamePhase.PAUSED, isArmedOnly = false),
        )
    }

    private fun buildNotification(
        title: String,
        body: String,
        isPaused: Boolean,
        isArmedOnly: Boolean,
    ): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_game_record_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp)

        if (isArmedOnly) {
            val closePending = PendingIntent.getService(
                this,
                34,
                Intent(this, GameRecordService::class.java).setAction(AppShutdownController.ACTION_SHUTDOWN_ALL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Close",
                closePending,
            )
        } else {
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
            builder
                .addAction(
                    if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                    getString(if (isPaused) R.string.game_notif_action_resume else R.string.game_notif_action_pause),
                    pausePending,
                )
                .addAction(android.R.drawable.ic_menu_camera, getString(R.string.game_notif_action_shot), shotPending)
                .addAction(R.drawable.ic_game_record_tile, getString(R.string.game_notif_action_stop), stopPending)
        }
        return builder.build()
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

    private fun showToast(resId: Int) {
        showToastText(getString(resId))
    }

    private fun showToastText(text: String) {
        mainHandler.post {
            runCatching { Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show() }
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

        const val ACTION_ARM = "com.example.action.GAME_RECORD_ARM"
        const val ACTION_START = "com.example.action.GAME_RECORD_START"
        const val ACTION_STOP = "com.example.action.GAME_RECORD_STOP"
        const val ACTION_PAUSE_RESUME = "com.example.action.GAME_RECORD_PAUSE_RESUME"
        const val ACTION_TOGGLE_MIC = "com.example.action.GAME_RECORD_TOGGLE_MIC"
        const val ACTION_TOGGLE_GAME_SOUND = "com.example.action.GAME_RECORD_TOGGLE_GAME_SOUND"
        const val ACTION_SCREENSHOT = "com.example.action.GAME_RECORD_SCREENSHOT"
        const val ACTION_FACECAM_PERM_GRANTED = "com.example.action.GAME_FACECAM_PERM_GRANTED"
        const val ACTION_UPDATE_CONFIG = "com.example.action.GAME_RECORD_UPDATE_CONFIG"
        const val ACTION_SHOW_BUBBLE_ONLY = "com.example.action.GAME_SHOW_BUBBLE"
        const val ACTION_HIDE_BUBBLE_ONLY = "com.example.action.GAME_HIDE_BUBBLE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_PRESET_LABEL = "extra_preset_label"
        const val EXTRA_OPEN_LIBRARY_TAB = "extra_open_library_tab"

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
            if (_state.value.isActive || _state.value.bubbleVisible || _state.value.hasProjectionConsent) {
                runCatching {
                    context.startService(
                        Intent(context, GameRecordService::class.java).setAction(ACTION_UPDATE_CONFIG),
                    )
                }
            }
        }

        fun armFloatingControl(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            presetLabel: String? = null,
        ) {
            val intent = Intent(context, GameRecordService::class.java).apply {
                action = ACTION_ARM
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                if (!presetLabel.isNullOrBlank()) {
                    putExtra(EXTRA_PRESET_LABEL, presetLabel)
                }
            }
            ContextCompat.startForegroundService(context, intent)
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

        fun enableFacecamAfterPermission(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, GameRecordService::class.java).setAction(ACTION_FACECAM_PERM_GRANTED),
                )
            }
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

        fun showFloatingBubble(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            runCatching {
                context.startService(
                    Intent(context, GameRecordService::class.java).setAction(ACTION_SHOW_BUBBLE_ONLY),
                )
            }
        }

        fun hideFloatingBubble(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, GameRecordService::class.java).setAction(ACTION_HIDE_BUBBLE_ONLY),
                )
            }
        }

        fun emitMessage(resId: Int, arg: String? = null) {
            _events.tryEmit(GameRecordEvent.MessageRes(resId, arg))
        }
    }
}
