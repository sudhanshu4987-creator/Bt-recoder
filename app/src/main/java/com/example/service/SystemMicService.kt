package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.BluetoothAudioHelper
import com.example.audio.BtInputDevice
import com.example.audio.ScoConnectionState
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SystemMicState(
    val isMasterEnabled: Boolean = false,
    val scoState: ScoConnectionState = ScoConnectionState.DISCONNECTED,
    val activeDeviceName: String? = null,
    val activeDeviceAddress: String? = null,
    val isWaitingForReconnect: Boolean = false,
) {
    val usingBluetoothMic: Boolean
        get() = isMasterEnabled && scoState == ScoConnectionState.CONNECTED
}

sealed interface SystemMicEvent {
    data class Message(val resId: Int) : SystemMicEvent
}

/**
 * Foreground service (foregroundServiceType="connectedDevice") for System Mic Mode and
 * safe Android 14+ Connect Voice Session handoff.
 *
 * Keeps the Bluetooth HFP/SCO communication route open via AudioManager.setCommunicationDevice()
 * (Android 12+) or startBluetoothSco() (API 26–30) with MODE_IN_COMMUNICATION so other apps
 * (CapCut, WhatsApp, screen recorders, voice recorders) capture audio from the Bluetooth earbuds.
 *
 * IMPORTANT: This service intentionally does NOT open or hold an AudioRecord instance so external
 * apps can capture the microphone without hardware/focus conflict.
 *
 * On earbud disconnect: stops voice listening, releases SCO, restores MODE_NORMAL, and shuts down
 * the foreground service cleanly so only the lightweight manifest BluetoothAutoReceiver stays idle.
 */
