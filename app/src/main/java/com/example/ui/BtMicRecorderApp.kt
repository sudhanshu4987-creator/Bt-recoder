package com.example.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.audio.RecordingItem
import com.example.game.GameRecordService
import com.example.game.VideoRecordingItem
import com.example.service.AppShutdownController
import com.example.ui.components.EarbudPickerBottomSheet
import com.example.ui.components.IosAlertDialog
import com.example.ui.components.IosFrostedBottomTabBar
import com.example.ui.components.IosTabItem
import com.example.ui.i18n.rememberUiStrings
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VoiceTabScreen
import com.example.ui.theme.LocalIosColors

private enum class AppTab(val index: Int) {
    RECORD(0),
    LIBRARY(1),
    VOICE(2),
    SETTINGS(3),
}

@Composable
fun BtMicRecorderApp(
    openVoiceTabSignal: Int = 0,
    openLibraryTabSignal: Int = 0,
    viewModel: RecorderViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ios = LocalIosColors.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val strings = rememberUiStrings(uiState.preferences.appLanguage)

    var selectedTab by rememberSaveable { mutableStateOf(AppTab.RECORD) }
    var showEarbudPicker by remember { mutableStateOf(false) }
    var showPermissionsSettingsDialog by remember { mutableStateOf(false) }
    var permissionRequestCount by rememberSaveable { mutableStateOf(0) }
    var pendingEnableFacecam by remember { mutableStateOf(false) }
    var showOverlayPermissionDialog by remember { mutableStateOf(false) }
    var pendingOverlayFeature by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingStartAfterPermissions by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(openVoiceTabSignal) {
        if (openVoiceTabSignal > 0) {
            selectedTab = AppTab.VOICE
        }
    }

    LaunchedEffect(openLibraryTabSignal) {
        if (openLibraryTabSignal > 0) {
            selectedTab = AppTab.LIBRARY
            viewModel.refreshRecordings()
            viewModel.refreshVideos()
        }
    }

    val openOverlaySettings: () -> Unit = {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshSystemStatus()
        if (granted && pendingEnableFacecam) {
            pendingEnableFacecam = false
            if (!Settings.canDrawOverlays(context)) {
                pendingOverlayFeature = "facecam"
                showOverlayPermissionDialog = true
            } else {
                viewModel.updateGameConfig { it.copy(facecamEnabled = true) }
            }
        } else {
            pendingEnableFacecam = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        viewModel.refreshSystemStatus()
        permissionRequestCount += 1
        val coreDenied = results.entries.any { (perm, granted) ->
            !granted && perm != Manifest.permission.POST_NOTIFICATIONS
        }
        if (pendingStartAfterPermissions) {
            pendingStartAfterPermissions = false
            val hasMic = results[Manifest.permission.RECORD_AUDIO] == true ||
                uiState.permissionStatus.hasRecordAudio
            if (hasMic) {
                if (!Settings.canDrawOverlays(context)) {
                    pendingOverlayFeature = "start_floating"
                    showOverlayPermissionDialog = true
                } else {
                    AppShutdownController.clearClosedFlag(context)
                    viewModel.startOrStopGameRecording()
                }
            } else if (permissionRequestCount >= 2) {
                showPermissionsSettingsDialog = true
            }
        } else if (coreDenied && permissionRequestCount >= 2) {
            showPermissionsSettingsDialog = true
        }
    }

    // Refresh permissions, battery status, devices, models, videos & recordings on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemStatus()
                viewModel.refreshRecordings()
                viewModel.refreshVideos()
                val pending = pendingOverlayFeature
                if (pending != null && Settings.canDrawOverlays(context)) {
                    pendingOverlayFeature = null
                    when (pending) {
                        "start_floating" -> {
                            AppShutdownController.clearClosedFlag(context)
                            viewModel.startOrStopGameRecording()
                        }
                        "bubble" -> {
                            AppShutdownController.clearClosedFlag(context)
                            viewModel.updateGameConfig { it.copy(floatingBubbleEnabled = true) }
                            GameRecordService.showFloatingBubble(context)
                        }
                        "facecam" -> {
                            viewModel.updateGameConfig { it.copy(facecamEnabled = true) }
                        }
                        else -> Unit
                    }
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                viewModel.stopPlayback()
                viewModel.stopMicTest()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { msg ->
            snackbarHostState.showSnackbar(
                message = msg,
                duration = SnackbarDuration.Short,
            )
        }
    }

    val openAppSettings: () -> Unit = {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    val openBluetoothSettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    val requestBatteryExemption: () -> Unit = {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { context.startActivity(directIntent) }.isSuccess
        if (!launched) {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(fallback) }
        }
    }

    val shareWavRecording: (RecordingItem) -> Unit = { item ->
        val shareIntent = viewModel.buildShareIntent(item)
        val chooser = Intent.createChooser(
            shareIntent,
            context.getString(R.string.share_chooser_title),
        )
        runCatching { context.startActivity(chooser) }
    }

    val shareVideoRecording: (VideoRecordingItem) -> Unit = { item ->
        val shareIntent = viewModel.buildVideoShareIntent(item)
        val chooser = Intent.createChooser(
            shareIntent,
            context.getString(R.string.share_chooser_title),
        )
        runCatching { context.startActivity(chooser) }
    }

    // Wait briefly until DataStore loads initial onboarding flag to avoid flicker
    if (!uiState.preferencesLoaded) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ios.groupedBackground),
        )
        return
    }

    AnimatedVisibility(
        visible = !uiState.preferences.onboardingCompleted,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(220)),
    ) {
        OnboardingScreen(
            strings = strings,
            onRequestPermissionsAndFinish = {
                viewModel.completeOnboarding()
                permissionLauncher.launch(viewModel.requiredRuntimePermissions())
            },
            onSkip = {
                viewModel.completeOnboarding()
            },
        )
    }

    if (!uiState.preferences.onboardingCompleted) return

    if (selectedTab != AppTab.RECORD) {
        BackHandler {
            selectedTab = AppTab.RECORD
        }
    }

    val totalLibraryCount = uiState.videos.size + uiState.recordings.size
    val tabs = remember(strings, totalLibraryCount) {
        listOf(
            IosTabItem(
                id = AppTab.RECORD.name,
                label = strings.tabRecord,
                icon = Icons.Rounded.FiberManualRecord,
                testTag = "ios_tab_record",
            ),
            IosTabItem(
                id = AppTab.LIBRARY.name,
                label = strings.tabLibrary,
                icon = Icons.Rounded.VideoLibrary,
                badgeCount = totalLibraryCount,
                testTag = "ios_tab_library",
            ),
            IosTabItem(
                id = AppTab.VOICE.name,
                label = strings.tabVoice,
                icon = Icons.Rounded.RecordVoiceOver,
                testTag = "ios_tab_voice",
            ),
            IosTabItem(
                id = AppTab.SETTINGS.name,
                label = strings.tabSettings,
                icon = Icons.Rounded.Settings,
                testTag = "ios_tab_settings",
            ),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ios.groupedBackground),
    ) {
        AnimatedContent(
            targetState = selectedTab,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val direction = if (targetState.index >= initialState.index) 1 else -1
                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 10 * direction }) togetherWith
                    (fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { -it / 10 * direction })
            },
            label = "game_tab_transition",
        ) { tab ->
            when (tab) {
                AppTab.RECORD -> HomeScreen(
                    uiState = uiState,
                    strings = strings,
                    onStartOrStopGameRecording = {
                        if (uiState.gameRecordState.isActive) {
                            viewModel.startOrStopGameRecording()
                        } else if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
                            pendingStartAfterPermissions = true
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else if (!Settings.canDrawOverlays(context)) {
                            pendingOverlayFeature = "start_floating"
                            showOverlayPermissionDialog = true
                        } else {
                            AppShutdownController.clearClosedFlag(context)
                            viewModel.startOrStopGameRecording()
                        }
                    },
                    onToggleGamePauseResume = viewModel::toggleGamePauseResume,
                    onTakeGameScreenshot = viewModel::takeGameScreenshot,
                    onToggleGameMicMute = viewModel::toggleGameMicMute,
                    onUpdateGameConfig = viewModel::updateGameConfig,
                    onApplyMaxPreset = viewModel::applyMaxPreset,
                    onSaveGamePreset = viewModel::saveGamePreset,
                    onApplyGamePreset = viewModel::applyGamePreset,
                    onDeleteGamePreset = viewModel::deleteGamePreset,
                    onToggleFloatingBubble = { enable ->
                        if (enable && !Settings.canDrawOverlays(context)) {
                            pendingOverlayFeature = "bubble"
                            showOverlayPermissionDialog = true
                        } else {
                            viewModel.updateGameConfig { it.copy(floatingBubbleEnabled = enable) }
                            if (enable) {
                                AppShutdownController.clearClosedFlag(context)
                                GameRecordService.showFloatingBubble(context)
                            } else {
                                GameRecordService.hideFloatingBubble(context)
                            }
                        }
                    },
                    onToggleFacecam = { enable ->
                        if (!enable) {
                            viewModel.updateGameConfig { it.copy(facecamEnabled = false) }
                        } else if (!uiState.permissionStatus.hasCameraPermission) {
                            pendingEnableFacecam = true
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        } else if (!Settings.canDrawOverlays(context)) {
                            pendingOverlayFeature = "facecam"
                            showOverlayPermissionDialog = true
                        } else {
                            viewModel.updateGameConfig { it.copy(facecamEnabled = true) }
                        }
                    },
                    onToggleMasterMic = { enabled ->
                        if (enabled && !uiState.permissionStatus.hasCoreSystemMicPermissions) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.setMasterMicEnabled(enabled)
                        }
                    },
                    onToggleAutoEnable = viewModel::setAutoEnableOnConnect,
                    onOpenEarbudPicker = {
                        viewModel.refreshDevices()
                        showEarbudPicker = true
                    },
                    onOpenBluetoothSettings = openBluetoothSettings,
                    onRequestPermissions = {
                        permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                    },
                )

                AppTab.LIBRARY -> LibraryScreen(
                    uiState = uiState,
                    strings = strings,
                    onOpenEarbudPicker = {
                        viewModel.refreshDevices()
                        showEarbudPicker = true
                    },
                    onToggleWavRecord = {
                        if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.toggleWavRecording()
                        }
                    },
                    onToggleWavPlayback = viewModel::togglePlayback,
                    onSeekWavPlayback = viewModel::seekPlayback,
                    onShareWav = shareWavRecording,
                    onDeleteWav = viewModel::deleteRecording,
                    onRenameVideo = viewModel::renameVideo,
                    onTrimVideo = viewModel::trimVideo,
                    onShareVideo = shareVideoRecording,
                    onDeleteVideo = viewModel::deleteVideo,
                )

                AppTab.VOICE -> VoiceTabScreen(
                    uiState = uiState,
                    strings = strings,
                    onToggleVoiceCommands = { enabled ->
                        if (enabled && !uiState.permissionStatus.hasCoreRecordingPermissions) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        }
                        viewModel.setVoiceCommandsEnabled(enabled)
                    },
                    onDownloadModels = viewModel::downloadVoskModels,
                    onSelectDurationSec = viewModel::setVoiceSessionDurationSec,
                    onToggleCmdData = viewModel::setCmdDataEnabled,
                    onStartSessionNow = {
                        if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.startVoiceSessionNow()
                        }
                    },
                    onStopSessionNow = viewModel::stopVoiceSessionNow,
                )

                AppTab.SETTINGS -> SettingsScreen(
                    uiState = uiState,
                    strings = strings,
                    onToggleAutoEnable = viewModel::setAutoEnableOnConnect,
                    onOpenEarbudPicker = {
                        viewModel.refreshDevices()
                        showEarbudPicker = true
                    },
                    onToggleStartOnBoot = viewModel::setStartOnBoot,
                    onSelectLanguage = viewModel::setAppLanguage,
                    onRequestBatteryExemption = requestBatteryExemption,
                    onRequestPermissionsOrOpenSettings = {
                        if (uiState.permissionStatus.allRecommendedGranted) {
                            openAppSettings()
                        } else {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        }
                    },
                    onToggleMicTest = {
                        if (!uiState.permissionStatus.hasRecordAudio) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.toggleMicSourceTest()
                        }
                    },
                    onToggleLiveMicMonitor = {
                        if (!uiState.permissionStatus.hasRecordAudio) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.toggleLiveMicMonitor()
                        }
                    },
                    onSetPttPressed = viewModel::setPttPressed,
                    onUpdateGameConfig = viewModel::updateGameConfig,
                )
            }
        }

        IosFrostedBottomTabBar(
            tabs = tabs,
            selectedId = selectedTab.name,
            onSelect = { tabName ->
                selectedTab = AppTab.valueOf(tabName)
                if (selectedTab == AppTab.LIBRARY) {
                    viewModel.refreshRecordings()
                    viewModel.refreshVideos()
                } else if (selectedTab == AppTab.VOICE) {
                    viewModel.refreshSystemStatus()
                }
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    bottom = 72.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
        ) { data ->
            Snackbar(
                shape = RoundedCornerShape(16.dp),
                containerColor = ios.secondaryFill,
                contentColor = ios.labelPrimary,
            ) {
                Text(
                    text = data.visuals.message,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (showEarbudPicker) {
        EarbudPickerBottomSheet(
            strings = strings,
            connectedDevices = uiState.connectedDevices,
            pairedDevices = uiState.pairedDevices,
            selectedAddress = uiState.preferences.preferredEarbudAddress,
            selectedName = uiState.preferences.preferredEarbudName,
            onSelect = { addr, name ->
                viewModel.selectPreferredEarbud(addr, name)
            },
            onRefresh = viewModel::refreshDevices,
            onOpenBluetoothSettings = openBluetoothSettings,
            onDismiss = { showEarbudPicker = false },
        )
    }

    if (showPermissionsSettingsDialog) {
        IosAlertDialog(
            title = strings.permCardTitle,
            message = strings.permCardBody,
            confirmText = strings.permOpenSettings,
            confirmColor = ios.green,
            dismissText = strings.recCancel,
            onConfirm = {
                showPermissionsSettingsDialog = false
                openAppSettings()
            },
            onDismiss = { showPermissionsSettingsDialog = false },
        )
    }

    if (showOverlayPermissionDialog) {
        IosAlertDialog(
            title = strings.overlayPermTitle,
            message = strings.overlayPermBody,
            confirmText = strings.overlayPermAllow,
            confirmColor = ios.green,
            dismissText = strings.overlayPermNotNow,
            onConfirm = {
                showOverlayPermissionDialog = false
                openOverlaySettings()
            },
            onDismiss = {
                showOverlayPermissionDialog = false
                pendingOverlayFeature = null
            },
        )
    }
}
