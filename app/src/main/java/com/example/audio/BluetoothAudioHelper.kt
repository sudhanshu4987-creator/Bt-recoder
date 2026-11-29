package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

enum class ScoConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
}

data class BtInputDevice(
    val id: Int,
    val name: String,
    val address: String?,
    val type: Int,
    val deviceInfo: AudioDeviceInfo,
) {
    val isBleHeadset: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            type == AudioDeviceInfo.TYPE_BLE_HEADSET

    val isHearingAid: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            type == AudioDeviceInfo.TYPE_HEARING_AID
}

/**
 * Manages Bluetooth HFP/SCO device discovery, audio routing, and live SCO state monitoring
 * across Android 8.0 (API 26) through Android 15/16.
 */
class BluetoothAudioHelper(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _availableDevices = MutableStateFlow<List<BtInputDevice>>(emptyList())
    val availableDevices: StateFlow<List<BtInputDevice>> = _availableDevices.asStateFlow()

    private val _scoState = MutableStateFlow(ScoConnectionState.DISCONNECTED)
    val scoState: StateFlow<ScoConnectionState> = _scoState.asStateFlow()

    @Volatile
    private var activeDeviceId: Int? = null

    @Volatile
    private var activeDeviceAddress: String? = null

    @Volatile
    private var scoConnectDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL

    @Volatile
    private var isScoSessionActive: Boolean = false

    @Volatile
    private var isMonitoring: Boolean = false

    var onActiveDeviceDisconnected: (() -> Unit)? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val wasActiveRemoved = removedDevices?.any { removed ->
                isBluetoothMicType(removed.type) && (
                    removed.id == activeDeviceId ||
                        (!activeDeviceAddress.isNullOrBlank() &&
                            getSafeAddress(removed) == activeDeviceAddress)
                    )
            } == true

            refreshDevices()

            if (isScoSessionActive && (wasActiveRemoved || _availableDevices.value.isEmpty())) {
                Log.w(TAG, "Active Bluetooth microphone disconnected mid-session")
                _scoState.value = ScoConnectionState.DISCONNECTED
                scoConnectDeferred?.complete(false)
                onActiveDeviceDisconnected?.invoke()
            }
        }
    }

    private val scoStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
            val state = intent.getIntExtra(
                AudioManager.EXTRA_SCO_AUDIO_STATE,
                AudioManager.SCO_AUDIO_STATE_ERROR,
            )
            Log.d(TAG, "ACTION_SCO_AUDIO_STATE_UPDATED: $state")
            when (state) {
                AudioManager.SCO_AUDIO_STATE_CONNECTED -> {
                    _scoState.value = ScoConnectionState.CONNECTED
                    scoConnectDeferred?.complete(true)
                }

                AudioManager.SCO_AUDIO_STATE_CONNECTING -> {
                    _scoState.value = ScoConnectionState.CONNECTING
                }

                AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                AudioManager.SCO_AUDIO_STATE_ERROR,
                -> {
                    val wasConnected = _scoState.value == ScoConnectionState.CONNECTED
                    _scoState.value = ScoConnectionState.DISCONNECTED
                    if (isScoSessionActive && wasConnected) {
                        // On API 31+, BLE headsets may not use legacy SCO broadcasts; only trigger
                        // disconnect if communicationDevice is also gone or on legacy SCO.
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                            !isCurrentCommunicationDeviceBluetooth()
                        ) {
                            onActiveDeviceDisconnected?.invoke()
                        }
                    }
                }
            }
        }
    }

    private var commDeviceListener: Any? = null

    fun startMonitoring() {
        if (isMonitoring) {
            refreshDevices()
            return
        }
        isMonitoring = true
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        ContextCompat.registerReceiver(
            context,
            scoStateReceiver,
            IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                Log.d(TAG, "onCommunicationDeviceChanged: ${device?.productName} (type=${device?.type})")
                if (device != null && isBluetoothMicType(device.type)) {
                    _scoState.value = ScoConnectionState.CONNECTED
                    scoConnectDeferred?.complete(true)
                } else {
                    val wasConnected = _scoState.value == ScoConnectionState.CONNECTED
                    _scoState.value = ScoConnectionState.DISCONNECTED
                    if (isScoSessionActive && wasConnected) {
                        onActiveDeviceDisconnected?.invoke()
                    }
                }
            }
            commDeviceListener = listener
            audioManager.addOnCommunicationDeviceChangedListener(
                ContextCompat.getMainExecutor(context),
                listener,
            )
        }

        refreshDevices()
        syncInitialScoState()
    }

    fun stopMonitoring() {
        if (!isMonitoring) return
        isMonitoring = false
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        runCatching { context.unregisterReceiver(scoStateReceiver) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener)?.let {
                runCatching { audioManager.removeOnCommunicationDeviceChangedListener(it) }
            }
            commDeviceListener = null
        }
    }

    /**
     * Queries available Bluetooth headset/earbuds input devices using:
     * - Android 12+ (API 31+): AudioManager.getAvailableCommunicationDevices() merged with
     *   getDevices(GET_DEVICES_INPUTS)
     * - Android 8-11 (API 26-30): AudioManager.getDevices(GET_DEVICES_INPUTS)
     */
    fun refreshDevices(): List<BtInputDevice> {
        val discovered = linkedMapOf<String, BtInputDevice>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevices = runCatching { audioManager.availableCommunicationDevices }
                .getOrDefault(emptyList())
            commDevices
                .filter { isBluetoothMicType(it.type) }
                .forEach { info ->
                    val btDevice = info.toBtInputDevice()
                    discovered[btDevice.uniqueKey()] = btDevice
                }
        }

        val inputDevices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        inputDevices
            .filter { isBluetoothMicType(it.type) }
            .forEach { info ->
                val btDevice = info.toBtInputDevice()
                val key = btDevice.uniqueKey()
                if (!discovered.containsKey(key)) {
                    discovered[key] = btDevice
                }
            }

        val list = discovered.values.toList()
        _availableDevices.value = list
        return list
    }

    /**
     * Activates MODE_IN_COMMUNICATION and opens the Bluetooth HFP/SCO link for [device].
     * Suspends until the SCO/communication route is connected or [timeoutMs] expires.
     */
    suspend fun activateBluetoothSco(
        device: BtInputDevice,
        timeoutMs: Long = 6000L,
    ): Boolean {
        startMonitoring()

        previousAudioMode = audioManager.mode
        activeDeviceId = device.id
        activeDeviceAddress = device.address
        isScoSessionActive = true
        _scoState.value = ScoConnectionState.CONNECTING

        val deferred = CompletableDeferred<Boolean>()
        scoConnectDeferred = deferred

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

        val routeRequested = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val targetComm = findMatchingCommunicationDevice(device) ?: device.deviceInfo
            val success = runCatching {
                audioManager.setCommunicationDevice(targetComm)
            }.getOrElse { e ->
                Log.e(TAG, "setCommunicationDevice failed", e)
                false
            }
            if (success && isCurrentCommunicationDeviceBluetooth(targetComm.id)) {
                // Give the HFP SCO link a brief settle window when already active
                delay(250L)
                _scoState.value = ScoConnectionState.CONNECTED
                deferred.complete(true)
            }
            success
        } else {
            @Suppress("DEPRECATION")
            if (!audioManager.isBluetoothScoAvailableOffCall) {
                Log.w(TAG, "Bluetooth SCO off-call reported unavailable")
            }
            @Suppress("DEPRECATION")
            audioManager.startBluetoothSco()
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = true
            true
        }

        if (!routeRequested) {
            deactivateBluetoothSco()
            return false
        }

        val connected = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        } ?: false

        if (connected) {
            // Short stabilization window so the earbuds' HFP DSP/ANC pipeline is live
            delay(200L)
            _scoState.value = ScoConnectionState.CONNECTED
            return true
        }

        // On some Android 12+ OEMs, setCommunicationDevice succeeds without firing an extra
        // broadcast if the link was already active — verify communicationDevice directly.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isCurrentCommunicationDeviceBluetooth()) {
            _scoState.value = ScoConnectionState.CONNECTED
            return true
        }

        Log.w(TAG, "Timed out waiting for Bluetooth SCO connected state")
        deactivateBluetoothSco()
        return false
    }

    /**
     * Releases the Bluetooth HFP/SCO route and restores normal audio mode.
     */
    fun deactivateBluetoothSco() {
        isScoSessionActive = false
        scoConnectDeferred?.cancel()
        scoConnectDeferred = null
        activeDeviceId = null
        activeDeviceAddress = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
        }

        runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
        _scoState.value = ScoConnectionState.DISCONNECTED
    }

    /**
     * Resolves the corresponding input AudioDeviceInfo (GET_DEVICES_INPUTS) for
     * AudioRecord.setPreferredDevice().
     */
    fun findPreferredInputDevice(selected: BtInputDevice): AudioDeviceInfo? {
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { isBluetoothMicType(it.type) }

        if (inputs.isEmpty()) return null

        // 1. Exact ID match
        inputs.firstOrNull { it.id == selected.id }?.let { return it }

        // 2. MAC address match (API 28+)
        if (!selected.address.isNullOrBlank()) {
            inputs.firstOrNull { getSafeAddress(it) == selected.address }?.let { return it }
        }

        // 3. Product name + type match
        inputs.firstOrNull {
            it.type == selected.type &&
                it.productName?.toString().equals(selected.name, ignoreCase = true)
        }?.let { return it }

        // 4. First available Bluetooth SCO/BLE input
        return inputs.firstOrNull()
    }

    private fun findMatchingCommunicationDevice(selected: BtInputDevice): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val commDevices = runCatching { audioManager.availableCommunicationDevices }
            .getOrDefault(emptyList())
            .filter { isBluetoothMicType(it.type) }

        return commDevices.firstOrNull { it.id == selected.id }
            ?: selected.address?.takeIf { it.isNotBlank() }?.let { addr ->
                commDevices.firstOrNull { getSafeAddress(it) == addr }
            }
            ?: commDevices.firstOrNull {
                it.productName?.toString().equals(selected.name, ignoreCase = true)
            }
            ?: commDevices.firstOrNull()
    }

    private fun isCurrentCommunicationDeviceBluetooth(expectedId: Int? = null): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val current = runCatching { audioManager.communicationDevice }.getOrNull() ?: return false
        if (!isBluetoothMicType(current.type)) return false
        return expectedId == null || current.id == expectedId
    }

    private fun syncInitialScoState() {
        val connected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            isCurrentCommunicationDeviceBluetooth()
        } else {
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn
        }
        _scoState.value = if (connected) {
            ScoConnectionState.CONNECTED
        } else {
            ScoConnectionState.DISCONNECTED
        }
    }

    private fun isBluetoothMicType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            type == AudioDeviceInfo.TYPE_BLE_HEADSET
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            type == AudioDeviceInfo.TYPE_HEARING_AID
        ) {
            return true
        }
        return false
    }

    private fun AudioDeviceInfo.toBtInputDevice(): BtInputDevice {
        val rawName = productName?.toString()?.trim().orEmpty()
        val displayName = rawName.ifEmpty {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE Headset"
                else -> "Bluetooth Headset"
            }
        }
        return BtInputDevice(
            id = id,
            name = displayName,
            address = getSafeAddress(this),
            type = type,
            deviceInfo = this,
        )
    }

    private fun BtInputDevice.uniqueKey(): String {
        val addr = address?.takeIf { it.isNotBlank() && it != "00:00:00:00:00:00" }
        return if (addr != null) "$type:$addr" else "$type:$name"
    }

    private fun getSafeAddress(info: AudioDeviceInfo): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { info.address }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    companion object {
        private const val TAG = "BluetoothAudioHelper"
    }
}
