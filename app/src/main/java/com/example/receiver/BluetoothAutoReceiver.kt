package com.example.receiver

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.UserPreferencesRepository
import com.example.service.SystemMicService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Listens for Bluetooth ACL connect/disconnect events to auto-enable/disable Bluetooth Mic
 * routing when the user's preferred earbuds connect or disconnect, plus optional start-on-boot.
 */
class BluetoothAutoReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = UserPreferencesRepository(appContext)
                val prefs = repo.snapshot()

                when (action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        if (!prefs.autoEnableOnConnect) return@launch
                        val device = extractBluetoothDevice(intent)
                        val address = safeAddress(device)
                        val name = safeName(appContext, device)

                        if (matchesPreferred(address, name, prefs.preferredEarbudAddress, prefs.preferredEarbudName)) {
                            Log.i(TAG, "Preferred earbuds ACL connected ($name) -> enabling SystemMicService")
                            SystemMicService.notifyAutoConnected(appContext, address, name)
                        }
                    }

                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val device = extractBluetoothDevice(intent)
                        val address = safeAddress(device)
                        val name = safeName(appContext, device)
                        val currentState = SystemMicService.state.value

                        val matchesActive = currentState.activeDeviceAddress != null &&
                            currentState.activeDeviceAddress.equals(address, ignoreCase = true)
                        val matchesPref = matchesPreferred(
                            address,
                            name,
                            prefs.preferredEarbudAddress,
                            prefs.preferredEarbudName,
                        )

                        if (currentState.isMasterEnabled && (matchesActive || matchesPref)) {
                            Log.i(TAG, "Earbuds ACL disconnected ($name) -> returning to phone mic")
                            SystemMicService.notifyAutoDisconnected(appContext)
                        }
                    }

                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    -> {
                        if (prefs.startOnBoot && (prefs.autoEnableOnConnect || prefs.masterMicEnabled)) {
                            Log.i(TAG, "Boot completed -> starting SystemMicService standby")
                            SystemMicService.startStandby(appContext)
                        }
                    }

                    else -> Unit
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling broadcast $action", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun matchesPreferred(
        eventAddress: String?,
        eventName: String?,
        preferredAddress: String?,
        preferredName: String?,
    ): Boolean {
        if (preferredAddress.isNullOrBlank() && preferredName.isNullOrBlank()) return true
        if (!preferredAddress.isNullOrBlank() &&
            !eventAddress.isNullOrBlank() &&
            preferredAddress.equals(eventAddress, ignoreCase = true)
        ) {
            return true
        }
        if (!preferredName.isNullOrBlank() &&
            !eventName.isNullOrBlank() &&
            preferredName.equals(eventName, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private fun safeAddress(device: BluetoothDevice?): String? {
        return runCatching { device?.address }.getOrNull()
    }

    private fun safeName(context: Context, device: BluetoothDevice?): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return runCatching { device?.name }.getOrNull()
    }

    companion object {
        private const val TAG = "BluetoothAutoReceiver"
    }
}
