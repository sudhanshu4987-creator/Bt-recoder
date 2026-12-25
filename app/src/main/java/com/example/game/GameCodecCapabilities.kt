package com.example.game

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * Inspects real device hardware/software MediaCodec encoders (H.264 & HEVC) to validate
 * resolution, frame rate, and bitrate combinations and compute the true highest "Max" preset.
 */
object GameCodecCapabilities {

    val supportedFpsOptions = listOf(30, 60, 90, 120)

    fun evaluate(
        requestedResolution: VideoResolution,
        requestedFps: Int,
        requestedCodec: VideoCodecType,
        requestedBitrateMbps: Int,
    ): CodecCapabilityReport {
        val encoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder }
        }.getOrDefault(emptyList())

        val supportsHevc = findVideoCaps(encoders, MediaFormat.MIMETYPE_VIDEO_HEVC) != null
        val effectiveCodec = if (requestedCodec == VideoCodecType.HEVC && !supportsHevc) {
            VideoCodecType.H264
        } else {
            requestedCodec
        }

        val (bestRes, bestFps, maxBitrateMbps) = findBestCombination(
            encoders = encoders,
            codec = effectiveCodec,
            targetResolution = requestedResolution,
            targetFps = requestedFps,
        )

        val safeBitrate = requestedBitrateMbps.coerceIn(4, maxBitrateMbps.coerceAtLeast(10))

        // Compute global "Max" preset targeting 4K 120fps across HEVC (preferred) then H.264
        val preferredMaxCodec = if (supportsHevc) VideoCodecType.HEVC else VideoCodecType.H264
        val maxCandidate = findBestCombination(
            encoders = encoders,
            codec = preferredMaxCodec,
            targetResolution = VideoResolution.UHD_4K,
            targetFps = 120,
        )
        val fallbackH264Max = if (preferredMaxCodec == VideoCodecType.HEVC) {
            findBestCombination(
                encoders = encoders,
                codec = VideoCodecType.H264,
                targetResolution = VideoResolution.UHD_4K,
                targetFps = 120,
            )
        } else {
            maxCandidate
        }

        val (maxCodec, maxTriple) = if (
            scoreTriple(maxCandidate.first, maxCandidate.second) >=
            scoreTriple(fallbackH264Max.first, fallbackH264Max.second)
        ) {
            preferredMaxCodec to maxCandidate
        } else {
            VideoCodecType.H264 to fallbackH264Max
        }

        val isExact = bestRes == requestedResolution &&
            bestFps == requestedFps &&
            effectiveCodec == requestedCodec &&
            safeBitrate == requestedBitrateMbps

        val maxPresetBitrate = maxTriple.third.coerceIn(20, 100)

        return CodecCapabilityReport(
            requestedResolution = requestedResolution,
            requestedFps = requestedFps,
            requestedCodec = requestedCodec,
            requestedBitrateMbps = requestedBitrateMbps,
            supportedResolution = bestRes,
            supportedFps = bestFps,
            supportedCodec = effectiveCodec,
            supportedBitrateMbps = safeBitrate,
            isExactMatch = isExact,
            maxSupportedBitrateMbps = maxBitrateMbps.coerceIn(10, 100),
            supportsHevc = supportsHevc,
            maxPresetResolution = maxTriple.first,
            maxPresetFps = maxTriple.second,
            maxPresetCodec = maxCodec,
            maxPresetBitrateMbps = maxPresetBitrate,
            maxPresetIs4k120 = maxTriple.first == VideoResolution.UHD_4K && maxTriple.second >= 120,
        )
    }

    fun isSupported(
        codec: VideoCodecType,
        width: Int,
        height: Int,
        fps: Int,
    ): Boolean {
        val encoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder }
        }.getOrDefault(emptyList())
        val caps = findVideoCaps(encoders, codec.mimeType) ?: return false
        return caps.any { videoCaps ->
            checkSizeAndRate(videoCaps, width, height, fps)
        }
    }

    private fun findBestCombination(
        encoders: List<MediaCodecInfo>,
        codec: VideoCodecType,
        targetResolution: VideoResolution,
        targetFps: Int,
    ): Triple<VideoResolution, Int, Int> {
        val capsList = findVideoCaps(encoders, codec.mimeType).orEmpty()
        if (capsList.isEmpty()) {
            return Triple(VideoResolution.FHD_1080P, 30, 20)
        }

        val resCandidates = VideoResolution.entries
            .filter { it.ordinal <= targetResolution.ordinal }
            .sortedByDescending { it.ordinal }

        val fpsCandidates = supportedFpsOptions
            .filter { it <= targetFps }
            .sortedDescending()

        for (res in resCandidates) {
            for (fps in fpsCandidates) {
                // Check landscape orientation (typical gaming) and portrait
                val matchingCaps = capsList.firstOrNull { caps ->
                    checkSizeAndRate(caps, res.longSidePx, res.shortSidePx, fps) ||
                        checkSizeAndRate(caps, res.shortSidePx, res.longSidePx, fps)
                }
                if (matchingCaps != null) {
                    val maxMbps = ((matchingCaps.bitrateRange.upper) / 1_000_000).coerceIn(10, 100)
                    return Triple(res, fps, maxMbps)
                }
            }
        }

        // Fallback to safest universal profile
        val topMbps = capsList.maxOfOrNull { (it.bitrateRange.upper / 1_000_000) }?.coerceIn(10, 100) ?: 20
        return Triple(VideoResolution.HD_720P, 30, topMbps)
    }

    private fun findVideoCaps(
        encoders: List<MediaCodecInfo>,
        mimeType: String,
    ): List<MediaCodecInfo.VideoCapabilities>? {
        val caps = mutableListOf<MediaCodecInfo.VideoCapabilities>()
        for (info in encoders) {
            val supportedTypes = runCatching { info.supportedTypes }.getOrNull() ?: continue
            if (supportedTypes.none { it.equals(mimeType, ignoreCase = true) }) continue
            val videoCaps = runCatching {
                info.getCapabilitiesForType(mimeType)?.videoCapabilities
            }.getOrNull() ?: continue
            caps.add(videoCaps)
        }
        return if (caps.isEmpty()) null else caps
    }

    private fun checkSizeAndRate(
        caps: MediaCodecInfo.VideoCapabilities,
        width: Int,
        height: Int,
        fps: Int,
    ): Boolean {
        val wAlign = caps.widthAlignment.coerceAtLeast(2)
        val hAlign = caps.heightAlignment.coerceAtLeast(2)
        val aw = ((width + wAlign - 1) / wAlign) * wAlign
        val ah = ((height + hAlign - 1) / hAlign) * hAlign
        return runCatching {
            caps.areSizeAndRateSupported(aw, ah, fps.toDouble()) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    caps.isSizeSupported(aw, ah) &&
                    caps.getSupportedFrameRatesFor(aw, ah).upper >= fps.toDouble())
        }.getOrDefault(false)
    }

    private fun scoreTriple(res: VideoResolution, fps: Int): Long {
        return res.longSidePx.toLong() * res.shortSidePx.toLong() * fps.toLong()
    }
}
