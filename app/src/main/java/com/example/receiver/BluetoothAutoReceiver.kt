package com.example.receiver

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.UserPreferencesRepository
import com.example.service.AppShutdownController
import com.example.service.SystemMicService
import com.example.service.VoiceSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Lightweight manifest-registered standby receiver for Bluetooth ACL connect/disconnect
 * and optional boot start.
 *
 * - On earbud disconnect: stops voice listening immediately, releases SCO, sets MODE_NORMAL,
 *   and stops foreground services so zero battery is used while earbuds are disconnected.
 * - On earbud reconnect: resumes Bluetooth Mic routing (if master switch or auto-enable is ON)
 *   and starts one fresh Connect Voice Session (if Voice Commands is ON).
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
                        if (AppShutdownController.isClosedByUser(appContext)) {
                            Log.i(TAG, "Ignoring ACL_CONNECTED because app was closed by user")
                            return@launch
                        }
                        val device = extractBluetoothDevice(intent)
                        val address = safeAddress(device)
                        val name = safeName(appContext, device)

                        val matchesPref = matchesPreferred(
                            address,
                            name,
                            prefs.preferredEarbudAddress,
                            prefs.preferredEarbudName,
                        )
                        if (!matchesPref) return@launch

                        val wantMicResume = prefs.autoEnableOnConnect ||
                            prefs.resumeMicOnReconnect ||
                            prefs.masterMicEnabled
                        val wantVoiceSession = prefs.voiceCommandsEnabled

                        if (wantVoiceSession) {
                            VoiceSessionService.resetForNewConnect()
                        }

                        if (wantMicResume || wantVoiceSession) {
                            Log.i(
                                TAG,
                                "Preferred earbuds ACL connected ($name) -> micResume=$wantMicResume, voiceSession=$wantVoiceSession",
                            )
                            SystemMicService.notifyAutoConnected(appContext, address, name)
                        }
                    }

                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val device = extractBluetoothDevice(intent)
                        val address = safeAddress(device)
                        val name = safeName(appContext, device)
                        val currentMicState = SystemMicService.state.value

                        val matchesActive = currentMicState.activeDeviceAddress != null &&
                            currentMicState.activeDeviceAddress.equals(address, ignoreCase = true)
                        val matchesPref = matchesPreferred(
                            address,
                            name,
                            prefs.preferredEarbudAddress,
                            prefs.preferredEarbudName,
                        )

                        if (matchesActive || matchesPref) {
                            Log.i(TAG, "Earbuds ACL disconnected ($name) -> stopping voice session & releasing SCO")
                            VoiceSessionService.stopForDisconnect(appContext)

                            if (currentMicState.isMasterEnabled ||
                                prefs.masterMicEnabled ||
                                prefs.autoEnableOnConnect
                            ) {
                                SystemMicService.notifyAutoDisconnected(appContext)
                            } else {
                                // Ensure audio mode is normal even if service wasn't running
                                releaseScoAndRestoreNormal(appContext)
                            }
                        }
                    }

                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    -> {
                        if (AppShutdownController.isClosedByUser(appContext)) {
                            Log.i(TAG, "Ignoring boot/replace broadcast because app was closed by user")
                            return@launch
                        }
                        if (prefs.startOnBoot &&
                            (prefs.autoEnableOnConnect || prefs.masterMicEnabled || prefs.resumeMicOnReconnect)
                        ) {
                            Log.i(TAG, "Boot completed -> checking connected earbuds")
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

    private fun releaseScoAndRestoreNormal(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
            }
            am.mode = AudioManager.MODE_NORMAL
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
