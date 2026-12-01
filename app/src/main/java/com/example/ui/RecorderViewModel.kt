package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import com.example.data.TapMarker
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.service.RecorderEvent
import com.example.service.RecorderService
import com.example.service.RecorderServiceState
import com.example.service.RecordingPhase
import com.example.service.SystemMicEvent
import com.example.service.SystemMicService
import com.example.service.SystemMicState
import com.example.service.UnlockMacroAccessibilityService
import com.example.service.VoiceSessionEvent
import com.example.service.VoiceSessionService
import com.example.service.VoiceSessionState
import com.example.voice.VoskModelManager
import com.example.voice.VoskModelsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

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
    val isAccessibilityEnabled: Boolean = false,
    val connectedDevices: List<BtInputDevice> = emptyList(),
    val pairedDevices: List<PairedBtDevice> = emptyList(),
    val systemMicState: SystemMicState = SystemMicState(),
    val recorderState: RecorderServiceState = RecorderServiceState(),
    val voiceSessionState: VoiceSessionState = VoiceSessionState(),
    val voskModelsState: VoskModelsState = VoskModelsState(),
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
    private val _accessibilityEnabled = MutableStateFlow(checkAccessibilityEnabled())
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

    private val voiceSliceFlow = combine(
        VoiceSessionService.state,
        VoskModelManager.state,
        _accessibilityEnabled,
        UnlockMacroAccessibilityService.isServiceRunning,
    ) { voiceSession, voskModels, a11ySetting, a11yRunning ->
        VoiceSlice(
            voiceSession = voiceSession,
            voskModels = voskModels,
            isAccessibilityEnabled = a11ySetting || a11yRunning,
        )
    }

    val uiState: StateFlow<MainUiState> = combine(
        prefsRepo.preferencesFlow,
        _prefsLoaded,
        hardwareFlow,
        servicesFlow,
        voiceSliceFlow,
    ) { prefs, loaded, hw, svc, voice ->
        MainUiState(
            preferences = prefs,
            preferencesLoaded = loaded,
            permissionStatus = hw.perms,
            isBatteryUnrestricted = hw.batteryUnrestricted,
            isAccessibilityEnabled = voice.isAccessibilityEnabled,
            connectedDevices = hw.connected,
            pairedDevices = hw.paired,
            systemMicState = svc.sysMic,
            recorderState = svc.recState,
            voiceSessionState = voice.voiceSession,
            voskModelsState = voice.voskModels,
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
            isAccessibilityEnabled = checkAccessibilityEnabled(),
        ),
    )

    init {
        bluetoothHelper.startMonitoring()
        VoskModelManager.refreshStatus(appContext)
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
            VoiceSessionService.events.collect { event ->
                when (event) {
                    is VoiceSessionEvent.Message -> {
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

    // ---- Feature 1: Offline Vosk Connect Voice Commands ----

    fun setVoiceCommandsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setVoiceCommandsEnabled(enabled)
            if (!enabled) {
                VoiceSessionService.stopSessionManual(appContext)
            } else {
                val models = VoskModelManager.refreshStatus(appContext)
                if (!models.anyInstalled && !models.isDownloading) {
                    VoskModelManager.ensureModelsReady(appContext)
                }
            }
        }
    }

    fun downloadVoskModels() {
        viewModelScope.launch {
            VoskModelManager.ensureModelsReady(appContext)
        }
    }

    fun setVoiceSessionDurationSec(seconds: Int) {
        viewModelScope.launch {
            prefsRepo.setVoiceSessionDurationSec(seconds)
        }
    }

    fun setCmdUnlockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setCmdUnlockEnabled(enabled)
        }
    }

    fun setCmdDataEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setCmdDataEnabled(enabled)
        }
    }

    fun setAllowUnlockByVoice(allowed: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAllowUnlockByVoice(allowed)
        }
    }

    fun startVoiceSessionNow() {
        val current = uiState.value
        if (!current.permissionStatus.hasCoreRecordingPermissions) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
            return
        }
        if (current.recorderState.isBusy) {
            RecorderService.stopRecording(appContext)
        }
        val models = VoskModelManager.refreshStatus(appContext)
        if (!models.anyInstalled) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_voice_no_models))
            if (!models.isDownloading) {
                downloadVoskModels()
            }
            return
        }
        val prefs = current.preferences
        val unlockEligible = prefs.cmdUnlockEnabled && prefs.allowUnlockByVoice
        val dataEligible = prefs.cmdDataEnabled
        if (!unlockEligible && !dataEligible) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_voice_no_commands_enabled))
            return
        }
        playerManager.stop()
        micTestManager.stopTest()
        VoiceSessionService.tryStartSession(appContext, manualTest = true)
    }

    fun stopVoiceSessionNow() {
        VoiceSessionService.stopSessionManual(appContext)
    }

    // ---- Feature 2: Unlock Macro Editor ----

    fun saveUnlockScreenshot(uri: Uri) {
        viewModelScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val destFile = File(appContext.filesDir, "unlock_macro_screenshot.jpg")
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                        }
                    } ?: return@runCatching null
                    destFile.absolutePath
                }.getOrNull()
            }
            if (savedPath != null) {
                prefsRepo.setUnlockScreenshotPath(savedPath)
            }
        }
    }

    fun addUnlockMarker(xFraction: Float, yFraction: Float) {
        viewModelScope.launch {
            val current = uiState.value.preferences.unlockMarkers
            if (current.size >= UserPreferencesRepository.MAX_UNLOCK_MARKERS) return@launch
            val updated = current + TapMarker(
                id = UUID.randomUUID().toString(),
                xFraction = xFraction.coerceIn(0.02f, 0.98f),
                yFraction = yFraction.coerceIn(0.02f, 0.98f),
            )
            prefsRepo.setUnlockMarkers(updated)
        }
    }

    fun updateUnlockMarkerPosition(id: String, xFraction: Float, yFraction: Float) {
        viewModelScope.launch {
            val updated = uiState.value.preferences.unlockMarkers.map { marker ->
                if (marker.id == id) {
                    marker.copy(
                        xFraction = xFraction.coerceIn(0.02f, 0.98f),
                        yFraction = yFraction.coerceIn(0.02f, 0.98f),
                    )
                } else {
                    marker
                }
            }
            prefsRepo.setUnlockMarkers(updated)
        }
    }

    fun deleteUnlockMarker(id: String) {
        viewModelScope.launch {
            val updated = uiState.value.preferences.unlockMarkers.filterNot { it.id == id }
            prefsRepo.setUnlockMarkers(updated)
        }
    }

    fun moveUnlockMarker(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val current = uiState.value.preferences.unlockMarkers.toMutableList()
            if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
                return@launch
            }
            val item = current.removeAt(fromIndex)
            current.add(toIndex, item)
            prefsRepo.setUnlockMarkers(current)
        }
    }

    fun clearUnlockMarkers() {
        viewModelScope.launch {
            prefsRepo.setUnlockMarkers(emptyList())
        }
    }

    fun setUnlockTapDelayMs(delayMs: Int) {
        viewModelScope.launch {
            prefsRepo.setUnlockTapDelayMs(delayMs)
        }
    }

    fun setUnlockWakeAndSwipeFirst(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setUnlockWakeAndSwipeFirst(enabled)
        }
    }

    fun testUnlockMacro() {
        val prefs = uiState.value.preferences
        if (prefs.unlockMarkers.isEmpty()) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_macro_no_markers))
            return
        }
        val started = UnlockMacroAccessibilityService.runUnlockMacro(
            markers = prefs.unlockMarkers,
            tapDelayMs = prefs.unlockTapDelayMs,
            wakeAndSwipeFirst = prefs.unlockWakeAndSwipeFirst,
            onComplete = { success ->
                if (success) {
                    _snackbarMessages.tryEmit(appContext.getString(R.string.msg_macro_done))
                }
            },
        )
        if (!started) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_accessibility_required))
        } else {
            _snackbarMessages.tryEmit(appContext.getString(R.string.msg_macro_running))
        }
    }

    // ---- Secondary WAV Record Tab & Mic Test ----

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
        VoiceSessionService.stopSessionManual(appContext)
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
        _accessibilityEnabled.value = checkAccessibilityEnabled()
        VoskModelManager.refreshStatus(appContext)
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

    private fun checkAccessibilityEnabled(): Boolean {
        return UnlockMacroAccessibilityService.isAccessibilityEnabled(appContext)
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

    private data class VoiceSlice(
        val voiceSession: VoiceSessionState,
        val voskModels: VoskModelsState,
        val isAccessibilityEnabled: Boolean,
    )
}
