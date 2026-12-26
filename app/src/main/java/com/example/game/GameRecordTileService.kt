package com.example.game

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R

/**
 * Quick Settings Tile for one-tap Game Recording Start/Stop.
 * Starting launches GameRecordActivity so Android always collects fresh MediaProjection consent.
 */
class GameRecordTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        com.example.service.AppShutdownController.clearClosedFlag(applicationContext)
        val state = GameRecordService.state.value
        if (state.isActive) {
            GameRecordService.stopRecording(applicationContext)
        } else {
            val startIntent = android.content.Intent(this, GameRecordActivity::class.java).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(GameRecordActivity.EXTRA_AUTO_START, false)
                putExtra(GameRecordActivity.EXTRA_MINIMIZE_APP, false)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = android.app.PendingIntent.getActivity(
                    this,
                    4301,
                    startIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(startIntent)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val state = GameRecordService.state.value

        tile.icon = Icon.createWithResource(this, R.drawable.ic_game_record_tile)
        tile.label = getString(R.string.qs_game_tile_label)
        tile.state = if (state.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (state.phase) {
                GamePhase.RECORDING, GamePhase.PREPARING -> getString(R.string.qs_game_subtitle_recording)
                GamePhase.PAUSED -> getString(R.string.qs_game_subtitle_paused)
                GamePhase.IDLE, GamePhase.SAVING -> getString(R.string.qs_game_subtitle_idle)
            }
        }
        tile.updateTile()
    }
}
