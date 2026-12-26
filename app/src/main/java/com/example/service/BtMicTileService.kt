package com.example.service

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.example.R
import com.example.audio.ScoConnectionState

/**
 * Quick Settings Tile letting the user toggle System Bluetooth Mic ON/OFF
 * directly from the notification shade without opening the app.
 */
class BtMicTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (!hasBluetoothPermission()) {
            refreshTile()
            return
        }
        AppShutdownController.clearClosedFlag(applicationContext)
        SystemMicService.toggle(applicationContext)
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val state = SystemMicService.state.value

        tile.icon = Icon.createWithResource(this, R.drawable.ic_mic_tile)
        tile.label = getString(R.string.qs_tile_label)

        if (!hasBluetoothPermission()) {
            tile.state = Tile.STATE_UNAVAILABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(R.string.permissions_denied_snackbar)
            }
            tile.updateTile()
            return
        }

        tile.state = if (state.isMasterEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                state.usingBluetoothMic -> state.activeDeviceName ?: getString(R.string.qs_subtitle_bt)
                state.scoState == ScoConnectionState.CONNECTING -> getString(R.string.qs_subtitle_connecting)
                else -> getString(R.string.qs_subtitle_phone)
            }
        }
        tile.updateTile()
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
