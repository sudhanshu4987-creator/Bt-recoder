package com.example.ui.screens

import android.graphics.Bitmap
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.audio.PlaybackState
import com.example.audio.RecordingItem
import com.example.game.GameMediaRepository
import com.example.game.VideoRecordingItem
import com.example.service.RecordingPhase
import com.example.ui.MainUiState
import com.example.ui.components.GentleWaveformView
import com.example.ui.components.IosAlertDialog
import com.example.ui.components.IosFrostedTopBar
import com.example.ui.components.IosInsetGroupedCard
import com.example.ui.components.IosSectionHeader
import com.example.ui.components.IosSettingsIconBadge
import com.example.ui.components.iosBounceClick
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DarkOnNeon = Color(0xFF04140B)

private enum class LibrarySegment {
    VIDEOS,
    AUDIO,
}

@Composable
fun LibraryScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onOpenEarbudPicker: () -> Unit,
    onToggleWavRecord: () -> Unit,
    onToggleWavPlayback: (RecordingItem) -> Unit,
    onSeekWavPlayback: (Long) -> Unit,
    onShareWav: (RecordingItem) -> Unit,
    onDeleteWav: (RecordingItem) -> Unit,
    onRenameVideo: (VideoRecordingItem, String) -> Unit,
    onTrimVideo: (VideoRecordingItem, Long, Long) -> Unit,
    onShareVideo: (VideoRecordingItem) -> Unit,
    onDeleteVideo: (VideoRecordingItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val context = LocalContext.current
    val mediaRepo = remember(context) { GameMediaRepository(context.applicationContext) }

    var selectedSegment by rememberSaveable { mutableStateOf(LibrarySegment.VIDEOS) }
    var playingVideo by remember { mutableStateOf<VideoRecordingItem?>(null) }
    var trimmingVideo by remember { mutableStateOf<VideoRecordingItem?>(null) }
    var renamingVideo by remember { mutableStateOf<VideoRecordingItem?>(null) }
    var pendingDeleteVideo by remember { mutableStateOf<VideoRecordingItem?>(null) }
    var pendingDeleteWav by remember { mutableStateOf<RecordingItem?>(null) }

    val listState = rememberLazyListState()
    val collapsedFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 120f).coerceIn(0f, 1f)
        }
    }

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
                .testTag("library_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 56.dp,
                bottom = 120.dp,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Title
            item(key = "title") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                ) {
                    Text(
                        text = strings.titleLibrary,
                        style = MaterialTheme.typography.displaySmall,
                        color = ios.labelPrimary,
                        modifier = Modifier
                            .padding(start = 2.dp, top = 4.dp)
                            .alpha(1f - collapsedFraction * 0.85f),
                    )
                }
            }

            // Segmented control: Game Videos | Voice WAVs
            item(key = "segment") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                ) {
                    LibrarySegmentedControl(
                        selected = selectedSegment,
                        videoCount = uiState.videos.size,
                        audioCount = uiState.recordings.size,
                        strings = strings,
                        onSelect = { selectedSegment = it },
                    )
                }
            }

            // Trimming banner
            if (uiState.isTrimmingVideo) {
                item(key = "trimming_banner") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ios.green.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .border(1.dp, ios.green.copy(alpha = 0.4f), RoundedCornerShape(16.dp)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp,
                                color = ios.green,
                            )
                            Text(
                                text = "${strings.libTrimTitle}…",
                                style = MaterialTheme.typography.titleMedium,
                                color = ios.green,
                            )
                        }
                    }
                }
            }

            if (selectedSegment == LibrarySegment.VIDEOS) {
                item(key = "video_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp),
                    ) {
                        IosSectionHeader(title = "${strings.libSegmentVideos.uppercase()} (${uiState.videos.size})")
                        Text(
                            text = strings.libGameFolderHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = ios.labelTertiary,
                            modifier = Modifier.padding(horizontal = 18.dp),
                        )
                    }
                }

                if (uiState.videos.isEmpty()) {
                    item(key = "empty_videos") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp),
                        ) {
                            IosInsetGroupedCard(cornerRadius = 24.dp) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    IosSettingsIconBadge(icon = Icons.Rounded.Videocam, tint = ios.green)
                                    Text(
                                        text = strings.libVideosEmptyTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = ios.labelPrimary,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = strings.libVideosEmptyBody,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ios.labelSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(
                        items = uiState.videos,
                        key = { it.id },
                    ) { item ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp),
                        ) {
                            GameVideoCard(
                                item = item,
                                mediaRepo = mediaRepo,
                                strings = strings,
                                onPlay = { playingVideo = item },
                                onTrim = { trimmingVideo = item },
                                onRename = { renamingVideo = item },
                                onShare = { onShareVideo(item) },
                                onDelete = { pendingDeleteVideo = item },
                            )
                        }
                    }
                }
            } else {
                // Embedded WAV Recorder Card (preserves 100% of existing Record tab features)
                item(key = "wav_recorder_card") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp),
                    ) {
                        EmbeddedWavRecorderCard(
                            uiState = uiState,
                            strings = strings,
                            onOpenEarbudPicker = onOpenEarbudPicker,
                            onToggleRecord = onToggleWavRecord,
                        )
                    }
                }

                // Mini player
                item(key = "wav_mini_player") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp),
                    ) {
                        AnimatedVisibility(
                            visible = activePlaybackItem != null,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            activePlaybackItem?.let { playingItem ->
                                WavMiniPlayerCard(
                                    item = playingItem,
                                    playbackState = uiState.playbackState,
                                    strings = strings,
                                    onTogglePlay = { onToggleWavPlayback(playingItem) },
                                    onSeek = onSeekWavPlayback,
                                )
                            }
                        }
                    }
                }

                item(key = "audio_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp),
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
                    item(key = "empty_audio") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp),
                        ) {
                            IosInsetGroupedCard(cornerRadius = 24.dp) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    IosSettingsIconBadge(icon = Icons.Rounded.AudioFile, tint = ios.green)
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
                    ) { _, item ->
                        val isPlayingThis = uiState.playbackState.activeRecordingId == item.id &&
                            uiState.playbackState.isPlaying
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp),
                        ) {
                            WavAudioItemCard(
                                item = item,
                                isPlaying = isPlayingThis,
                                playbackEnabled = !uiState.recorderState.isBusy,
                                strings = strings,
                                onTogglePlay = { onToggleWavPlayback(item) },
                                onShare = { onShareWav(item) },
                                onDelete = { pendingDeleteWav = item },
                            )
                        }
                    }
                }
            }
        }

        IosFrostedTopBar(
            title = strings.titleLibrary,
            collapsedFraction = collapsedFraction,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    // In-app Video Player Dialog
    playingVideo?.let { video ->
        VideoPlayerDialog(
            item = video,
            strings = strings,
            onDismiss = { playingVideo = null },
        )
    }

    // Lossless Video Trim Dialog
    trimmingVideo?.let { video ->
        VideoTrimDialog(
            item = video,
            strings = strings,
            onConfirmTrim = { startMs, endMs ->
                trimmingVideo = null
                onTrimVideo(video, startMs, endMs)
            },
            onDismiss = { trimmingVideo = null },
        )
    }

    // Rename Video Dialog
    renamingVideo?.let { video ->
        VideoRenameDialog(
            item = video,
            strings = strings,
            onConfirmRename = { newName ->
                renamingVideo = null
                onRenameVideo(video, newName)
            },
            onDismiss = { renamingVideo = null },
        )
    }

    // Delete Video Confirm
    pendingDeleteVideo?.let { video ->
        IosAlertDialog(
            title = strings.libDeleteVideoTitle,
            message = "${strings.recDeleteDialogBodyPrefix} \"${video.displayName}\"?",
            confirmText = strings.recDeleteAction,
            confirmColor = ios.red,
            dismissText = strings.recCancel,
            onConfirm = {
                onDeleteVideo(video)
                pendingDeleteVideo = null
            },
            onDismiss = { pendingDeleteVideo = null },
        )
    }

    // Delete WAV Confirm
    pendingDeleteWav?.let { wav ->
        IosAlertDialog(
            title = strings.recDeleteDialogTitle,
            message = "${strings.recDeleteDialogBodyPrefix} \"${wav.displayName}\"?",
            confirmText = strings.recDeleteAction,
            confirmColor = ios.red,
            dismissText = strings.recCancel,
            onConfirm = {
                onDeleteWav(wav)
                pendingDeleteWav = null
            },
            onDismiss = { pendingDeleteWav = null },
        )
    }
}

