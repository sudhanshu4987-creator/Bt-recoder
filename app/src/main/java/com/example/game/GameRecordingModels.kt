package com.example.game

import android.net.Uri
import android.media.MediaFormat
import java.util.Locale

enum class VideoResolution(
    val shortLabel: String,
    val shortSidePx: Int,
    val longSidePx: Int,
    val defaultBitrateMbps: Int,
) {
    HD_720P("720p", 720, 1280, 12),
    FHD_1080P("1080p", 1080, 1920, 24),
    QHD_1440P("1440p", 1440, 2560, 40),
    UHD_4K("4K", 2160, 3840, 65);

    companion object {
        fun fromName(name: String?): VideoResolution =
            entries.firstOrNull { it.name == name } ?: FHD_1080P
    }
}

enum class VideoCodecType(
    val shortLabel: String,
    val mimeType: String,
) {
    H264("H.264", MediaFormat.MIMETYPE_VIDEO_AVC),
    HEVC("HEVC", MediaFormat.MIMETYPE_VIDEO_HEVC);

    companion object {
        fun fromName(name: String?): VideoCodecType =
            entries.firstOrNull { it.name == name } ?: H264
    }
}

enum class GamePhase {
    IDLE,
    PREPARING,
    RECORDING,
    PAUSED,
    SAVING,
}

data class GameRecordConfig(
    val resolution: VideoResolution = VideoResolution.FHD_1080P,
    val fps: Int = 60,
    val codec: VideoCodecType = VideoCodecType.H264,
    val bitrateMbps: Int = 24,
    val gameAudioVolume: Float = 0.85f,
    val gameAudioMuted: Boolean = false,
    val micVolume: Float = 1.0f,
    val micMuted: Boolean = false,
    val noiseSuppression: Boolean = true,
    val micGain: Float = 1.2f,
    val pushToTalkEnabled: Boolean = false,
    val floatingBubbleEnabled: Boolean = true,
    val facecamEnabled: Boolean = false,
    val activePresetId: String? = null,
) {
    val qualityBadge: String
        get() = "${resolution.shortLabel} · ${fps}fps · ${codec.shortLabel}"
}

data class GamePreset(
    val id: String,
    val gameName: String,
    val resolution: VideoResolution = VideoResolution.FHD_1080P,
    val fps: Int = 60,
    val codec: VideoCodecType = VideoCodecType.HEVC,
    val bitrateMbps: Int = 30,
    val gameAudioVolume: Float = 0.85f,
    val micVolume: Float = 1.0f,
    val facecamEnabled: Boolean = false,
    val noiseSuppression: Boolean = true,
) {
    fun summary(): String = "${resolution.shortLabel} · ${fps}fps · ${codec.shortLabel} · ${bitrateMbps}M"
}

data class CodecCapabilityReport(
    val requestedResolution: VideoResolution,
    val requestedFps: Int,
    val requestedCodec: VideoCodecType,
    val requestedBitrateMbps: Int,
    val supportedResolution: VideoResolution,
    val supportedFps: Int,
    val supportedCodec: VideoCodecType,
    val supportedBitrateMbps: Int,
    val isExactMatch: Boolean,
    val maxSupportedBitrateMbps: Int,
    val supportsHevc: Boolean,
    val maxPresetResolution: VideoResolution,
    val maxPresetFps: Int,
    val maxPresetCodec: VideoCodecType,
    val maxPresetBitrateMbps: Int,
    val maxPresetIs4k120: Boolean,
) {
    fun highestSummary(): String =
        "${supportedResolution.shortLabel} · ${supportedFps}fps · ${supportedCodec.shortLabel} · ${supportedBitrateMbps} Mbps"

    fun maxPresetSummary(): String =
        "${maxPresetResolution.shortLabel} · ${maxPresetFps}fps · ${maxPresetCodec.shortLabel} · ${maxPresetBitrateMbps} Mbps"
}

data class DeviceHealthSnapshot(
    val freeStorageBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val batteryTempCelsius: Float = 0f,
    val thermalStatus: Int = 0,
    val btBatteryPercent: Int? = null,
) {
    val freeStorageGb: Double
        get() = freeStorageBytes / (1024.0 * 1024.0 * 1024.0)

    val formattedFreeStorage: String
        get() = when {
            freeStorageBytes <= 0L -> "--"
            freeStorageGb >= 1.0 -> String.format(Locale.US, "%.1f GB", freeStorageGb)
            else -> String.format(Locale.US, "%.0f MB", freeStorageBytes / (1024.0 * 1024.0))
        }

    val isLowStorage: Boolean
        get() = freeStorageBytes in 1L until LOW_STORAGE_WARN_BYTES

    val isCriticalStorage: Boolean
        get() = freeStorageBytes in 1L until CRITICAL_STORAGE_STOP_BYTES

    val isLowBattery: Boolean
        get() = batteryPercent in 1..LOW_BATTERY_WARN_PCT && !isCharging

    val isOverheating: Boolean
        get() = batteryTempCelsius >= OVERHEAT_TEMP_C || thermalStatus >= THERMAL_STATUS_MODERATE

    companion object {
        const val LOW_STORAGE_WARN_BYTES = 1_536L * 1024L * 1024L // 1.5 GB
        const val CRITICAL_STORAGE_STOP_BYTES = 300L * 1024L * 1024L // 300 MB auto-save threshold
        const val LOW_BATTERY_WARN_PCT = 15
        const val OVERHEAT_TEMP_C = 42.0f
        const val THERMAL_STATUS_MODERATE = 2 // PowerManager.THERMAL_STATUS_MODERATE
    }
}

data class GameRecordState(
    val phase: GamePhase = GamePhase.IDLE,
    val elapsedMillis: Long = 0L,
    val activeResolution: VideoResolution = VideoResolution.FHD_1080P,
    val activeFps: Int = 60,
    val activeCodec: VideoCodecType = VideoCodecType.H264,
    val activeBitrateMbps: Int = 24,
    val micMuted: Boolean = false,
    val gameAudioMuted: Boolean = false,
    val hasProjectionConsent: Boolean = false,
    val pttPressed: Boolean = false,
    val usingBluetoothMic: Boolean = false,
    val gameAudioCaptured: Boolean = false,
    val activeMicName: String? = null,
    val lastFileName: String? = null,
    val micLevelNormalized: Float = 0f,
    val gameLevelNormalized: Float = 0f,
    val facecamVisible: Boolean = false,
    val bubbleVisible: Boolean = false,
) {
    val isActive: Boolean
        get() = phase == GamePhase.PREPARING || phase == GamePhase.RECORDING || phase == GamePhase.PAUSED
}

data class VideoRecordingItem(
    val id: String,
    val displayName: String,
    val contentUri: Uri,
    val dateAddedMillis: Long,
    val durationMillis: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val isMediaStore: Boolean,
    val filePath: String? = null,
) {
    val resolutionTag: String
        get() {
            val shortSide = minOf(width, height)
            return when {
                shortSide >= 2000 -> "4K"
                shortSide >= 1350 -> "1440p"
                shortSide >= 980 -> "1080p"
                shortSide >= 640 -> "720p"
                shortSide > 0 -> "${shortSide}p"
                else -> "MP4"
            }
        }
}
