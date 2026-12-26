package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.game.GameRecordService
import com.example.service.AppShutdownController
import com.example.service.VoiceSessionService
import com.example.ui.BtMicRecorderApp
import com.example.ui.theme.BtMicRecorderTheme

class MainActivity : ComponentActivity() {

    private var openVoiceTabSignal by mutableStateOf(0)
    private var openLibraryTabSignal by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppShutdownController.clearClosedFlag(applicationContext)
        handleNavigationExtras(intent)
        enableEdgeToEdge()
        setContent {
            BtMicRecorderTheme {
                BtMicRecorderApp(
                    openVoiceTabSignal = openVoiceTabSignal,
                    openLibraryTabSignal = openLibraryTabSignal,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppShutdownController.clearClosedFlag(applicationContext)
        handleNavigationExtras(intent)
    }

    private fun handleNavigationExtras(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(VoiceSessionService.EXTRA_OPEN_VOICE_TAB, false)) {
            openVoiceTabSignal += 1
        }
        if (intent.getBooleanExtra(GameRecordService.EXTRA_OPEN_LIBRARY_TAB, false)) {
            openLibraryTabSignal += 1
        }
    }
}
