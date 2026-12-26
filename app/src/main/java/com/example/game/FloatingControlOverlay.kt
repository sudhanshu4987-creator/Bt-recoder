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
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Real SYSTEM_ALERT_WINDOW draggable floating control bubble:
 * - Collapsed: compact dark neon-green pill showing live timer & status dot.
 * - Expanded: Record Start/Stop, Pause/Resume, Mic ON/OFF, Screenshot, and ✕ Close All button.
 * - While dragging, displays a circular ✕ target at the bottom center of the screen;
 *   dropping the bubble onto that target invokes [onCloseAll].
 * - Smoothly snaps to nearest left/right screen edge after dragging.
 * - Smoothly fades to low alpha (0.40f) after 3 seconds of idle.
 */
class FloatingControlOverlay(
    private val context: Context,
    private val onStartOrStop: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onToggleMic: () -> Unit,
    private val onScreenshot: () -> Unit,
    private val onCloseAll: () -> Unit,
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
    private var dismissTargetView: FrameLayout? = null
    private var dismissTargetBg: GradientDrawable? = null
    private var isDismissTargetShown = false
    private var isHoveringDismissTarget = false

    private var expanded = false
    private var isShown = false
    private var isClosing = false
    private var isRecordingNow = false
    private var isPausedNow = false
    private var isMicActiveNow = false

    private val idleFadeRunnable = Runnable {
        if (!expanded && isShown) {
            rootView?.animate()?.alpha(IDLE_ALPHA)?.setDuration(280L)?.start()
        }
    }

    fun show(): Boolean {
        if (isShown) return true
        if (!Settings.canDrawOverlays(context)) return false
        isClosing = false

        val density = context.resources.displayMetrics.density
        val type = overlayWindowType()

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
            background = buildPillBackground(density, danger = false)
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

        // Expanded action buttons: Record Start/Stop, Pause/Resume, Mic ON/OFF, Screenshot, ✕ Close All
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((6 * density).toInt(), 0, 0, 0)
        }

        val startStopBtn = makeActionIcon(
            resId = R.drawable.ic_game_record_tile,
            tintHex = "#FF00E676",
            bgHex = "#22FFFFFF",
            contentDesc = "Record Start or Stop",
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
            bgHex = "#22FFFFFF",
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
            bgHex = "#22FFFFFF",
            contentDesc = "Toggle Mic ON/OFF",
            density = density,
        ) {
            wakeFromIdle()
            onToggleMic()
        }
        btnMic = micBtn

        val shotBtn = makeActionIcon(
            resId = android.R.drawable.ic_menu_camera,
            tintHex = "#FF64D2FF",
            bgHex = "#22FFFFFF",
            contentDesc = "Screenshot",
            density = density,
        ) {
            wakeFromIdle()
            onScreenshot()
            collapse()
        }

        val closeAllBtn = makeActionIcon(
            resId = android.R.drawable.ic_menu_close_clear_cancel,
            tintHex = "#FFFF4D5A",
            bgHex = "#33FF4D5A",
            contentDesc = "Close bubble and stop all services",
            density = density,
        ) {
            triggerCloseAll()
        }

        actions.addView(startStopBtn)
        actions.addView(pauseBtn)
        actions.addView(micBtn)
        actions.addView(shotBtn)
        actions.addView(closeAllBtn)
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

    fun updateState(state: GameRecordState, systemMicOn: Boolean = false) {
        handler.post {
            if (!isShown) return@post
            isRecordingNow = state.phase == GamePhase.RECORDING || state.phase == GamePhase.PREPARING
            isPausedNow = state.phase == GamePhase.PAUSED
            isMicActiveNow = if (state.isActive) !state.micMuted else systemMicOn
            timerText?.text = formatElapsed(state.elapsedMillis)
            updateAppearance()
        }
    }

    fun hide() {
        handler.removeCallbacks(idleFadeRunnable)
        hideDismissTarget(immediate = true)
        val v = rootView
        rootView = null
        params = null
        isShown = false
        expanded = false
        isHoveringDismissTarget = false
        if (v != null) {
            runCatching { v.animate().cancel() }
            runCatching { windowManager.removeView(v) }
        }
    }

    private fun triggerCloseAll() {
        if (isClosing) return
        isClosing = true
        hide()
        onCloseAll()
    }

    private fun updateAppearance() {
        val dotDrawable = statusDot?.background as? GradientDrawable
        when {
            isRecordingNow -> dotDrawable?.setColor(Color.parseColor("#FFFF4D5A"))
            isPausedNow -> dotDrawable?.setColor(Color.parseColor("#FFFFB020"))
            isMicActiveNow -> dotDrawable?.setColor(Color.parseColor("#FF00E676"))
            else -> dotDrawable?.setColor(Color.parseColor("#FF9CA3AF"))
        }

        btnStartStop?.setColorFilter(
            if (isRecordingNow || isPausedNow) Color.parseColor("#FFFF4D5A") else Color.parseColor("#FF00E676"),
        )
        btnPause?.visibility = if (isRecordingNow || isPausedNow) View.VISIBLE else View.GONE
        btnPause?.setImageResource(
            if (isPausedNow) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
        )
        btnMic?.setColorFilter(
            if (isMicActiveNow) Color.parseColor("#FF00E676") else Color.parseColor("#FFFF4D5A"),
        )
    }

    private fun expand() {
        expanded = true
        wakeFromIdle()
        updateAppearance()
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
        if (!expanded && isShown) {
            handler.postDelayed(idleFadeRunnable, IDLE_FADE_DELAY_MS)
        }
    }

    private fun showDismissTarget() {
        if (isDismissTargetShown) return
        if (!Settings.canDrawOverlays(context)) return

        val density = context.resources.displayMetrics.density
        val sizePx = (DISMISS_TARGET_SIZE_DP * density).toInt()
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#D9181C20"))
            setStroke((2 * density).toInt().coerceAtLeast(2), Color.parseColor("#FFFF4D5A"))
        }
        dismissTargetBg = bg

        val icon = ImageView(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val target = FrameLayout(context).apply {
            background = bg
            elevation = 10 * density
            alpha = 0f
            scaleX = 0.72f
            scaleY = 0.72f
            addView(
                icon,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        val lp = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (DISMISS_TARGET_BOTTOM_MARGIN_DP * density).toInt()
        }

        val added = runCatching {
            windowManager.addView(target, lp)
            true
        }.getOrDefault(false)

        if (added) {
            dismissTargetView = target
            isDismissTargetShown = true
            isHoveringDismissTarget = false
            target.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(160L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun updateDismissHover(hovering: Boolean, bubbleView: View) {
        if (hovering == isHoveringDismissTarget) return
        isHoveringDismissTarget = hovering
        val density = context.resources.displayMetrics.density

        if (hovering) {
            bubbleView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            dismissTargetBg?.setColor(Color.parseColor("#F0FF4D5A"))
            dismissTargetView?.animate()?.scaleX(1.22f)?.scaleY(1.22f)?.setDuration(120L)?.start()
            rootView?.background = buildPillBackground(density, danger = true)
        } else {
            dismissTargetBg?.setColor(Color.parseColor("#D9181C20"))
            dismissTargetView?.animate()?.scaleX(1.0f)?.scaleY(1.0f)?.setDuration(120L)?.start()
            rootView?.background = buildPillBackground(density, danger = false)
        }
    }

    private fun hideDismissTarget(immediate: Boolean = false) {
        val target = dismissTargetView ?: return
        dismissTargetView = null
        dismissTargetBg = null
        isDismissTargetShown = false
        isHoveringDismissTarget = false
        val density = context.resources.displayMetrics.density
        rootView?.background = buildPillBackground(density, danger = false)

        if (immediate) {
            runCatching { target.animate().cancel() }
            runCatching { windowManager.removeView(target) }
        } else {
            target.animate()
                .alpha(0f)
                .scaleX(0.7f)
                .scaleY(0.7f)
                .setDuration(140L)
                .withEndAction {
                    runCatching { windowManager.removeView(target) }
                }
                .start()
        }
    }

    private fun isInsideDismissZone(rawX: Float, rawY: Float, bubbleView: View, lp: WindowManager.LayoutParams): Boolean {
        val dm = context.resources.displayMetrics
        val density = dm.density
        val targetCenterX = dm.widthPixels / 2f
        val targetCenterY = dm.heightPixels - ((DISMISS_TARGET_BOTTOM_MARGIN_DP + DISMISS_TARGET_SIZE_DP / 2f) * density)
        val hitRadius = DISMISS_HIT_RADIUS_DP * density

        val touchDist = hypot(rawX - targetCenterX, rawY - targetCenterY)
        val bubbleCenterX = lp.x + bubbleView.width / 2f
        val bubbleCenterY = lp.y + bubbleView.height / 2f
        val bubbleDist = hypot(bubbleCenterX - targetCenterX, bubbleCenterY - targetCenterY)
        return touchDist <= hitRadius || bubbleDist <= hitRadius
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
                        if (!moved) {
                            moved = true
                            showDismissTarget()
                        }
                    }
                    lp.x = initialX + dx
                    lp.y = initialY + dy
                    runCatching { windowManager.updateViewLayout(view, lp) }
                    if (moved) {
                        val hovering = isInsideDismissZone(event.rawX, event.rawY, view, lp)
                        updateDismissHover(hovering, view)
                    }
                    true
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                -> {
                    if (!moved) {
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            if (expanded) collapse() else expand()
                        }
                    } else {
                        val shouldClose = event.actionMasked == MotionEvent.ACTION_UP &&
                            isInsideDismissZone(event.rawX, event.rawY, view, lp)
                        if (shouldClose) {
                            triggerCloseAll()
                        } else {
                            hideDismissTarget()
                            snapToEdge()
                            scheduleIdleFade()
                        }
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
                if (!isShown) return@addUpdateListener
                lp.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(v, lp) }
            }
            start()
        }
    }

    private fun buildPillBackground(density: Float, danger: Boolean): GradientDrawable {
        val strokeHex = if (danger) "#FFFF4D5A" else "#FF00E676"
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.parseColor("#E6101518"))
            setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeActionIcon(
        resId: Int,
        tintHex: String,
        bgHex: String,
        contentDesc: String,
        density: Float,
        onClick: () -> Unit,
    ): ImageButton {
        val size = (40 * density).toInt()
        return ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = (3 * density).toInt()
            }
            setImageResource(resId)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.parseColor(tintHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(bgHex))
            }
            contentDescription = contentDesc
            setOnClickListener { onClick() }
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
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
        private const val DISMISS_TARGET_SIZE_DP = 62f
        private const val DISMISS_TARGET_BOTTOM_MARGIN_DP = 44f
        private const val DISMISS_HIT_RADIUS_DP = 76f
    }
}
