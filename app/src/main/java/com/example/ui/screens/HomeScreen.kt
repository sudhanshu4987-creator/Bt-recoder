package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.audio.ScoConnectionState
import com.example.game.GamePhase
import com.example.game.GamePreset
import com.example.game.GameRecordConfig
import com.example.game.VideoCodecType
import com.example.game.VideoResolution
import com.example.ui.MainUiState
import com.example.ui.components.IosFrostedTopBar
import com.example.ui.components.IosGroupedNavigationRow
import com.example.ui.components.IosGroupedToggleRow
import com.example.ui.components.IosHairlineDivider
import com.example.ui.components.IosInsetGroupedCard
import com.example.ui.components.IosSectionHeader
import com.example.ui.components.IosSettingsIconBadge
import com.example.ui.components.IosSwitch
import com.example.ui.components.iosBounceClick
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import java.util.Locale
import kotlin.math.roundToInt

private val HomeDarkOnNeon = Color(0xFF04140B)

@Composable
fun HomeScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onStartOrStopGameRecording: () -> Unit,
    onToggleGamePauseResume: () -> Unit,
    onTakeGameScreenshot: () -> Unit,
    onToggleGameMicMute: () -> Unit,
    onUpdateGameConfig: ((GameRecordConfig) -> GameRecordConfig) -> Unit,
    onApplyMaxPreset: () -> Unit,
    onSaveGamePreset: (String) -> Unit,
    onApplyGamePreset: (GamePreset) -> Unit,
    onDeleteGamePreset: (String) -> Unit,
    onToggleFloatingBubble: (Boolean) -> Unit,
    onToggleFacecam: (Boolean) -> Unit,
    onToggleMasterMic: (Boolean) -> Unit,
    onToggleAutoEnable: (Boolean) -> Unit,
    onOpenEarbudPicker: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val scrollState = rememberScrollState()
    val collapseThresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    val collapsedFraction by remember {
        derivedStateOf { (scrollState.value / collapseThresholdPx).coerceIn(0f, 1f) }
    }

    var showSavePresetDialog by remember { mutableStateOf(false) }

    val gameState = uiState.gameRecordState
    val cfg = uiState.gameConfig
    val health = uiState.deviceHealth
    val report = uiState.codecReport
    val isMasterOn = uiState.systemMicState.isMasterEnabled
    val scoState = uiState.effectiveScoState
    val isBtConnecting = isMasterOn && scoState == ScoConnectionState.CONNECTING
    val connectedEarbud = uiState.activeConnectedEarbud

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ios.groupedBackground),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(top = 56.dp, bottom = 116.dp)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Header Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(1f - collapsedFraction * 0.85f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = strings.titleRecord,
                            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                            color = ios.labelPrimary,
                        )
                        Text(
                            text = "BT Mic Game Recorder",
                            style = MaterialTheme.typography.labelMedium,
                            color = ios.green,
                        )
                    }

                    // Record Game Quick Pill
                    Surface(
                        shape = CircleShape,
                        color = if (gameState.isActive) ios.red.copy(alpha = 0.16f) else ios.green.copy(alpha = 0.16f),
                        modifier = Modifier
                            .border(
                                1.dp,
                                if (gameState.isActive) ios.red.copy(alpha = 0.5f) else ios.green.copy(alpha = 0.5f),
                                CircleShape,
                            )
                            .testTag("record_game_header_button")
                            .iosBounceClick(onClick = onStartOrStopGameRecording),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SportsEsports,
                                contentDescription = strings.gameRecordGameCta,
                                tint = if (gameState.isActive) ios.red else ios.green,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (gameState.isActive) strings.gameStopButton else strings.gameRecordGameCta,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = if (gameState.isActive) ios.red else ios.green,
                            )
                        }
                    }
                }

                // Missing Permission Banner
                if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
                    PermissionWarningCard(
                        strings = strings,
                        onGrant = onRequestPermissions,
                    )
                }

                // Device Health Warnings (Low Storage / Low Battery / Overheating)
                AnimatedVisibility(visible = health.isLowStorage || health.isLowBattery || health.isOverheating) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (health.isLowStorage) {
                            HealthWarningBanner(
                                icon = Icons.Rounded.SdStorage,
                                tint = ios.red,
                                text = strings.gameWarnLowStorage,
                            )
                        }
                        if (health.isLowBattery) {
                            HealthWarningBanner(
                                icon = Icons.Rounded.BatteryAlert,
                                tint = ios.orange,
                                text = "${strings.gameWarnLowBattery} (${health.batteryPercent}%)",
                            )
                        }
                        if (health.isOverheating) {
                            val tempLabel = if (health.batteryTempCelsius > 0f) {
                                String.format(Locale.US, " (%.1f°C)", health.batteryTempCelsius)
                            } else {
                                ""
                            }
                            HealthWarningBanner(
                                icon = Icons.Rounded.Thermostat,
                                tint = ios.orange,
                                text = "${strings.gameWarnOverheating}$tempLabel",
                            )
                        }
                    }
                }

                // 1. HERO START / RECORD GAME CARD
                HeroGameCaptureCard(
                    uiState = uiState,
                    strings = strings,
                    onStartOrStop = onStartOrStopGameRecording,
                    onTogglePauseResume = onToggleGamePauseResume,
                    onTakeScreenshot = onTakeGameScreenshot,
                    onToggleMicMute = onToggleGameMicMute,
                )

                // 2. 3-TILE TELEMETRY STRIP (BT Mic + Battery | Quality | Free Storage)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val btLabel = when {
                        connectedEarbud == null -> strings.noEarbudsConnected
                        health.btBatteryPercent != null -> "${health.btBatteryPercent}% · ${connectedEarbud.name}"
                        else -> connectedEarbud.name
                    }
                    TelemetryTile(
                        icon = Icons.Rounded.HeadsetMic,
                        iconTint = if (connectedEarbud != null) ios.green else ios.labelTertiary,
                        title = strings.gameTelemetryBtMic,
                        value = btLabel,
                        subtitle = if (connectedEarbud != null && health.btBatteryPercent == null) {
                            strings.gameBtBatteryNA
                        } else if (uiState.isUsingBluetoothMic) {
                            "SCO ON"
                        } else {
                            "Standby"
                        },
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onOpenEarbudPicker),
                    )
                    TelemetryTile(
                        icon = Icons.Rounded.Videocam,
                        iconTint = ios.indigo,
                        title = strings.gameTelemetryQuality,
                        value = "${cfg.resolution.shortLabel} ${cfg.fps}",
                        subtitle = "${cfg.codec.shortLabel} · ${cfg.bitrateMbps}M",
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryTile(
                        icon = Icons.Rounded.SdStorage,
                        iconTint = if (health.isLowStorage) ios.red else ios.green,
                        title = strings.gameTelemetryStorage,
                        value = health.formattedFreeStorage,
                        subtitle = if (health.isLowStorage) "LOW" else "Auto-save <300M",
                        modifier = Modifier.weight(1f),
                    )
                }

                // 3. VIDEO QUALITY & MAX PRESET CARD
                Column {
                    IosSectionHeader(title = strings.gameSectionQuality)
                    IosInsetGroupedCard(
                        cornerRadius = 24.dp,
                        modifier = Modifier.border(
                            1.dp,
                            ios.separator.copy(alpha = 0.45f),
                            RoundedCornerShape(24.dp),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            // MAX 4K 120fps capability row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (report.maxPresetIs4k120) {
                                            strings.gameMaxSupportedNote
                                        } else {
                                            "${strings.gameMaxFallbackPrefix} ${report.maxPresetSummary()}"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (report.maxPresetIs4k120) ios.green else ios.orange,
                                    )
                                    if (!report.isExactMatch) {
                                        Text(
                                            text = "Active cap: ${report.highestSummary()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ios.labelTertiary,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ios.green,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("game_max_preset_button")
                                        .iosBounceClick(enabled = !gameState.isActive, onClick = onApplyMaxPreset),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Bolt,
                                            contentDescription = strings.gameMaxPresetButton,
                                            tint = HomeDarkOnNeon,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = strings.gameMaxPresetButton,
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                            color = HomeDarkOnNeon,
                                        )
                                    }
                                }
                            }

                            // Resolution selector
                            QualityChipRow(
                                label = strings.gameResolutionLabel,
                                options = VideoResolution.entries.map { it to it.shortLabel },
                                selected = cfg.resolution,
                                enabled = !gameState.isActive,
                                onSelect = { res ->
                                    onUpdateGameConfig { c ->
                                        c.copy(
                                            resolution = res,
                                            bitrateMbps = maxOf(c.bitrateMbps, res.defaultBitrateMbps).coerceAtMost(100),
                                            activePresetId = null,
                                        )
                                    }
                                },
                            )

                            // FPS selector
                            QualityChipRow(
                                label = strings.gameFpsLabel,
                                options = listOf(30, 60, 90, 120).map { it to "${it} fps" },
                                selected = cfg.fps,
                                enabled = !gameState.isActive,
                                onSelect = { fps ->
                                    onUpdateGameConfig { c -> c.copy(fps = fps, activePresetId = null) }
                                },
                            )

                            // Codec selector
                            QualityChipRow(
                                label = strings.gameCodecLabel,
                                options = VideoCodecType.entries.map { it to it.shortLabel },
                                selected = cfg.codec,
                                enabled = !gameState.isActive,
                                onSelect = { codec ->
                                    onUpdateGameConfig { c -> c.copy(codec = codec, activePresetId = null) }
                                },
                            )

                            // Bitrate slider up to 100 Mbps
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = strings.gameBitrateLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ios.labelSecondary,
                                    )
                                    Text(
                                        text = "${cfg.bitrateMbps} Mbps",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = ios.green,
                                    )
                                }
                                Slider(
                                    value = cfg.bitrateMbps.toFloat(),
                                    enabled = !gameState.isActive,
                                    onValueChange = { raw ->
                                        val snapped = raw.roundToInt().coerceIn(4, 100)
                                        onUpdateGameConfig { c -> c.copy(bitrateMbps = snapped, activePresetId = null) }
                                    },
                                    valueRange = 4f..100f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = ios.green,
                                        activeTrackColor = ios.green,
                                        inactiveTrackColor = ios.secondaryFill,
                                    ),
                                    modifier = Modifier.testTag("game_bitrate_slider"),
                                )
                            }
                        }
                    }
                }

                // 4. DUAL AUDIO MIXER CARD
                Column {
                    IosSectionHeader(title = strings.gameSectionAudioMix)
                    IosInsetGroupedCard(
                        cornerRadius = 24.dp,
                        modifier = Modifier.border(
                            1.dp,
                            ios.separator.copy(alpha = 0.45f),
                            RoundedCornerShape(24.dp),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VolumeSliderRow(
                                icon = Icons.Rounded.VolumeUp,
                                label = strings.gameAudioVolLabel,
                                value = cfg.gameAudioVolume,
                                onChange = { vol -> onUpdateGameConfig { c -> c.copy(gameAudioVolume = vol) } },
                            )
                            VolumeSliderRow(
                                icon = Icons.Rounded.Mic,
                                label = strings.gameMicVolLabel,
                                value = cfg.micVolume,
                                onChange = { vol -> onUpdateGameConfig { c -> c.copy(micVolume = vol) } },
                            )
                            Text(
                                text = strings.gameAudioNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = ios.labelTertiary,
                            )
                        }
                    }
                }

                // 5. FLOATING BUBBLE & FACECAM OVERLAYS CARD
                Column {
                    IosSectionHeader(title = strings.gameSectionOverlays)
                    IosInsetGroupedCard(
                        cornerRadius = 24.dp,
                        modifier = Modifier.border(
                            1.dp,
                            ios.separator.copy(alpha = 0.45f),
                            RoundedCornerShape(24.dp),
                        ),
                    ) {
                        IosGroupedToggleRow(
                            icon = Icons.Rounded.BubbleChart,
                            iconTint = ios.green,
                            title = strings.gameFloatingBubbleTitle,
                            subtitle = if (uiState.permissionStatus.hasOverlayPermission) {
                                strings.gameFloatingBubbleSub
                            } else {
                                strings.gameOverlayPermissionNeeded
                            },
                            checked = cfg.floatingBubbleEnabled && uiState.permissionStatus.hasOverlayPermission,
                            onCheckedChange = onToggleFloatingBubble,
                            switchTestTag = "game_floating_bubble_switch",
                        )
                        IosHairlineDivider()
                        IosGroupedToggleRow(
                            icon = Icons.Rounded.Face,
                            iconTint = ios.indigo,
                            title = strings.gameFacecamTitle,
                            subtitle = when {
                                !uiState.permissionStatus.hasCameraPermission -> strings.gameCameraPermissionNeeded
                                !uiState.permissionStatus.hasOverlayPermission -> strings.gameOverlayPermissionNeeded
                                else -> strings.gameFacecamSub
                            },
                            checked = cfg.facecamEnabled &&
                                uiState.permissionStatus.hasCameraPermission &&
                                uiState.permissionStatus.hasOverlayPermission,
                            onCheckedChange = onToggleFacecam,
                            switchTestTag = "game_facecam_switch",
                        )
                    }
                }

                // 6. PER-GAME PRESETS CARD
                Column {
                    IosSectionHeader(title = strings.gameSectionPresets)
                    IosInsetGroupedCard(
                        cornerRadius = 24.dp,
                        modifier = Modifier.border(
                            1.dp,
                            ios.separator.copy(alpha = 0.45f),
                            RoundedCornerShape(24.dp),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Add Preset chip
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = ios.green.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .border(1.dp, ios.green.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                        .testTag("game_add_preset_button")
                                        .iosBounceClick { showSavePresetDialog = true },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = strings.gameAddPreset,
                                            tint = ios.green,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = strings.gameAddPreset,
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = ios.green,
                                        )
                                    }
                                }

                                uiState.preferences.gamePresets.forEach { preset ->
                                    val selected = cfg.activePresetId == preset.id
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) ios.green else ios.secondaryFill,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .iosBounceClick { onApplyGamePreset(preset) },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                                Text(
                                                    text = preset.gameName,
                                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                                    color = if (selected) HomeDarkOnNeon else ios.labelPrimary,
                                                )
                                                Text(
                                                    text = preset.summary(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (selected) HomeDarkOnNeon.copy(alpha = 0.8f) else ios.labelTertiary,
                                                )
                                            }
                                            IconButton(onClick = { onDeleteGamePreset(preset.id) }) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = strings.recDeleteAction,
                                                    tint = if (selected) HomeDarkOnNeon else ios.labelTertiary,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (uiState.preferences.gamePresets.isEmpty()) {
                                Text(
                                    text = strings.gamePresetsEmpty,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ios.labelTertiary,
                                )
                            }
                        }
                    }
                }

                // 7. PRESERVED SYSTEM BLUETOOTH MIC CARD (Hindi + English)
                Column {
                    IosSectionHeader(title = strings.btSystemMicSection)
                    IosInsetGroupedCard(
                        cornerRadius = 24.dp,
                        modifier = Modifier.border(
                            1.dp,
                            ios.separator.copy(alpha = 0.45f),
                            RoundedCornerShape(24.dp),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                IosSettingsIconBadge(
                                    icon = Icons.Rounded.BluetoothAudio,
                                    tint = when {
                                        isBtConnecting -> ios.orange
                                        isMasterOn -> ios.green
                                        else -> ios.labelTertiary
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when {
                                            isBtConnecting -> strings.masterConnectingTitle
                                            isMasterOn -> strings.masterOnTitle
                                            else -> strings.masterOffTitle
                                        },
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = ios.labelPrimary,
                                    )
                                    Text(
                                        text = if (uiState.systemMicState.usingBluetoothMic) {
                                            strings.usingBluetoothMic
                                        } else {
                                            strings.usingPhoneMic
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (uiState.systemMicState.usingBluetoothMic) ios.green else ios.labelSecondary,
                                    )
                                }
                                IosSwitch(
                                    checked = isMasterOn,
                                    onCheckedChange = onToggleMasterMic,
                                    contentDescriptionText = strings.masterOnTitle,
                                    modifier = Modifier.testTag("master_bluetooth_mic_switch"),
                                )
                            }
                        }

                        IosHairlineDivider()

                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.HeadsetMic,
                            iconTint = ios.green,
                            title = strings.rowSelectedEarbuds,
                            valueText = uiState.preferences.preferredEarbudName
                                ?: connectedEarbud?.name
                                ?: strings.notSelected,
                            onClick = onOpenEarbudPicker,
                            modifier = Modifier.testTag("home_select_earbuds_row"),
                        )
                        IosHairlineDivider()
                        IosGroupedToggleRow(
                            icon = Icons.Rounded.AutoMode,
                            iconTint = ios.green,
                            title = strings.rowAutoEnable,
                            subtitle = strings.rowAutoEnableSubtitle,
                            checked = uiState.preferences.autoEnableOnConnect,
                            onCheckedChange = onToggleAutoEnable,
                            switchTestTag = "home_auto_enable_switch",
                        )
                        IosHairlineDivider()
                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.Bluetooth,
                            iconTint = ios.indigo,
                            title = strings.bluetoothSettings,
                            onClick = onOpenBluetoothSettings,
                            modifier = Modifier.testTag("home_bluetooth_settings_row"),
                        )
                    }

                    Text(
                        text = "${strings.quickTileHint}\n${strings.gameTileHint}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.labelTertiary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                // Bilingual Help Note
                IosInsetGroupedCard(cornerRadius = 20.dp) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            IosSettingsIconBadge(icon = Icons.Rounded.Info, tint = ios.green)
                            Text(
                                text = strings.helpNoteTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = ios.labelPrimary,
                            )
                        }
                        Text(
                            text = strings.helpNoteEnglish,
                            style = MaterialTheme.typography.bodySmall,
                            color = ios.labelSecondary,
                        )
                        Text(
                            text = strings.helpNoteHindi,
                            style = MaterialTheme.typography.bodySmall,
                            color = ios.labelSecondary,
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

    if (showSavePresetDialog) {
        SaveGamePresetDialog(
            strings = strings,
            summary = cfg.qualityBadge + " · ${cfg.bitrateMbps} Mbps",
            onSave = { name ->
                showSavePresetDialog = false
                onSaveGamePreset(name)
            },
            onDismiss = { showSavePresetDialog = false },
        )
    }
}

