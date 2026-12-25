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
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.service.VoiceSessionPhase
import com.example.service.VoiceSessionService
import com.example.ui.MainUiState
import com.example.ui.components.GentleWaveformView
import com.example.ui.components.IosAlertDialog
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

@Composable
fun VoiceTabScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onToggleVoiceCommands: (Boolean) -> Unit,
    onDownloadModels: () -> Unit,
    onSelectDurationSec: (Int) -> Unit,
    onToggleCmdUnlock: (Boolean) -> Unit,
    onToggleCmdData: (Boolean) -> Unit,
    onSetAllowUnlockByVoice: (Boolean) -> Unit,
    onStartSessionNow: () -> Unit,
    onStopSessionNow: () -> Unit,
    onOpenUnlockMacroEditor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val scrollState = rememberScrollState()
    val collapseThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    val collapsedFraction by remember {
        derivedStateOf { (scrollState.value / collapseThresholdPx).coerceIn(0f, 1f) }
    }

    var showUnlockSecurityDialog by remember { mutableStateOf(false) }

    val prefs = uiState.preferences
    val voiceState = uiState.voiceSessionState
    val modelsState = uiState.voskModelsState
    val isListening = voiceState.phase == VoiceSessionPhase.LISTENING
    val isConnecting = voiceState.phase == VoiceSessionPhase.CONNECTING_SCO
    val isSessionActive = voiceState.isListeningOrConnecting

    val statusText = when {
        isListening -> "${strings.voiceStateListeningPrefix} ${VoiceSessionService.formatCountdown(voiceState.remainingSeconds)} ${strings.voiceStateListeningSuffix}"
        isConnecting -> strings.voiceStateConnecting
        voiceState.phase == VoiceSessionPhase.BACKGROUND_BLOCKED -> strings.voiceStateBgBlocked
        !prefs.voiceCommandsEnabled -> strings.voiceStateOff
        voiceState.phase == VoiceSessionPhase.DONE_UNTIL_RECONNECT -> strings.voiceStateDone
        else -> strings.voiceStateWaiting
    }

    val statusDotColor: Color = when {
        isListening -> ios.green
        isConnecting -> ios.orange
        voiceState.phase == VoiceSessionPhase.BACKGROUND_BLOCKED -> ios.orange
        prefs.voiceCommandsEnabled && voiceState.phase == VoiceSessionPhase.DONE_UNTIL_RECONNECT -> ios.blue
        prefs.voiceCommandsEnabled -> ios.indigo
        else -> ios.labelTertiary
    }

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
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Large Collapsing iOS Title
                Text(
                    text = strings.titleVoice,
                    style = MaterialTheme.typography.displaySmall,
                    color = ios.labelPrimary,
                    modifier = Modifier
                        .padding(start = 2.dp, top = 4.dp)
                        .alpha(1f - collapsedFraction * 0.85f),
                )

                // Hero Card: Master Toggle + Live Session State + Heard Line + Start/Stop Button
                VoiceSessionHeroCard(
                    voiceEnabled = prefs.voiceCommandsEnabled,
                    isListening = isListening,
                    isConnecting = isConnecting,
                    isSessionActive = isSessionActive,
                    statusText = statusText,
                    statusDotColor = statusDotColor,
                    heardText = voiceState.lastHeardText,
                    strings = strings,
                    onToggleMaster = onToggleVoiceCommands,
                    onStartOrStopSession = {
                        if (isSessionActive) onStopSessionNow() else onStartSessionNow()
                    },
                )

                // Offline Vosk Models Download / Status Card
                Column {
                    IosSectionHeader(title = strings.voiceSectionModels)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                IosSettingsIconBadge(
                                    icon = if (modelsState.allInstalled) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        Icons.Rounded.CloudDownload
                                    },
                                    tint = if (modelsState.allInstalled) ios.green else ios.blue,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (modelsState.allInstalled) {
                                            strings.voiceModelsReadyTitle
                                        } else {
                                            strings.voiceModelsMissingTitle
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = ios.labelPrimary,
                                    )
                                    Text(
                                        text = strings.voiceModelsSubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ios.labelSecondary,
                                    )
                                }
                            }

                            // EN + HI Installed status chips
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ModelStatusPill(
                                    label = strings.voiceModelEnTag,
                                    installed = modelsState.enInstalled,
                                )
                                ModelStatusPill(
                                    label = strings.voiceModelHiTag,
                                    installed = modelsState.hiInstalled,
                                )
                            }

                            AnimatedVisibility(visible = modelsState.isDownloading) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "${strings.voiceDownloadingPrefix} ${modelsState.currentModelLabel}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ios.blue,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "${(modelsState.progress * 100f).toInt()}%",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ios.blue,
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { modelsState.progress.coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                        color = ios.blue,
                                        trackColor = ios.secondaryFill,
                                        strokeCap = StrokeCap.Round,
                                    )
                                }
                            }

                            modelsState.errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ios.red,
                                )
                            }

                            if (!modelsState.allInstalled && !modelsState.isDownloading) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = ios.blue.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("voice_download_models_button")
                                        .iosBounceClick(onClick = onDownloadModels),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudDownload,
                                            contentDescription = null,
                                            tint = ios.blue,
                                            modifier = Modifier.size(19.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = strings.voiceDownloadModels,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = ios.blue,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Connect Session Length (30 / 60 / 120s)
                Column {
                    IosSectionHeader(title = strings.voiceSectionSession)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                IosSettingsIconBadge(icon = Icons.Rounded.Timer, tint = ios.indigo)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.voiceSessionLengthTitle,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = ios.labelPrimary,
                                    )
                                    Text(
                                        text = strings.voiceSessionLengthSub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ios.labelSecondary,
                                    )
                                }
                            }
                            SessionDurationSegmentedControl(
                                selectedSeconds = prefs.voiceSessionDurationSec,
                                onSelect = onSelectDurationSec,
                            )
                        }
                    }
                }

                // Enabled Commands (Checkboxes)
                Column {
                    IosSectionHeader(title = strings.voiceSectionCommands)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        VoiceCommandCheckboxRow(
                            icon = Icons.Rounded.LockOpen,
                            iconTint = ios.orange,
                            title = strings.voiceCmdUnlockTitle,
                            phrases = strings.voiceCmdUnlockPhrases,
                            checked = prefs.cmdUnlockEnabled,
                            ranInSession = voiceState.executedUnlock,
                            ranLabel = strings.voiceCmdRanBadge,
                            onCheckedChange = onToggleCmdUnlock,
                            testTagName = "voice_cmd_unlock_checkbox",
                        )
                        IosHairlineDivider()
                        VoiceCommandCheckboxRow(
                            icon = Icons.Rounded.CellTower,
                            iconTint = ios.green,
                            title = strings.voiceCmdDataTitle,
                            phrases = strings.voiceCmdDataPhrases,
                            checked = prefs.cmdDataEnabled,
                            ranInSession = voiceState.executedData,
                            ranLabel = strings.voiceCmdRanBadge,
                            onCheckedChange = onToggleCmdData,
                            testTagName = "voice_cmd_data_checkbox",
                        )
                    }
                }

                // Unlock Macro & Security Section
                Column {
                    IosSectionHeader(title = strings.voiceSectionUnlock)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        IosGroupedToggleRow(
                            icon = Icons.Rounded.Shield,
                            iconTint = if (prefs.allowUnlockByVoice) ios.orange else ios.labelSecondary,
                            title = strings.voiceAllowUnlockTitle,
                            subtitle = strings.voiceAllowUnlockSub,
                            checked = prefs.allowUnlockByVoice,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable) {
                                    showUnlockSecurityDialog = true
                                } else {
                                    onSetAllowUnlockByVoice(false)
                                }
                            },
                            switchTestTag = "voice_allow_unlock_switch",
                        )
                        IosHairlineDivider()
                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.TouchApp,
                            iconTint = ios.blue,
                            title = strings.voiceUnlockMacroRowTitle,
                            subtitle = strings.voiceUnlockMacroRowSub,
                            valueText = if (uiState.isAccessibilityEnabled) {
                                "${prefs.unlockMarkers.size}/6 · ${strings.macroA11yEnabledBadge}"
                            } else {
                                strings.macroA11yDisabledBadge
                            },
                            valueColor = if (uiState.isAccessibilityEnabled) ios.green else ios.orange,
                            onClick = onOpenUnlockMacroEditor,
                            modifier = Modifier.testTag("open_unlock_macro_editor_row"),
                        )
                    }
                    Text(
                        text = strings.voiceZeroBatteryNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.labelTertiary,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }
        }

        IosFrostedTopBar(
            title = strings.titleVoice,
            collapsedFraction = collapsedFraction,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    if (showUnlockSecurityDialog) {
        IosAlertDialog(
            title = strings.voiceUnlockSecurityTitle,
            message = strings.voiceUnlockSecurityMessage,
            confirmText = strings.voiceUnlockSecurityConfirm,
            confirmColor = ios.orange,
            dismissText = strings.recCancel,
            onConfirm = {
                showUnlockSecurityDialog = false
                onSetAllowUnlockByVoice(true)
            },
            onDismiss = { showUnlockSecurityDialog = false },
        )
    }
}

