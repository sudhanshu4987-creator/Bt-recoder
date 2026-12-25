package com.example.game

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.example.R

/**
 * Translucent permission prompt Activity that requests a fresh MediaProjection consent token
 * for every new game recording session (required by Android 14+ and user privacy policy).
 */
class GameRecordActivity : ComponentActivity() {

    private var requestedPresetLabel: String? = null

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            GameRecordService.startRecording(
                context = applicationContext,
                resultCode = result.resultCode,
                resultData = data,
                presetLabel = requestedPresetLabel,
            )
        } else {
            GameRecordService.emitMessage(R.string.msg_game_projection_denied)
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedPresetLabel = intent?.getStringExtra(EXTRA_PRESET_LABEL)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (projectionManager == null) {
            GameRecordService.emitMessage(R.string.msg_game_start_failed)
            finish()
            return
        }

        runCatching {
            projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
        }.onFailure {
            GameRecordService.emitMessage(R.string.msg_game_start_failed)
            finish()
        }
    }

    companion object {
        const val EXTRA_PRESET_LABEL = "extra_preset_label"

        fun launch(context: Context, presetLabel: String? = null) {
            val intent = Intent(context, GameRecordActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (!presetLabel.isNullOrBlank()) {
                    putExtra(EXTRA_PRESET_LABEL, presetLabel)
                }
            }
            context.startActivity(intent)
        }
    }
}
