package com.example.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.ui.screens.RecorderScreen
import com.example.ui.screens.RecordingsScreen

private enum class StudioTab {
    RECORDER,
    RECORDINGS,
}

@Composable
fun BtMicRecorderApp(
    viewModel: RecorderViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(StudioTab.RECORDER) }
    var permissionsDeniedOnce by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        viewModel.refreshPermissionStatus()
        val anyCoreDenied = results.entries.any { (perm, granted) ->
            !granted && perm != android.Manifest.permission.POST_NOTIFICATIONS
        }
        if (anyCoreDenied) {
            permissionsDeniedOnce = true
        }
    }

    // Request permissions on initial launch if not yet granted
    LaunchedEffect(Unit) {
        if (!uiState.permissionStatus.hasCoreRecordingPermissions) {
            permissionLauncher.launch(viewModel.requiredRuntimePermissions())
        }
    }

    // Refresh permissions, devices, and recordings whenever returning from Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionStatus()
                viewModel.refreshDevices()
                viewModel.refreshRecordings()
            } else if (event == Lifecycle.Event.ON_STOP) {
                viewModel.stopPlayback()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Surface service & playback alerts via Snackbar
    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(
                message = message,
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

    val shareRecording: (com.example.audio.RecordingItem) -> Unit = { item ->
        val shareIntent = viewModel.buildShareIntent(item)
        val chooser = Intent.createChooser(
            shareIntent,
            context.getString(R.string.share_chooser_title),
        )
        runCatching { context.startActivity(chooser) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        if (!isExpanded && selectedTab == StudioTab.RECORDINGS) {
            BackHandler {
                selectedTab = StudioTab.RECORDER
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!isExpanded) {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp,
                        ) {
                            NavigationBarItem(
                                selected = selectedTab == StudioTab.RECORDER,
                                onClick = { selectedTab = StudioTab.RECORDER },
                                modifier = Modifier.testTag("nav_tab_recorder"),
                                icon = {
                                    Icon(
                                        imageVector = if (selectedTab == StudioTab.RECORDER) {
                                            Icons.Rounded.Mic
                                        } else {
                                            Icons.Outlined.Mic
                                        },
                                        contentDescription = stringResource(R.string.nav_recorder),
                                    )
                                },
                                label = { Text(text = stringResource(R.string.nav_recorder)) },
                            )
                            NavigationBarItem(
                                selected = selectedTab == StudioTab.RECORDINGS,
                                onClick = {
                                    selectedTab = StudioTab.RECORDINGS
                                    viewModel.refreshRecordings()
                                },
                                modifier = Modifier.testTag("nav_tab_recordings"),
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (uiState.recordings.isNotEmpty()) {
                                                Badge {
                                                    Text(text = uiState.recordings.size.toString())
                                                }
                                            }
                                        },
                                    ) {
                                        Icon(
                                            imageVector = if (selectedTab == StudioTab.RECORDINGS) {
                                                Icons.Rounded.Folder
                                            } else {
                                                Icons.Outlined.Folder
                                            },
                                            contentDescription = stringResource(R.string.nav_recordings),
                                        )
                                    }
                                },
                                label = { Text(text = stringResource(R.string.nav_recordings)) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            if (isExpanded) {
                // Canonical two-pane layout for tablets & unfolded screens
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        RecorderScreen(
                            uiState = uiState,
                            permissionsDeniedOnce = permissionsDeniedOnce,
                            showOpenLibraryAction = false,
                            onRequestPermissions = {
                                permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                            },
                            onOpenAppSettings = openAppSettings,
                            onOpenBluetoothSettings = openBluetoothSettings,
                            onSelectDevice = viewModel::selectDevice,
                            onRefreshDevices = viewModel::refreshDevices,
                            onToggleRecording = viewModel::toggleRecording,
                            onOpenRecordingsLibrary = {},
                        )
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        RecordingsScreen(
                            recordings = uiState.recordings,
                            playbackState = uiState.playbackState,
                            isRecordingActive = uiState.serviceState.isBusy,
                            onTogglePlayback = viewModel::togglePlayback,
                            onSeekPlayback = viewModel::seekPlayback,
                            onShareRecording = shareRecording,
                            onDeleteRecording = viewModel::deleteRecording,
                            onRefresh = viewModel::refreshRecordings,
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    when (selectedTab) {
                        StudioTab.RECORDER -> RecorderScreen(
                            uiState = uiState,
                            permissionsDeniedOnce = permissionsDeniedOnce,
                            showOpenLibraryAction = true,
                            onRequestPermissions = {
                                permissionLauncher.launch(viewModel.requiredRuntimePermissions())
                            },
                            onOpenAppSettings = openAppSettings,
                            onOpenBluetoothSettings = openBluetoothSettings,
                            onSelectDevice = viewModel::selectDevice,
                            onRefreshDevices = viewModel::refreshDevices,
                            onToggleRecording = viewModel::toggleRecording,
                            onOpenRecordingsLibrary = {
                                selectedTab = StudioTab.RECORDINGS
                                viewModel.refreshRecordings()
                            },
                        )

                        StudioTab.RECORDINGS -> RecordingsScreen(
                            recordings = uiState.recordings,
                            playbackState = uiState.playbackState,
                            isRecordingActive = uiState.serviceState.isBusy,
                            onTogglePlayback = viewModel::togglePlayback,
                            onSeekPlayback = viewModel::seekPlayback,
                            onShareRecording = shareRecording,
                            onDeleteRecording = viewModel::deleteRecording,
                            onRefresh = viewModel::refreshRecordings,
                        )
                    }
                }
            }
        }
    }
}
