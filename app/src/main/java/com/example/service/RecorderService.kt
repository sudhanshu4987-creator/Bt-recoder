package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.BluetoothAudioHelper
import com.example.audio.BtInputDevice
import com.example.audio.ScoConnectionState
import com.example.audio.WavFileWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

enum class RecordingPhase {
    IDLE,
    CONNECTING_SCO,
    RECORDING,
    FINALIZING,
}

data class RecorderServiceState(
    val phase: RecordingPhase = RecordingPhase.IDLE,
    val scoState: ScoConnectionState = ScoConnectionState.DISCONNECTED,
    val activeDeviceName: String? = null,
    val sampleRateHz: Int = 16000,
    val elapsedMillis: Long = 0L,
    val levelNormalized: Float = 0f,
    val dbFs: Float = -60f,
    val waveformBars: List<Float> = List(WAVEFORM_BAR_COUNT) { 0f },
) {
    val isBusy: Boolean
        get() = phase != RecordingPhase.IDLE

    companion object {
        const val WAVEFORM_BAR_COUNT = 44
    }
}

sealed interface RecorderEvent {
    data class RecordingSaved(val fileName: String) : RecorderEvent
    data class DisconnectedAndSaved(val fileName: String) : RecorderEvent
    data class Error(val messageResId: Int) : RecorderEvent
}

/**
 * Foreground Service keeping Bluetooth HFP/SCO recording active even when the screen is off.
 * Exposes a persistent notification with live elapsed time and a one-tap Stop action.
 */
class RecorderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var bluetoothAudioHelper: BluetoothAudioHelper
    private lateinit var notificationManager: NotificationManager

    private var recordingJob: Job? = null
    private val shouldKeepRecording = AtomicBoolean(false)
    private val disconnectedMidRecording = AtomicBoolean(false)
    private val pendingFullShutdown = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        bluetoothAudioHelper = BluetoothAudioHelper(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RECORDING -> {
                val deviceId = intent.getIntExtra(EXTRA_DEVICE_ID, -1)
                val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "Bluetooth Headset"
                handleStartRecording(deviceId, deviceName)
            }

            ACTION_STOP_RECORDING -> {
                handleStopRecording()
            }

            AppShutdownController.ACTION_SHUTDOWN_ALL -> {
                val fromOther = intent.getBooleanExtra(AppShutdownController.EXTRA_FROM_SHUTDOWN, false)
                handleShutdownAll(fromOtherService = fromOther)
            }

            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "App swiped from Recents -> saving active WAV (if any) and shutting down all services")
        handleShutdownAll(fromOtherService = false)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        shouldKeepRecording.set(false)
        recordingJob?.cancel()
        bluetoothAudioHelper.onActiveDeviceDisconnected = null
        bluetoothAudioHelper.deactivateBluetoothSco()
        bluetoothAudioHelper.stopMonitoring()
        serviceScope.cancel()
        _state.value = RecorderServiceState()
        super.onDestroy()
    }

    private fun handleStartRecording(requestedDeviceId: Int, fallbackDeviceName: String) {
        if (recordingJob?.isActive == true) {
            Log.w(TAG, "Recording already active; ignoring duplicate start")
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            emitEvent(RecorderEvent.Error(R.string.permissions_denied_snackbar))
            stopSelf()
            return
        }

        // Start foreground immediately to satisfy Android 12+ foreground service timing rules.
        val initialNotification = buildNotification(
            title = getString(R.string.notification_title_connecting, fallbackDeviceName),
            text = getString(R.string.sco_status_connecting),
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Foreground microphone permission missing", e)
            emitEvent(RecorderEvent.Error(R.string.permissions_denied_snackbar))
            stopSelf()
            return
        }

        bluetoothAudioHelper.startMonitoring()
        val devices = bluetoothAudioHelper.refreshDevices()
        val targetDevice = devices.firstOrNull { it.id == requestedDeviceId } ?: devices.firstOrNull()

        if (targetDevice == null) {
            emitEvent(RecorderEvent.Error(R.string.msg_no_device_selected))
            stopForegroundAndSelf()
            return
        }

        shouldKeepRecording.set(true)
        disconnectedMidRecording.set(false)

        recordingJob = serviceScope.launch {
            runRecordingSession(targetDevice)
        }
    }

    private fun handleStopRecording() {
        shouldKeepRecording.set(false)
        if (recordingJob == null || recordingJob?.isActive == false) {
            stopForegroundAndSelf()
        }
    }

    private fun handleShutdownAll(fromOtherService: Boolean) {
        AppShutdownController.setClosedByUser(applicationContext, true)
        if (!fromOtherService) {
            AppShutdownController.shutdownOtherServices(
                applicationContext,
                excluding = AppShutdownController.SERVICE_RECORDER,
            )
        }
        if (recordingJob?.isActive == true) {
            // Let runRecordingSession's finally block finalize & publish the WAV first,
            // then release SCO and cancel all notifications.
            pendingFullShutdown.set(true)
            shouldKeepRecording.set(false)
        } else {
            AppShutdownController.releaseScoAndRestoreNormal(applicationContext)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            AppShutdownController.cancelAllNotifications(applicationContext)
            stopSelf()
        }
    }

    private suspend fun runRecordingSession(targetDevice: BtInputDevice) {
        var audioRecord: AudioRecord? = null
        var wavWriter: WavFileWriter? = null

        try {
            _state.value = RecorderServiceState(
                phase = RecordingPhase.CONNECTING_SCO,
                scoState = ScoConnectionState.CONNECTING,
                activeDeviceName = targetDevice.name,
            )

            bluetoothAudioHelper.onActiveDeviceDisconnected = {
                if (shouldKeepRecording.get()) {
                    Log.w(TAG, "Earbuds disconnected mid-recording; triggering safe stop")
                    disconnectedMidRecording.set(true)
                    shouldKeepRecording.set(false)
                }
            }

            // 1. Activate MODE_IN_COMMUNICATION + setCommunicationDevice / startBluetoothSco
            val scoConnected = bluetoothAudioHelper.activateBluetoothSco(targetDevice)
            if (!scoConnected || !shouldKeepRecording.get()) {
                if (shouldKeepRecording.get()) {
                    emitEvent(RecorderEvent.Error(R.string.msg_sco_timeout))
                }
                return
            }

            _state.value = _state.value.copy(scoState = ScoConnectionState.CONNECTED)

            // 2. Resolve preferred input AudioDeviceInfo and initialize AudioRecord (16 kHz -> 8 kHz)
            val preferredInput = bluetoothAudioHelper.findPreferredInputDevice(targetDevice)
            val created = createAudioRecordWithFallback(preferredInput)
            if (created == null) {
                emitEvent(RecorderEvent.Error(R.string.msg_audio_record_failed))
                return
            }

            val (record, sampleRateHz, minBufferBytes) = created
            audioRecord = record

            // 3. Prepare WAV writer in Music/BTRecordings
            val writer = WavFileWriter(applicationContext, sampleRateHz = sampleRateHz)
            writer.open()
            wavWriter = writer

            // 4. Start capturing PCM frames
            record.startRecording()
            val startElapsedRealtime = SystemClock.elapsedRealtime()
            var lastNotificationSecond = -1L

            // ~50 ms read window for responsive VU metering & low overhead
            val frameSamples = max(sampleRateHz / 20, minBufferBytes / 4)
            val pcmBuffer = ShortArray(frameSamples)
            val waveform = ArrayDeque<Float>(RecorderServiceState.WAVEFORM_BAR_COUNT).apply {
                repeat(RecorderServiceState.WAVEFORM_BAR_COUNT) { addLast(0f) }
            }

            _state.value = RecorderServiceState(
                phase = RecordingPhase.RECORDING,
                scoState = ScoConnectionState.CONNECTED,
                activeDeviceName = targetDevice.name,
                sampleRateHz = sampleRateHz,
                elapsedMillis = 0L,
                levelNormalized = 0f,
                dbFs = -60f,
                waveformBars = waveform.toList(),
            )

            updateNotification(
                title = getString(R.string.notification_title_recording, targetDevice.name),
                text = getString(
                    R.string.notification_body_format,
                    formatElapsed(0L),
                    sampleRateHz / 1000,
                ),
            )

            while (serviceScope.isActive && shouldKeepRecording.get()) {
                val readCount = record.read(pcmBuffer, 0, pcmBuffer.size)
                if (readCount > 0) {
                    writer.writePcmSamples(pcmBuffer, readCount)

                    val (normalizedLevel, dbFs) = computeAudioMetrics(pcmBuffer, readCount)
                    if (waveform.size >= RecorderServiceState.WAVEFORM_BAR_COUNT) {
                        waveform.removeFirst()
                    }
                    waveform.addLast(normalizedLevel)

                    val elapsedMs = SystemClock.elapsedRealtime() - startElapsedRealtime
                    _state.value = _state.value.copy(
                        elapsedMillis = elapsedMs,
                        levelNormalized = normalizedLevel,
                        dbFs = dbFs,
                        waveformBars = waveform.toList(),
                    )

                    val currentSec = elapsedMs / 1000L
                    if (currentSec != lastNotificationSecond) {
                        lastNotificationSecond = currentSec
                        updateNotification(
                            title = getString(R.string.notification_title_recording, targetDevice.name),
                            text = getString(
                                R.string.notification_body_format,
                                formatElapsed(elapsedMs),
                                sampleRateHz / 1000,
                            ),
                        )
                    }
                } else if (readCount == AudioRecord.ERROR_DEAD_OBJECT ||
                    readCount == AudioRecord.ERROR_INVALID_OPERATION
                ) {
                    Log.w(TAG, "AudioRecord read returned error $readCount; stopping safely")
                    disconnectedMidRecording.set(true)
                    break
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission revoked during recording", e)
            emitEvent(RecorderEvent.Error(R.string.permissions_denied_snackbar))
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected recording error", e)
            emitEvent(RecorderEvent.Error(R.string.msg_audio_record_failed))
        } finally {
            _state.value = _state.value.copy(phase = RecordingPhase.FINALIZING)
            bluetoothAudioHelper.onActiveDeviceDisconnected = null

            // Stop & release AudioRecord cleanly
            audioRecord?.let { rec ->
                runCatching {
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        rec.stop()
                    }
                }
                runCatching { rec.release() }
            }

            // Tear down Bluetooth SCO route & restore MODE_NORMAL
            bluetoothAudioHelper.deactivateBluetoothSco()
            bluetoothAudioHelper.stopMonitoring()

            // Finalize WAV header & publish file safely
            val savedResult = runCatching { wavWriter?.finalizeAndPublish() }.getOrNull()
            if (savedResult != null) {
                if (disconnectedMidRecording.get()) {
                    emitEvent(RecorderEvent.DisconnectedAndSaved(savedResult.displayName))
                } else {
                    emitEvent(RecorderEvent.RecordingSaved(savedResult.displayName))
                }
            } else {
                wavWriter?.abortAndDelete()
            }

            _state.value = RecorderServiceState()
            if (pendingFullShutdown.getAndSet(false)) {
                AppShutdownController.releaseScoAndRestoreNormal(applicationContext)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                AppShutdownController.cancelAllNotifications(applicationContext)
                stopSelf()
            } else {
                stopForegroundAndSelf()
            }
        }
    }

    @Throws(SecurityException::class)
    private fun createAudioRecordWithFallback(
        preferredInput: AudioDeviceInfo?,
    ): Triple<AudioRecord, Int, Int>? {
        for (rate in SUPPORTED_SAMPLE_RATES) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) {
                Log.w(TAG, "Sample rate $rate Hz unsupported (minBuf=$minBuf)")
                continue
            }

            val bufferSize = max(minBuf * 2, rate / 5 * 2)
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
                    .setBufferSizeInBytes(bufferSize)
                    .build()
            }.getOrNull()

            if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
                if (preferredInput != null) {
                    val preferredOk = record.setPreferredDevice(preferredInput)
                    Log.d(
                        TAG,
                        "AudioRecord initialized at $rate Hz, setPreferredDevice(${preferredInput.productName})=$preferredOk",
                    )
                }
                return Triple(record, rate, bufferSize)
            } else {
                record?.release()
                Log.w(TAG, "AudioRecord failed to initialize at $rate Hz; trying fallback")
            }
        }
        return null
    }

    private fun computeAudioMetrics(buffer: ShortArray, count: Int): Pair<Float, Float> {
        var sumSquares = 0.0
        for (i in 0 until count) {
            val v = buffer[i].toDouble()
            sumSquares += v * v
        }
        val rms = sqrt(sumSquares / count.coerceAtLeast(1))
        val dbFs = if (rms > 1.0) {
            (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(-60f, 0f)
        } else {
            -60f
        }
        val normalized = ((dbFs + 60f) / 60f).coerceIn(0f, 1f)
        return normalized to dbFs
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, RecorderService::class.java).apply {
            action = ACTION_STOP_RECORDING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.drawable.ic_mic_tile,
                getString(R.string.notification_action_stop),
                stopPendingIntent,
            )
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun emitEvent(event: RecorderEvent) {
        _events.tryEmit(event)
    }

    private fun formatElapsed(millis: Long): String {
        val totalSeconds = millis / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    companion object {
        private const val TAG = "RecorderService"
        private const val CHANNEL_ID = "bt_mic_recorder_channel"
        private const val NOTIFICATION_ID = 4107

        private val SUPPORTED_SAMPLE_RATES = intArrayOf(16000, 8000)

        const val ACTION_START_RECORDING = "com.example.action.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.example.action.STOP_RECORDING"
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_NAME = "extra_device_name"

        private val _state = MutableStateFlow(RecorderServiceState())
        val state: StateFlow<RecorderServiceState> = _state.asStateFlow()

        private val _events = MutableSharedFlow<RecorderEvent>(extraBufferCapacity = 8)
        val events: SharedFlow<RecorderEvent> = _events.asSharedFlow()

        fun startRecording(context: Context, device: BtInputDevice) {
            val intent = Intent(context, RecorderService::class.java).apply {
                action = ACTION_START_RECORDING
                putExtra(EXTRA_DEVICE_ID, device.id)
                putExtra(EXTRA_DEVICE_NAME, device.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, RecorderService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            context.startService(intent)
        }
    }
}
