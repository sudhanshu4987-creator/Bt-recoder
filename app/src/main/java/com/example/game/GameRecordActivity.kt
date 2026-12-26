package com.example.game

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.example.R

/**
 * Translucent permission prompt Activity that handles:
 * 1. Fresh single-use MediaProjection consent (arm-only with app minimize on START,
 *    or auto-start when tapping Record on the floating button after previous consent was consumed).
 * 2. On-demand Camera permission prompt when tapping Facecam ON from the floating menu.
 */
class GameRecordActivity : ComponentActivity() {

    private var requestedPresetLabel: String? = null
    private var autoStartAfterConsent: Boolean = false
    private var minimizeOnSuccess: Boolean = true
    private var requestCameraOnly: Boolean = false

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            if (autoStartAfterConsent) {
                GameRecordService.startRecording(
                    context = applicationContext,
                    resultCode = result.resultCode,
                    resultData = data,
                    presetLabel = requestedPresetLabel,
                )
            } else {
                GameRecordService.armFloatingControl(
                    context = applicationContext,
                    resultCode = result.resultCode,
                    resultData = data,
                    presetLabel = requestedPresetLabel,
                )
            }
            if (minimizeOnSuccess) {
                minimizeAppToHome()
            }
        } else {
            GameRecordService.emitMessage(R.string.msg_game_projection_denied)
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            GameRecordService.enableFacecamAfterPermission(applicationContext)
        } else {
            GameRecordService.emitMessage(R.string.game_camera_perm_denied)
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedPresetLabel = intent?.getStringExtra(EXTRA_PRESET_LABEL)
        autoStartAfterConsent = intent?.getBooleanExtra(EXTRA_AUTO_START, false) ?: false
        minimizeOnSuccess = intent?.getBooleanExtra(EXTRA_MINIMIZE_APP, !autoStartAfterConsent) ?: !autoStartAfterConsent
        requestCameraOnly = intent?.getBooleanExtra(EXTRA_CAMERA_ONLY, false) ?: false

        if (requestCameraOnly) {
            runCatching {
                cameraLauncher.launch(Manifest.permission.CAMERA)
            }.onFailure {
                finish()
            }
            return
        }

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

    private fun minimizeAppToHome() {
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
        }
    }

    companion object {
        const val EXTRA_PRESET_LABEL = "extra_preset_label"
        const val EXTRA_AUTO_START = "extra_auto_start"
        const val EXTRA_MINIMIZE_APP = "extra_minimize_app"
        const val EXTRA_CAMERA_ONLY = "extra_camera_only"

        fun launch(
            context: Context,
            presetLabel: String? = null,
            autoStart: Boolean = false,
            minimizeApp: Boolean = !autoStart,
        ) {
            val intent = Intent(context, GameRecordActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_AUTO_START, autoStart)
                putExtra(EXTRA_MINIMIZE_APP, minimizeApp)
                if (!presetLabel.isNullOrBlank()) {
                    putExtra(EXTRA_PRESET_LABEL, presetLabel)
                }
            }
            context.startActivity(intent)
        }

        fun launchForCameraPermission(context: Context) {
            val intent = Intent(context, GameRecordActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_CAMERA_ONLY, true)
            }
            context.startActivity(intent)
        }
    }
}
