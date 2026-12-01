package com.example.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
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
import com.example.ui.components.EarbudPickerBottomSheet
import com.example.ui.components.IosAlertDialog
import com.example.ui.components.IosFrostedBottomTabBar
import com.example.ui.components.IosTabItem
import com.example.ui.i18n.rememberUiStrings
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.RecordTabScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.UnlockMacroScreen
import com.example.ui.screens.VoiceTabScreen
import com.example.ui.theme.LocalIosColors

private enum class AppTab(val index: Int) {
    HOME(0),
    VOICE(1),
    RECORD(2),
    SETTINGS(3),
}

@Composable
fun BtMicRecorderApp(
    openVoiceTabSignal: Int = 0,
    viewModel: RecorderViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ios = LocalIosColors.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val strings = rememberUiStrings(uiState.preferences.appLanguage)

    var selectedTab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var showUnlockMacroEditor by rememberSaveable { mutableStateOf(false) }
    var showEarbudPicker by remember { mutableStateOf(false) }
    var showPermissionsSettingsDialog by remember { mutableStateOf(false) }
    var permissionRequestCount by rememberSaveable { mutableStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(openVoiceTabSignal) {
        if (openVoiceTabSignal > 0) {
            showUnlockMacroEditor = false
            selectedTab = AppTab.VOICE
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        viewModel.refreshSystemStatus()
        permissionRequestCount += 1
        val coreDenied = results.entries.any { (perm, granted) ->
            !granted && perm != android.Manifest.permission.POST_NOTIFICATIONS
        }
        if (coreDenied && permissionRequestCount >= 2) {
            showPermissionsSettingsDialog = true
        }
    }

    // Zero-permission Android Photo Picker for selecting Lock Screen screenshot
    val screenshotPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.saveUnlockScreenshot(uri)
        }
    }

    // Refresh permissions, accessibility, battery status, devices, models & recordings on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemStatus()
                viewModel.refreshRecordings()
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

    val openAccessibilitySettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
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

    val shareRecording: (com.example.audio.RecordingItem) -> Unit = { item ->
        val shareIntent = viewModel.buildShareIntent(item)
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

    // Friendly 3-page iOS Onboarding before requesting permissions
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

    if (!showUnlockMacroEditor && selectedTab != AppTab.HOME) {
        BackHandler {
            selectedTab = AppTab.HOME
        }
    }

    val tabs = remember(strings, uiState.recordings.size) {
        listOf(
            IosTabItem(
                id = AppTab.HOME.name,
                label = strings.tabHome,
                icon = Icons.Rounded.BluetoothAudio,
                testTag = "ios_tab_home",
            ),
            IosTabItem(
                id = AppTab.VOICE.name,
                label = strings.tabVoice,
                icon = Icons.Rounded.RecordVoiceOver,
                testTag = "ios_tab_voice",
            ),
            IosTabItem(
                id = AppTab.RECORD.name,
                label = strings.tabRecord,
                icon = Icons.Rounded.GraphicEq,
                badgeCount = uiState.recordings.size,
                testTag = "ios_tab_record",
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
        // Main 4-tab content
        AnimatedContent(
            targetState = selectedTab,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val direction = if (targetState.index >= initialState.index) 1 else -1
                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 10 * direction }) togetherWith
                    (fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { -it / 10 * direction })
            },
            label = "ios_tab_transition",
        ) { tab ->
            when (tab) {
                AppTab.HOME -> HomeScreen(
                    uiState = uiState,
                    strings = strings,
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
                    onToggleCmdUnlock = viewModel::setCmdUnlockEnabled,
                    onToggleCmdData = viewModel::setCmdDataEnabled,
                    onSetAllowUnlockByVoice = viewModel::setAllowUnlockByVoice,
                    onStartSessionNow = {
                        if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.startVoiceSessionNow()
                        }
                    },
                    onStopSessionNow = viewModel::stopVoiceSessionNow,
                    onOpenUnlockMacroEditor = { showUnlockMacroEditor = true },
                )

                AppTab.RECORD -> RecordTabScreen(
                    uiState = uiState,
                    strings = strings,
                    onOpenEarbudPicker = {
                        viewModel.refreshDevices()
                        showEarbudPicker = true
                    },
                    onToggleRecord = {
                        if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
                            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                        } else {
                            viewModel.toggleWavRecording()
                        }
                    },
                    onTogglePlayback = viewModel::togglePlayback,
                    onSeekPlayback = viewModel::seekPlayback,
                    onShareRecording = shareRecording,
                    onDeleteRecording = viewModel::deleteRecording,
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
                )
            }
        }

        // Translucent frosted iOS bottom tab bar (hidden when inside full-screen Unlock Macro editor)
        AnimatedVisibility(
            visible = !showUnlockMacroEditor,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            IosFrostedBottomTabBar(
                tabs = tabs,
                selectedId = selectedTab.name,
                onSelect = { tabName ->
                    selectedTab = AppTab.valueOf(tabName)
                    if (selectedTab == AppTab.RECORD) {
                        viewModel.refreshRecordings()
                    } else if (selectedTab == AppTab.VOICE) {
                        viewModel.refreshSystemStatus()
                    }
                },
            )
        }

        // Full-screen iOS slide-over Unlock Macro Editor
        AnimatedVisibility(
            visible = showUnlockMacroEditor,
            enter = slideInHorizontally(tween(260)) { it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(240)) { it } + fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            UnlockMacroScreen(
                uiState = uiState,
                strings = strings,
                onBack = { showUnlockMacroEditor = false },
                onPickScreenshot = {
                    screenshotPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                onAddMarker = viewModel::addUnlockMarker,
                onUpdateMarkerPosition = viewModel::updateUnlockMarkerPosition,
                onDeleteMarker = viewModel::deleteUnlockMarker,
                onMoveMarker = viewModel::moveUnlockMarker,
                onClearMarkers = viewModel::clearUnlockMarkers,
                onSetTapDelayMs = viewModel::setUnlockTapDelayMs,
                onSetWakeAndSwipeFirst = viewModel::setUnlockWakeAndSwipeFirst,
                onSetAllowUnlockByVoice = viewModel::setAllowUnlockByVoice,
                onOpenAccessibilitySettings = openAccessibilitySettings,
                onTestMacro = viewModel::testUnlockMacro,
            )
        }

        // Floating iOS pill Snackbar positioned cleanly above the bottom tab bar
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    bottom = if (showUnlockMacroEditor) 18.dp else 72.dp,
                    start = 16.dp,
                    end = 16.dp,
                ),
        ) { data ->
            Snackbar(
                shape = RoundedCornerShape(16.dp),
                containerColor = if (ios.isDark) ios.secondaryFill else ios.labelPrimary,
                contentColor = if (ios.isDark) ios.labelPrimary else ios.cardSurface,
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
            confirmColor = ios.blue,
            dismissText = strings.recCancel,
            onConfirm = {
                showPermissionsSettingsDialog = false
                openAppSettings()
            },
            onDismiss = { showPermissionsSettingsDialog = false },
        )
    }
}