@Composable
private fun HeroGameCaptureCard(
    uiState: MainUiState,
    strings: UiStrings,
    onStartOrStop: () -> Unit,
    onTogglePauseResume: () -> Unit,
    onTakeScreenshot: () -> Unit,
    onToggleMicMute: () -> Unit,
) {
    val ios = LocalIosColors.current
    val gameState = uiState.gameRecordState
    val isActive = gameState.isActive
    val isPaused = gameState.phase == GamePhase.PAUSED
    val isRecording = gameState.phase == GamePhase.RECORDING

    val pulse = rememberInfiniteTransition(label = "hero_start_pulse")
    val glowScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "hero_glow_scale",
    )

    val buttonColor by animateColorAsState(
        targetValue = when {
            isRecording -> ios.red
            isPaused -> ios.orange
            else -> ios.green
        },
        animationSpec = tween(220),
        label = "hero_btn_color",
    )

    IosInsetGroupedCard(
        cornerRadius = 30.dp,
        modifier = Modifier
            .border(
                width = 1.dp,
                color = if (isActive) buttonColor.copy(alpha = 0.5f) else ios.green.copy(alpha = 0.25f),
                shape = RoundedCornerShape(30.dp),
            )
            .testTag("game_hero_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            buttonColor.copy(alpha = if (isActive) 0.14f else 0.08f),
                            Color.Transparent,
                        ),
                    ),
                )
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Live status pill
            Surface(
                shape = CircleShape,
                color = buttonColor.copy(alpha = 0.16f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(buttonColor),
                    )
                    Text(
                        text = when (gameState.phase) {
                            GamePhase.RECORDING -> strings.gameHeroRecordingLabel
                            GamePhase.PAUSED -> strings.gameHeroPausedLabel
                            GamePhase.PREPARING -> strings.recConnecting
                            GamePhase.SAVING -> strings.recSaving
                            GamePhase.IDLE -> "${uiState.gameConfig.qualityBadge} · ${uiState.gameConfig.bitrateMbps}M"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = buttonColor,
                    )
                }
            }

            // Big Circular START / STOP Button
            Box(
                modifier = Modifier.size(164.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(144.dp)
                        .scale(if (isRecording) glowScale else 1.04f)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    buttonColor.copy(alpha = if (isRecording) 0.34f else 0.22f),
                                    buttonColor.copy(alpha = 0f),
                                ),
                            ),
                        ),
                )
                Surface(
                    shape = CircleShape,
                    color = buttonColor,
                    modifier = Modifier
                        .size(134.dp)
                        .testTag("game_hero_start_stop_button")
                        .iosBounceClick(onClick = onStartOrStop),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = if (isActive) strings.gameStopButton else strings.gameStartButton,
                            tint = if (isRecording) Color.White else HomeDarkOnNeon,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = if (isActive) strings.gameStopButton else strings.gameStartButton,
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                            color = if (isRecording) Color.White else HomeDarkOnNeon,
                        )
                    }
                }
            }

            // Live Timer & Dual Audio Meters while active
            if (isActive) {
                Text(
                    text = formatGameTimer(gameState.elapsedMillis),
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                    color = ios.labelPrimary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MiniLevelBar(
                        label = "MIC",
                        level = gameState.micLevelNormalized,
                        color = if (gameState.micMuted) ios.red else ios.green,
                        modifier = Modifier.weight(1f),
                    )
                    MiniLevelBar(
                        label = "GAME",
                        level = gameState.gameLevelNormalized,
                        color = ios.indigo,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Active Controls: Pause/Resume, Mic Mute, Screenshot
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActiveControlPill(
                        icon = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        label = if (isPaused) strings.gameResumeButton else strings.gamePauseButton,
                        tint = ios.orange,
                        onClick = onTogglePauseResume,
                        modifier = Modifier.weight(1f),
                    )
                    ActiveControlPill(
                        icon = if (gameState.micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        label = if (gameState.micMuted) "Muted" else "Mic",
                        tint = if (gameState.micMuted) ios.red else ios.green,
                        onClick = onToggleMicMute,
                        modifier = Modifier.weight(1f),
                    )
                    ActiveControlPill(
                        icon = Icons.Rounded.CameraAlt,
                        label = strings.gameScreenshotButton,
                        tint = ios.labelPrimary,
                        onClick = onTakeScreenshot,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Text(
                    text = strings.gameHeroIdleHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelTertiary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun MiniLevelBar(
    label: String,
    level: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = ios.labelTertiary,
        )
        LinearProgressIndicator(
            progress = { level.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = color,
            trackColor = ios.secondaryFill,
            strokeCap = StrokeCap.Round,
        )
    }
}

@Composable
private fun ActiveControlPill(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ios.secondaryFill,
        modifier = modifier
            .heightIn(min = 48.dp)
            .iosBounceClick(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TelemetryTile(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ios.cardSurface,
        modifier = modifier
            .border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(20.dp)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = ios.labelTertiary,
                    maxLines = 1,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = ios.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = ios.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun <T> QualityChipRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = ios.labelSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, text) ->
                val isSelected = value == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) ios.green else ios.secondaryFill,
                    label = "chip_bg_$text",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg.copy(alpha = if (enabled) 1f else 0.5f))
                        .clickable(
                            enabled = enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (!isSelected) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(value)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = if (isSelected) HomeDarkOnNeon else ios.labelPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun VolumeSliderRow(
    icon: ImageVector,
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
) {
    val ios = LocalIosColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = ios.green,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = ios.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(value * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = ios.green,
            )
        }
        Slider(
            value = value.coerceIn(0f, 1.5f),
            onValueChange = { onChange((it * 20f).roundToInt() / 20f) },
            valueRange = 0f..1.5f,
            colors = SliderDefaults.colors(
                thumbColor = ios.green,
                activeTrackColor = ios.green,
                inactiveTrackColor = ios.secondaryFill,
            ),
        )
    }
}

@Composable
private fun HealthWarningBanner(
    icon: ImageVector,
    tint: Color,
    text: String,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = tint.copy(alpha = 0.14f),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = tint,
            )
        }
    }
}

@Composable
private fun PermissionWarningCard(
    strings: UiStrings,
    onGrant: () -> Unit,
) {
    val ios = LocalIosColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ios.orange.copy(alpha = 0.14f),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, ios.orange.copy(alpha = 0.4f), RoundedCornerShape(20.dp)),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IosSettingsIconBadge(icon = Icons.Rounded.Security, tint = ios.orange)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.permCardTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = ios.labelPrimary,
                )
                Text(
                    text = strings.permCardBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelSecondary,
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ios.orange,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("home_grant_permissions_button")
                    .iosBounceClick(onClick = onGrant),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.permGrant,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color(0xFF1A0F00),
                    )
                }
            }
        }
    }
}

@Composable
private fun SaveGamePresetDialog(
    strings: UiStrings,
    summary: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ios = LocalIosColors.current
    var gameName by remember { mutableStateOf("") }
    val valid = gameName.trim().isNotEmpty()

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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IosSettingsIconBadge(icon = Icons.Rounded.Tune, tint = ios.green)
                    Column {
                        Text(
                            text = strings.gamePresetDialogTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = ios.labelPrimary,
                        )
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = ios.green,
                        )
                    }
                }
                OutlinedTextField(
                    value = gameName,
                    onValueChange = { gameName = it.take(28) },
                    singleLine = true,
                    label = { Text(strings.gamePresetNameHint) },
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
                            .iosBounceClick(enabled = valid) { onSave(gameName.trim()) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = strings.gamePresetSave,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (valid) HomeDarkOnNeon else ios.labelTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatGameTimer(millis: Long): String {
    val totalSec = (millis / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) {
        String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
