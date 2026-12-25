package com.example.game

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import androidx.core.content.ContextCompat

/**
 * Queries real device storage, battery %, charging status, temperature/thermal state,
 * and connected Bluetooth headset battery level (via BluetoothDevice.getBatteryLevel when supported).
 */
object DeviceHealthMonitor {

    fun snapshot(
        context: Context,
        preferredBtAddress: String? = null,
        preferredBtName: String? = null,
    ): DeviceHealthSnapshot {
        val (freeBytes, totalBytes) = readStorageBytes()
        val (batteryPct, isCharging, tempC) = readBatteryStats(context)
        val thermalStatus = readThermalStatus(context)
        val btBattery = readBluetoothBatteryPercent(context, preferredBtAddress, preferredBtName)

        return DeviceHealthSnapshot(
            freeStorageBytes = freeBytes,
            totalStorageBytes = totalBytes,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            batteryTempCelsius = tempC,
            thermalStatus = thermalStatus,
            btBatteryPercent = btBattery,
        )
    }

    private fun readStorageBytes(): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val free = stat.availableBytes
            val total = stat.totalBytes
            free to total
        }.getOrDefault(0L to 0L)
    }

    private fun readBatteryStats(context: Context): Triple<Int, Boolean, Float> {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return Triple(100, false, 0f)

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100

        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val rawTemp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val tempC = rawTemp / 10f
        return Triple(pct, charging, tempC)
    }

    private fun readThermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 0
            pm.currentThermalStatus
        }.getOrDefault(0)
    }

    private fun readBluetoothBatteryPercent(
        context: Context,
        preferredAddress: String?,
        preferredName: String?,
    ): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return null
        val bonded = runCatching { bm.adapter?.bondedDevices }.getOrNull().orEmpty()
        if (bonded.isEmpty()) return null

        val target: BluetoothDevice? = when {
            !preferredAddress.isNullOrBlank() -> bonded.firstOrNull {
                it.address.equals(preferredAddress, ignoreCase = true)
            }
            !preferredName.isNullOrBlank() -> bonded.firstOrNull {
                runCatching { it.name }.getOrNull().equals(preferredName, ignoreCase = true)
            }
            else -> null
        }

        val candidates = if (target != null) listOf(target) else bonded.toList()
        for (dev in candidates) {
            val connected = runCatching {
                val method = dev.javaClass.getMethod("isConnected")
                method.invoke(dev) as? Boolean ?: false
            }.getOrDefault(false)
            if (target == null && !connected) continue

            val level = runCatching {
                val method = dev.javaClass.getMethod("getBatteryLevel")
                (method.invoke(dev) as? Int) ?: -1
            }.getOrDefault(-1)

            if (level in 0..100) {
                return level
            }
        }
        return null
    }
}