class SystemMicService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var bluetoothHelper: BluetoothAudioHelper
    private lateinit var preferencesRepo: UserPreferencesRepository
    private lateinit var notificationManager: NotificationManager

    private var routingJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        bluetoothHelper = BluetoothAudioHelper(applicationContext)
        preferencesRepo = UserPreferencesRepository(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
        setupHardwareCallbacks()
        bluetoothHelper.startMonitoring()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_ENABLE

        // Promote to foreground promptly on any startForegroundService entry
        if (action != ACTION_DISABLE &&
            action != ACTION_AUTO_DEVICE_DISCONNECTED &&
            action != AppShutdownController.ACTION_SHUTDOWN_ALL
        ) {
            promoteToForeground(
                title = getString(R.string.sysmic_notif_title_connecting),
                body = getString(R.string.sco_status_connecting),
                isCurrentlyOn = true,
            )
        }

        when (action) {
            ACTION_ENABLE -> {
                AppShutdownController.clearClosedFlag(applicationContext)
                val explicitId = intent?.getIntExtra(EXTRA_DEVICE_ID, -1) ?: -1
                enableSystemMic(explicitDeviceId = explicitId.takeIf { it != -1 }, persistMasterOn = true)
            }

            ACTION_DISABLE -> {
                disableSystemMic(persistMasterOff = true)
            }

            ACTION_TOGGLE -> {
                if (_state.value.isMasterEnabled) {
                    disableSystemMic(persistMasterOff = true)
                } else {
                    AppShutdownController.clearClosedFlag(applicationContext)
                    enableSystemMic(explicitDeviceId = null, persistMasterOn = true)
                }
            }

            ACTION_AUTO_DEVICE_CONNECTED -> {
                if (AppShutdownController.isClosedByUser(applicationContext)) {
                    Log.i(TAG, "Ignoring auto ACL connect because user closed the app")
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                val addr = intent?.getStringExtra(EXTRA_DEVICE_ADDRESS)
                val name = intent?.getStringExtra(EXTRA_DEVICE_NAME)
                handleAutoDeviceConnected(addr, name)
            }

            ACTION_AUTO_DEVICE_DISCONNECTED -> {
                handleUnexpectedDisconnect()
            }

            ACTION_START_STANDBY -> {
                if (AppShutdownController.isClosedByUser(applicationContext)) {
                    Log.i(TAG, "Ignoring boot/standby start because user closed the app")
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                handleBootOrStandbyStart()
            }

            AppShutdownController.ACTION_SHUTDOWN_ALL -> {
                val fromOther = intent?.getBooleanExtra(AppShutdownController.EXTRA_FROM_SHUTDOWN, false) == true
                performFullShutdown(fromOtherService = fromOther)
            }

            else -> Unit
        }

        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "App swiped from Recents -> shutting down SystemMicService and all services")
        performFullShutdown(fromOtherService = false)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        routingJob?.cancel()
        bluetoothHelper.onActiveDeviceDisconnected = null
        bluetoothHelper.onBluetoothDeviceAdded = null
        bluetoothHelper.deactivateBluetoothSco()
        bluetoothHelper.stopMonitoring()
        _state.value = SystemMicState()
        requestTileRefresh()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun setupHardwareCallbacks() {
        bluetoothHelper.onActiveDeviceDisconnected = {
            if (_state.value.isMasterEnabled || _state.value.scoState != ScoConnectionState.DISCONNECTED) {
                Log.i(TAG, "Earbuds disconnected -> stopping voice session, releasing SCO, returning to phone mic")
                handleUnexpectedDisconnect()
            }
        }

        bluetoothHelper.onBluetoothDeviceAdded = { addedDevice ->
            serviceScope.launch {
                if (AppShutdownController.isClosedByUser(applicationContext)) return@launch
                val prefs = preferencesRepo.snapshot()
                val matchesPref = matchesPreferred(addedDevice, prefs.preferredEarbudAddress, prefs.preferredEarbudName)
                val shouldResumeMic = matchesPref && (prefs.autoEnableOnConnect || prefs.resumeMicOnReconnect)
                if (shouldResumeMic) {
                    Log.i(TAG, "Preferred earbuds reconnected (${addedDevice.name}) -> resuming SCO")
                    delay(450L)
                    if (!AppShutdownController.isClosedByUser(applicationContext)) {
                        enableSystemMic(explicitDeviceId = addedDevice.id, persistMasterOn = true)
                    }
                }
            }
        }
    }

    private fun enableSystemMic(
        explicitDeviceId: Int?,
        persistMasterOn: Boolean,
    ) {
        routingJob?.cancel()
        routingJob = serviceScope.launch {
            if (persistMasterOn) {
                preferencesRepo.setMasterMicEnabled(true)
                preferencesRepo.setResumeMicOnReconnect(true)
            }

            val prefs = preferencesRepo.snapshot()
            val devices = bluetoothHelper.refreshDevices()
            val targetDevice = when {
                explicitDeviceId != null -> devices.firstOrNull { it.id == explicitDeviceId }
                else -> bluetoothHelper.findMatchingInputDevice(
                    preferredAddress = prefs.preferredEarbudAddress,
                    preferredName = prefs.preferredEarbudName,
                )
            }

            if (targetDevice == null) {
                bluetoothHelper.deactivateBluetoothSco()
                preferencesRepo.setMasterMicEnabled(false)
                _state.value = SystemMicState(
                    isMasterEnabled = false,
                    scoState = ScoConnectionState.DISCONNECTED,
                    isWaitingForReconnect = prefs.autoEnableOnConnect,
                )
                _events.tryEmit(SystemMicEvent.Message(R.string.msg_no_device_selected))
                requestTileRefresh()
                stopForegroundAndSelf()
                return@launch
            }

            _state.value = SystemMicState(
                isMasterEnabled = true,
                scoState = ScoConnectionState.CONNECTING,
                activeDeviceName = targetDevice.name,
                activeDeviceAddress = targetDevice.address,
                isWaitingForReconnect = false,
            )
            promoteToForeground(
                title = getString(R.string.sysmic_notif_title_connecting),
                body = targetDevice.name,
                isCurrentlyOn = true,
            )
            requestTileRefresh()

            val connected = bluetoothHelper.activateBluetoothSco(targetDevice, timeoutMs = 6000L)
            if (connected) {
                _state.value = SystemMicState(
                    isMasterEnabled = true,
                    scoState = ScoConnectionState.CONNECTED,
                    activeDeviceName = targetDevice.name,
                    activeDeviceAddress = targetDevice.address,
                    isWaitingForReconnect = false,
                )
                promoteToForeground(
                    title = getString(R.string.sysmic_notif_title_on, targetDevice.name),
                    body = getString(R.string.sysmic_notif_body_on),
                    isCurrentlyOn = true,
                )
            } else {
                preferencesRepo.setMasterMicEnabled(false)
                _state.value = SystemMicState(
                    isMasterEnabled = false,
                    scoState = ScoConnectionState.DISCONNECTED,
                )
                _events.tryEmit(SystemMicEvent.Message(R.string.msg_sco_timeout))
                stopForegroundAndSelf()
            }
            requestTileRefresh()
        }
    }

    private fun disableSystemMic(persistMasterOff: Boolean) {
        routingJob?.cancel()
        routingJob = serviceScope.launch {
            bluetoothHelper.deactivateBluetoothSco()

            if (persistMasterOff) {
                preferencesRepo.setMasterMicEnabled(false)
                preferencesRepo.setResumeMicOnReconnect(false)
            }

            _state.value = SystemMicState(
                isMasterEnabled = false,
                scoState = ScoConnectionState.DISCONNECTED,
                activeDeviceName = null,
                activeDeviceAddress = null,
                isWaitingForReconnect = false,
            )
            requestTileRefresh()
            stopForegroundAndSelf()
        }
    }

    private fun performFullShutdown(fromOtherService: Boolean) {
        AppShutdownController.setClosedByUser(applicationContext, true)
        routingJob?.cancel()
        if (!fromOtherService) {
            AppShutdownController.shutdownOtherServices(
                applicationContext,
                excluding = AppShutdownController.SERVICE_SYSTEM_MIC,
            )
        }
        val wavBusy = RecorderService.state.value.isBusy
        val gameBusy = com.example.game.GameRecordService.state.value.isActive
        if (!wavBusy && !gameBusy) {
            bluetoothHelper.deactivateBluetoothSco()
            AppShutdownController.releaseScoAndRestoreNormal(applicationContext)
        }
        _state.value = SystemMicState(
            isMasterEnabled = false,
            scoState = ScoConnectionState.DISCONNECTED,
            activeDeviceName = null,
            activeDeviceAddress = null,
            isWaitingForReconnect = false,
        )
        requestTileRefresh()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!wavBusy && !gameBusy) {
            AppShutdownController.cancelAllNotifications(applicationContext)
        }
        stopSelf()
    }

    /**
     * Triggered from BluetoothAutoReceiver on ACL_CONNECTED.
     * 1. Resumes Bluetooth Mic SCO routing if auto-enable or master switch was ON.
     * 2. Starts a single short Connect Voice Session if Voice Commands is ON (handling Android 14+
     *    background microphone FGS restrictions safely with a fallback prompt notification).
     */
    private fun handleAutoDeviceConnected(address: String?, name: String?) {
        routingJob?.cancel()
        routingJob = serviceScope.launch {
            val prefs = preferencesRepo.snapshot()
            val wantMicRouting = prefs.autoEnableOnConnect || prefs.resumeMicOnReconnect || prefs.masterMicEnabled
            val wantVoiceSession = prefs.voiceCommandsEnabled

            if (!wantMicRouting && !wantVoiceSession) {
                if (!_state.value.isMasterEnabled) stopForegroundAndSelf()
                return@launch
            }

            // Wait briefly for Android's AudioManager to register the HFP profile after ACL connect
            var matched: BtInputDevice? = null
            repeat(8) {
                matched = bluetoothHelper.findMatchingInputDevice(
                    preferredAddress = prefs.preferredEarbudAddress ?: address,
                    preferredName = prefs.preferredEarbudName ?: name,
                )
                if (matched != null) return@repeat
                delay(450L)
            }

            val device = matched
            if (device == null || !matchesPreferred(device, prefs.preferredEarbudAddress, prefs.preferredEarbudName)) {
                if (!_state.value.isMasterEnabled) {
                    stopForegroundAndSelf()
                }
                return@launch
            }

            if (wantMicRouting) {
                _state.value = SystemMicState(
                    isMasterEnabled = true,
                    scoState = ScoConnectionState.CONNECTING,
                    activeDeviceName = device.name,
                    activeDeviceAddress = device.address,
                    isWaitingForReconnect = false,
                )
                promoteToForeground(
                    title = getString(R.string.sysmic_notif_title_connecting),
                    body = device.name,
                    isCurrentlyOn = true,
                )
                requestTileRefresh()

                val scoConnected = bluetoothHelper.activateBluetoothSco(device, timeoutMs = 6000L)
                if (scoConnected) {
                    preferencesRepo.setMasterMicEnabled(true)
                    preferencesRepo.setResumeMicOnReconnect(true)
                    _state.value = SystemMicState(
                        isMasterEnabled = true,
                        scoState = ScoConnectionState.CONNECTED,
                        activeDeviceName = device.name,
                        activeDeviceAddress = device.address,
                        isWaitingForReconnect = false,
                    )
                    promoteToForeground(
                        title = getString(R.string.sysmic_notif_title_on, device.name),
                        body = getString(R.string.sysmic_notif_body_on),
                        isCurrentlyOn = true,
                    )
                } else {
                    preferencesRepo.setMasterMicEnabled(false)
                    _state.value = SystemMicState(
                        isMasterEnabled = false,
                        scoState = ScoConnectionState.DISCONNECTED,
                    )
                }
                requestTileRefresh()
            }

            if (wantVoiceSession) {
                // Attempt to launch Connect Voice Session from this connectedDevice FGS.
                // VoiceSessionService safely catches Android 14+ FGS blocks and posts a tap-to-listen notification.
                VoiceSessionService.tryStartSession(applicationContext, manualTest = false)
            }

            // If System Mic routing wasn't requested (user only wanted Voice Commands), stop this
            // connectedDevice service cleanly so zero extra foreground services remain after handoff.
            if (!wantMicRouting || !_state.value.isMasterEnabled) {
                delay(400L)
                if (!_state.value.isMasterEnabled) {
                    stopForegroundAndSelf()
                }
            }
        }
    }

    /**
     * Feature 3: On earbud disconnect:
     * - Immediately stop any active voice listening session.
     * - Release SCO and set audio mode back to MODE_NORMAL (phone mic).
     * - Shut down this foreground service so zero background battery is consumed while disconnected;
     *   the lightweight manifest BluetoothAutoReceiver remains as standby for reconnect.
     */
    private fun handleUnexpectedDisconnect() {
        routingJob?.cancel()
        routingJob = serviceScope.launch {
            VoiceSessionService.stopForDisconnect(applicationContext)
            bluetoothHelper.deactivateBluetoothSco()

            val prefs = preferencesRepo.snapshot()
            val shouldResumeLater = _state.value.isMasterEnabled ||
                prefs.masterMicEnabled ||
                prefs.autoEnableOnConnect

            preferencesRepo.setResumeMicOnReconnect(shouldResumeLater)
            preferencesRepo.setMasterMicEnabled(false)

            _state.value = SystemMicState(
                isMasterEnabled = false,
                scoState = ScoConnectionState.DISCONNECTED,
                activeDeviceName = null,
                activeDeviceAddress = null,
                isWaitingForReconnect = shouldResumeLater,
            )
            requestTileRefresh()
            stopForegroundAndSelf()
        }
    }

    private fun handleBootOrStandbyStart() {
        routingJob?.cancel()
        routingJob = serviceScope.launch {
            val prefs = preferencesRepo.snapshot()
            val device = bluetoothHelper.findMatchingInputDevice(
                preferredAddress = prefs.preferredEarbudAddress,
                preferredName = prefs.preferredEarbudName,
            )
            if (device != null && (prefs.masterMicEnabled || prefs.autoEnableOnConnect || prefs.resumeMicOnReconnect)) {
                enableSystemMic(explicitDeviceId = device.id, persistMasterOn = true)
            } else {
                // No earbuds connected right now: exit cleanly so only BluetoothAutoReceiver waits in standby
                _state.value = SystemMicState(
                    isMasterEnabled = false,
                    scoState = ScoConnectionState.DISCONNECTED,
                    isWaitingForReconnect = prefs.autoEnableOnConnect || prefs.resumeMicOnReconnect,
                )
                requestTileRefresh()
                stopForegroundAndSelf()
            }
        }
    }

    private fun matchesPreferred(
        device: BtInputDevice,
        preferredAddress: String?,
        preferredName: String?,
    ): Boolean {
        if (preferredAddress.isNullOrBlank() && preferredName.isNullOrBlank()) return true
        if (!preferredAddress.isNullOrBlank() &&
            device.address.equals(preferredAddress, ignoreCase = true)
        ) {
            return true
        }
        if (!preferredName.isNullOrBlank() &&
            device.name.equals(preferredName, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    private fun promoteToForeground(
        title: String,
        body: String,
        isCurrentlyOn: Boolean,
    ) {
        val notification = buildNotification(title, body, isCurrentlyOn)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to promote SystemMicService to foreground", e)
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(
        title: String,
        body: String,
        isCurrentlyOn: Boolean,
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleIntent = Intent(this, SystemMicService::class.java).apply {
            action = if (isCurrentlyOn) ACTION_DISABLE else ACTION_ENABLE
        }
        val togglePending = PendingIntent.getService(
            this,
            11,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val actionLabel = if (isCurrentlyOn) {
            getString(R.string.sysmic_action_turn_off)
        } else {
            getString(R.string.sysmic_action_turn_on)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(isCurrentlyOn)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPending)
            .addAction(R.drawable.ic_mic_tile, actionLabel, togglePending)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.sysmic_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.sysmic_channel_desc)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                applicationContext,
                ComponentName(applicationContext, BtMicTileService::class.java),
            )
        }
    }

    companion object {
        private const val TAG = "SystemMicService"
        private const val CHANNEL_ID = "bt_system_mic_channel"
        private const val NOTIFICATION_ID = 4201

        const val ACTION_ENABLE = "com.example.action.SYSTEM_MIC_ENABLE"
        const val ACTION_DISABLE = "com.example.action.SYSTEM_MIC_DISABLE"
        const val ACTION_TOGGLE = "com.example.action.SYSTEM_MIC_TOGGLE"
        const val ACTION_AUTO_DEVICE_CONNECTED = "com.example.action.AUTO_DEVICE_CONNECTED"
        const val ACTION_AUTO_DEVICE_DISCONNECTED = "com.example.action.AUTO_DEVICE_DISCONNECTED"
        const val ACTION_START_STANDBY = "com.example.action.SYSTEM_MIC_STANDBY"

        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_ADDRESS = "extra_device_address"
        const val EXTRA_DEVICE_NAME = "extra_device_name"

        private val _state = MutableStateFlow(SystemMicState())
        val state: StateFlow<SystemMicState> = _state.asStateFlow()

        private val _events = MutableSharedFlow<SystemMicEvent>(extraBufferCapacity = 8)
        val events: SharedFlow<SystemMicEvent> = _events.asSharedFlow()

        fun enable(context: Context, deviceId: Int? = null) {
            val intent = Intent(context, SystemMicService::class.java).apply {
                action = ACTION_ENABLE
                if (deviceId != null) putExtra(EXTRA_DEVICE_ID, deviceId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun disable(context: Context) {
            val intent = Intent(context, SystemMicService::class.java).apply {
                action = ACTION_DISABLE
            }
            runCatching { context.startService(intent) }
        }

        fun toggle(context: Context) {
            if (_state.value.isMasterEnabled) {
                disable(context)
            } else {
                enable(context)
            }
        }

        fun notifyAutoConnected(context: Context, address: String?, name: String?) {
            val intent = Intent(context, SystemMicService::class.java).apply {
                action = ACTION_AUTO_DEVICE_CONNECTED
                putExtra(EXTRA_DEVICE_ADDRESS, address)
                putExtra(EXTRA_DEVICE_NAME, name)
            }
            val started = runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
            if (!started) {
                Log.w(TAG, "Unable to start SystemMicService from background on ACL_CONNECTED")
            }
        }

        fun notifyAutoDisconnected(context: Context) {
            val intent = Intent(context, SystemMicService::class.java).apply {
                action = ACTION_AUTO_DEVICE_DISCONNECTED
            }
            runCatching { context.startService(intent) }
        }

        fun startStandby(context: Context) {
            val intent = Intent(context, SystemMicService::class.java).apply {
                action = ACTION_START_STANDBY
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }
}