@Composable
private fun LibrarySegmentedControl(
    selected: LibrarySegment,
    videoCount: Int,
    audioCount: Int,
    strings: UiStrings,
    onSelect: (LibrarySegment) -> Unit,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val options = listOf(
        Triple(LibrarySegment.VIDEOS, "${strings.libSegmentVideos} ($videoCount)", "lib_seg_videos"),
        Triple(LibrarySegment.AUDIO, "${strings.libSegmentAudio} ($audioCount)", "lib_seg_audio"),
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ios.cardSurface)
            .border(1.dp, ios.separator.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (seg, label, tag) ->
            val isSelected = selected == seg
            val bg by animateColorAsState(
                targetValue = if (isSelected) ios.green else Color.Transparent,
                label = "lib_seg_bg_${seg.name}",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .testTag(tag)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            if (!isSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(seg)
                            }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (isSelected) DarkOnNeon else ios.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GameVideoCard(
    item: VideoRecordingItem,
    mediaRepo: GameMediaRepository,
    strings: UiStrings,
    onPlay: () -> Unit,
    onTrim: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val ios = LocalIosColors.current
    var thumbnail by remember(item.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.id) {
        thumbnail = mediaRepo.loadThumbnail(item)
    }

    IosInsetGroupedCard(
        cornerRadius = 22.dp,
        modifier = Modifier
            .border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .testTag("video_card_${item.id}"),
    ) {
        Column {
            // Thumbnail + Play Overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color(0xFF0A0F14))
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = null,
                        tint = ios.labelTertiary.copy(alpha = 0.5f),
                        modifier = Modifier.size(44.dp),
                    )
                }

                // Dim scrim + Play button
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA070A0E))
                        .border(1.5.dp, ios.green, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = strings.recPlay,
                        tint = ios.green,
                        modifier = Modifier.size(32.dp),
                    )
                }

                // Top-left resolution chip
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xC8070A0E),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                ) {
                    Text(
                        text = item.resolutionTag,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = ios.green,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                // Bottom-right duration chip
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xC8070A0E),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp),
                ) {
                    Text(
                        text = libFormatDuration(item.durationMillis),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // Title & Meta
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ios.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${libFormatSize(item.sizeBytes)} · ${libFormatDate(item.dateAddedMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelSecondary,
                )

                // Action Row: Play / Trim / Rename / Share / Delete
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VideoActionChip(
                        icon = Icons.Rounded.ContentCut,
                        label = strings.libTrim,
                        tint = ios.green,
                        onClick = onTrim,
                    )
                    VideoActionChip(
                        icon = Icons.Rounded.Edit,
                        label = strings.libRename,
                        tint = ios.labelPrimary,
                        onClick = onRename,
                    )
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = strings.recShare,
                            tint = ios.labelPrimary,
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = strings.recDeleteAction,
                            tint = ios.red,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val ios = LocalIosColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ios.secondaryFill,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .iosBounceClick(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = tint,
            )
        }
    }
}

