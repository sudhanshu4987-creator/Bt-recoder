package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.BtInputDevice
import com.example.service.RecordingPhase
import com.example.ui.RecorderUiState
import com.example.ui.components.BluetoothDevicePickerCard
import com.example.ui.components.HfpQualityNoteBanner
import com.example.ui.components.PermissionGateCard
import com.example.ui.components.RecordTransportButton
import com.example.ui.components.ScoStatusBadge
import com.example.ui.components.StudioAudioMeter
import com.example.ui.theme.LocalStudioColors
import java.util.Locale

@Composable
fun RecorderScreen(
    uiState: RecorderUiState,
    permissionsDeniedOnce: Boolean,
    showOpenLibraryAction: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onSelectDevice: (BtInputDevice) -> Unit,
    onRefreshDevices: () -> Unit,
    onToggleRecording: () -> Unit,
    onOpenRecordingsLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val studioColors = LocalStudioColors.current
    val serviceState = uiState.serviceState
    val isRecording = serviceState.phase == RecordingPhase.RECORDING
    val spotlightColor = if (isRecording) {
        studioColors.recordActive.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(spotlightColor, Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.42f),
                        radius = size.maxDimension * 0.62f,
                    ),
                )
            }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Studio Header + Live SCO Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.app_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ScoStatusBadge(
                    scoState = uiState.effectiveScoState,
                    hasDevices = uiState.availableDevices.isNotEmpty(),
                )
            }

            // Runtime Permissions Gate
            AnimatedVisibility(
                visible = !uiState.permissionStatus.hasCoreRecordingPermissions,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                PermissionGateCard(
                    permanentlyDenied = permissionsDeniedOnce,
                    onRequestPermissions = onRequestPermissions,
                    onOpenAppSettings = onOpenAppSettings,
                )
            }

            // Bluetooth Device Picker
            BluetoothDevicePickerCard(
                devices = uiState.availableDevices,
                selectedDeviceId = uiState.selectedDevice?.id,
                isLocked = serviceState.isBusy,
                onSelectDevice = onSelectDevice,
                onRefreshDevices = onRefreshDevices,
                onOpenBluetoothSettings = onOpenBluetoothSettings,
            )

            // Precision Telemetry + Live Level Meter Console
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("recording_console_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isRecording) {
                        studioColors.recordActive.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
                tonalElevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Format telemetry chips
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelemetryChip(
                            text = "${serviceState.sampleRateHz / 1000} kHz",
                            highlighted = isRecording,
                        )
                        TelemetryChip(text = "MONO · 16-BIT WAV", highlighted = false)
                        TelemetryChip(text = "VOICE_COMM", highlighted = false)
                    }

                    // Live Digital Timer
                    Text(
                        text = formatRecordingTimer(serviceState.elapsedMillis),
                        style = MaterialTheme.typography.displayMedium,
                        color = if (isRecording) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                        },
                        modifier = Modifier.testTag("live_recording_timer"),
                    )

                    // Live Waveform & Segmented VU Meter
                    StudioAudioMeter(
                        levelNormalized = serviceState.levelNormalized,
                        dbFs = serviceState.dbFs,
                        waveformBars = serviceState.waveformBars,
                        isRecording = isRecording,
                    )

                    // Tactile Transport Button + Phase Caption
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RecordTransportButton(
                            phase = serviceState.phase,
                            enabled = uiState.canStartRecording,
                            onClick = onToggleRecording,
                        )

                        val stateCaption = when (serviceState.phase) {
                            RecordingPhase.CONNECTING_SCO -> stringResource(R.string.state_connecting)
                            RecordingPhase.RECORDING -> stringResource(R.string.state_recording)
                            RecordingPhase.FINALIZING -> stringResource(R.string.state_saving)
                            RecordingPhase.IDLE -> stringResource(R.string.state_ready)
                        }
                        Text(
                            text = stateCaption,
                            style = MaterialTheme.typography.labelLarge,
                            color = when (serviceState.phase) {
                                RecordingPhase.RECORDING -> studioColors.recordActive
                                RecordingPhase.CONNECTING_SCO -> studioColors.scoConnecting
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("recorder_phase_label"),
                        )
                    }
                }
            }

            // Quick shortcut chip right after saving a recording
            AnimatedVisibility(visible = uiState.lastSavedFileName != null && showOpenLibraryAction) {
                val savedName = uiState.lastSavedFileName.orEmpty()
                Surface(
                    onClick = onOpenRecordingsLibrary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("last_saved_banner"),
                    shape = MaterialTheme.shapes.medium,
                    color = studioColors.scoConnectedContainer,
                    border = BorderStroke(1.dp, studioColors.scoConnected.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = studioColors.scoConnected,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.msg_recording_saved, savedName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = stringResource(R.string.nav_recordings),
                            tint = studioColors.scoConnected,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Required Bluetooth HFP 8/16 kHz Notice
            HfpQualityNoteBanner()

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TelemetryChip(
    text: String,
    highlighted: Boolean,
) {
    Surface(
        shape = CircleShape,
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(PaddingValues(horizontal = 10.dp, vertical = 5.dp)),
        )
    }
}

private fun formatRecordingTimer(elapsedMillis: Long): String {
    val totalTenths = elapsedMillis / 100L
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3600L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }
}
