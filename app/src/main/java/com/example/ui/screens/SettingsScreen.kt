package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NoiseAware
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.MicTestPhase
import com.example.audio.MicTestState
import com.example.data.AppLanguage
import com.example.game.GameRecordConfig
import com.example.ui.MainUiState
import com.example.ui.components.GentleWaveformView
import com.example.ui.components.IosFrostedTopBar
import com.example.ui.components.IosGroupedNavigationRow
import com.example.ui.components.IosGroupedToggleRow
import com.example.ui.components.IosHairlineDivider
import com.example.ui.components.IosInsetGroupedCard
import com.example.ui.components.IosSectionHeader
import com.example.ui.components.IosSettingsIconBadge
import com.example.ui.components.iosBounceClick
import com.example.ui.i18n.UiStrings
import com.example.ui.theme.LocalIosColors
import java.util.Locale
import kotlin.math.roundToInt

private val SettingsDarkOnNeon = Color(0xFF04140B)

@Composable
fun SettingsScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onToggleAutoEnable: (Boolean) -> Unit,
    onOpenEarbudPicker: () -> Unit,
    onToggleStartOnBoot: (Boolean) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onRequestPermissionsOrOpenSettings: () -> Unit,
    onToggleMicTest: () -> Unit,
    onToggleLiveMicMonitor: () -> Unit,
    onSetPttPressed: (Boolean) -> Unit,
    onUpdateGameConfig: ((GameRecordConfig) -> GameRecordConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val scrollState = rememberScrollState()
    val collapseThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    val collapsedFraction by remember {
        derivedStateOf { (scrollState.value / collapseThresholdPx).coerceIn(0f, 1f) }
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
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    text = strings.titleSettings,
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                    color = ios.labelPrimary,
                    modifier = Modifier
                        .padding(start = 2.dp, top = 4.dp)
                        .alpha(1f - collapsedFraction * 0.85f),
                )

                // Section 1: Mic Lab & Live Meter (Noise Suppression, Gain, Push-to-Talk, 5s Test)
                Column {
                    IosSectionHeader(title = strings.micLabTitle.uppercase())
                    MicLabCard(
                        testState = uiState.micTestState,
                        gameConfig = uiState.gameConfig,
                        strings = strings,
                        enabled = !uiState.recorderState.isBusy,
                        onToggleLiveMonitor = onToggleLiveMicMonitor,
                        onToggle5sTest = onToggleMicTest,
                        onSetPttPressed = onSetPttPressed,
                        onUpdateGameConfig = onUpdateGameConfig,
                    )
                }

                // Section 2: Language Switch (Follow System / English / Hindi)
                Column {
                    IosSectionHeader(title = strings.settingsSectionLanguage)
                    IosInsetGroupedCard(
                        cornerRadius = 22.dp,
                        modifier = Modifier.border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(22.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                IosSettingsIconBadge(icon = Icons.Rounded.Language, tint = ios.indigo)
                                Text(
                                    text = strings.settingsLanguageLabel,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ios.labelPrimary,
                                )
                            }
                            IosLanguageSegmentedControl(
                                selected = uiState.preferences.appLanguage,
                                strings = strings,
                                onSelect = onSelectLanguage,
                            )
                        }
                    }
                }

                // Section 3: Automation & Boot
                Column {
                    IosSectionHeader(title = strings.settingsSectionAuto)
                    IosInsetGroupedCard(
                        cornerRadius = 22.dp,
                        modifier = Modifier.border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(22.dp)),
                    ) {
                        IosGroupedToggleRow(
                            icon = Icons.Rounded.AutoMode,
                            iconTint = ios.green,
                            title = strings.rowAutoEnable,
                            subtitle = strings.rowAutoEnableSubtitle,
                            checked = uiState.preferences.autoEnableOnConnect,
                            onCheckedChange = onToggleAutoEnable,
                            switchTestTag = "settings_auto_enable_switch",
                        )
                        IosHairlineDivider()
                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.HeadsetMic,
                            iconTint = ios.green,
                            title = strings.rowSelectedEarbuds,
                            valueText = uiState.preferences.preferredEarbudName ?: strings.notSelected,
                            onClick = onOpenEarbudPicker,
                            modifier = Modifier.testTag("settings_pick_earbuds_row"),
                        )
                        IosHairlineDivider()
                        IosGroupedToggleRow(
                            icon = Icons.Rounded.PowerSettingsNew,
                            iconTint = ios.orange,
                            title = strings.settingsStartOnBoot,
                            subtitle = strings.settingsStartOnBootSub,
                            checked = uiState.preferences.startOnBoot,
                            onCheckedChange = onToggleStartOnBoot,
                            switchTestTag = "settings_boot_switch",
                        )
                    }
                }

                // Section 4: System & Battery Optimization
                Column {
                    IosSectionHeader(title = strings.settingsSectionSystem)
                    IosInsetGroupedCard(
                        cornerRadius = 22.dp,
                        modifier = Modifier.border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(22.dp)),
                    ) {
                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.BatteryChargingFull,
                            iconTint = if (uiState.isBatteryUnrestricted) ios.green else ios.orange,
                            title = strings.settingsBatteryTitle,
                            valueText = if (uiState.isBatteryUnrestricted) {
                                strings.settingsBatteryUnrestricted
                            } else {
                                strings.settingsBatteryOptimized
                            },
                            valueColor = if (uiState.isBatteryUnrestricted) ios.green else ios.orange,
                            onClick = onRequestBatteryExemption,
                            modifier = Modifier.testTag("settings_battery_row"),
                        )
                        IosHairlineDivider()
                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.Security,
                            iconTint = if (uiState.permissionStatus.allRecommendedGranted) ios.green else ios.red,
                            title = strings.settingsPermissionsTitle,
                            valueText = if (uiState.permissionStatus.allRecommendedGranted) {
                                strings.settingsPermissionsOk
                            } else {
                                strings.settingsPermissionsMissing
                            },
                            valueColor = if (uiState.permissionStatus.allRecommendedGranted) ios.green else ios.red,
                            onClick = onRequestPermissionsOrOpenSettings,
                            modifier = Modifier.testTag("settings_permissions_row"),
                        )
                    }
                }
            }
        }

        IosFrostedTopBar(
            title = strings.titleSettings,
            collapsedFraction = collapsedFraction,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun MicLabCard(
    testState: MicTestState,
    gameConfig: GameRecordConfig,
    strings: UiStrings,
    enabled: Boolean,
    onToggleLiveMonitor: () -> Unit,
    onToggle5sTest: () -> Unit,
    onSetPttPressed: (Boolean) -> Unit,
    onUpdateGameConfig: ((GameRecordConfig) -> GameRecordConfig) -> Unit,
) {
    val ios = LocalIosColors.current
    val isLiveMonitor = testState.phase == MicTestPhase.LIVE_MONITOR
    val is5sActive = testState.phase == MicTestPhase.RECORDING || testState.phase == MicTestPhase.PLAYING
    var pttHolding by remember { mutableStateOf(false) }

    IosInsetGroupedCard(
        cornerRadius = 24.dp,
        modifier = Modifier.border(1.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(24.dp)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IosSettingsIconBadge(
                    icon = Icons.Rounded.GraphicEq,
                    tint = when (testState.phase) {
                        MicTestPhase.RECORDING -> ios.red
                        MicTestPhase.LIVE_MONITOR, MicTestPhase.PLAYING -> ios.green
                        MicTestPhase.IDLE -> ios.green
                    },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.micLabTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = ios.labelPrimary,
                    )
                    Text(
                        text = strings.testSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.labelSecondary,
                    )
                }
            }

            // Live Level Meter + Peak Hold Bar
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = strings.micLabLevelLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = ios.labelTertiary,
                    )
                    Text(
                        text = if (isLiveMonitor || is5sActive) {
                            "RMS ${(testState.levelNormalized * 100f).roundToInt()}% · PK ${(testState.peakNormalized * 100f).roundToInt()}%"
                        } else {
                            "IDLE"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (isLiveMonitor || is5sActive) ios.green else ios.labelTertiary,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(ios.secondaryFill),
                ) {
                    val levelFrac = testState.levelNormalized.coerceIn(0f, 1f)
                    val peakFrac = testState.peakNormalized.coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(levelFrac)
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (levelFrac > 0.85f) ios.red else ios.green),
                    )
                    if (peakFrac > 0.04f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(peakFrac)
                                .height(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .width(3.dp)
                                    .height(14.dp)
                                    .background(Color.White),
                            )
                        }
                    }
                }
            }

            // 5s test progress
            AnimatedVisibility(visible = is5sActive) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val accent = if (testState.phase == MicTestPhase.RECORDING) ios.red else ios.green
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (testState.phase == MicTestPhase.RECORDING) {
                                "${strings.testRecordingProgress} (${testState.secondsRemaining}s)"
                            } else {
                                strings.testPlayingBack
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = accent,
                        )
                        Text(
                            text = if (testState.capturedWithBluetooth) strings.testSourceBt else strings.testSourcePhone,
                            style = MaterialTheme.typography.labelSmall,
                            color = ios.labelSecondary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { testState.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = accent,
                        trackColor = ios.secondaryFill,
                        strokeCap = StrokeCap.Round,
                    )
                    GentleWaveformView(active = true, accentColor = accent, barCount = 24)
                }
            }

            // Action Buttons: Live Meter + 5s Check
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val liveBg by animateColorAsState(
                    targetValue = if (isLiveMonitor) ios.red else ios.secondaryFill,
                    label = "live_btn_bg",
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = liveBg,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("mic_live_meter_button")
                        .iosBounceClick(enabled = enabled, onClick = onToggleLiveMonitor),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (isLiveMonitor) Icons.Rounded.Stop else Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = if (isLiveMonitor) Color.White else ios.green,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isLiveMonitor) strings.micLabStopMonitor else strings.micLabLiveMonitor,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isLiveMonitor) Color.White else ios.green,
                        )
                    }
                }

                val testBg by animateColorAsState(
                    targetValue = if (is5sActive) ios.red else ios.green,
                    label = "test5s_btn_bg",
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = testBg,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("mic_test_5s_button")
                        .iosBounceClick(enabled = enabled, onClick = onToggle5sTest),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (is5sActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = if (is5sActive) Color.White else SettingsDarkOnNeon,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (is5sActive) strings.testButtonStop else strings.testButtonStart,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = if (is5sActive) Color.White else SettingsDarkOnNeon,
                        )
                    }
                }
            }

            IosHairlineDivider(startIndent = 0.dp)

            // Gain Boost Slider
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = ios.green,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = strings.micLabGainTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ios.labelPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = String.format(Locale.US, "%.1fx", gameConfig.micGain),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = ios.green,
                    )
                }
                Slider(
                    value = gameConfig.micGain.coerceIn(0.5f, 3.0f),
                    onValueChange = { raw ->
                        val snapped = (raw * 10f).roundToInt() / 10f
                        onUpdateGameConfig { c -> c.copy(micGain = snapped) }
                    },
                    valueRange = 0.5f..3.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = ios.green,
                        activeTrackColor = ios.green,
                        inactiveTrackColor = ios.secondaryFill,
                    ),
                )
            }

            // Noise Suppression Toggle
            IosGroupedToggleRow(
                icon = Icons.Rounded.NoiseAware,
                iconTint = ios.green,
                title = strings.micLabNsTitle,
                subtitle = strings.micLabNsSub,
                checked = gameConfig.noiseSuppression,
                onCheckedChange = { ns -> onUpdateGameConfig { c -> c.copy(noiseSuppression = ns) } },
                switchTestTag = "mic_noise_suppression_switch",
            )

            // Push-to-Talk Toggle + Hold Button
            IosGroupedToggleRow(
                icon = Icons.Rounded.PushPin,
                iconTint = ios.orange,
                title = strings.micLabPttTitle,
                subtitle = strings.micLabPttSub,
                checked = gameConfig.pushToTalkEnabled,
                onCheckedChange = { ptt -> onUpdateGameConfig { c -> c.copy(pushToTalkEnabled = ptt) } },
                switchTestTag = "mic_ptt_switch",
            )

            AnimatedVisibility(visible = gameConfig.pushToTalkEnabled) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (pttHolding) ios.green else ios.secondaryFill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .border(
                            1.5.dp,
                            if (pttHolding) ios.green else ios.green.copy(alpha = 0.5f),
                            RoundedCornerShape(16.dp),
                        )
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitFirstDown(requireUnconsumed = false)
                                    pttHolding = true
                                    onSetPttPressed(true)
                                    waitForUpOrCancellation()
                                    pttHolding = false
                                    onSetPttPressed(false)
                                }
                            }
                        }
                        .testTag("mic_ptt_hold_button"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = strings.micLabPttHold,
                            tint = if (pttHolding) SettingsDarkOnNeon else ios.green,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.micLabPttHold,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (pttHolding) SettingsDarkOnNeon else ios.green,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IosLanguageSegmentedControl(
    selected: AppLanguage,
    strings: UiStrings,
    onSelect: (AppLanguage) -> Unit,
) {
    val ios = LocalIosColors.current
    val haptics = LocalHapticFeedback.current
    val options = listOf(
        AppLanguage.SYSTEM to strings.langSystem,
        AppLanguage.ENGLISH to strings.langEnglish,
        AppLanguage.HINDI to strings.langHindi,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ios.secondaryFill)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (lang, label) ->
            val isSelected = lang == selected
            val bgColor by animateColorAsState(
                targetValue = if (isSelected) ios.green else Color.Transparent,
                label = "seg_bg_${lang.storageKey}",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bgColor)
                    .testTag("lang_option_${lang.storageKey}")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            if (!isSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(lang)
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
                    color = if (isSelected) SettingsDarkOnNeon else ios.labelSecondary,
                )
            }
        }
    }
}
