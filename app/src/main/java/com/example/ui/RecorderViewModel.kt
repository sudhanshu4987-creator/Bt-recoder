package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.AudioPlayerManager
import com.example.audio.BluetoothAudioHelper
import com.example.audio.BtInputDevice
import com.example.audio.MicTestManager
import com.example.audio.MicTestState
import com.example.audio.PairedBtDevice
import com.example.audio.PlaybackState
import com.example.audio.RecordingItem
import com.example.audio.RecordingsRepository
import com.example.audio.ScoConnectionState
import com.example.data.AppLanguage
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.service.RecorderEvent
import com.example.service.RecorderService
import com.example.service.RecorderServiceState
import com.example.service.RecordingPhase
import com.example.service.SystemMicEvent
import com.example.service.SystemMicService
import com.example.service.SystemMicState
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
    val hasCoreSystemMicPermissions: Boolean
        get() = hasBluetoothConnect

    val hasCoreRecordingPermissions: Boolean
        get() = hasRecordAudio && hasBluetoothConnect

    val allRecommendedGranted: Boolean
        get() = hasRecordAudio && hasBluetoothConnect && hasPostNotifications
}

data class MainUiState(
    val preferences: UserPreferences = UserPreferences(),
    val preferencesLoaded: Boolean = false,
    val permissionStatus: PermissionStatus = PermissionStatus(),
    val isBatteryUnrestricted: Boolean = false,
    val connectedDevices: List<BtInputDevice> = emptyList(),
    val pairedDevices: List<PairedBtDevice> = emptyList(),
    val systemMicState: SystemMicState = SystemMicState(),
    val recorderState: RecorderServiceState = RecorderServiceState(),
    val idleScoState: ScoConnectionState = ScoConnectionState.DISCONNECTED,
    val recordings: List<RecordingItem> = emptyList(),
    val playbackState: PlaybackState = PlaybackState(),
    val micTestState: MicTestState = MicTestState(),
) {
    val activeConnectedEarbud: BtInputDevice?
        get() {
            val prefAddr = preferences.preferredEarbudAddress
            val prefName = preferences.preferredEarbudName
            if (!prefAddr.isNullOrBlank()) {
                connectedDevices.firstOrNull {
                    it.address.equals(prefAddr, ignoreCase = true)
                }?.let { return it }
            }
            if (!prefName.isNullOrBlank()) {
                connectedDevices.firstOrNull {
                    it.name.equals(prefName, ignoreCase = true)
                }?.let { return it }
            }
            return connectedDevices.firstOrNull()
        }

    val effectiveScoState: ScoConnectionState
        get() = when {
            systemMicState.isMasterEnabled || systemMicState.scoState != ScoConnectionState.DISCONNECTED ->
                systemMicState.scoState

            recorderState.phase != RecordingPhase.IDLE ->
                recorderState.scoState

            else -> idleScoState
        }

    val isUsingBluetoothMic: Boolean
        get() = systemMicState.usingBluetoothMic ||
            (recorderState.phase == RecordingPhase.RECORDING &&
                recorderState.scoState == ScoConnectionState.CONNECTED)

    val canRecordWav: Boolean
        get() = permissionStatus.hasCoreRecordingPermissions &&
            activeConnectedEarbud != null &&
            recorderState.phase == RecordingPhase.IDLE
}

class RecorderViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = UserPreferencesRepository(appContext)
    private val bluetoothHelper = BluetoothAudioHelper(appContext)
    private val recordingsRepo = RecordingsRepository(appContext)

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val playerManager = AudioPlayerManager(
        context = appContext,
        scope = viewModelScope,
        onError = {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_playback_error))
        },
    )

    private val micTestManager = MicTestManager(
        context = appContext,
        scope = viewModelScope,
        onError = { msg -> _snackbarMessages.tryEmit(msg) },
    )

    private val _permissionStatus = MutableStateFlow(checkCurrentPermissions())
    private val _batteryUnrestricted = MutableStateFlow(checkBatteryUnrestricted())
    private val _recordings = MutableStateFlow<List<RecordingItem>>(emptyList())
    private val _prefsLoaded = MutableStateFlow(false)

    private val hardwareFlow = combine(
        bluetoothHelper.availableDevices,
        bluetoothHelper.pairedDevices,
        bluetoothHelper.scoState,
        _permissionStatus,
        _batteryUnrestricted,
    ) { connected, paired, idleSco, perms, battery ->
        HardwareSlice(connected, paired, idleSco, perms, battery)
    }

    private val servicesFlow = combine(
        SystemMicService.state,
        RecorderService.state,
        _recordings,
        playerManager.playbackState,
        micTestManager.state,
    ) { sysMic, recState, recs, playback, micTest ->
        ServicesSlice(sysMic, recState, recs, playback, micTest)
    }

    val uiState: StateFlow<MainUiState> = combine(
        prefsRepo.preferencesFlow,
        _prefsLoaded,
        hardwareFlow,
        servicesFlow,
    ) { prefs, loaded, hw, svc ->
        MainUiState(
            preferences = prefs,
            preferencesLoaded = loaded,
            permissionStatus = hw.perms,
            isBatteryUnrestricted = hw.batteryUnrestricted,
            connectedDevices = hw.connected,
            pairedDevices = hw.paired,
            systemMicState = svc.sysMic,
            recorderState = svc.recState,
            idleScoState = hw.idleSco,
            recordings = svc.recordings,
            playbackState = svc.playback,
            micTestState = svc.micTest,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = MainUiState(
            permissionStatus = checkCurrentPermissions(),
            isBatteryUnrestricted = checkBatteryUnrestricted(),
        ),
    )

    init {
        bluetoothHelper.startMonitoring()
        refreshRecordings()
        viewModelScope.launch {
            prefsRepo.snapshot()
            _prefsLoaded.value = true
        }
        observeServiceEvents()
    }

    private fun observeServiceEvents() {
        viewModelScope.launch {
            SystemMicService.events.collect { event ->
                when (event) {
                    is SystemMicEvent.Message -> {
                        _snackbarMessages.emit(appContext.getString(event.resId))
                    }
                }
            }
        }
        viewModelScope.launch {
            RecorderService.events.collect { event ->
                when (event) {
                    is RecorderEvent.RecordingSaved -> {
                        refreshRecordings()
                        _snackbarMessages.emit(
                            appContext.getString(R.string.msg_recording_saved, event.fileName),
                        )
                    }

                    is RecorderEvent.DisconnectedAndSaved -> {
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

    fun setMasterMicEnabled(enabled: Boolean) {
        val current = uiState.value
        if (enabled) {
            if (!current.permissionStatus.hasCoreSystemMicPermissions) {
                _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
                return
            }
            if (current.recorderState.isBusy) {
                RecorderService.stopRecording(appContext)
            }
            val targetId = current.activeConnectedEarbud?.id
            SystemMicService.enable(appContext, targetId)
        } else {
            SystemMicService.disable(appContext)
        }
    }

    fun setAutoEnableOnConnect(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoEnableOnConnect(enabled)
            if (enabled) {
                // If earbuds are already connected right now, route immediately
                val connected = uiState.value.activeConnectedEarbud
                if (connected != null && uiState.value.permissionStatus.hasCoreSystemMicPermissions) {
                    SystemMicService.enable(appContext, connected.id)
                }
            }
        }
    }

    fun selectPreferredEarbud(address: String?, name: String?) {
        viewModelScope.launch {
            prefsRepo.setPreferredEarbud(address, name)
            val updatedDevice = bluetoothHelper.findMatchingInputDevice(address, name)
            if (SystemMicService.state.value.isMasterEnabled && updatedDevice != null) {
                SystemMicService.enable(appContext, updatedDevice.id)
            }
        }
    }

    fun setStartOnBoot(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setStartOnBoot(enabled)
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch {
            prefsRepo.setAppLanguage(language)
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            prefsRepo.setOnboardingCompleted(true)
        }
    }

    fun toggleWavRecording() {
        val current = uiState.value
        if (current.recorderState.isBusy) {
            RecorderService.stopRecording(appContext)
            return
        }
        if (!current.permissionStatus.hasCoreRecordingPermissions) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
            return
        }
        val device = current.activeConnectedEarbud
        if (device == null) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_no_device_selected))
            return
        }
        playerManager.stop()
        micTestManager.stopTest()
        if (current.systemMicState.isMasterEnabled) {
            SystemMicService.disable(appContext)
        }
        RecorderService.startRecording(appContext, device)
    }

    fun toggleMicSourceTest() {
        val current = uiState.value
        if (!current.permissionStatus.hasRecordAudio) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
            return
        }
        if (current.recorderState.isBusy) return
        playerManager.stop()

        val usingBt = current.systemMicState.usingBluetoothMic
        val preferredInput = if (usingBt) {
            current.activeConnectedEarbud?.let { bluetoothHelper.findPreferredInputDevice(it) }
        } else {
            null
        }
        micTestManager.startTest(
            isBluetoothRoutingActive = usingBt,
            preferredInput = preferredInput,
        )
    }

    fun stopMicTest() {
        micTestManager.stopTest()
    }

    fun refreshSystemStatus() {
        _permissionStatus.value = checkCurrentPermissions()
        _batteryUnrestricted.value = checkBatteryUnrestricted()
        refreshDevices()
    }

    fun refreshDevices() {
        bluetoothHelper.refreshDevices()
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            _recordings.value = recordingsRepo.loadRecordings()
        }
    }

    fun togglePlayback(item: RecordingItem) {
        if (uiState.value.recorderState.isBusy) return
        micTestManager.stopTest()
        playerManager.togglePlayback(item)
    }

    fun seekPlayback(positionMillis: Long) {
        playerManager.seekTo(positionMillis)
    }

    fun stopPlayback() {
        playerManager.stop()
    }

    fun buildShareIntent(item: RecordingItem): Intent {
        return recordingsRepo.buildShareIntent(item)
    }

    fun deleteRecording(item: RecordingItem) {
        if (playerManager.playbackState.value.activeRecordingId == item.id) {
            playerManager.stop()
        }
        viewModelScope.launch {
            if (recordingsRepo.deleteRecording(item)) {
                refreshRecordings()
            }
        }
    }

    fun requiredRuntimePermissions(): Array<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.toTypedArray()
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

        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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
            hasPostNotifications = hasNotif,
        )
    }

    private fun checkBatteryUnrestricted(): Boolean {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(appContext.packageName)
    }

    override fun onCleared() {
        playerManager.release()
        micTestManager.release()
        bluetoothHelper.stopMonitoring()
        super.onCleared()
    }

    private data class HardwareSlice(
        val connected: List<BtInputDevice>,
        val paired: List<PairedBtDevice>,
        val idleSco: ScoConnectionState,
        val perms: PermissionStatus,
        val batteryUnrestricted: Boolean,
    )

    private data class ServicesSlice(
        val sysMic: SystemMicState,
        val recState: RecorderServiceState,
        val recordings: List<RecordingItem>,
        val playback: PlaybackState,
        val micTest: MicTestState,
    )
}