@Composable
private fun VoiceSessionHeroCard(
    voiceEnabled: Boolean,
    isListening: Boolean,
    isConnecting: Boolean,
    isSessionActive: Boolean,
    statusText: String,
    statusDotColor: Color,
    heardText: String,
    strings: UiStrings,
    onToggleMaster: (Boolean) -> Unit,
    onStartOrStopSession: () -> Unit,
) {
    val ios = LocalIosColors.current
    val pulse = rememberInfiniteTransition(label = "voice_glow")
    val glowScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "voice_glow_scale",
    )
    val glowAlpha by pulse.animateFloat(
        initialValue = 0.36f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "voice_glow_alpha",
    )

    val badgeColor by animateColorAsState(
        targetValue = when {
            isListening -> ios.green
            isConnecting -> ios.orange
            voiceEnabled -> ios.blue
            else -> ios.secondaryFill
        },
        animationSpec = tween(220),
        label = "voice_badge_color",
    )
    val badgeIconTint: Color = when {
        isListening || voiceEnabled -> Color(0xFF04140B)
        isConnecting -> Color.White
        else -> ios.labelSecondary
    }

    IosInsetGroupedCard(
        cornerRadius = 28.dp,
        modifier = Modifier.testTag("voice_hero_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Row: Pulsing Emblem + Title + Master iOS Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier.size(60.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isListening || isConnecting) {
                        val glowTint: Color = if (isListening) ios.green else ios.orange
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .scale(glowScale)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            glowTint.copy(alpha = glowAlpha),
                                            glowTint.copy(alpha = 0f),
                                        ),
                                    ),
                                ),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(badgeColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isListening) {
                                Icons.Rounded.GraphicEq
                            } else {
                                Icons.Rounded.RecordVoiceOver
                            },
                            contentDescription = strings.voiceMasterTitle,
                            tint = badgeIconTint,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.voiceMasterTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = ios.labelPrimary,
                    )
                    Text(
                        text = strings.voiceMasterSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.labelSecondary,
                    )
                }

                IosSwitch(
                    checked = voiceEnabled,
                    onCheckedChange = onToggleMaster,
                    contentDescriptionText = strings.voiceMasterTitle,
                    modifier = Modifier.testTag("voice_master_switch"),
                )
            }

            // Live State Line Pill
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = statusDotColor.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_status_line"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusDotColor),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isListening || isConnecting) statusDotColor else ios.labelPrimary,
                    )
                }
            }

            // "Heard: ..." feedback box
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ios.secondaryFill,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_heard_line"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = strings.voiceHeardPrefix,
                        style = MaterialTheme.typography.labelLarge,
                        color = ios.labelTertiary,
                    )
                    Text(
                        text = heardText.ifBlank { strings.voiceHeardPlaceholder },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (heardText.isNotBlank()) ios.labelPrimary else ios.labelTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Gentle waveform while listening
            GentleWaveformView(
                active = isListening,
                accentColor = ios.green,
                barCount = 26,
            )

            // "Start session now" / "Stop listening" Test Button
            val actionBtnColor by animateColorAsState(
                targetValue = if (isSessionActive) ios.red else ios.blue,
                label = "voice_session_btn_color",
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = actionBtnColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("voice_start_session_button")
                    .iosBounceClick(onClick = onStartOrStopSession),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (isSessionActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (isSessionActive) Color.White else Color(0xFF04140B),
                        modifier = Modifier.size(21.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isSessionActive) {
                            strings.voiceStopSessionNow
                        } else {
                            strings.voiceStartSessionNow
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isSessionActive) Color.White else Color(0xFF04140B),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelStatusPill(
    label: String,
    installed: Boolean,
) {
    val ios = LocalIosColors.current
    val tint: Color = if (installed) ios.green else ios.orange
    Surface(
        shape = CircleShape,
        color = tint.copy(alpha = 0.14f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(tint),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
            )
        }
    }
}

@Composable
private fun SessionDurationSegmentedControl(
    selectedSeconds: Int,
    onSelect: (Int) -> Unit,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val options = listOf(30 to "30s", 60 to "60s", 120 to "120s")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ios.secondaryFill)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (sec, label) ->
            val isSelected = selectedSeconds == sec
            val bgColor by animateColorAsState(
                targetValue = if (isSelected) ios.cardSurface else Color.Transparent,
                label = "duration_seg_$sec",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .then(
                        if (isSelected && !ios.isDark) {
                            Modifier.shadow(2.dp, RoundedCornerShape(9.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clip(RoundedCornerShape(9.dp))
                    .background(bgColor)
                    .testTag("voice_duration_$sec")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            if (!isSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(sec)
                            }
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (isSelected) ios.labelPrimary else ios.labelSecondary,
                )
            }
        }
    }
}

@Composable
private fun VoiceCommandCheckboxRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    phrases: String,
    checked: Boolean,
    ranInSession: Boolean,
    ranLabel: String,
    onCheckedChange: (Boolean) -> Unit,
    testTagName: String,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosSettingsIconBadge(icon = icon, tint = iconTint)
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ios.labelPrimary,
                )
                if (ranInSession) {
                    Surface(
                        shape = CircleShape,
                        color = ios.green.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = ranLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = ios.green,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = phrases,
                style = MaterialTheme.typography.bodySmall,
                color = ios.labelSecondary,
            )
        }
        Checkbox(
            checked = checked,
            onCheckedChange = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(it)
            },
            colors = CheckboxDefaults.colors(
                checkedColor = ios.green,
                uncheckedColor = ios.labelTertiary,
                checkmarkColor = Color(0xFF04140B),
            ),
            modifier = Modifier.testTag(testTagName),
        )
    }
}
