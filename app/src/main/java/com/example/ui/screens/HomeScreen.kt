package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.ScoConnectionState
import com.example.ui.MainUiState
import com.example.ui.components.GentleWaveformView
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
fun HomeScreen(
    uiState: MainUiState,
    strings: UiStrings,
    onToggleMasterMic: (Boolean) -> Unit,
    onToggleAutoEnable: (Boolean) -> Unit,
    onOpenEarbudPicker: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIosColors.current
    val scrollState = rememberScrollState()
    val collapseThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    val collapsedFraction by remember {
        derivedStateOf { (scrollState.value / collapseThresholdPx).coerceIn(0f, 1f) }
    }

    val isMasterOn = uiState.systemMicState.isMasterEnabled
    val scoState = uiState.effectiveScoState
    val usingBtMic = uiState.isUsingBluetoothMic
    val connectedEarbudName = uiState.systemMicState.activeDeviceName
        ?: uiState.activeConnectedEarbud?.name
    val selectedPrefDisplay = uiState.preferences.preferredEarbudName
        ?: connectedEarbudName
        ?: strings.notSelected

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ios.groupedBackground),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(top = 56.dp, bottom = 112.dp)
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Collapsing iOS 34sp Bold Large Title
                Text(
                    text = strings.titleHome,
                    style = MaterialTheme.typography.displaySmall,
                    color = ios.labelPrimary,
                    modifier = Modifier
                        .padding(start = 2.dp, top = 4.dp)
                        .alpha(1f - collapsedFraction * 0.85f),
                )

                // Permissions prompt card if needed
                AnimatedVisibility(visible = !uiState.permissionStatus.hasCoreRecordingPermissions) {
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                IosSettingsIconBadge(icon = Icons.Rounded.Security, tint = ios.orange)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.permCardTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = ios.labelPrimary,
                                    )
                                    Text(
                                        text = strings.permCardBody,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ios.labelSecondary,
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ios.blue,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("home_grant_permissions_button")
                                    .iosBounceClick(onClick = onRequestPermissions),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = strings.permGrant,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }

                // Hero Master Switch Card (iOS 17/18 centerpiece)
                MasterMicHeroCard(
                    isMasterOn = isMasterOn,
                    usingBluetoothMic = usingBtMic,
                    scoState = scoState,
                    connectedEarbudName = connectedEarbudName,
                    strings = strings,
                    onToggle = onToggleMasterMic,
                )

                // Inset Grouped Routing Controls
                Column {
                    IosSectionHeader(title = strings.sectionRouting)
                    IosInsetGroupedCard(cornerRadius = 22.dp) {
                        IosGroupedNavigationRow(
                            icon = Icons.Rounded.HeadsetMic,
                            iconTint = ios.blue,
                            title = strings.rowSelectedEarbuds,
                            subtitle = if (connectedEarbudName != null) {
                                connectedEarbudName
                            } else {
                                strings.tapToChooseEarbuds
                            },
                            valueText = selectedPrefDisplay,
                            valueColor = if (connectedEarbudName != null) ios.blue else ios.labelTertiary,
                            onClick = onOpenEarbudPicker,
                            modifier = Modifier.testTag("home_pick_earbuds_row"),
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
                        if (uiState.connectedDevices.isEmpty()) {
                            IosHairlineDivider()
                            IosGroupedNavigationRow(
                                icon = Icons.Rounded.Bluetooth,
                                iconTint = ios.indigo,
                                title = strings.bluetoothSettings,
                                onClick = onOpenBluetoothSettings,
                                modifier = Modifier.testTag("home_bt_settings_row"),
                            )
                        }
                    }
                    Text(
                        text = strings.quickTileHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = ios.labelTertiary,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }

                // Bilingual Hindi + English Help Note Card
                IosInsetGroupedCard(cornerRadius = 22.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .testTag("bilingual_help_note"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            IosSettingsIconBadge(icon = Icons.Rounded.Info, tint = ios.blue)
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
                        IosHairlineDivider(startIndent = 0.dp)
                        Text(
                            text = strings.helpNoteHindi,
                            style = MaterialTheme.typography.bodySmall,
                            color = ios.labelSecondary,
                        )
                    }
                }
            }
        }

        // Translucent frosted collapsing top bar
        IosFrostedTopBar(
            title = strings.titleHome,
            collapsedFraction = collapsedFraction,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun MasterMicHeroCard(
    isMasterOn: Boolean,
    usingBluetoothMic: Boolean,
    scoState: ScoConnectionState,
    connectedEarbudName: String?,
    strings: UiStrings,
    onToggle: (Boolean) -> Unit,
) {
    val ios = LocalIosColors.current

    val glowTransition = rememberInfiniteTransition(label = "mic_glow")
    val glowScale by glowTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_scale",
    )
    val glowAlpha by glowTransition.animateFloat(
        initialValue = 0.34f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_alpha",
    )

    val circleColor by animateColorAsState(
        targetValue = when {
            usingBluetoothMic -> ios.green
            scoState == ScoConnectionState.CONNECTING -> ios.orange
            else -> ios.secondaryFill
        },
        animationSpec = tween(260),
        label = "mic_circle_bg",
    )

    val iconTint by animateColorAsState(
        targetValue = when {
            usingBluetoothMic || scoState == ScoConnectionState.CONNECTING -> Color.White
            else -> ios.labelSecondary
        },
        animationSpec = tween(260),
        label = "mic_icon_tint",
    )

    val masterLabel = when {
        scoState == ScoConnectionState.CONNECTING -> strings.masterConnectingTitle
        isMasterOn -> strings.masterOnTitle
        else -> strings.masterOffTitle
    }

    val scoStatusText = when (scoState) {
        ScoConnectionState.CONNECTED -> strings.scoConnected
        ScoConnectionState.CONNECTING -> strings.scoConnecting
        ScoConnectionState.DISCONNECTED -> strings.scoDisconnected
    }

    IosInsetGroupedCard(
        cornerRadius = 28.dp,
        modifier = Modifier.testTag("master_mic_hero_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Large tactile Mic Emblem with soft pulsing green glow ring
            Box(
                modifier = Modifier
                    .size(124.dp)
                    .iosBounceClick(scaleDown = 0.94f) {
                        onToggle(!isMasterOn)
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (usingBluetoothMic || scoState == ScoConnectionState.CONNECTING) {
                    val glowTint = if (usingBluetoothMic) ios.green else ios.orange
                    Box(
                        modifier = Modifier
                            .size(92.dp)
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
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(circleColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (usingBluetoothMic) Icons.Rounded.Mic else Icons.Rounded.MicNone,
                        contentDescription = masterLabel,
                        tint = iconTint,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }

            // Master Title (Hindi + English)
            AnimatedContent(
                targetState = masterLabel,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "master_label_anim",
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = ios.labelPrimary,
                    textAlign = TextAlign.Center,
                )
            }

            // Big Custom iOS Master Switch
            IosSwitch(
                checked = isMasterOn,
                onCheckedChange = onToggle,
                large = true,
                contentDescriptionText = masterLabel,
                modifier = Modifier.testTag("master_bt_mic_switch"),
            )

            // Active Mic Source Pill ("Using Bluetooth mic" / "Using phone mic")
            val sourcePillBg by animateColorAsState(
                targetValue = if (usingBluetoothMic) {
                    ios.green.copy(alpha = 0.16f)
                } else {
                    ios.secondaryFill
                },
                label = "source_pill_bg",
            )
            val sourcePillFg by animateColorAsState(
                targetValue = if (usingBluetoothMic) ios.green else ios.labelSecondary,
                label = "source_pill_fg",
            )

            Surface(
                shape = CircleShape,
                color = sourcePillBg,
                modifier = Modifier.testTag("mic_source_status_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = if (usingBluetoothMic) {
                            Icons.Rounded.BluetoothAudio
                        } else {
                            Icons.Rounded.PhoneAndroid
                        },
                        contentDescription = null,
                        tint = sourcePillFg,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (usingBluetoothMic) {
                            strings.usingBluetoothMic
                        } else {
                            strings.usingPhoneMic
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = sourcePillFg,
                    )
                }
            }

            // Status Line: Earbud Name · SCO State
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when (scoState) {
                                ScoConnectionState.CONNECTED -> ios.green
                                ScoConnectionState.CONNECTING -> ios.orange
                                ScoConnectionState.DISCONNECTED -> ios.labelTertiary
                            },
                        ),
                )
                Text(
                    text = "${connectedEarbudName ?: strings.noEarbudsConnected} · $scoStatusText",
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("home_status_line"),
                )
            }

            // Gentle waveform visual while Bluetooth mic routing is active
            GentleWaveformView(
                active = usingBluetoothMic,
                accentColor = ios.green,
                barCount = 28,
            )
        }
    }
}
