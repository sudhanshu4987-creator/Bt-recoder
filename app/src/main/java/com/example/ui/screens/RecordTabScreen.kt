package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.PlaybackState
import com.example.audio.RecordingItem
import com.example.service.RecordingPhase
import com.example.ui.MainUiState
import com.example.ui.components.GentleWaveformView
import com.example.ui.components.IosAlertDialog
import com.example.ui.components.IosFrostedTopBar
import com.example.ui.components.IosHairlineDivider
import com.example.ui.components.IosInsetGroupedCard
import com.example.ui.components.IosSectionHeader
import com.example.ui.components.IosSettingsIconBadge
import com.example.ui.components.iosBounceClick
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordTabScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onOpenEarbudPicker: () -> Unit,
    onToggleRecord: () -> Unit,
    onTogglePlayback: (RecordingItem) -> Unit,
    onSeekPlayback: (Long) -> Unit,
    onShareRecording: (RecordingItem) -> Unit,
    onDeleteRecording: (RecordingItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (listState.firstVisibleItemScrollOffset / 120f).coerceIn(0f, 1f)
            }
        }
    }

    var pendingDeleteItem by remember { mutableStateOf<RecordingItem?>(null) }
    val recState = uiState.recorderState
    val isRecording = recState.phase == RecordingPhase.RECORDING
    val isTransitioning = recState.phase == RecordingPhase.CONNECTING_SCO ||
        recState.phase == RecordingPhase.FINALIZING

    val activePlaybackItem = remember(uiState.recordings, uiState.playbackState.activeRecordingId) {
        uiState.recordings.firstOrNull { it.id == uiState.playbackState.activeRecordingId }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ios.groupedBackground),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("record_tab_list"),
            contentPadding = PaddingValues(
                start = 18.dp,
                end = 18.dp,
                top = 56.dp,
                bottom = 120.dp,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Large collapsing iOS title
            item(key = "title") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                ) {
                    Text(
                        text = strings.titleRecord,
                        style = MaterialTheme.typography.displaySmall,
                        color = ios.labelPrimary,
                        modifier = Modifier
                            .padding(start = 2.dp, top = 4.dp)
                            .alpha(1f - collapsedFraction * 0.85f),
                    )
                }
            }

            // Compact iOS WAV Recorder Card
            item(key = "recorder_card") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                ) {
                    IosInsetGroupedCard(cornerRadius = 28.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            // Earbud chip selector
                            Surface(
                                shape = CircleShape,
                                color = ios.secondaryFill,
                                modifier = Modifier
                                    .iosBounceClick(enabled = !recState.isBusy) {
                                        onOpenEarbudPicker()
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.HeadsetMic,
                                        contentDescription = null,
                                        tint = if (uiState.activeConnectedEarbud != null) ios.blue else ios.labelTertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = uiState.activeConnectedEarbud?.name ?: strings.noEarbudsConnected,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ios.labelPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            // Live Mono Timer
                            Text(
                                text = formatTimer(recState.elapsedMillis),
                                style = MaterialTheme.typography.displayMedium,
                                color = if (isRecording) ios.labelPrimary else ios.labelSecondary,
                                modifier = Modifier.testTag("wav_live_timer"),
                            )

                            // Gentle Real-Time Waveform
                            GentleWaveformView(
                                active = isRecording,
                                accentColor = ios.red,
                                amplitudes = if (isRecording) recState.waveformBars else null,
                                barCount = 32,
                            )

                            // Tactile iOS Record / Stop Button
                            IosRecordButton(
                                isRecording = isRecording,
                                isTransitioning = isTransitioning,
                                enabled = uiState.canRecordWav || recState.isBusy,
                                contentDescriptionText = if (isRecording) strings.recStopCd else strings.recStartCd,
                                onClick = onToggleRecord,
                            )

                            val phaseCaption = when (recState.phase) {
                                RecordingPhase.CONNECTING_SCO -> strings.recConnecting
                                RecordingPhase.RECORDING -> "${strings.recLive} · ${recState.sampleRateHz / 1000} kHz"
                                RecordingPhase.FINALIZING -> strings.recSaving
                                RecordingPhase.IDLE -> strings.recReady
                            }
                            Text(
                                text = phaseCaption,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isRecording) ios.red else ios.labelSecondary,
                            )
                        }
                    }
                }
            }

            // iOS Mini Player Card with smooth progress slider
            item(key = "mini_player") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                ) {
                    AnimatedVisibility(
                        visible = activePlaybackItem != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        activePlaybackItem?.let { playingItem ->
                            IosMiniPlayerCard(
                                item = playingItem,
                                playbackState = uiState.playbackState,
                                strings = strings,
                                onTogglePlay = { onTogglePlayback(playingItem) },
                                onSeek = onSeekPlayback,
                            )
                        }
                    }
                }
            }

            // Saved Recordings Section Header
            item(key = "recordings_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                ) {
                    IosSectionHeader(title = "${strings.recSavedSection} (${uiState.recordings.size})")
                    Text(
                        text = strings.recFolderSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.labelTertiary,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                }
            }

            if (uiState.recordings.isEmpty()) {
                item(key = "empty_recordings") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                    ) {
                        IosInsetGroupedCard(cornerRadius = 22.dp) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                IosSettingsIconBadge(icon = Icons.Rounded.AudioFile, tint = ios.blue)
                                Text(
                                    text = strings.recEmptyTitle,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = ios.labelPrimary,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = strings.recEmptyBody,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ios.labelSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = uiState.recordings,
                    key = { _, item -> item.id },
                ) { index, item ->
                    val isPlayingThis = uiState.playbackState.activeRecordingId == item.id &&
                        uiState.playbackState.isPlaying
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                    ) {
                        SwipeableRecordingRow(
                            item = item,
                            isPlaying = isPlayingThis,
                            isFirst = index == 0,
                            isLast = index == uiState.recordings.lastIndex,
                            playbackEnabled = !recState.isBusy,
                            strings = strings,
                            onTogglePlay = { onTogglePlayback(item) },
                            onShare = { onShareRecording(item) },
                            onRequestDelete = { pendingDeleteItem = item },
                        )
                    }
                }
            }
        }

        IosFrostedTopBar(
            title = strings.titleRecord,
            collapsedFraction = collapsedFraction,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    pendingDeleteItem?.let { item ->
        IosAlertDialog(
            title = strings.recDeleteDialogTitle,
            message = "${strings.recDeleteDialogBodyPrefix} \"${item.displayName}\"?",
            confirmText = strings.recDeleteAction,
            confirmColor = ios.red,
            dismissText = strings.recCancel,
            onConfirm = {
                onDeleteRecording(item)
                pendingDeleteItem = null
            },
            onDismiss = { pendingDeleteItem = null },
        )
    }
}