@Composable
private fun EmbeddedWavRecorderCard(
    uiState: MainUiState,
    strings: UiStrings,
    onOpenEarbudPicker: () -> Unit,
    onToggleRecord: () -> Unit,
) {
    val ios = LocalIosColors.current
    val recState = uiState.recorderState
    val isRecording = recState.phase == RecordingPhase.RECORDING
    val isTransitioning = recState.phase == RecordingPhase.CONNECTING_SCO ||
        recState.phase == RecordingPhase.FINALIZING

    IosInsetGroupedCard(
        cornerRadius = 24.dp,
        modifier = Modifier.border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(24.dp)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = ios.secondaryFill,
                modifier = Modifier.iosBounceClick(enabled = !recState.isBusy) {
                    onOpenEarbudPicker()
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HeadsetMic,
                        contentDescription = null,
                        tint = if (uiState.activeConnectedEarbud != null) ios.green else ios.labelTertiary,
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

            Text(
                text = libFormatTimer(recState.elapsedMillis),
                style = MaterialTheme.typography.displayMedium,
                color = if (isRecording) ios.green else ios.labelSecondary,
            )

            GentleWaveformView(
                active = isRecording,
                accentColor = ios.red,
                amplitudes = if (isRecording) recState.waveformBars else null,
                barCount = 28,
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = when {
                    isRecording -> ios.red
                    uiState.canRecordWav -> ios.green
                    else -> ios.secondaryFill
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("record_wav_toggle_button")
                    .iosBounceClick(enabled = uiState.canRecordWav || recState.isBusy, onClick = onToggleRecord),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isTransitioning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = DarkOnNeon,
                        )
                    } else {
                        val textColor = when {
                            isRecording -> Color.White
                            uiState.canRecordWav -> DarkOnNeon
                            else -> ios.labelTertiary
                        }
                        Text(
                            text = when (recState.phase) {
                                RecordingPhase.CONNECTING_SCO -> strings.recConnecting
                                RecordingPhase.RECORDING -> "${strings.gameStopButton} · ${recState.sampleRateHz / 1000} kHz"
                                RecordingPhase.FINALIZING -> strings.recSaving
                                RecordingPhase.IDLE -> strings.recReady
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = textColor,
                        )
                    }
                }
            }

            Text(
                text = strings.recSystemMicPausedNote,
                style = MaterialTheme.typography.bodySmall,
                color = ios.labelTertiary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun WavMiniPlayerCard(
    item: RecordingItem,
    playbackState: PlaybackState,
    strings: UiStrings,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val ios = LocalIosColors.current
    val safeDuration = playbackState.durationMillis.coerceAtLeast(1L)
    val fraction = (playbackState.positionMillis.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

    IosInsetGroupedCard(cornerRadius = 20.dp) {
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
                    color = ios.green,
                    modifier = Modifier
                        .size(48.dp)
                        .iosBounceClick(onClick = onTogglePlay),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) strings.recPause else strings.recPlay,
                            tint = DarkOnNeon,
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
                        text = "${libFormatDuration(playbackState.positionMillis)} / ${libFormatDuration(safeDuration)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.green,
                    )
                }
            }
            Slider(
                value = fraction,
                onValueChange = { onSeek((it * safeDuration).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = ios.green,
                    activeTrackColor = ios.green,
                    inactiveTrackColor = ios.secondaryFill,
                ),
            )
        }
    }
}

