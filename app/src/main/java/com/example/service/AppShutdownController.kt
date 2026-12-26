package com.example.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.example.game.GameRecordService

/**
 * Coordinates clean, full app shutdown (from floating bubble ✕ button, drag-to-close target,
 * or swiping the app away from Recent Apps via onTaskRemoved).
 *
 * Uses synchronous SharedPreferences.commit() so the closed-by-user state is guaranteed persisted
 * before Android tears down the process, preventing BluetoothAutoReceiver or boot receivers from
 * restarting any service until the user explicitly opens the app or taps a Quick Settings tile.
 */
object AppShutdownController {

    private const val TAG = "AppShutdownController"
    private const val PREFS_NAME = "bt_mic_shutdown_state"
    private const val KEY_CLOSED_BY_USER = "closed_by_user"

    const val ACTION_SHUTDOWN_ALL = "com.example.action.SHUTDOWN_ALL"
    const val EXTRA_FROM_SHUTDOWN = "extra_from_shutdown"

    fun isClosedByUser(context: Context): Boolean {
        return runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CLOSED_BY_USER, false)
        }.getOrDefault(false)
    }

    fun setClosedByUser(context: Context, closed: Boolean) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CLOSED_BY_USER, closed)
                .commit()
        }
    }

    fun clearClosedFlag(context: Context) {
        if (isClosedByUser(context)) {
            Log.i(TAG, "Clearing closed-by-user flag (user opened app or tapped Quick Settings tile)")
            setClosedByUser(context, false)
        }
    }

    /**
     * Immediately turns off Bluetooth SCO/HFP routing and restores AudioManager.MODE_NORMAL.
     */
    fun releaseScoAndRestoreNormal(context: Context) {
        runCatching {
            val am = context.applicationContext
                .getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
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

    /**
     * Cancels all notifications posted by this app (including foreground service notifications
     * and background voice prompts).
     */
    fun cancelAllNotifications(context: Context) {
        runCatching {
            val nm = context.applicationContext
                .getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancelAll()
        }
    }

    /**
     * Marks the app as closed by user and instructs every foreground service other than [excluding]
     * to save any active recording, remove overlays, release mic/SCO, clear notifications, and stop.
     */
    fun shutdownOtherServices(context: Context, excluding: String) {
        val appContext = context.applicationContext
        setClosedByUser(appContext, true)

        if (excluding != SERVICE_GAME) {
            dispatchShutdownIntent(appContext, GameRecordService::class.java)
        }
        if (excluding != SERVICE_RECORDER) {
            dispatchShutdownIntent(appContext, RecorderService::class.java)
        }
        if (excluding != SERVICE_VOICE) {
            dispatchShutdownIntent(appContext, VoiceSessionService::class.java)
        }
        if (excluding != SERVICE_SYSTEM_MIC) {
            dispatchShutdownIntent(appContext, SystemMicService::class.java)
        }
    }

    private fun dispatchShutdownIntent(context: Context, serviceClass: Class<*>) {
        runCatching {
            val intent = Intent(context, serviceClass).apply {
                action = ACTION_SHUTDOWN_ALL
                putExtra(EXTRA_FROM_SHUTDOWN, true)
            }
            context.startService(intent)
        }
    }

    const val SERVICE_GAME = "game"
    const val SERVICE_RECORDER = "recorder"
    const val SERVICE_VOICE = "voice"
    const val SERVICE_SYSTEM_MIC = "system_mic"
}