@Composable
private fun IosRecordButton(
    isRecording: Boolean,
    isTransitioning: Boolean,
    enabled: Boolean,
    contentDescriptionText: String,
    onClick: () -> Unit,
) {
    val ios = LocalIosColors.current
    val pulse = rememberInfiniteTransition(label = "rec_pulse")
    val pulseScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "rec_pulse_scale",
    )
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.38f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "rec_pulse_alpha",
    )

    val innerSize by animateDpAsState(
        targetValue = if (isRecording) 26.dp else 56.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "rec_inner_size",
    )
    val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 7.dp else 28.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "rec_inner_corner",
    )

    Box(
        modifier = Modifier
            .size(94.dp)
            .testTag("record_wav_toggle_button")
            .semantics { contentDescription = contentDescriptionText }
            .iosBounceClick(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isRecording) {
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(ios.red.copy(alpha = pulseAlpha)),
            )
        }

        Box(
            modifier = Modifier
                .size(74.dp)
                .clip(CircleShape)
                .background(ios.secondaryFill),
            contentAlignment = Alignment.Center,
        ) {
            if (isTransitioning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 3.dp,
                    color = ios.orange,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(innerSize)
                        .clip(RoundedCornerShape(innerCorner))
                        .background(if (enabled) ios.red else ios.labelTertiary.copy(alpha = 0.35f)),
                )
            }
        }
    }
}

@Composable
private fun IosMiniPlayerCard(
    item: RecordingItem,
    playbackState: PlaybackState,
    strings: UiStrings,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val ios = LocalIosColors.current
    val safeDuration = playbackState.durationMillis.coerceAtLeast(1L)
    val fraction = (playbackState.positionMillis.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

    IosInsetGroupedCard(
        cornerRadius = 22.dp,
        modifier = Modifier.testTag("mini_player_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = ios.blue,
                    modifier = Modifier
                        .size(44.dp)
                        .iosBounceClick(onClick = onTogglePlay),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) strings.recPause else strings.recPlay,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = ios.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${formatDuration(playbackState.positionMillis)} / ${formatDuration(safeDuration)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.blue,
                    )
                }
            }
            Slider(
                value = fraction,
                onValueChange = { onSeek((it * safeDuration).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = ios.blue,
                    activeTrackColor = ios.blue,
                    inactiveTrackColor = ios.secondaryFill,
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableRecordingRow(
    item: RecordingItem,
    isPlaying: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    playbackEnabled: Boolean,
    strings: UiStrings,
    onTogglePlay: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(20.dp)

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onRequestDelete()
                false
            } else {
                false
            }
        },
    )

    LaunchedEffect(item.id) {
        if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
            dismissState.reset()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape),
        backgroundContent = {
            val bgColor by animateColorAsState(
                targetValue = if (dismissState.targetValue == SwipeToDismissBoxValue.EndToStart) {
                    ios.red
                } else {
                    ios.red.copy(alpha = 0.85f)
                },
                label = "swipe_del_bg",
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = strings.recDeleteAction,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = strings.recDeleteAction,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                }
            }
        },
    ) {
        Surface(
            shape = shape,
            color = ios.cardSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = playbackEnabled, onClick = onTogglePlay)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (isPlaying) ios.blue else ios.blue.copy(alpha = 0.14f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) strings.recPause else strings.recPlay,
                        tint = if (isPlaying) Color.White else ios.blue,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = ios.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val srText = item.sampleRateHz?.let { " · ${it / 1000} kHz" }.orEmpty()
                    Text(
                        text = "${formatDuration(item.durationMillis)} · ${formatSize(item.sizeBytes)}$srText",
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.blue,
                    )
                    Text(
                        text = formatDate(item.dateAddedMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = ios.labelTertiary,
                    )
                }

                IconButton(onClick = onShare) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = strings.recShare,
                        tint = ios.blue,
                    )
                }
            }
        }
    }
}

private fun formatTimer(millis: Long): String {
    val tenths = (millis / 100L) % 10L
    val totalSec = millis / 1000L
    val sec = totalSec % 60L
    val min = totalSec / 60L
    return String.format(Locale.US, "%02d:%02d.%d", min, sec, tenths)
}

private fun formatDuration(millis: Long): String {
    val totalSec = (millis / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    return if (kb < 1024.0) {
        String.format(Locale.US, "%.1f KB", kb)
    } else {
        String.format(Locale.US, "%.2f MB", kb / 1024.0)
    }
}

private fun formatDate(millis: Long): String {
    if (millis <= 0L) return ""
    return SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(millis))
}
