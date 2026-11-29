package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackState(
    val activeRecordingId: String? = null,
    val isPlaying: Boolean = false,
    val positionMillis: Long = 0L,
    val durationMillis: Long = 0L,
)

/**
 * Handles inline WAV playback with live progress updates and clean lifecycle release.
 */
class AudioPlayerManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onError: () -> Unit,
) {
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    fun togglePlayback(item: RecordingItem) {
        val current = _playbackState.value
        if (current.activeRecordingId == item.id && mediaPlayer != null) {
            if (current.isPlaying) {
                pause()
            } else {
                resume()
            }
            return
        }
        startNew(item)
    }

    fun seekTo(positionMillis: Long) {
        val player = mediaPlayer ?: return
        val clamped = positionMillis.coerceIn(0L, _playbackState.value.durationMillis.coerceAtLeast(1L))
        runCatching {
            player.seekTo(clamped.toInt())
            _playbackState.value = _playbackState.value.copy(positionMillis = clamped)
        }
    }

    fun stop() {
        progressJob?.cancel()
        progressJob = null
        mediaPlayer?.let { player ->
            runCatching {
                if (player.isPlaying) player.stop()
                player.reset()
                player.release()
            }
        }
        mediaPlayer = null
        _playbackState.value = PlaybackState()
    }

    fun release() {
        stop()
    }

    private fun startNew(item: RecordingItem) {
        stop()
        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(context, item.contentUri)
                prepare()
                setOnCompletionListener {
                    progressJob?.cancel()
                    _playbackState.value = PlaybackState()
                    releasePlayerOnly()
                }
                setOnErrorListener { _, _, _ ->
                    stop()
                    onError()
                    true
                }
                start()
            }
            mediaPlayer = player
            val duration = player.duration.toLong().takeIf { it > 0L } ?: item.durationMillis
            _playbackState.value = PlaybackState(
                activeRecordingId = item.id,
                isPlaying = true,
                positionMillis = 0L,
                durationMillis = duration,
            )
            startProgressTicker()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play ${item.displayName}", e)
            stop()
            onError()
        }
    }

    private fun pause() {
        mediaPlayer?.let { player ->
            runCatching {
                if (player.isPlaying) {
                    player.pause()
                }
            }
        }
        progressJob?.cancel()
        _playbackState.value = _playbackState.value.copy(isPlaying = false)
    }

    private fun resume() {
        mediaPlayer?.let { player ->
            runCatching {
                player.start()
                _playbackState.value = _playbackState.value.copy(isPlaying = true)
                startProgressTicker()
            }.onFailure {
                stop()
                onError()
            }
        }
    }

    private fun releasePlayerOnly() {
        mediaPlayer?.let { runCatching { it.release() } }
        mediaPlayer = null
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val player = mediaPlayer ?: break
                val playing = runCatching { player.isPlaying }.getOrDefault(false)
                if (!playing) break
                val pos = runCatching { player.currentPosition.toLong() }.getOrDefault(0L)
                _playbackState.value = _playbackState.value.copy(
                    positionMillis = pos,
                    isPlaying = true,
                )
                delay(60L)
            }
        }
    }

    companion object {
        private const val TAG = "AudioPlayerManager"
    }
}
