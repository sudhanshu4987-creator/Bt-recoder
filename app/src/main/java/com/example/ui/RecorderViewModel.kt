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
import com.example.game.CodecCapabilityReport
import com.example.game.DeviceHealthMonitor
import com.example.game.DeviceHealthSnapshot
import com.example.game.GameCodecCapabilities
import com.example.game.GameMediaRepository
import com.example.game.GamePreset
import com.example.game.GameRecordActivity
import com.example.game.GameRecordConfig
import com.example.game.GameRecordEvent
import com.example.game.GameRecordService
import com.example.game.GameRecordState
import com.example.game.VideoCodecType
import com.example.game.VideoRecordingItem
import com.example.game.VideoResolution
import android.provider.Settings
import com.example.voice.VoskModelManager
import com.example.voice.VoskModelsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class PermissionStatus(
    val hasRecordAudio: Boolean = false,
    val hasBluetoothConnect: Boolean = true,
    val hasPostNotifications: Boolean = true,
    val hasOverlayPermission: Boolean = false,
    val hasCameraPermission: Boolean = false,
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
    val gameRecordState: GameRecordState = GameRecordState(),
    val gameConfig: GameRecordConfig = GameRecordConfig(),
    val codecReport: CodecCapabilityReport = GameCodecCapabilities.evaluate(
        VideoResolution.FHD_1080P,
        60,
        VideoCodecType.H264,
        24,
    ),
    val deviceHealth: DeviceHealthSnapshot = DeviceHealthSnapshot(),
    val videos: List<VideoRecordingItem> = emptyList(),
    val isTrimmingVideo: Boolean = false,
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
                recorderState.scoState == ScoConnectionState.CONNECTED) ||
            (gameRecordState.isActive && gameRecordState.usingBluetoothMic)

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
    private val gameMediaRepo = GameMediaRepository(appContext)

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
    private val _videos = MutableStateFlow<List<VideoRecordingItem>>(emptyList())
    private val _isTrimming = MutableStateFlow(false)
    private val _healthSnapshot = MutableStateFlow(DeviceHealthMonitor.snapshot(appContext))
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

    private val gameSliceFlow = combine(
        GameRecordService.state,
        GameRecordService.config,
        _healthSnapshot,
        _videos,
        _isTrimming,
    ) { gameState, gameConfig, health, videos, trimming ->
        val report = GameCodecCapabilities.evaluate(
            requestedResolution = gameConfig.resolution,
            requestedFps = gameConfig.fps,
            requestedCodec = gameConfig.codec,
            requestedBitrateMbps = gameConfig.bitrateMbps,
        )
        GameSlice(
            gameState = gameState,
            gameConfig = gameConfig,
            codecReport = report,
            health = health,
            videos = videos,
            isTrimming = trimming,
        )
    }

    val uiState: StateFlow<MainUiState> = combine(
        prefsRepo.preferencesFlow,
        _prefsLoaded,
        hardwareFlow,
        servicesFlow,
        combine(voiceSliceFlow, gameSliceFlow) { v, g -> v to g },
    ) { prefs, loaded, hw, svc, vg ->
        val voice = vg.first
        val game = vg.second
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
            gameRecordState = game.gameState,
            gameConfig = game.gameConfig,
            codecReport = game.codecReport,
            deviceHealth = game.health,
            videos = game.videos,
            isTrimmingVideo = game.isTrimming,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = MainUiState(
            permissionStatus = checkCurrentPermissions(),
            isBatteryUnrestricted = checkBatteryUnrestricted(),
            isAccessibilityEnabled = checkAccessibilityEnabled(),
            deviceHealth = DeviceHealthMonitor.snapshot(appContext),
        ),
    )

    init {
        bluetoothHelper.startMonitoring()
        VoskModelManager.refreshStatus(appContext)
        refreshRecordings()
        refreshVideos()
        viewModelScope.launch {
            val loadedPrefs = prefsRepo.snapshot()
            val initialConfig = GameRecordConfig(
                resolution = VideoResolution.fromName(loadedPrefs.gameResolutionName),
                fps = loadedPrefs.gameFps,
                codec = VideoCodecType.fromName(loadedPrefs.gameCodecName),
                bitrateMbps = loadedPrefs.gameBitrateMbps,
                gameAudioVolume = loadedPrefs.gameAudioVolume,
                micVolume = loadedPrefs.gameMicVolume,
                noiseSuppression = loadedPrefs.gameNoiseSuppression,
                micGain = loadedPrefs.gameMicGain,
                pushToTalkEnabled = loadedPrefs.gamePushToTalk,
                floatingBubbleEnabled = loadedPrefs.gameFloatingBubble,
                facecamEnabled = loadedPrefs.gameFacecamEnabled,
                activePresetId = loadedPrefs.activeGamePresetId,
            )
            GameRecordService.updateConfig(appContext, initialConfig)
            micTestManager.updateSettings(
                gain = initialConfig.micGain,
                noiseSuppression = initialConfig.noiseSuppression,
                pushToTalk = initialConfig.pushToTalkEnabled,
            )
            _prefsLoaded.value = true
        }
        startHealthPolling()
        observeServiceEvents()
    }

    private fun startHealthPolling() {
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val p = uiState.value.preferences
                _healthSnapshot.value = DeviceHealthMonitor.snapshot(
                    context = appContext,
                    preferredBtAddress = p.preferredEarbudAddress,
                    preferredBtName = p.preferredEarbudName,
                )
                delay(4000L)
            }
        }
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
            GameRecordService.events.collect { event ->
                when (event) {
                    is GameRecordEvent.MessageRes -> {
                        val msg = if (event.arg != null) {
                            appContext.getString(event.resId, event.arg)
                        } else {
                            appContext.getString(event.resId)
                        }
                        _snackbarMessages.emit(msg)
                    }

                    is GameRecordEvent.VideoSaved -> {
                        refreshVideos()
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

    fun toggleLiveMicMonitor() {
        val current = uiState.value
        if (!current.permissionStatus.hasRecordAudio) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
            return
        }
        playerManager.stop()
        val usingBt = current.systemMicState.usingBluetoothMic
        val preferredInput = if (usingBt) {
            current.activeConnectedEarbud?.let { bluetoothHelper.findPreferredInputDevice(it) }
        } else {
            null
        }
        micTestManager.updateSettings(
            gain = current.gameConfig.micGain,
            noiseSuppression = current.gameConfig.noiseSuppression,
            pushToTalk = current.gameConfig.pushToTalkEnabled,
        )
        micTestManager.toggleLiveMonitor(
            isBluetoothRoutingActive = usingBt,
            preferredInput = preferredInput,
        )
    }

    fun setPttPressed(pressed: Boolean) {
        micTestManager.setPttPressed(pressed)
    }

    // ---- Game Recorder Actions ----

    fun startOrStopGameRecording() {
        val current = uiState.value
        if (current.gameRecordState.isActive) {
            GameRecordService.stopRecording(appContext)
            return
        }
        if (!current.permissionStatus.hasRecordAudio) {
            _snackbarMessages.tryEmit(appContext.getString(R.string.permissions_denied_snackbar))
            return
        }
        val activePresetName = current.preferences.gamePresets
            .firstOrNull { it.id == current.gameConfig.activePresetId }
            ?.gameName
        // Always launch GameRecordActivity so a fresh MediaProjection consent prompt is shown every session
        GameRecordActivity.launch(appContext, presetLabel = activePresetName)
    }

    fun toggleGamePauseResume() {
        GameRecordService.togglePauseResume(appContext)
    }

    fun takeGameScreenshot() {
        GameRecordService.requestScreenshot(appContext)
    }

    fun toggleGameMicMute() {
        GameRecordService.toggleMicMute(appContext)
    }

    fun updateGameConfig(transform: (GameRecordConfig) -> GameRecordConfig) {
        val updated = transform(GameRecordService.config.value)
        GameRecordService.updateConfig(appContext, updated)
        micTestManager.updateSettings(
            gain = updated.micGain,
            noiseSuppression = updated.noiseSuppression,
            pushToTalk = updated.pushToTalkEnabled,
        )
        viewModelScope.launch {
            prefsRepo.saveGameConfig(updated)
        }
    }

    fun applyMaxPreset() {
        val report = GameCodecCapabilities.evaluate(
            requestedResolution = VideoResolution.UHD_4K,
            requestedFps = 120,
            requestedCodec = VideoCodecType.HEVC,
            requestedBitrateMbps = 100,
        )
        updateGameConfig { cfg ->
            cfg.copy(
                resolution = report.maxPresetResolution,
                fps = report.maxPresetFps,
                codec = report.maxPresetCodec,
                bitrateMbps = report.maxPresetBitrateMbps,
                activePresetId = null,
            )
        }
    }

    fun saveGamePreset(gameName: String) {
        val trimmed = gameName.trim().take(28)
        if (trimmed.isEmpty()) return
        val cfg = GameRecordService.config.value
        val newPreset = GamePreset(
            id = UUID.randomUUID().toString(),
            gameName = trimmed,
            resolution = cfg.resolution,
            fps = cfg.fps,
            codec = cfg.codec,
            bitrateMbps = cfg.bitrateMbps,
            gameAudioVolume = cfg.gameAudioVolume,
            micVolume = cfg.micVolume,
            facecamEnabled = cfg.facecamEnabled,
            noiseSuppression = cfg.noiseSuppression,
        )
        viewModelScope.launch {
            val updatedList = (uiState.value.preferences.gamePresets + newPreset).takeLast(12)
            prefsRepo.saveGamePresets(updatedList)
            updateGameConfig { it.copy(activePresetId = newPreset.id) }
        }
    }

    fun applyGamePreset(preset: GamePreset) {
        updateGameConfig { cfg ->
            cfg.copy(
                resolution = preset.resolution,
                fps = preset.fps,
                codec = preset.codec,
                bitrateMbps = preset.bitrateMbps,
                gameAudioVolume = preset.gameAudioVolume,
                micVolume = preset.micVolume,
                facecamEnabled = preset.facecamEnabled,
                noiseSuppression = preset.noiseSuppression,
                activePresetId = preset.id,
            )
        }
    }

    fun deleteGamePreset(presetId: String) {
        viewModelScope.launch {
            val updatedList = uiState.value.preferences.gamePresets.filterNot { it.id == presetId }
            prefsRepo.saveGamePresets(updatedList)
            if (GameRecordService.config.value.activePresetId == presetId) {
                updateGameConfig { it.copy(activePresetId = null) }
            }
        }
    }

    // ---- Video Library Actions ----

    fun refreshVideos() {
        viewModelScope.launch {
            _videos.value = gameMediaRepo.loadVideos()
        }
    }

    fun buildVideoShareIntent(item: VideoRecordingItem): Intent {
        return gameMediaRepo.buildShareIntent(item)
    }

    fun renameVideo(item: VideoRecordingItem, newName: String) {
        viewModelScope.launch {
            val renamed = gameMediaRepo.renameVideo(item, newName)
            if (renamed != null) {
                refreshVideos()
                _snackbarMessages.emit(appContext.getString(R.string.msg_game_renamed, renamed))
            } else {
                _snackbarMessages.emit(appContext.getString(R.string.msg_game_rename_failed))
            }
        }
    }

    fun trimVideo(item: VideoRecordingItem, startMs: Long, endMs: Long) {
        viewModelScope.launch {
            _isTrimming.value = true
            val savedName = gameMediaRepo.trimVideo(item, startMs, endMs)
            _isTrimming.value = false
            if (savedName != null) {
                refreshVideos()
                _snackbarMessages.emit(appContext.getString(R.string.msg_game_trimmed, savedName))
            } else {
                _snackbarMessages.emit(appContext.getString(R.string.msg_game_trim_failed))
            }
        }
    }

    fun deleteVideo(item: VideoRecordingItem) {
        viewModelScope.launch {
            if (gameMediaRepo.deleteVideo(item)) {
                refreshVideos()
            }
        }
    }

    fun refreshSystemStatus() {
        _permissionStatus.value = checkCurrentPermissions()
        _batteryUnrestricted.value = checkBatteryUnrestricted()
        _accessibilityEnabled.value = checkAccessibilityEnabled()
        val p = uiState.value.preferences
        _healthSnapshot.value = DeviceHealthMonitor.snapshot(
            context = appContext,
            preferredBtAddress = p.preferredEarbudAddress,
            preferredBtName = p.preferredEarbudName,
        )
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

        val hasOverlay = Settings.canDrawOverlays(appContext)
        val hasCamera = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED

        return PermissionStatus(
            hasRecordAudio = hasRecord,
            hasBluetoothConnect = hasBtConnect,
            hasPostNotifications = hasNotif,
            hasOverlayPermission = hasOverlay,
            hasCameraPermission = hasCamera,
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

    private data class GameSlice(
        val gameState: GameRecordState,
        val gameConfig: GameRecordConfig,
        val codecReport: CodecCapabilityReport,
        val health: DeviceHealthSnapshot,
        val videos: List<VideoRecordingItem>,
        val isTrimming: Boolean,
    )
}
