package com.example.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

enum class MicTestPhase {
    IDLE,
    LIVE_MONITOR,
    RECORDING,
    PLAYING,
}

data class MicTestState(
    val phase: MicTestPhase = MicTestPhase.IDLE,
    val progress: Float = 0f,
    val secondsRemaining: Int = 5,
    val levelNormalized: Float = 0f,
    val peakNormalized: Float = 0f,
    val capturedWithBluetooth: Boolean = false,
)

/**
 * Supports both:
 * 1. A 5-second record + playback verification sample (with gain & noise suppression applied).
 * 2. A continuous live mic level meter for tuning gain, noise suppression, and push-to-talk.
 */
class MicTestManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit,
) {
    private val _state = MutableStateFlow(MicTestState())
    val state: StateFlow<MicTestState> = _state.asStateFlow()

    private var testJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    private val tempFile: File = File(context.cacheDir, "mic_source_test_5s.wav")

    @Volatile
    private var gainMultiplier: Float = 1.2f
    @Volatile
    private var noiseSuppressionEnabled: Boolean = true
    @Volatile
    private var pttRequired: Boolean = false
    @Volatile
    private var pttHeld: Boolean = false

    fun updateSettings(gain: Float, noiseSuppression: Boolean, pushToTalk: Boolean) {
        gainMultiplier = gain.coerceIn(0.5f, 3.0f)
        noiseSuppressionEnabled = noiseSuppression
        pttRequired = pushToTalk
    }

    fun setPttPressed(pressed: Boolean) {
        pttHeld = pressed
    }

    fun startTest(isBluetoothRoutingActive: Boolean, preferredInput: android.media.AudioDeviceInfo?) {
        if (_state.value.phase != MicTestPhase.IDLE) {
            stopTest()
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            onError("Microphone permission is required for the 5-second test.")
            return
        }

        testJob = scope.launch {
            val ok = withContext(Dispatchers.IO) {
                recordFiveSecondSample(isBluetoothRoutingActive, preferredInput)
            }
            if (ok && isActive) {
                playRecordedSample(isBluetoothRoutingActive)
            } else {
                _state.value = MicTestState()
            }
        }
    }

    fun toggleLiveMonitor(isBluetoothRoutingActive: Boolean, preferredInput: android.media.AudioDeviceInfo?) {
        if (_state.value.phase == MicTestPhase.LIVE_MONITOR) {
            stopTest()
            return
        }
        if (_state.value.phase != MicTestPhase.IDLE) {
            stopTest()
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            onError("Microphone permission is required for live mic metering.")
            return
        }

        testJob = scope.launch {
            withContext(Dispatchers.IO) {
                runLiveMonitorLoop(isBluetoothRoutingActive, preferredInput)
            }
            _state.value = MicTestState()
        }
    }

    fun stopTest() {
        testJob?.cancel()
        testJob = null
        releasePlayer()
        _state.value = MicTestState()
    }

    fun release() {
        stopTest()
        runCatching { tempFile.delete() }
    }

    @Throws(SecurityException::class)
    private fun runLiveMonitorLoop(
        isBluetoothActive: Boolean,
        preferredInput: android.media.AudioDeviceInfo?,
    ) {
        var record: AudioRecord? = null
        var ns: android.media.audiofx.NoiseSuppressor? = null
        var sampleRate = 16000
        try {
            val source = if (isBluetoothActive) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.MIC
            }
            for (rate in intArrayOf(16000, 8000)) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                if (minBuf <= 0) continue
                val rec = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setBufferSizeInBytes(max(minBuf * 2, rate / 5 * 2))
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    if (isBluetoothActive && preferredInput != null) {
                        rec.setPreferredDevice(preferredInput)
                    }
                    if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                        ns = runCatching {
                            android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.apply {
                                enabled = noiseSuppressionEnabled
                            }
                        }.getOrNull()
                    }
                    record = rec
                    sampleRate = rate
                    break
                } else {
                    rec.release()
                }
            }

            val activeRecord = record ?: return
            val frame = ShortArray(sampleRate / 25)
            var peak = 0f
            activeRecord.startRecording()

            while (scope.isActive) {
                runCatching {
                    if (ns?.enabled != noiseSuppressionEnabled) {
                        ns?.enabled = noiseSuppressionEnabled
                    }
                }
                val count = activeRecord.read(frame, 0, frame.size)
                if (count > 0) {
                    val activeGate = !pttRequired || pttHeld
                    var sumSq = 0.0
                    for (i in 0 until count) {
                        val s = if (activeGate) {
                            (frame[i] * gainMultiplier).toInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        } else {
                            0
                        }
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    val rms = sqrt(sumSq / count)
                    val db = if (rms > 1.0) (20.0 * log10(rms / 32768.0)).coerceIn(-60.0, 0.0) else -60.0
                    val level = ((db + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)
                    peak = max(level, peak * 0.94f)
                    _state.value = MicTestState(
                        phase = MicTestPhase.LIVE_MONITOR,
                        levelNormalized = level,
                        peakNormalized = peak,
                        capturedWithBluetooth = isBluetoothActive,
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Live mic monitor failed", e)
        } finally {
            runCatching { ns?.release() }
            record?.let { r ->
                runCatching { if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop() }
                runCatching { r.release() }
            }
        }
    }

    @Throws(SecurityException::class)
    private fun recordFiveSecondSample(
        isBluetoothActive: Boolean,
        preferredInput: android.media.AudioDeviceInfo?,
    ): Boolean {
        var record: AudioRecord? = null
        var ns: android.media.audiofx.NoiseSuppressor? = null
        var sampleRate = 16000
        try {
            val source = if (isBluetoothActive) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.MIC
            }

            for (rate in intArrayOf(16000, 8000)) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                if (minBuf <= 0) continue
                val rec = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setBufferSizeInBytes(max(minBuf * 2, rate / 5 * 2))
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    if (isBluetoothActive && preferredInput != null) {
                        rec.setPreferredDevice(preferredInput)
                    }
                    if (noiseSuppressionEnabled && android.media.audiofx.NoiseSuppressor.isAvailable()) {
                        ns = runCatching {
                            android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.apply {
                                enabled = true
                            }
                        }.getOrNull()
                    }
                    record = rec
                    sampleRate = rate
                    break
                } else {
                    rec.release()
                }
            }

            val activeRecord = record ?: return false
            if (tempFile.exists()) tempFile.delete()

            var totalBytes = 0L
            FileOutputStream(tempFile).use { fos ->
                fos.write(buildWavHeader(sampleRate, 0L))
                val frame = ShortArray(sampleRate / 20)
                val byteBuf = ByteArray(frame.size * 2)

                activeRecord.startRecording()
                val startMs = SystemClock.elapsedRealtime()
                var peak = 0f

                while (scope.isActive && SystemClock.elapsedRealtime() - startMs < TEST_DURATION_MS) {
                    val count = activeRecord.read(frame, 0, frame.size)
                    if (count > 0) {
                        val activeGate = !pttRequired || pttHeld
                        var sumSq = 0.0
                        var bi = 0
                        for (i in 0 until count) {
                            val s = if (activeGate) {
                                (frame[i] * gainMultiplier).toInt()
                                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            } else {
                                0
                            }
                            sumSq += s.toDouble() * s.toDouble()
                            byteBuf[bi++] = (s and 0xFF).toByte()
                            byteBuf[bi++] = ((s shr 8) and 0xFF).toByte()
                        }
                        fos.write(byteBuf, 0, count * 2)
                        totalBytes += count * 2

                        val rms = sqrt(sumSq / count)
                        val db = if (rms > 1.0) (20.0 * log10(rms / 32768.0)).coerceIn(-60.0, 0.0) else -60.0
                        val level = ((db + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)
                        peak = max(level, peak * 0.94f)
                        val elapsed = SystemClock.elapsedRealtime() - startMs
                        val remaining = (((TEST_DURATION_MS - elapsed) + 999L) / 1000L).toInt().coerceIn(1, 5)

                        _state.value = MicTestState(
                            phase = MicTestPhase.RECORDING,
                            progress = (elapsed.toFloat() / TEST_DURATION_MS).coerceIn(0f, 1f),
                            secondsRemaining = remaining,
                            levelNormalized = level,
                            peakNormalized = peak,
                            capturedWithBluetooth = isBluetoothActive,
                        )
                    }
                }
            }

            if (totalBytes <= 0L) return false
            RandomAccessFile(tempFile, "rw").use { raf ->
                raf.seek(0L)
                raf.write(buildWavHeader(sampleRate, totalBytes))
            }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "5s mic test recording failed", e)
            return false
        } finally {
            runCatching { ns?.release() }
            record?.let { r ->
                runCatching {
                    if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop()
                }
                runCatching { r.release() }
            }
        }
    }

    private suspend fun playRecordedSample(capturedWithBt: Boolean) {
        releasePlayer()
        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(tempFile.absolutePath)
                prepare()
                start()
            }
            mediaPlayer = player
            val duration = player.duration.coerceAtLeast(1000)

            while (scope.isActive && runCatching { player.isPlaying }.getOrDefault(false)) {
                val pos = runCatching { player.currentPosition }.getOrDefault(0)
                _state.value = MicTestState(
                    phase = MicTestPhase.PLAYING,
                    progress = (pos.toFloat() / duration.toFloat()).coerceIn(0f, 1f),
                    secondsRemaining = (((duration - pos) + 999) / 1000).coerceIn(0, 5),
                    levelNormalized = 0.4f,
                    capturedWithBluetooth = capturedWithBt,
                )
                delay(60L)
            }
        } catch (e: Exception) {
            Log.e(TAG, "5s mic test playback failed", e)
            onError("Playback failed.")
        } finally {
            releasePlayer()
            _state.value = MicTestState()
        }
    }

    private fun releasePlayer() {
        mediaPlayer?.let { p ->
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
        mediaPlayer = null
    }

    private fun buildWavHeader(sampleRate: Int, pcmBytes: Long): ByteArray {
        val byteRate = sampleRate * 2
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt((36L + pcmBytes).toInt())
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(pcmBytes.toInt())
        }.array()
    }

    companion object {
        private const val TAG = "MicTestManager"
        private const val TEST_DURATION_MS = 5000L
    }
}
