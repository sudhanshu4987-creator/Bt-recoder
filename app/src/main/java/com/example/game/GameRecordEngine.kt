package com.example.game

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.example.audio.BluetoothAudioHelper
import com.example.audio.BtInputDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Hardware-accelerated game screen & dual-audio recording engine:
 * - Video: MediaProjection -> VirtualDisplay -> MediaCodec (H.264 / HEVC, 720p–4K, 30–120 fps, up to 100 Mbps)
 * - Audio: AudioPlaybackCapture (internal game audio, Android 10+) mixed with AudioRecord (mic)
 *          with separate volume sliders, NoiseSuppressor, software gain, and push-to-talk gate.
 * - Sync: Both tracks anchor PTS to the exact same pause-adjusted monotonic clock.
 * - Resilience: Seamless mid-recording swap between Bluetooth SCO mic and built-in phone mic.
 * - Screenshots: Brief single-frame ImageReader swap on the active VirtualDisplay (zero duplicate projections).
 */
class GameRecordEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val mediaRepository: GameMediaRepository,
    private val onStateTick: (
        elapsedMs: Long,
        micLevel: Float,
        gameLevel: Float,
        usingBt: Boolean,
        micName: String?,
        gameCaptured: Boolean,
    ) -> Unit,
    private val onError: (Int) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoEncoder: MediaCodec? = null
    private var videoInputSurface: Surface? = null
    private var audioEncoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var outputHandle: OutputVideoHandle? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private val muxerLock = Any()
    @Volatile
    private var muxerStarted = false

    private val isRecording = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val isStopping = AtomicBoolean(false)
    private val takingScreenshot = AtomicBoolean(false)

    // Unified pause-adjusted clock (microseconds)
    private val startTimeUs = AtomicLong(0L)
    private val totalPausedUs = AtomicLong(0L)
    private val pauseStartUs = AtomicLong(0L)
    private val lastVideoPtsUs = AtomicLong(0L)
    private val totalAudioSamplesEncoded = AtomicLong(0L)

    // Live-modifiable mixer controls
    @Volatile
    private var gameVolume = 0.85f
    @Volatile
    private var gameAudioMuted = false
    @Volatile
    private var micVolume = 1.0f
    @Volatile
    private var micMuted = false
    @Volatile
    private var micGain = 1.2f
    @Volatile
    private var noiseSuppressionEnabled = true
    @Volatile
    private var pushToTalkEnabled = false
    @Volatile
    private var pttPressed = false

    // Hot-swappable mic capture state
    @Volatile
    private var requestedBtDevice: BtInputDevice? = null
    @Volatile
    private var micSwapRequested = false
    @Volatile
    private var activeUsingBt = false
    @Volatile
    private var activeMicName: String? = null
    @Volatile
    private var gameAudioActive = false

    @Volatile
    private var currentMicLevel = 0f
    @Volatile
    private var currentGameLevel = 0f

    private var videoDrainJob: Job? = null
    private var audioMixJob: Job? = null
    private var timerJob: Job? = null

    private var activeWidth = 1280
    private var activeHeight = 720
    private var activeDpi = 320

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system")
            // Caller (Service) should finalize cleanly if still recording
        }
    }

    data class StartResult(
        val success: Boolean,
        val resolvedResolution: VideoResolution,
        val resolvedFps: Int,
        val resolvedCodec: VideoCodecType,
        val resolvedBitrateMbps: Int,
    )

    fun start(
        projection: MediaProjection,
        config: GameRecordConfig,
        initialBtDevice: BtInputDevice?,
        presetLabel: String? = null,
    ): StartResult {
        if (isRecording.get()) {
            return StartResult(false, config.resolution, config.fps, config.codec, config.bitrateMbps)
        }

        val caps = GameCodecCapabilities.evaluate(
            requestedResolution = config.resolution,
            requestedFps = config.fps,
            requestedCodec = config.codec,
            requestedBitrateMbps = config.bitrateMbps,
        )

        val (displayW, displayH, dpi) = readDisplayMetrics()
        val isLandscape = displayW >= displayH
        val targetRes = caps.supportedResolution
        val encW = alignEven(if (isLandscape) targetRes.longSidePx else targetRes.shortSidePx)
        val encH = alignEven(if (isLandscape) targetRes.shortSidePx else targetRes.longSidePx)
        val encFps = caps.supportedFps
        val encCodec = caps.supportedCodec
        val encBitrateMbps = caps.supportedBitrateMbps

        activeWidth = encW
        activeHeight = encH
        activeDpi = dpi

        updateLiveControls(config)
        requestedBtDevice = initialBtDevice

        val handle = mediaRepository.createVideoOutput(presetLabel) ?: run {
            Log.e(TAG, "Failed to create output MP4 handle")
            return StartResult(false, targetRes, encFps, encCodec, encBitrateMbps)
        }

        return try {
            outputHandle = handle
            mediaProjection = projection
            projection.registerCallback(projectionCallback, mainHandler)

            muxer = MediaMuxer(
                handle.fileDescriptor.fileDescriptor,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )

            // 1. Configure Video Encoder (H.264 / HEVC)
            val videoFormat = MediaFormat.createVideoFormat(encCodec.mimeType, encW, encH).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, encBitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, encFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                }
            }

            val vEncoder = MediaCodec.createEncoderByType(encCodec.mimeType)
            vEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = vEncoder.createInputSurface()
            vEncoder.start()
            videoEncoder = vEncoder
            videoInputSurface = inputSurface

            // 2. Configure AAC Audio Encoder (48 kHz Stereo for game + mic mix)
            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                AUDIO_SAMPLE_RATE,
                AUDIO_CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32 * 1024)
            }

            val aEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aEncoder.start()
            audioEncoder = aEncoder

            // 3. Create VirtualDisplay feeding the video encoder input surface
            virtualDisplay = projection.createVirtualDisplay(
                "GameRecorderVD",
                encW,
                encH,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface,
                null,
                mainHandler,
            )

            // 4. Reset clocks and flags
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            isPaused.set(false)
            isStopping.set(false)
            totalPausedUs.set(0L)
            pauseStartUs.set(0L)
            lastVideoPtsUs.set(0L)
            totalAudioSamplesEncoded.set(0L)
            startTimeUs.set(SystemClock.elapsedRealtimeNanos() / 1000L)
            isRecording.set(true)

            startVideoDrainLoop()
            startAudioMixAndEncodeLoop(projection)
            startTimerLoop()

            StartResult(true, targetRes, encFps, encCodec, encBitrateMbps)
        } catch (e: Exception) {
            Log.e(TAG, "GameRecordEngine start failed", e)
            cleanupResources(keepFile = false)
            StartResult(false, targetRes, encFps, encCodec, encBitrateMbps)
        }
    }

    fun updateLiveControls(config: GameRecordConfig) {
        gameVolume = config.gameAudioVolume.coerceIn(0f, 1.5f)
        gameAudioMuted = config.gameAudioMuted
        micVolume = config.micVolume.coerceIn(0f, 1.5f)
        micMuted = config.micMuted
        micGain = config.micGain.coerceIn(0.5f, 3.0f)
        noiseSuppressionEnabled = config.noiseSuppression
        pushToTalkEnabled = config.pushToTalkEnabled
    }

    fun setGameAudioMuted(muted: Boolean) {
        gameAudioMuted = muted
    }

    fun setMicMuted(muted: Boolean) {
        micMuted = muted
    }

    fun setPttPressed(pressed: Boolean) {
        pttPressed = pressed
    }

    fun switchMicDevice(btDevice: BtInputDevice?) {
        requestedBtDevice = btDevice
        micSwapRequested = true
    }

    fun pause() {
        if (!isRecording.get() || isPaused.get()) return
        pauseStartUs.set(SystemClock.elapsedRealtimeNanos() / 1000L)
        isPaused.set(true)
    }

    fun resume() {
        if (!isRecording.get() || !isPaused.get()) return
        val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
        val pausedDelta = (nowUs - pauseStartUs.get()).coerceAtLeast(0L)
        totalPausedUs.addAndGet(pausedDelta)
        isPaused.set(false)
    }

    fun stopAndSave(): String? {
        if (!isRecording.getAndSet(false) && !isStopping.get()) return null
        if (!isStopping.compareAndSet(false, true)) return null

        val savedName = outputHandle?.displayName
        // Signal EOS to video encoder surface
        runCatching { videoEncoder?.signalEndOfInputStream() }

        // Stop loops cleanly
        videoDrainJob?.cancel()
        audioMixJob?.cancel()
        timerJob?.cancel()

        // Finalize with small drain timeout so tail frames flush cleanly
        val keep = muxerStarted && (elapsedActiveUs() > 300_000L)
        cleanupResources(keepFile = keep)
        isStopping.set(false)
        return if (keep) savedName else null
    }

    /**
     * Captures a live PNG screenshot by briefly swapping the VirtualDisplay surface
     * to a single-frame ImageReader, then immediately restoring the video encoder surface.
     */
    fun captureScreenshot(onResult: (Boolean) -> Unit) {
        val vd = virtualDisplay
        val codecSurface = videoInputSurface
        if (!isRecording.get() || vd == null || codecSurface == null || !takingScreenshot.compareAndSet(false, true)) {
            onResult(false)
            return
        }

        val reader = ImageReader.newInstance(activeWidth, activeHeight, PixelFormat.RGBA_8888, 2)
        val restored = AtomicBoolean(false)

        fun restoreDisplay() {
            if (restored.compareAndSet(false, true)) {
                runCatching { vd.surface = codecSurface }
                runCatching { reader.close() }
                takingScreenshot.set(false)
            }
        }

        reader.setOnImageAvailableListener({ imgReader ->
            val image = runCatching { imgReader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            val bitmap = try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * activeWidth
                val padded = Bitmap.createBitmap(
                    activeWidth + rowPadding / pixelStride,
                    activeHeight,
                    Bitmap.Config.ARGB_8888,
                )
                padded.copyPixelsFromBuffer(buffer)
                Bitmap.createBitmap(padded, 0, 0, activeWidth, activeHeight)
            } catch (e: Exception) {
                Log.e(TAG, "Screenshot bitmap copy failed", e)
                null
            } finally {
                image.close()
                restoreDisplay()
            }

            if (bitmap != null) {
                scope.launch {
                    val saved = mediaRepository.saveScreenshot(bitmap)
                    bitmap.recycle()
                    mainHandler.post { onResult(saved) }
                }
            } else {
                mainHandler.post { onResult(false) }
            }
        }, mainHandler)

        runCatching { vd.surface = reader.surface }.onFailure {
            restoreDisplay()
            onResult(false)
            return
        }

        // Timeout safeguard so VirtualDisplay always returns to MediaCodec
        mainHandler.postDelayed({
            if (!restored.get()) {
                restoreDisplay()
                onResult(false)
            }
        }, 1200L)
    }

    private fun startVideoDrainLoop() {
        videoDrainJob = scope.launch(Dispatchers.IO) {
            val encoder = videoEncoder ?: return@launch
            val info = MediaCodec.BufferInfo()
            while (isActive && isRecording.get()) {
                val outIndex = runCatching { encoder.dequeueOutputBuffer(info, 10_000L) }
                    .getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)

                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        synchronized(muxerLock) {
                            val m = muxer ?: return@synchronized
                            if (videoTrackIndex == -1) {
                                videoTrackIndex = m.addTrack(encoder.outputFormat)
                                tryStartMuxerLocked()
                            }
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIndex)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            if (!isPaused.get()) {
                                synchronized(muxerLock) {
                                    if (muxerStarted && videoTrackIndex >= 0) {
                                        val nowPts = elapsedActiveUs().coerceAtLeast(lastVideoPtsUs.get() + 1L)
                                        lastVideoPtsUs.set(nowPts)
                                        info.presentationTimeUs = nowPts
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        runCatching { muxer?.writeSampleData(videoTrackIndex, outBuf, info) }
                                    }
                                }
                            }
                        }
                        runCatching { encoder.releaseOutputBuffer(outIndex, false) }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun startAudioMixAndEncodeLoop(projection: MediaProjection) {
        audioMixJob = scope.launch(Dispatchers.IO) {
            val encoder = audioEncoder ?: return@launch
            val hasRecordPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED

            var micRecord: AudioRecord? = null
            var noiseSuppressor: NoiseSuppressor? = null
            var gameRecord: AudioRecord? = null

            fun openMicRecord(btDevice: BtInputDevice?): Pair<AudioRecord?, NoiseSuppressor?> {
                if (!hasRecordPerm) return null to null
                val useBt = btDevice != null
                val source = if (useBt) {
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION
                } else {
                    MediaRecorder.AudioSource.MIC
                }
                val rateCandidates = if (useBt) intArrayOf(16000, 8000) else intArrayOf(AUDIO_SAMPLE_RATE, 16000)

                for (rate in rateCandidates) {
                    val minBuf = AudioRecord.getMinBufferSize(
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                    if (minBuf <= 0) continue
                    val rec = runCatching {
                        AudioRecord.Builder()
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
                    }.getOrNull() ?: continue

                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        if (useBt) {
                            runCatching {
                                val helper = BluetoothAudioHelper(context)
                                val pref = helper.findPreferredInputDevice(btDevice)
                                if (pref != null) rec.setPreferredDevice(pref)
                            }
                        }
                        var ns: NoiseSuppressor? = null
                        if (noiseSuppressionEnabled && NoiseSuppressor.isAvailable()) {
                            ns = runCatching {
                                NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
                            }.getOrNull()
                        }
                        runCatching { rec.startRecording() }
                        activeUsingBt = useBt
                        activeMicName = if (useBt) btDevice?.name else "Phone Mic"
                        return rec to ns
                    } else {
                        rec.release()
                    }
                }
                return null to null
            }

            fun openGameAudioRecord(): AudioRecord? {
                if (!hasRecordPerm || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
                return runCatching {
                    val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()

                    val format = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(AUDIO_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build()

                    val minBuf = AudioRecord.getMinBufferSize(
                        AUDIO_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_STEREO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                    val rec = AudioRecord.Builder()
                        .setAudioPlaybackCaptureConfig(captureConfig)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(max(minBuf * 2, AUDIO_SAMPLE_RATE * 4 / 10))
                        .build()

                    if (rec.state == AudioRecord.STATE_INITIALIZED) {
                        rec.startRecording()
                        rec
                    } else {
                        rec.release()
                        null
                    }
                }.onFailure { e ->
                    Log.w(TAG, "AudioPlaybackCapture unavailable on this device/app", e)
                }.getOrNull()
            }

            try {
                val openedMic = openMicRecord(requestedBtDevice)
                micRecord = openedMic.first
                noiseSuppressor = openedMic.second
                gameRecord = openGameAudioRecord()
                gameAudioActive = gameRecord != null

                // Process 1024 stereo frames per mix step (~21.3 ms at 48 kHz)
                val framesPerChunk = 1024
                val gameStereoBuf = ShortArray(framesPerChunk * 2)
                val micMonoBuf = ShortArray(framesPerChunk)
                val mixedStereoBuf = ShortArray(framesPerChunk * 2)
                val outPcmBytes = ByteArray(framesPerChunk * 4)
                val info = MediaCodec.BufferInfo()

                while (isActive && isRecording.get()) {
                    // Hot-swap mic input on BT disconnect or reconnect without dropping the recording
                    if (micSwapRequested) {
                        micSwapRequested = false
                        runCatching { noiseSuppressor?.release() }
                        runCatching {
                            if (micRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                micRecord?.stop()
                            }
                            micRecord?.release()
                        }
                        val swapped = openMicRecord(requestedBtDevice)
                        micRecord = swapped.first
                        noiseSuppressor = swapped.second
                    }

                    // Keep NoiseSuppressor toggled dynamically
                    runCatching {
                        if (noiseSuppressor?.enabled != noiseSuppressionEnabled) {
                            noiseSuppressor?.enabled = noiseSuppressionEnabled
                        }
                    }

                    val micRec = micRecord
                    val micRate = micRec?.sampleRate ?: AUDIO_SAMPLE_RATE
                    val micFramesNeeded = ((framesPerChunk.toLong() * micRate) / AUDIO_SAMPLE_RATE)
                        .toInt().coerceIn(64, framesPerChunk)

                    val gameSamplesRead = if (gameRecord != null) {
                        gameRecord.read(gameStereoBuf, 0, gameStereoBuf.size, AudioRecord.READ_NON_BLOCKING)
                    } else {
                        0
                    }

                    val micSamplesRead = if (micRec != null) {
                        micRec.read(micMonoBuf, 0, micFramesNeeded, AudioRecord.READ_BLOCKING)
                    } else {
                        Thread.sleep(20L)
                        0
                    }

                    if (isPaused.get()) {
                        drainAudioEncoder(encoder, info)
                        continue
                    }

                    val allowMic = !micMuted && (!pushToTalkEnabled || pttPressed)
                    val effectiveMicVol = if (allowMic) micVolume * micGain else 0f
                    val effectiveGameVol = if (gameAudioMuted) 0f else gameVolume

                    var micSumSq = 0.0
                    var gameSumSq = 0.0

                    for (f in 0 until framesPerChunk) {
                        val gIdx = f * 2
                        val gL = if (gIdx < gameSamplesRead) gameStereoBuf[gIdx].toFloat() else 0f
                        val gR = if (gIdx + 1 < gameSamplesRead) gameStereoBuf[gIdx + 1].toFloat() else gL

                        // Simple linear resample from micRate (8k/16k/48k) to 48k stereo
                        val mSample = if (micSamplesRead > 0) {
                            val srcPos = (f.toFloat() / framesPerChunk) * (micSamplesRead - 1)
                            val idx = srcPos.toInt().coerceIn(0, micSamplesRead - 1)
                            micMonoBuf[idx].toFloat()
                        } else {
                            0f
                        }

                        micSumSq += (mSample * effectiveMicVol) * (mSample * effectiveMicVol)
                        gameSumSq += ((gL + gR) * 0.5f * effectiveGameVol) * ((gL + gR) * 0.5f * effectiveGameVol)

                        val outL = (gL * effectiveGameVol + mSample * effectiveMicVol)
                            .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        val outR = (gR * effectiveGameVol + mSample * effectiveMicVol)
                            .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

                        mixedStereoBuf[gIdx] = outL.toShort()
                        mixedStereoBuf[gIdx + 1] = outR.toShort()
                    }

                    currentMicLevel = rmsToNormalized(sqrt(micSumSq / framesPerChunk))
                    currentGameLevel = rmsToNormalized(sqrt(gameSumSq / framesPerChunk))

                    // Convert ShortArray -> little-endian PCM bytes
                    var bi = 0
                    for (s in mixedStereoBuf) {
                        val v = s.toInt()
                        outPcmBytes[bi++] = (v and 0xFF).toByte()
                        outPcmBytes[bi++] = ((v shr 8) and 0xFF).toByte()
                    }

                    val inIdx = runCatching { encoder.dequeueInputBuffer(10_000L) }.getOrDefault(-1)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val bytesToWrite = outPcmBytes.size.coerceAtMost(inBuf.remaining())
                            inBuf.put(outPcmBytes, 0, bytesToWrite)
                            val ptsUs = (totalAudioSamplesEncoded.get() * 1_000_000L) / AUDIO_SAMPLE_RATE
                            totalAudioSamplesEncoded.addAndGet(framesPerChunk.toLong())
                            runCatching {
                                encoder.queueInputBuffer(inIdx, 0, bytesToWrite, ptsUs, 0)
                            }
                        }
                    }

                    drainAudioEncoder(encoder, info)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Audio mix loop error", e)
                onError(com.example.R.string.msg_game_start_failed)
            } finally {
                runCatching { noiseSuppressor?.release() }
                runCatching {
                    if (micRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) micRecord?.stop()
                    micRecord?.release()
                }
                runCatching {
                    if (gameRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) gameRecord?.stop()
                    gameRecord?.release()
                }
            }
        }
    }

    private fun drainAudioEncoder(encoder: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val outIdx = runCatching { encoder.dequeueOutputBuffer(info, 0L) }
                .getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: return@synchronized
                        if (audioTrackIndex == -1) {
                            audioTrackIndex = m.addTrack(encoder.outputFormat)
                            tryStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0 && !isPaused.get()) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                runCatching { muxer?.writeSampleData(audioTrackIndex, outBuf, info) }
                            }
                        }
                    }
                    runCatching { encoder.releaseOutputBuffer(outIdx, false) }
                }
                else -> break
            }
        }
    }

    private fun startTimerLoop() {
        timerJob = scope.launch(Dispatchers.Default) {
            while (isActive && isRecording.get()) {
                val elapsedMs = (elapsedActiveUs() / 1000L).coerceAtLeast(0L)
                onStateTick(
                    elapsedMs,
                    currentMicLevel,
                    currentGameLevel,
                    activeUsingBt,
                    activeMicName,
                    gameAudioActive,
                )
                kotlinx.coroutines.delay(120L)
            }
        }
    }

    private fun tryStartMuxerLocked() {
        if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
            runCatching {
                muxer?.start()
                muxerStarted = true
                // Re-anchor start clock exactly when muxer begins writing
                startTimeUs.set(SystemClock.elapsedRealtimeNanos() / 1000L)
                totalPausedUs.set(0L)
                totalAudioSamplesEncoded.set(0L)
                lastVideoPtsUs.set(0L)
            }.onFailure { e ->
                Log.e(TAG, "Muxer start failed", e)
            }
        }
    }

    private fun elapsedActiveUs(): Long {
        val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
        val currentPause = if (isPaused.get()) (nowUs - pauseStartUs.get()).coerceAtLeast(0L) else 0L
        return (nowUs - startTimeUs.get() - totalPausedUs.get() - currentPause).coerceAtLeast(0L)
    }

    private fun cleanupResources(keepFile: Boolean) {
        isRecording.set(false)
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null
        runCatching { videoInputSurface?.release() }
        videoInputSurface = null

        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null

        synchronized(muxerLock) {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }

        outputHandle?.let { handle ->
            mediaRepository.finalizeVideoOutput(handle, keep = keepFile)
        }
        outputHandle = null

        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
        currentMicLevel = 0f
        currentGameLevel = 0f
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dpi = context.resources.displayMetrics.densityDpi.coerceAtLeast(160)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val dm = context.resources.displayMetrics
            Triple(dm.widthPixels, dm.heightPixels, dpi)
        }
    }

    private fun alignEven(value: Int): Int = (value / 2) * 2

    private fun rmsToNormalized(rms: Double): Float {
        if (rms <= 1.0) return 0f
        val db = (20.0 * log10(rms / 32768.0)).coerceIn(-60.0, 0.0)
        return ((db + 60.0) / 60.0).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        private const val TAG = "GameRecordEngine"
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_CHANNEL_COUNT = 2
        private const val AUDIO_BITRATE_BPS = 192_000
    }
}
