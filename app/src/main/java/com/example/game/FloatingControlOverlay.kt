package com.example.game

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import java.util.Locale
import kotlin.math.abs

/**
 * Real SYSTEM_ALERT_WINDOW draggable floating control bubble:
 * - Collapsed: compact dark neon-green pill showing live timer & recording status dot.
 * - Expanded: Start/Stop, Pause/Resume, Mic ON/OFF, Screenshot, and Collapse buttons.
 * - Smoothly snaps to nearest left/right screen edge after dragging.
 * - Smoothly fades to low alpha (0.40f) after 3 seconds of idle.
 */
class FloatingControlOverlay(
    private val context: Context,
    private val onStartOrStop: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onToggleMic: () -> Unit,
    private val onScreenshot: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var collapsedPill: LinearLayout? = null
    private var expandedPanel: LinearLayout? = null
    private var statusDot: View? = null
    private var timerText: TextView? = null
    private var btnStartStop: ImageButton? = null
    private var btnPause: ImageButton? = null
    private var btnMic: ImageButton? = null
    private var expanded = false
    private var isShown = false
    private var isRecordingNow = false
    private var isPausedNow = false
    private var isMicMutedNow = false

    private val idleFadeRunnable = Runnable {
        if (!expanded) {
            rootView?.animate()?.alpha(IDLE_ALPHA)?.setDuration(280L)?.start()
        }
    }

    fun show(): Boolean {
        if (isShown) return true
        if (!Settings.canDrawOverlays(context)) return false

        val density = context.resources.displayMetrics.density
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (12 * density).toInt()
            y = (context.resources.displayMetrics.heightPixels * 0.28f).toInt()
        }
        params = lp

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(Color.parseColor("#E6101518"))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#FF00E676"))
            }
            setPadding(
                (10 * density).toInt(),
                (6 * density).toInt(),
                (10 * density).toInt(),
                (6 * density).toInt(),
            )
            elevation = 8 * density
        }

        // Status dot
        val dot = View(context).apply {
            val size = (9 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (7 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF00E676"))
            }
        }
        statusDot = dot

        // Timer text
        val tv = TextView(context).apply {
            text = "00:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, (4 * density).toInt(), 0)
        }
        timerText = tv

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(dot)
            addView(tv)
        }
        collapsedPill = pill

        // Expanded action buttons
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((6 * density).toInt(), 0, 0, 0)
        }

        val startStopBtn = makeActionIcon(
            resId = R.drawable.ic_game_record_tile,
            tintHex = "#FFFF4D5A",
            contentDesc = "Start or Stop",
            density = density,
        ) {
            wakeFromIdle()
            onStartOrStop()
            collapse()
        }
        btnStartStop = startStopBtn

        val pauseBtn = makeActionIcon(
            resId = android.R.drawable.ic_media_pause,
            tintHex = "#FFFFFFFF",
            contentDesc = "Pause or Resume",
            density = density,
        ) {
            wakeFromIdle()
            onTogglePause()
        }
        btnPause = pauseBtn

        val micBtn = makeActionIcon(
            resId = R.drawable.ic_mic_tile,
            tintHex = "#FF00E676",
            contentDesc = "Toggle Mic",
            density = density,
        ) {
            wakeFromIdle()
            onToggleMic()
        }
        btnMic = micBtn

        val shotBtn = makeActionIcon(
            resId = android.R.drawable.ic_menu_camera,
            tintHex = "#FF64D2FF",
            contentDesc = "Screenshot",
            density = density,
        ) {
            wakeFromIdle()
            onScreenshot()
            collapse()
        }

        val closeBtn = makeActionIcon(
            resId = android.R.drawable.ic_menu_close_clear_cancel,
            tintHex = "#FF9CA3AF",
            contentDesc = "Collapse",
            density = density,
        ) {
            collapse()
        }

        actions.addView(startStopBtn)
        actions.addView(pauseBtn)
        actions.addView(micBtn)
        actions.addView(shotBtn)
        actions.addView(closeBtn)
        expandedPanel = actions

        container.addView(pill)
        container.addView(actions)
        attachDragAndTapListener(container, lp)

        return runCatching {
            windowManager.addView(container, lp)
            rootView = container
            isShown = true
            updateAppearance()
            scheduleIdleFade()
            true
        }.getOrDefault(false)
    }

    fun updateState(state: GameRecordState) {
        handler.post {
            if (!isShown) return@post
            isRecordingNow = state.phase == GamePhase.RECORDING || state.phase == GamePhase.PREPARING
            isPausedNow = state.phase == GamePhase.PAUSED
            isMicMutedNow = state.micMuted
            timerText?.text = formatElapsed(state.elapsedMillis)
            updateAppearance()
        }
    }

    fun hide() {
        handler.removeCallbacks(idleFadeRunnable)
        val v = rootView ?: return
        runCatching { windowManager.removeView(v) }
        rootView = null
        params = null
        isShown = false
        expanded = false
    }

    private fun updateAppearance() {
        val dotDrawable = statusDot?.background as? GradientDrawable
        when {
            isRecordingNow -> dotDrawable?.setColor(Color.parseColor("#FFFF4D5A"))
            isPausedNow -> dotDrawable?.setColor(Color.parseColor("#FFFFB020"))
            else -> dotDrawable?.setColor(Color.parseColor("#FF00E676"))
        }

        btnStartStop?.setColorFilter(
            if (isRecordingNow || isPausedNow) Color.parseColor("#FFFF4D5A") else Color.parseColor("#FF00E676"),
        )
        btnPause?.setImageResource(
            if (isPausedNow) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
        )
        btnMic?.setColorFilter(
            if (isMicMutedNow) Color.parseColor("#FFFF4D5A") else Color.parseColor("#FF00E676"),
        )
    }

    private fun expand() {
        expanded = true
        wakeFromIdle()
        expandedPanel?.visibility = View.VISIBLE
        snapToEdgeIfOutOfBounds()
    }

    private fun collapse() {
        expanded = false
        expandedPanel?.visibility = View.GONE
        snapToEdge()
        scheduleIdleFade()
    }

    private fun wakeFromIdle() {
        handler.removeCallbacks(idleFadeRunnable)
        rootView?.animate()?.alpha(1.0f)?.setDuration(140L)?.start()
        scheduleIdleFade()
    }

    private fun scheduleIdleFade() {
        handler.removeCallbacks(idleFadeRunnable)
        if (!expanded) {
            handler.postDelayed(idleFadeRunnable, IDLE_FADE_DELAY_MS)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapListener(view: View, lp: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    wakeFromIdle()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                    }
                    lp.x = initialX + dx
                    lp.y = initialY + dy
                    runCatching { windowManager.updateViewLayout(view, lp) }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (expanded) collapse() else expand()
                    } else {
                        snapToEdge()
                        scheduleIdleFade()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun snapToEdgeIfOutOfBounds() {
        val v = rootView ?: return
        val lp = params ?: return
        val screenW = context.resources.displayMetrics.widthPixels
        val margin = (8 * context.resources.displayMetrics.density).toInt()
        if (lp.x < margin) lp.x = margin
        if (lp.x + v.width > screenW - margin) {
            lp.x = (screenW - v.width - margin).coerceAtLeast(margin)
        }
        runCatching { windowManager.updateViewLayout(v, lp) }
    }

    private fun snapToEdge() {
        val v = rootView ?: return
        val lp = params ?: return
        val dm = context.resources.displayMetrics
        val margin = (10 * dm.density).toInt()
        val viewWidth = v.width.coerceAtLeast((88 * dm.density).toInt())
        val centerX = lp.x + viewWidth / 2
        val targetX = if (centerX < dm.widthPixels / 2) {
            margin
        } else {
            (dm.widthPixels - viewWidth - margin).coerceAtLeast(margin)
        }

        val startX = lp.x
        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(v, lp) }
            }
            start()
        }
    }

    private fun makeActionIcon(
        resId: Int,
        tintHex: String,
        contentDesc: String,
        density: Float,
        onClick: () -> Unit,
    ): ImageButton {
        val size = (38 * density).toInt()
        return ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = (2 * density).toInt()
            }
            setImageResource(resId)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.parseColor(tintHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#22FFFFFF"))
            }
            contentDescription = contentDesc
            setOnClickListener { onClick() }
        }
    }

    private fun formatElapsed(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", min, sec)
    }

    companion object {
        private const val IDLE_FADE_DELAY_MS = 3000L
        private const val IDLE_ALPHA = 0.40f
    }
}
