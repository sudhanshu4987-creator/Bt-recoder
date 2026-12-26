package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.BluetoothAudioHelper
import com.example.audio.ScoConnectionState
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.voice.VoiceCommand
import com.example.voice.VoiceCommandMatcher
import com.example.voice.VoskModelManager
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
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.Recognizer
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class VoiceSessionPhase {
    WAITING_FOR_EARBUDS,
    CONNECTING_SCO,
    LISTENING,
    DONE_UNTIL_RECONNECT,
    BACKGROUND_BLOCKED,
}

data class VoiceSessionState(
    val phase: VoiceSessionPhase = VoiceSessionPhase.WAITING_FOR_EARBUDS,
    val remainingSeconds: Int = 0,
    val totalSeconds: Int = 60,
    val lastHeardText: String = "",
    val lastTriggeredCommand: VoiceCommand? = null,
    val executedData: Boolean = false,
) {
    val isListeningOrConnecting: Boolean
        get() = phase == VoiceSessionPhase.LISTENING || phase == VoiceSessionPhase.CONNECTING_SCO
}

sealed interface VoiceSessionEvent {
    data class Message(val resId: Int) : VoiceSessionEvent
}

/**
 * Runs a single short offline Connect Voice Session (30/60/120s) using Vosk (English + Hindi)
 * over the connected Bluetooth earbud SCO microphone.
 *
 * Strictly stops and frees AudioRecord, Vosk models, notification, and SCO as soon as:
 * - all enabled commands have executed once, OR
 * - the session countdown reaches zero, OR
 * - earbuds disconnect.
 */
class VoiceSessionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val voskExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VoskVoiceSessionThread")
    }

    private lateinit var bluetoothHelper: BluetoothAudioHelper
    private lateinit var preferencesRepo: UserPreferencesRepository
    private lateinit var notificationManager: NotificationManager

    private val isCapturing = AtomicBoolean(false)
    private var sessionJob: Job? = null
    private var timerJob: Job? = null
    private var ownedScoRoute: Boolean = false
    private var audioRecordRef: AudioRecord? = null

    override fun onCreate() {
        super.onCreate()
        bluetoothHelper = BluetoothAudioHelper(applicationContext)
        preferencesRepo = UserPreferencesRepository(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels(applicationContext, notificationManager)

        bluetoothHelper.onActiveDeviceDisconnected = {
            Log.i(TAG, "Earbuds disconnected during voice session -> stopping immediately")
            stopSession(
                nextPhase = VoiceSessionPhase.WAITING_FOR_EARBUDS,
                forceReleaseSco = true,
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_SESSION
        when (action) {
            ACTION_START_SESSION -> {
                val manualTest = intent?.getBooleanExtra(EXTRA_MANUAL_START, false) == true
                if (!manualTest && AppShutdownController.isClosedByUser(applicationContext)) {
                    Log.i(TAG, "Ignoring auto voice session because user closed the app")
                    cancelBackgroundPromptNotification(applicationContext)
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (manualTest) {
                    AppShutdownController.clearClosedFlag(applicationContext)
                }
                cancelBackgroundPromptNotification(applicationContext)
                if (!promoteToForegroundSafe(
                        title = getString(R.string.voice_notif_title_connecting),
                        body = getString(R.string.voice_notif_body_listening),
                    )
                ) {
                    // Android 14+ blocked microphone FGS from background: post tappable prompt notification
                    _state.value = _state.value.copy(
                        phase = VoiceSessionPhase.BACKGROUND_BLOCKED,
                        remainingSeconds = 0,
                    )
                    postStartListeningPromptNotification(applicationContext)
                    _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_voice_bg_blocked))
                    stopSelf()
                    return START_NOT_STICKY
                }
                startListeningSession(manualTest = manualTest)
            }

            ACTION_STOP_SESSION -> {
                stopSession(
                    nextPhase = VoiceSessionPhase.DONE_UNTIL_RECONNECT,
                    forceReleaseSco = false,
                )
            }

            ACTION_STOP_FOR_DISCONNECT -> {
                stopSession(
                    nextPhase = VoiceSessionPhase.WAITING_FOR_EARBUDS,
                    forceReleaseSco = true,
                )
            }

            AppShutdownController.ACTION_SHUTDOWN_ALL -> {
                val fromOther = intent?.getBooleanExtra(AppShutdownController.EXTRA_FROM_SHUTDOWN, false) == true
                performFullShutdown(fromOtherService = fromOther)
            }

            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "App swiped from Recents -> shutting down VoiceSessionService and all services")
        performFullShutdown(fromOtherService = false)
        super.onTaskRemoved(rootIntent)
    }

    private fun performFullShutdown(fromOtherService: Boolean) {
        AppShutdownController.setClosedByUser(applicationContext, true)
        cancelBackgroundPromptNotification(applicationContext)
        if (!fromOtherService) {
            AppShutdownController.shutdownOtherServices(
                applicationContext,
                excluding = AppShutdownController.SERVICE_VOICE,
            )
        }
        val wavBusy = RecorderService.state.value.isBusy
        val gameBusy = com.example.game.GameRecordService.state.value.isActive
        stopSession(
            nextPhase = VoiceSessionPhase.WAITING_FOR_EARBUDS,
            forceReleaseSco = !wavBusy && !gameBusy,
        )
        if (!wavBusy && !gameBusy) {
            AppShutdownController.releaseScoAndRestoreNormal(applicationContext)
            AppShutdownController.cancelAllNotifications(applicationContext)
        }
    }

    override fun onDestroy() {
        isCapturing.set(false)
        sessionJob?.cancel()
        timerJob?.cancel()
        runCatching { audioRecordRef?.stop() }
        runCatching { audioRecordRef?.release() }
        audioRecordRef = null
        if (ownedScoRoute || !SystemMicService.state.value.isMasterEnabled) {
            bluetoothHelper.deactivateBluetoothSco()
        }
        bluetoothHelper.onActiveDeviceDisconnected = null
        bluetoothHelper.stopMonitoring()
        voskExecutor.shutdownNow()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startListeningSession(manualTest: Boolean) {
        if (isCapturing.get()) return
        sessionJob?.cancel()
        timerJob?.cancel()

        sessionJob = serviceScope.launch {
            val prefs = preferencesRepo.snapshot()

            if (!hasRecordAudioPermission()) {
                _events.tryEmit(VoiceSessionEvent.Message(R.string.permissions_denied_snackbar))
                stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = false)
                return@launch
            }

            val dataEligible = prefs.cmdDataEnabled
            if (!dataEligible) {
                _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_voice_no_commands_enabled))
                stopSession(VoiceSessionPhase.DONE_UNTIL_RECONNECT, forceReleaseSco = false)
                return@launch
            }

            val enPath = VoskModelManager.getEnglishModelPath(applicationContext)
            val hiPath = VoskModelManager.getHindiModelPath(applicationContext)
            if (enPath == null && hiPath == null) {
                _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_voice_no_models))
                stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = false)
                return@launch
            }

            val totalSec = prefs.voiceSessionDurationSec.coerceIn(30, 120)
            _state.value = VoiceSessionState(
                phase = VoiceSessionPhase.CONNECTING_SCO,
                remainingSeconds = totalSec,
                totalSeconds = totalSec,
                lastHeardText = "",
                lastTriggeredCommand = null,
                executedData = false,
            )

            bluetoothHelper.startMonitoring()

            // Find connected Bluetooth earbud input (retry briefly after ACL_CONNECTED)
            var btDevice = bluetoothHelper.findMatchingInputDevice(
                preferredAddress = prefs.preferredEarbudAddress,
                preferredName = prefs.preferredEarbudName,
            )
            if (btDevice == null && !manualTest) {
                repeat(6) {
                    delay(450L)
                    btDevice = bluetoothHelper.findMatchingInputDevice(
                        preferredAddress = prefs.preferredEarbudAddress,
                        preferredName = prefs.preferredEarbudName,
                    )
                    if (btDevice != null) return@repeat
                }
            }

            val targetBt = btDevice
            if (targetBt == null && !manualTest) {
                _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_no_device_selected))
                stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = false)
                return@launch
            }

            // Route Bluetooth SCO if earbuds are connected and SystemMicService isn't already holding SCO
            ownedScoRoute = false
            if (targetBt != null) {
                val alreadyConnected = SystemMicService.state.value.usingBluetoothMic ||
                    bluetoothHelper.scoState.value == ScoConnectionState.CONNECTED
                if (!alreadyConnected) {
                    val scoOk = bluetoothHelper.activateBluetoothSco(targetBt, timeoutMs = 5500L)
                    if (scoOk) {
                        ownedScoRoute = true
                    } else if (!manualTest) {
                        _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_sco_timeout))
                        stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = true)
                        return@launch
                    }
                }
            }

            val preferredInput = targetBt?.let { bluetoothHelper.findPreferredInputDevice(it) }
            val recordAndRate = createAudioRecord(preferredInput)
            if (recordAndRate == null) {
                _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_audio_record_failed))
                stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = ownedScoRoute)
                return@launch
            }

            val (audioRecord, sampleRateHz) = recordAndRate
            audioRecordRef = audioRecord
            isCapturing.set(true)

            _state.value = _state.value.copy(
                phase = VoiceSessionPhase.LISTENING,
                remainingSeconds = totalSec,
                totalSeconds = totalSec,
            )
            updateForegroundNotification(
                remainingSeconds = totalSec,
                heardText = "",
            )

            // Start countdown timer so session automatically shuts off with zero idle battery
            startCountdownTimer(totalSec)

            // Run Vosk offline recognition strictly on a single dedicated worker thread
            voskExecutor.execute {
                runVoskRecognitionLoop(
                    audioRecord = audioRecord,
                    sampleRateHz = sampleRateHz,
                    enModelPath = enPath,
                    hiModelPath = hiPath,
                    prefs = prefs,
                )
            }
        }
    }

    private fun startCountdownTimer(totalSec: Int) {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            var remaining = totalSec
            while (remaining > 0 && isCapturing.get()) {
                _state.value = _state.value.copy(remainingSeconds = remaining)
                updateForegroundNotification(
                    remainingSeconds = remaining,
                    heardText = _state.value.lastHeardText,
                )
                delay(1000L)
                remaining -= 1
            }
            if (isCapturing.get()) {
                Log.i(TAG, "Voice session timed out -> stopping and ignoring further commands")
                stopSession(
                    nextPhase = VoiceSessionPhase.DONE_UNTIL_RECONNECT,
                    forceReleaseSco = false,
                )
            }
        }
    }

    private fun runVoskRecognitionLoop(
        audioRecord: AudioRecord,
        sampleRateHz: Int,
        enModelPath: String?,
        hiModelPath: String?,
        prefs: UserPreferences,
    ) {
        var enModel: Model? = null
        var hiModel: Model? = null
        var enRecognizer: Recognizer? = null
        var hiRecognizer: Recognizer? = null

        try {
            if (enModelPath != null) {
                enModel = Model(enModelPath)
                enRecognizer = Recognizer(enModel, sampleRateHz.toFloat())
            }
            if (hiModelPath != null) {
                hiModel = Model(hiModelPath)
                hiRecognizer = Recognizer(hiModel, sampleRateHz.toFloat())
            }

            if (enRecognizer == null && hiRecognizer == null) {
                serviceScope.launch {
                    _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_voice_no_models))
                    stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = ownedScoRoute)
                }
                return
            }

            audioRecord.startRecording()
            val buffer = ShortArray(2048)

            var dataDone = false
            val needData = prefs.cmdDataEnabled

            while (isCapturing.get()) {
                val read = audioRecord.read(buffer, 0, buffer.size)
                if (read <= 0) continue

                val transcripts = mutableListOf<String>()

                enRecognizer?.let { rec ->
                    val json = if (rec.acceptWaveForm(buffer, read)) {
                        rec.result
                    } else {
                        rec.partialResult
                    }
                    val field = if (json.contains("\"text\"")) "text" else "partial"
                    val text = VoiceCommandMatcher.extractVoskText(json, field)
                    if (text.isNotBlank()) transcripts.add(text)
                }

                hiRecognizer?.let { rec ->
                    val json = if (rec.acceptWaveForm(buffer, read)) {
                        rec.result
                    } else {
                        rec.partialResult
                    }
                    val field = if (json.contains("\"text\"")) "text" else "partial"
                    val text = VoiceCommandMatcher.extractVoskText(json, field)
                    if (text.isNotBlank()) transcripts.add(text)
                }

                if (transcripts.isEmpty()) continue

                val displayHeard = transcripts.firstOrNull { it.isNotBlank() }.orEmpty()
                if (displayHeard.isNotBlank() && displayHeard != _state.value.lastHeardText) {
                    _state.value = _state.value.copy(lastHeardText = displayHeard)
                }

                for (text in transcripts) {
                    val matched = VoiceCommandMatcher.matchCommand(
                        rawTranscript = text,
                        allowDataCommand = needData && !dataDone,
                    )
                    if (matched != null) {
                        when (matched) {
                            VoiceCommand.OPEN_DATA -> {
                                dataDone = true
                                playConfirmationTone()
                                _state.value = _state.value.copy(
                                    lastHeardText = text,
                                    lastTriggeredCommand = VoiceCommand.OPEN_DATA,
                                    executedData = true,
                                )
                                triggerMobileDataPanel()
                                enRecognizer?.reset()
                                hiRecognizer?.reset()
                            }
                        }

                        if (!needData || dataDone) {
                            Log.i(TAG, "All enabled commands executed once -> ending voice session")
                            isCapturing.set(false)
                            serviceScope.launch {
                                delay(250L)
                                stopSession(
                                    nextPhase = VoiceSessionPhase.DONE_UNTIL_RECONNECT,
                                    forceReleaseSco = false,
                                )
                            }
                            break
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error during offline Vosk voice session", e)
            serviceScope.launch {
                stopSession(VoiceSessionPhase.WAITING_FOR_EARBUDS, forceReleaseSco = ownedScoRoute)
            }
        } finally {
            runCatching { audioRecord.stop() }
            runCatching { audioRecord.release() }
            audioRecordRef = null
            runCatching { enRecognizer?.close() }
            runCatching { hiRecognizer?.close() }
            runCatching { enModel?.close() }
            runCatching { hiModel?.close() }
        }
    }

    private fun triggerMobileDataPanel() {
        val opened = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val panelIntent = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                applicationContext.startActivity(panelIntent)
            }.isSuccess
        } else {
            false
        }
        if (!opened) {
            runCatching {
                val fallbackIntent = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                applicationContext.startActivity(fallbackIntent)
            }
        }
        _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_data_panel_opened))
    }

    private fun playConfirmationTone() {
        runCatching {
            val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
            toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 180)
            serviceScope.launch {
                delay(280L)
                runCatching { toneGen.release() }
            }
        }
    }

    private fun stopSession(
        nextPhase: VoiceSessionPhase,
        forceReleaseSco: Boolean,
    ) {
        isCapturing.set(false)
        sessionJob?.cancel()
        timerJob?.cancel()

        runCatching { audioRecordRef?.stop() }
        runCatching { audioRecordRef?.release() }
        audioRecordRef = null

        val shouldReleaseSco = forceReleaseSco || !SystemMicService.state.value.isMasterEnabled
        if (shouldReleaseSco) {
            bluetoothHelper.deactivateBluetoothSco()
        }
        ownedScoRoute = false
        bluetoothHelper.stopMonitoring()

        _state.value = _state.value.copy(
            phase = nextPhase,
            remainingSeconds = 0,
        )

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        preferredInput: android.media.AudioDeviceInfo?,
    ): Pair<AudioRecord, Int>? {
        val rates = intArrayOf(16_000, 8_000)
        for (rate in rates) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) continue
            val bufSize = (minBuf * 2).coerceAtLeast(4096)
            val record = runCatching {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(bufSize)
                    .build()
            }.getOrNull() ?: continue

            if (record.state == AudioRecord.STATE_INITIALIZED) {
                if (preferredInput != null) {
                    record.setPreferredDevice(preferredInput)
                }
                return record to rate
            } else {
                record.release()
            }
        }
        return null
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun promoteToForegroundSafe(
        title: String,
        body: String,
    ): Boolean {
        val notification = buildListeningNotification(title, body)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Android blocked microphone FGS promotion from background", e)
            false
        }
    }

    private fun updateForegroundNotification(
        remainingSeconds: Int,
        heardText: String,
    ) {
        val formattedTime = formatCountdown(remainingSeconds)
        val title = getString(R.string.voice_notif_title_listening, formattedTime)
        val body = if (heardText.isNotBlank()) {
            getString(R.string.voice_notif_body_heard, heardText)
        } else {
            getString(R.string.voice_notif_body_listening)
        }
        runCatching {
            notificationManager.notify(
                NOTIFICATION_ID,
                buildListeningNotification(title, body),
            )
        }
    }

    private fun buildListeningNotification(
        title: String,
        body: String,
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_VOICE_TAB, true)
        }
        val contentPending = PendingIntent.getActivity(
            this,
            30,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, VoiceSessionService::class.java).apply {
            action = ACTION_STOP_SESSION
        }
        val stopPending = PendingIntent.getService(
            this,
            31,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPending)
            .addAction(
                R.drawable.ic_mic_tile,
                getString(R.string.voice_notif_action_stop),
                stopPending,
            )
            .build()
    }

    companion object {
        private const val TAG = "VoiceSessionService"
        private const val CHANNEL_ID = "bt_voice_session_channel"
        private const val PROMPT_CHANNEL_ID = "bt_voice_prompt_channel"
        private const val NOTIFICATION_ID = 4203
        private const val PROMPT_NOTIFICATION_ID = 4204

        const val ACTION_START_SESSION = "com.example.action.VOICE_SESSION_START"
        const val ACTION_STOP_SESSION = "com.example.action.VOICE_SESSION_STOP"
        const val ACTION_STOP_FOR_DISCONNECT = "com.example.action.VOICE_SESSION_DISCONNECT"

        const val EXTRA_MANUAL_START = "extra_manual_start"
        const val EXTRA_OPEN_VOICE_TAB = "extra_open_voice_tab"

        private val _state = MutableStateFlow(VoiceSessionState())
        val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

        private val _events = MutableSharedFlow<VoiceSessionEvent>(extraBufferCapacity = 8)
        val events: SharedFlow<VoiceSessionEvent> = _events.asSharedFlow()

        /**
         * Attempts to start a Connect Voice Session.
         * Safely catches Android 14+ ForegroundServiceStartNotAllowedException / SecurityException
         * and posts a notification with a "Start listening" action instead of crashing.
         */
        fun tryStartSession(
            context: Context,
            manualTest: Boolean = false,
        ): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, VoiceSessionService::class.java).apply {
                action = ACTION_START_SESSION
                putExtra(EXTRA_MANUAL_START, manualTest)
            }
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start VoiceSessionService from background; posting prompt notification", e)
                _state.value = _state.value.copy(
                    phase = VoiceSessionPhase.BACKGROUND_BLOCKED,
                    remainingSeconds = 0,
                )
                postStartListeningPromptNotification(appContext)
                _events.tryEmit(VoiceSessionEvent.Message(R.string.msg_voice_bg_blocked))
                false
            }
        }

        fun stopSessionManual(context: Context) {
            cancelBackgroundPromptNotification(context)
            val intent = Intent(context, VoiceSessionService::class.java).apply {
                action = ACTION_STOP_SESSION
            }
            val sent = runCatching { context.startService(intent) }.isSuccess
            if (!sent) {
                _state.value = _state.value.copy(
                    phase = VoiceSessionPhase.DONE_UNTIL_RECONNECT,
                    remainingSeconds = 0,
                )
            }
        }

        fun stopForDisconnect(context: Context) {
            cancelBackgroundPromptNotification(context)
            val intent = Intent(context, VoiceSessionService::class.java).apply {
                action = ACTION_STOP_FOR_DISCONNECT
            }
            runCatching { context.startService(intent) }
            _state.value = VoiceSessionState(
                phase = VoiceSessionPhase.WAITING_FOR_EARBUDS,
                remainingSeconds = 0,
            )
        }

        fun resetForNewConnect() {
            if (!_state.value.isListeningOrConnecting) {
                _state.value = VoiceSessionState(
                    phase = VoiceSessionPhase.WAITING_FOR_EARBUDS,
                    remainingSeconds = 0,
                )
            }
        }

        fun formatCountdown(seconds: Int): String {
            val safe = seconds.coerceAtLeast(0)
            return String.format(Locale.US, "%d:%02d", safe / 60, safe % 60)
        }

        private fun createNotificationChannels(
            context: Context,
            nm: NotificationManager,
        ) {
            val sessionChannel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.voice_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.voice_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(sessionChannel)

            val promptChannel = NotificationChannel(
                PROMPT_CHANNEL_ID,
                context.getString(R.string.voice_prompt_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.voice_prompt_channel_desc)
            }
            nm.createNotificationChannel(promptChannel)
        }

        fun postStartListeningPromptNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            createNotificationChannels(context, nm)

            val startIntent = Intent(context, VoiceSessionService::class.java).apply {
                action = ACTION_START_SESSION
                putExtra(EXTRA_MANUAL_START, false)
            }
            val startPending = PendingIntent.getForegroundService(
                context,
                32,
                startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_VOICE_TAB, true)
            }
            val openPending = PendingIntent.getActivity(
                context,
                33,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val notification = NotificationCompat.Builder(context, PROMPT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mic_tile)
                .setContentTitle(context.getString(R.string.voice_notif_bg_blocked_title))
                .setContentText(context.getString(R.string.voice_notif_bg_blocked_body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openPending)
                .addAction(
                    R.drawable.ic_mic_tile,
                    context.getString(R.string.voice_notif_action_start_listening),
                    startPending,
                )
                .build()

            runCatching { nm.notify(PROMPT_NOTIFICATION_ID, notification) }
        }

        fun cancelBackgroundPromptNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching { nm.cancel(PROMPT_NOTIFICATION_ID) }
        }
    }
}