@Composable
private fun WavAudioItemCard(
    item: RecordingItem,
    isPlaying: Boolean,
    playbackEnabled: Boolean,
    strings: UiStrings,
    onTogglePlay: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val ios = LocalIosColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ios.cardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, ios.separator.copy(alpha = 0.4f), RoundedCornerShape(20.dp)),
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
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) ios.green else ios.green.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) strings.recPause else strings.recPlay,
                    tint = if (isPlaying) DarkOnNeon else ios.green,
                    modifier = Modifier.size(24.dp),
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
                    text = "${libFormatDuration(item.durationMillis)} · ${libFormatSize(item.sizeBytes)}$srText",
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.green,
                )
                Text(
                    text = libFormatDate(item.dateAddedMillis),
                    style = MaterialTheme.typography.labelSmall,
                    color = ios.labelTertiary,
                )
            }
            IconButton(onClick = onShare) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = strings.recShare,
                    tint = ios.labelPrimary,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = strings.recDeleteAction,
                    tint = ios.red,
                )
            }
        }
    }
}

@Composable
private fun VideoPlayerDialog(
    item: VideoRecordingItem,
    strings: UiStrings,
    onDismiss: () -> Unit,
) {
    val ios = LocalIosColors.current
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF005070A))
                .padding(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = strings.libClosePlayer,
                            tint = Color.White,
                        )
                    }
                }

                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val controller = MediaController(ctx)
                            controller.setAnchorView(this)
                            setMediaController(controller)
                            setVideoURI(item.contentUri)
                            setOnPreparedListener { mp ->
                                mp.isLooping = false
                                start()
                            }
                            videoViewRef = this
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black),
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ios.green,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .iosBounceClick(onClick = onDismiss),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = strings.libClosePlayer,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = DarkOnNeon,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoTrimDialog(
    item: VideoRecordingItem,
    strings: UiStrings,
    onConfirmTrim: (startMs: Long, endMs: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val ios = LocalIosColors.current
    val totalMs = item.durationMillis.coerceAtLeast(1000L)
    var range by remember(item.id) { mutableStateOf(0f..1f) }
    val startMs = (range.start * totalMs).toLong()
    val endMs = (range.endInclusive * totalMs).toLong()
    val canSave = endMs - startMs >= 600L

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ios.cardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, ios.separator.copy(alpha = 0.6f), RoundedCornerShape(24.dp)),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = strings.libTrimTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = ios.labelPrimary,
                )
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = libFormatDuration(startMs),
                        style = MaterialTheme.typography.labelLarge,
                        color = ios.green,
                    )
                    Text(
                        text = libFormatDuration((endMs - startMs).coerceAtLeast(0L)),
                        style = MaterialTheme.typography.labelLarge,
                        color = ios.labelPrimary,
                    )
                    Text(
                        text = libFormatDuration(endMs),
                        style = MaterialTheme.typography.labelLarge,
                        color = ios.green,
                    )
                }
                RangeSlider(
                    value = range,
                    onValueChange = { range = it },
                    colors = SliderDefaults.colors(
                        thumbColor = ios.green,
                        activeTrackColor = ios.green,
                        inactiveTrackColor = ios.secondaryFill,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ios.secondaryFill,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .iosBounceClick(onClick = onDismiss),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = strings.recCancel,
                                style = MaterialTheme.typography.titleMedium,
                                color = ios.labelPrimary,
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (canSave) ios.green else ios.secondaryFill,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .iosBounceClick(enabled = canSave) {
                                onConfirmTrim(startMs, endMs)
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = strings.libTrimSave,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (canSave) DarkOnNeon else ios.labelTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoRenameDialog(
    item: VideoRecordingItem,
    strings: UiStrings,
    onConfirmRename: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ios = LocalIosColors.current
    var text by remember(item.id) {
        mutableStateOf(item.displayName.removeSuffix(".mp4").removeSuffix(".MP4"))
    }
    val valid = text.trim().isNotEmpty()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ios.cardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, ios.separator.copy(alpha = 0.6f), RoundedCornerShape(24.dp)),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = strings.libRenameTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = ios.labelPrimary,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(strings.libRenameHint) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ios.green,
                        focusedLabelColor = ios.green,
                        cursorColor = ios.green,
                        unfocusedBorderColor = ios.separator,
                        focusedTextColor = ios.labelPrimary,
                        unfocusedTextColor = ios.labelPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ios.secondaryFill,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .iosBounceClick(onClick = onDismiss),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = strings.recCancel,
                                style = MaterialTheme.typography.titleMedium,
                                color = ios.labelPrimary,
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (valid) ios.green else ios.secondaryFill,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .iosBounceClick(enabled = valid) {
                                onConfirmRename(text.trim())
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = strings.libRenameSave,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (valid) DarkOnNeon else ios.labelTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun libFormatTimer(millis: Long): String {
    val tenths = (millis / 100L) % 10L
    val totalSec = millis / 1000L
    return String.format(Locale.US, "%02d:%02d.%d", totalSec / 60L, totalSec % 60L, tenths)
}

private fun libFormatDuration(millis: Long): String {
    val totalSec = (millis / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}

private fun libFormatSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return if (mb < 1024.0) String.format(Locale.US, "%.1f MB", mb)
    else String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

private fun libFormatDate(millis: Long): String {
    if (millis <= 0L) return ""
    return SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(millis))
}
