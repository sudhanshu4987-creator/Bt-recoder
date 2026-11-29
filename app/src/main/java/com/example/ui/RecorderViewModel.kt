package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.AudioPlayerManager
import com.example.audio.BluetoothAudioHelper
import com.example.audio.BtInputDevice
import com.example.audio.PlaybackState
import com.example.audio.RecordingItem
import com.example.audio.RecordingsRepository
import com.example.audio.ScoConnectionState
import com.example.service.RecorderEvent
import com.example.service.RecorderService
import com.example.service.RecorderServiceState
import com.example.service.RecordingPhase
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PermissionStatus(
    val hasRecordAudio: Boolean = false,
    val hasBluetoothConnect: Boolean = true,
    val hasPostNotifications: Boolean = true,
) {
    val hasCoreRecordingPermissions: Boolean
        get() = hasRecordAudio && hasBluetoothConnect
}

data class RecorderUiState(
    val permissionStatus: PermissionStatus = PermissionStatus(),
    val availableDevices: List<BtInputDevice> = emptyList(),
    val selectedDeviceId: Int? = null,
    val serviceState: RecorderServiceState = RecorderServiceState(),
    val idleScoState: ScoConnectionState = ScoConnectionState.DISCONNECTED,
    val recordings: List<RecordingItem> = emptyList(),
    val playbackState: PlaybackState = PlaybackState(),
    val lastSavedFileName: String? = null,
) {
    val selectedDevice: BtInputDevice?
        get() = availableDevices.firstOrNull { it.id == selectedDeviceId }
            ?: availableDevices.firstOrNull()

    val effectiveScoState: ScoConnectionState
        get() = if (serviceState.phase != RecordingPhase.IDLE) {
            serviceState.scoState
        } else {
            idleScoState
        }

    val canStartRecording: Boolean
        get() = permissionStatus.hasCoreRecordingPermissions &&
            selectedDevice != null &&
            serviceState.phase == RecordingPhase.IDLE
}

class RecorderViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val bluetoothHelper = BluetoothAudioHelper(appContext)
    private val repository = RecordingsRepository(appContext)

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val playerManager = AudioPlayerManager(
        context = appContext,
        scope = viewModelScope,
        onError = {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_playback_error))
        },
    )

    private val _permissionStatus = MutableStateFlow(checkCurrentPermissions())
    private val _selectedDeviceId = MutableStateFlow<Int?>(null)
    private val _recordings = MutableStateFlow<List<RecordingItem>>(emptyList())
    private val _lastSavedFileName = MutableStateFlow<String?>(null)

    private val baseFlow = combine(
        _permissionStatus,
        bluetoothHelper.availableDevices,
        _selectedDeviceId,
        bluetoothHelper.scoState,
    ) { perms, devices, selectedId, idleSco ->
        Quad(perms, devices, selectedId, idleSco)
    }

    val uiState: StateFlow<RecorderUiState> = combine(
        baseFlow,
        RecorderService.state,
        _recordings,
        playerManager.playbackState,
        _lastSavedFileName,
    ) { base, serviceState, recordings, playback, lastSaved ->
        val validSelectedId = base.devices.firstOrNull { it.id == base.selectedId }?.id
            ?: base.devices.firstOrNull()?.id

        RecorderUiState(
            permissionStatus = base.perms,
            availableDevices = base.devices,
            selectedDeviceId = validSelectedId,
            serviceState = serviceState,
            idleScoState = base.idleSco,
            recordings = recordings,
            playbackState = playback,
            lastSavedFileName = lastSaved,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = RecorderUiState(permissionStatus = checkCurrentPermissions()),
    )

    init {
        bluetoothHelper.startMonitoring()
        refreshRecordings()
        observeServiceEvents()
    }

    private fun observeServiceEvents() {
        viewModelScope.launch {
            RecorderService.events.collect { event ->
                when (event) {
                    is RecorderEvent.RecordingSaved -> {
                        _lastSavedFileName.value = event.fileName
                        refreshRecordings()
                        _snackbarMessages.emit(
                            appContext.getString(R.string.msg_recording_saved, event.fileName),
                        )
                    }

                    is RecorderEvent.DisconnectedAndSaved -> {
                        _lastSavedFileName.value = event.fileName
                        refreshDevices()
                        refreshRecordings()
                        _snackbarMessages.emit(
                            appContext.getString(R.string.msg_bt_disconnected_saved, event.fileName),
                        )
                    }

                    is RecorderEvent.Error -> {
                        _snackbarMessages.emit(appContext.getString(event.messageResId))
                    }
                }
            }
        }
    }

    fun refreshPermissionStatus() {
        val status = checkCurrentPermissions()
        _permissionStatus.value = status
        if (status.hasBluetoothConnect) {
            refreshDevices()
        }
    }

    fun requiredRuntimePermissions(): Array<String> {
        val list = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    fun refreshDevices() {
        val devices = bluetoothHelper.refreshDevices()
        val current = _selectedDeviceId.value
        if (current == null || devices.none { it.id == current }) {
            _selectedDeviceId.value = devices.firstOrNull()?.id
        }
    }

    fun selectDevice(device: BtInputDevice) {
        if (RecorderService.state.value.isBusy) return
        _selectedDeviceId.value = device.id
    }

    fun toggleRecording() {
        val current = uiState.value
        if (current.serviceState.isBusy) {
            RecorderService.stopRecording(appContext)
            return
        }

        if (!current.permissionStatus.hasCoreRecordingPermissions) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
            return
        }

        val device = current.selectedDevice
        if (device == null) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_no_device_selected))
            return
        }

        // Stop any active playback before opening HFP/SCO communication mode
        playerManager.stop()
        _lastSavedFileName.value = null
        RecorderService.startRecording(appContext, device)
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            _recordings.value = repository.loadRecordings()
        }
    }

    fun togglePlayback(item: RecordingItem) {
        if (uiState.value.serviceState.isBusy) return
        playerManager.togglePlayback(item)
    }

    fun seekPlayback(positionMillis: Long) {
        playerManager.seekTo(positionMillis)
    }

    fun stopPlayback() {
        playerManager.stop()
    }

    fun buildShareIntent(item: RecordingItem): Intent {
        return repository.buildShareIntent(item)
    }

    fun deleteRecording(item: RecordingItem) {
        if (playerManager.playbackState.value.activeRecordingId == item.id) {
            playerManager.stop()
        }
        viewModelScope.launch {
            val deleted = repository.deleteRecording(item)
            if (deleted) {
                refreshRecordings()
            }
        }
    }

    private fun checkCurrentPermissions(): PermissionStatus {
        val hasRecord = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val hasBtConnect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return PermissionStatus(
            hasRecordAudio = hasRecord,
            hasBluetoothConnect = hasBtConnect,
            hasPostNotifications = hasNotifications,
        )
    }

    override fun onCleared() {
        playerManager.release()
        bluetoothHelper.stopMonitoring()
        super.onCleared()
    }

    private data class Quad<A, B, C, D>(
        val perms: A,
        val devices: B,
        val selectedId: C,
        val idleSco: D,
    )
}
