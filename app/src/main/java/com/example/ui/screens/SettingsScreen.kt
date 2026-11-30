package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.audio.MicTestPhase
import com.example.audio.MicTestState
import com.example.data.AppLanguage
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
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // Large Collapsing iOS Title
                Text(
                    text = strings.titleSettings,
                    style = MaterialTheme.typography.displaySmall,
                    color = ios.labelPrimary,
                    modifier = Modifier
                        .padding(start = 2.dp, top = 4.dp)
                        .alpha(1f - collapsedFraction * 0.85f),
                )

                // Section 1: Language Switch (Follow System / English / Hindi)
                Column {
                    IosSectionHeader(title = strings.settingsSectionLanguage)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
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

                // Section 2: Automation & Boot
                Column {
                    IosSectionHeader(title = strings.settingsSectionAuto)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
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
                            iconTint = ios.blue,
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

                // Section 3: 5-Second Mic Source Test
                Column {
                    IosSectionHeader(title = strings.settingsSectionTest)
                    MicSourceTestCard(
                        testState = uiState.micTestState,
                        strings = strings,
                        enabled = !uiState.recorderState.isBusy,
                        onToggleTest = onToggleMicTest,
                    )
                }

                // Section 4: System & Battery Optimization
                Column {
                    IosSectionHeader(title = strings.settingsSectionSystem)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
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
                targetValue = if (isSelected) ios.cardSurface else Color.Transparent,
                label = "seg_bg_${lang.storageKey}",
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
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (isSelected) ios.labelPrimary else ios.labelSecondary,
                )
            }
        }
    }
}

@Composable
private fun MicSourceTestCard(
    testState: MicTestState,
    strings: UiStrings,
    enabled: Boolean,
    onToggleTest: () -> Unit,
) {
    val ios = LocalIosColors.current
    val isActive = testState.phase != MicTestPhase.IDLE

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
                    icon = Icons.Rounded.GraphicEq,
                    tint = when (testState.phase) {
                        MicTestPhase.RECORDING -> ios.red
                        MicTestPhase.PLAYING -> ios.green
                        MicTestPhase.IDLE -> ios.blue
                    },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.testTitle,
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

            AnimatedVisibility(visible = isActive) {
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
                            text = if (testState.capturedWithBluetooth) {
                                strings.testSourceBt
                            } else {
                                strings.testSourcePhone
                            },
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

                    GentleWaveformView(
                        active = true,
                        accentColor = accent,
                        barCount = 24,
                    )
                }
            }

            val buttonBg by animateColorAsState(
                targetValue = if (isActive) ios.red else ios.blue,
                label = "mic_test_btn_bg",
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = buttonBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("mic_test_5s_button")
                    .iosBounceClick(enabled = enabled, onClick = onToggleTest),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isActive) strings.testButtonStop else strings.testButtonStart,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                }
            }
        }
    }
}
