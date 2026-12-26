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
import android.text.TextUtils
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
import android.widget.ScrollView
import android.widget.TextView
import com.example.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Real SYSTEM_ALERT_WINDOW draggable floating toggle button & expandable control menu:
 * - Collapsed: compact dark neon-green pill with red dot + live timer while recording,
 *   amber dot + timer while paused, green dot + READY when consent is armed, or grey dot + REC.
 * - Fades to 40% alpha when idle (collapsed for 3 seconds).
 * - Draggable and snaps to nearest screen edge; dragging shows a bottom ✕ close target.
 * - Expanded menu (all fully functional, zero placeholders):
 *   - Record start / stop
 *   - Pause / resume
 *   - Bluetooth mic on / off
 *   - Game sound on / off
 *   - Screenshot
 *   - Facecam on / off
 *   - Quality (720p..4K, 30..120 fps), changeable only when not recording
 *   - Open recordings
 *   - Close ✕ (saves active recording first, then turns everything off)
 */
class FloatingControlOverlay(
    private val context: Context,
    private val onStartOrStop: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onToggleBtMic: () -> Unit,
    private val onToggleGameSound: () -> Unit,
    private val onScreenshot: () -> Unit,
    private val onToggleFacecam: () -> Unit,
    private val onSelectResolution: (VideoResolution) -> Unit,
    private val onSelectFps: (Int) -> Unit,
    private val onOpenRecordings: () -> Unit,
    private val onCloseAll: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var collapsedPill: LinearLayout? = null
    private var expandedCard: LinearLayout? = null
    private var statusDot: View? = null
    private var timerText: TextView? = null

    // Expanded panel refs
    private var menuHeaderDot: View? = null
    private var menuHeaderText: TextView? = null
    private var btnRecordTile: LinearLayout? = null
    private var btnRecordIcon: ImageView? = null
    private var btnRecordLabel: TextView? = null
    private var btnPauseTile: LinearLayout? = null
    private var btnPauseIcon: ImageView? = null
    private var btnPauseLabel: TextView? = null
    private var chipBtMic: LinearLayout? = null
    private var chipBtMicIcon: ImageView? = null
    private var chipBtMicLabel: TextView? = null
    private var chipGameSound: LinearLayout? = null
    private var chipGameSoundIcon: ImageView? = null
    private var chipGameSoundLabel: TextView? = null
    private var chipScreenshot: LinearLayout? = null
    private var chipFacecam: LinearLayout? = null
    private var chipFacecamIcon: ImageView? = null
    private var chipFacecamLabel: TextView? = null
    private var qualityStatusLabel: TextView? = null
    private val resChipViews = mutableMapOf<VideoResolution, TextView>()
    private val fpsChipViews = mutableMapOf<Int, TextView>()

    private var dismissTargetView: FrameLayout? = null
    private var dismissTargetBg: GradientDrawable? = null
    private var isDismissTargetShown = false
    private var isHoveringDismissTarget = false

    private var expanded = false
    private var isShown = false
    private var isClosing = false

    private var latestState: GameRecordState = GameRecordState()
    private var latestConfig: GameRecordConfig = GameRecordConfig()
    private var latestSystemBtMicOn: Boolean = false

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
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (12 * density).toInt()
            y = (context.resources.displayMetrics.heightPixels * 0.28f).toInt()
        }
        params = lp

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            elevation = 10 * density
        }

        // ---- COLLAPSED PILL ----
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = buildPillBackground(density, danger = false)
            setPadding(
                (12 * density).toInt(),
                (8 * density).toInt(),
                (12 * density).toInt(),
                (8 * density).toInt(),
            )
            minimumHeight = (40 * density).toInt()
        }

        val dot = View(context).apply {
            val size = (10 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (7 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_NEON_GREEN)
            }
        }
        statusDot = dot

        val tv = TextView(context).apply {
            text = "READY"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
        }
        timerText = tv

        pill.addView(dot)
        pill.addView(tv)
        collapsedPill = pill

        // ---- EXPANDED MENU ----
        val card = buildExpandedMenu(density)
        card.visibility = View.GONE
        expandedCard = card

        root.addView(pill)
        root.addView(card)

        attachDragAndTapListener(pill, root, lp)

        return runCatching {
            windowManager.addView(root, lp)
            rootView = root
            isShown = true
            updateAppearance()
            scheduleIdleFade()
            true
        }.getOrDefault(false)
    }

    fun updateState(
        state: GameRecordState,
        config: GameRecordConfig,
        systemBtMicOn: Boolean,
    ) {
        handler.post {
            latestState = state
            latestConfig = config
            latestSystemBtMicOn = systemBtMicOn
            if (!isShown) return@post
            updateAppearance()
        }
    }

    fun collapseFromOutside() {
        handler.post {
            if (isShown && expanded) {
                collapse()
            }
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
        resChipViews.clear()
        fpsChipViews.clear()
        if (v != null) {
            runCatching { v.animate().cancel() }
            runCatching { windowManager.removeView(v) }
        }
    }

    private fun buildExpandedMenu(density: Float): LinearLayout {
        val outerWidth = (268 * density).toInt()
        val maxScrollHeight = (context.resources.displayMetrics.heightPixels * 0.72f).toInt()

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(outerWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20 * density
                setColor(COLOR_MENU_BG)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#6600E676"))
            }
            setPadding(
                (12 * density).toInt(),
                (10 * density).toInt(),
                (12 * density).toInt(),
                (12 * density).toInt(),
            )
        }

        // 1. Header bar (draggable handle + status + collapse button)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * density).toInt(), 0, 0, (8 * density).toInt())
        }
        val hDot = View(context).apply {
            val size = (9 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (7 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_NEON_GREEN)
            }
        }
        menuHeaderDot = hDot

        val hTitle = TextView(context).apply {
            text = "Ready"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        menuHeaderText = hTitle

        val collapseBtn = ImageButton(context).apply {
            val s = (34 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s)
            setImageResource(android.R.drawable.arrow_down_float)
            rotation = 180f
            setColorFilter(Color.parseColor("#FF9CA3AF"))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = roundedRect(Color.parseColor("#1AFFFFFF"), 999f, density)
            contentDescription = "Collapse menu"
            setOnClickListener { collapse() }
        }

        header.addView(hDot)
        header.addView(hTitle)
        header.addView(collapseBtn)
        outer.addView(header)

        // Scrollable menu body for landscape phones
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxHSpec = MeasureSpec.makeMeasureSpec(maxScrollHeight, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, maxHSpec)
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 2. Primary row: Record Start/Stop + Pause/Resume
        val primaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (8 * density).toInt()
            }
        }

        val recTriple = makePrimaryTile(
            iconRes = R.drawable.ic_game_record_tile,
            label = "Record",
            density = density,
            endMarginDp = 6f,
        ) {
            wakeFromIdle()
            onStartOrStop()
            collapse()
        }
        btnRecordTile = recTriple.first
        btnRecordIcon = recTriple.second
        btnRecordLabel = recTriple.third

        val pauseTriple = makePrimaryTile(
            iconRes = android.R.drawable.ic_media_pause,
            label = "Pause",
            density = density,
            endMarginDp = 0f,
        ) {
            wakeFromIdle()
            if (latestState.isActive) {
                onTogglePause()
            }
        }
        btnPauseTile = pauseTriple.first
        btnPauseIcon = pauseTriple.second
        btnPauseLabel = pauseTriple.third

        primaryRow.addView(recTriple.first)
        primaryRow.addView(pauseTriple.first)
        body.addView(primaryRow)

        // 3. Toggle grid row 1: BT Mic ON/OFF + Game Sound ON/OFF
        val rowA = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (6 * density).toInt()
            }
        }

        val btMicTriple = makeToggleChip(
            iconRes = R.drawable.ic_mic_tile,
            label = "BT Mic",
            density = density,
            endMarginDp = 6f,
        ) {
            wakeFromIdle()
            onToggleBtMic()
        }
        chipBtMic = btMicTriple.first
        chipBtMicIcon = btMicTriple.second
        chipBtMicLabel = btMicTriple.third

        val gameSoundTriple = makeToggleChip(
            iconRes = android.R.drawable.ic_lock_silent_mode_off,
            label = "Game Sound",
            density = density,
            endMarginDp = 0f,
        ) {
            wakeFromIdle()
            onToggleGameSound()
        }
        chipGameSound = gameSoundTriple.first
        chipGameSoundIcon = gameSoundTriple.second
        chipGameSoundLabel = gameSoundTriple.third

        rowA.addView(btMicTriple.first)
        rowA.addView(gameSoundTriple.first)
        body.addView(rowA)

        // 4. Toggle grid row 2: Screenshot + Facecam ON/OFF
        val rowB = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (10 * density).toInt()
            }
        }

        val shotTriple = makeToggleChip(
            iconRes = android.R.drawable.ic_menu_camera,
            label = "Screenshot",
            density = density,
            endMarginDp = 6f,
        ) {
            wakeFromIdle()
            onScreenshot()
            if (latestState.isActive) collapse()
        }
        chipScreenshot = shotTriple.first

        val facecamTriple = makeToggleChip(
            iconRes = android.R.drawable.presence_video_online,
            label = "Facecam",
            density = density,
            endMarginDp = 0f,
        ) {
            wakeFromIdle()
            onToggleFacecam()
        }
        chipFacecam = facecamTriple.first
        chipFacecamIcon = facecamTriple.second
        chipFacecamLabel = facecamTriple.third

        rowB.addView(shotTriple.first)
        rowB.addView(facecamTriple.first)
        body.addView(rowB)

        // 5. Quality section (720p..4K, 30..120 fps), locked while recording
        val qualityBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedRect(Color.parseColor("#18FFFFFF"), 14 * density, density)
            setPadding(
                (9 * density).toInt(),
                (8 * density).toInt(),
                (9 * density).toInt(),
                (8 * density).toInt(),
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (10 * density).toInt()
            }
        }

        val qHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * density).toInt())
        }
        val qTitle = TextView(context).apply {
            text = "QUALITY"
            setTextColor(Color.parseColor("#FF9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val qStatus = TextView(context).apply {
            text = "1080p · 60fps"
            setTextColor(COLOR_NEON_GREEN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        qualityStatusLabel = qStatus
        qHeader.addView(qTitle)
        qHeader.addView(qStatus)
        qualityBox.addView(qHeader)

        // Resolution chips
        val resRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (5 * density).toInt()
            }
        }
        resChipViews.clear()
        VideoResolution.entries.forEachIndexed { idx, res ->
            val chip = makeQualityChip(
                text = res.shortLabel,
                density = density,
                endMarginDp = if (idx < VideoResolution.entries.lastIndex) 4f else 0f,
            ) {
                wakeFromIdle()
                onSelectResolution(res)
            }
            resChipViews[res] = chip
            resRow.addView(chip)
        }
        qualityBox.addView(resRow)

        // FPS chips
        val fpsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val fpsOptions = listOf(30, 60, 90, 120)
        fpsChipViews.clear()
        fpsOptions.forEachIndexed { idx, fps ->
            val chip = makeQualityChip(
                text = "${fps}fps",
                density = density,
                endMarginDp = if (idx < fpsOptions.lastIndex) 4f else 0f,
            ) {
                wakeFromIdle()
                onSelectFps(fps)
            }
            fpsChipViews[fps] = chip
            fpsRow.addView(chip)
        }
        qualityBox.addView(fpsRow)
        body.addView(qualityBox)

        // 6. Footer actions: Open Recordings + Close ✕
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val openRecBtn = makeFooterButton(
            text = "Recordings",
            iconRes = android.R.drawable.ic_menu_gallery,
            tint = Color.WHITE,
            bgColor = Color.parseColor("#24FFFFFF"),
            strokeColor = Color.parseColor("#33FFFFFF"),
            density = density,
            weight = 1.3f,
            endMarginDp = 6f,
        ) {
            collapse()
            onOpenRecordings()
        }

        val closeAllBtn = makeFooterButton(
            text = "Close",
            iconRes = android.R.drawable.ic_menu_close_clear_cancel,
            tint = COLOR_RED,
            bgColor = Color.parseColor("#29FF4D5A"),
            strokeColor = Color.parseColor("#80FF4D5A"),
            density = density,
            weight = 1.0f,
            endMarginDp = 0f,
        ) {
            triggerCloseAll()
        }

        footer.addView(openRecBtn)
        footer.addView(closeAllBtn)
        body.addView(footer)

        scroll.addView(body)
        outer.addView(scroll)

        // Allow dragging the expanded card by its header as well
        params?.let { lp ->
            attachHeaderDragListener(header, outer, lp)
        }

        return outer
    }

    private fun updateAppearance() {
        val density = context.resources.displayMetrics.density
        val state = latestState
        val cfg = latestConfig
        val isRecording = state.phase == GamePhase.RECORDING || state.phase == GamePhase.PREPARING
        val isPaused = state.phase == GamePhase.PAUSED
        val isActive = state.isActive
        val btMicOn = if (isActive) !state.micMuted else latestSystemBtMicOn
        val gameSoundOn = !cfg.gameAudioMuted
        val facecamOn = state.facecamVisible || cfg.facecamEnabled

        val dotColor = when {
            isRecording -> COLOR_RED
            isPaused -> COLOR_AMBER
            state.hasProjectionConsent -> COLOR_NEON_GREEN
            else -> Color.parseColor("#FF9CA3AF")
        }
        (statusDot?.background as? GradientDrawable)?.setColor(dotColor)
        (menuHeaderDot?.background as? GradientDrawable)?.setColor(dotColor)

        val clock = formatElapsed(state.elapsedMillis)
        timerText?.text = when {
            isRecording || isPaused -> clock
            state.hasProjectionConsent -> "READY"
            else -> "REC"
        }

        menuHeaderText?.text = when {
            isRecording -> "Recording · $clock"
            isPaused -> "Paused · $clock"
            state.hasProjectionConsent -> "Ready · 1 recording"
            else -> "Tap Record for consent"
        }

        // Record / Stop tile
        btnRecordTile?.background = roundedRect(
            fillColor = if (isActive) Color.parseColor("#33FF4D5A") else COLOR_NEON_GREEN,
            radiusPx = 12 * density,
            density = density,
            strokeColor = if (isActive) COLOR_RED else COLOR_NEON_GREEN,
        )
        btnRecordIcon?.setColorFilter(if (isActive) COLOR_RED else COLOR_DARK_TEXT)
        btnRecordLabel?.apply {
            text = if (isActive) "Stop" else "Record"
            setTextColor(if (isActive) COLOR_RED else COLOR_DARK_TEXT)
        }

        // Pause / Resume tile
        btnPauseTile?.apply {
            alpha = if (isActive) 1.0f else 0.42f
            isEnabled = isActive
            background = roundedRect(
                fillColor = if (isPaused) Color.parseColor("#33FFB020") else Color.parseColor("#20FFFFFF"),
                radiusPx = 12 * density,
                density = density,
                strokeColor = if (isPaused) COLOR_AMBER else Color.parseColor("#28FFFFFF"),
            )
        }
        btnPauseIcon?.apply {
            setImageResource(if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
            setColorFilter(if (isPaused) COLOR_AMBER else Color.WHITE)
        }
        btnPauseLabel?.apply {
            text = if (isPaused) "Resume" else "Pause"
            setTextColor(if (isPaused) COLOR_AMBER else Color.WHITE)
        }

        // BT Mic chip
        styleToggleChip(
            container = chipBtMic,
            icon = chipBtMicIcon,
            label = chipBtMicLabel,
            text = if (btMicOn) "BT Mic ON" else "BT Mic OFF",
            active = btMicOn,
            activeColor = COLOR_NEON_GREEN,
            density = density,
        )

        // Game Sound chip
        styleToggleChip(
            container = chipGameSound,
            icon = chipGameSoundIcon,
            label = chipGameSoundLabel,
            text = if (gameSoundOn) "Sound ON" else "Sound OFF",
            active = gameSoundOn,
            activeColor = COLOR_NEON_GREEN,
            density = density,
        )
        chipGameSoundIcon?.setImageResource(
            if (gameSoundOn) android.R.drawable.ic_lock_silent_mode_off else android.R.drawable.ic_lock_silent_mode,
        )

        // Screenshot chip
        chipScreenshot?.apply {
            alpha = if (isActive) 1.0f else 0.55f
            background = roundedRect(
                fillColor = Color.parseColor("#1E64D2FF"),
                radiusPx = 12 * density,
                density = density,
                strokeColor = Color.parseColor("#5564D2FF"),
            )
        }

        // Facecam chip
        styleToggleChip(
            container = chipFacecam,
            icon = chipFacecamIcon,
            label = chipFacecamLabel,
            text = if (facecamOn) "Facecam ON" else "Facecam OFF",
            active = facecamOn,
            activeColor = Color.parseColor("#FF64D2FF"),
            density = density,
        )

        // Quality selector (locked while recording)
        val qualityEditable = !isActive
        qualityStatusLabel?.apply {
            text = if (qualityEditable) {
                "${cfg.resolution.shortLabel} · ${cfg.fps}fps"
            } else {
                "Locked while recording"
            }
            setTextColor(if (qualityEditable) COLOR_NEON_GREEN else COLOR_AMBER)
        }
        resChipViews.forEach { (res, tv) ->
            val selected = cfg.resolution == res
            tv.alpha = if (qualityEditable) 1.0f else 0.45f
            tv.background = roundedRect(
                fillColor = if (selected) COLOR_NEON_GREEN else Color.parseColor("#1AFFFFFF"),
                radiusPx = 8 * density,
                density = density,
            )
            tv.setTextColor(if (selected) COLOR_DARK_TEXT else Color.WHITE)
        }
        fpsChipViews.forEach { (fps, tv) ->
            val selected = cfg.fps == fps
            tv.alpha = if (qualityEditable) 1.0f else 0.45f
            tv.background = roundedRect(
                fillColor = if (selected) COLOR_NEON_GREEN else Color.parseColor("#1AFFFFFF"),
                radiusPx = 8 * density,
                density = density,
            )
            tv.setTextColor(if (selected) COLOR_DARK_TEXT else Color.WHITE)
        }
    }

    private fun styleToggleChip(
        container: LinearLayout?,
        icon: ImageView?,
        label: TextView?,
        text: String,
        active: Boolean,
        activeColor: Int,
        density: Float,
    ) {
        val fill = if (active) Color.argb(38, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor)) else Color.parseColor("#1CFFFFFF")
        val stroke = if (active) Color.argb(140, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor)) else Color.parseColor("#2AFFFFFF")
        val content = if (active) activeColor else Color.parseColor("#FF9CA3AF")
        container?.background = roundedRect(fill, 12 * density, density, stroke)
        icon?.setColorFilter(content)
        label?.apply {
            this.text = text
            setTextColor(if (active) Color.WHITE else Color.parseColor("#FFB0B7C0"))
        }
    }

    private fun triggerCloseAll() {
        if (isClosing) return
        isClosing = true
        hide()
        onCloseAll()
    }

    private fun expand() {
        expanded = true
        wakeFromIdle()
        updateAppearance()
        collapsedPill?.visibility = View.GONE
        expandedCard?.visibility = View.VISIBLE
        rootView?.post { clampMenuInsideScreen() }
    }

    private fun collapse() {
        expanded = false
        expandedCard?.visibility = View.GONE
        collapsedPill?.visibility = View.VISIBLE
        rootView?.post {
            snapToEdge()
            scheduleIdleFade()
        }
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
            setStroke((2 * density).toInt().coerceAtLeast(2), COLOR_RED)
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
            elevation = 12 * density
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
            collapsedPill?.background = buildPillBackground(density, danger = true)
        } else {
            dismissTargetBg?.setColor(Color.parseColor("#D9181C20"))
            dismissTargetView?.animate()?.scaleX(1.0f)?.scaleY(1.0f)?.setDuration(120L)?.start()
            collapsedPill?.background = buildPillBackground(density, danger = false)
        }
    }

    private fun hideDismissTarget(immediate: Boolean = false) {
        val target = dismissTargetView ?: return
        dismissTargetView = null
        dismissTargetBg = null
        isDismissTargetShown = false
        isHoveringDismissTarget = false
        val density = context.resources.displayMetrics.density
        collapsedPill?.background = buildPillBackground(density, danger = false)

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
    private fun attachDragAndTapListener(touchView: View, root: View, lp: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        touchView.setOnTouchListener { _, event ->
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
                    runCatching { windowManager.updateViewLayout(root, lp) }
                    if (moved) {
                        val hovering = isInsideDismissZone(event.rawX, event.rawY, root, lp)
                        updateDismissHover(hovering, root)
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
                            isInsideDismissZone(event.rawX, event.rawY, root, lp)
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

    @SuppressLint("ClickableViewAccessibility")
    private fun attachHeaderDragListener(header: View, @Suppress("UNUSED_PARAMETER") card: View, lp: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        header.setOnTouchListener { _, event ->
            val root = rootView ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = initialX + (event.rawX - initialTouchX).toInt()
                    lp.y = initialY + (event.rawY - initialTouchY).toInt()
                    runCatching { windowManager.updateViewLayout(root, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    clampMenuInsideScreen()
                    true
                }
                else -> false
            }
        }
    }

    private fun clampMenuInsideScreen() {
        val v = rootView ?: return
        val lp = params ?: return
        val dm = context.resources.displayMetrics
        val margin = (10 * dm.density).toInt()
        val w = v.width.coerceAtLeast((268 * dm.density).toInt())
        val h = v.height.coerceAtLeast((200 * dm.density).toInt())
        lp.x = lp.x.coerceIn(margin, (dm.widthPixels - w - margin).coerceAtLeast(margin))
        lp.y = lp.y.coerceIn((32 * dm.density).toInt(), (dm.heightPixels - h - margin).coerceAtLeast(margin))
        runCatching { windowManager.updateViewLayout(v, lp) }
    }

    private fun snapToEdge() {
        val v = rootView ?: return
        val lp = params ?: return
        val dm = context.resources.displayMetrics
        val margin = (10 * dm.density).toInt()
        val viewWidth = v.width.coerceAtLeast((88 * dm.density).toInt())
        val maxY = (dm.heightPixels - v.height - (32 * dm.density).toInt()).coerceAtLeast(margin)
        lp.y = lp.y.coerceIn((32 * dm.density).toInt(), maxY)

        val centerX = lp.x + viewWidth / 2
        val targetX = if (centerX < dm.widthPixels / 2) {
            margin
        } else {
            (dm.widthPixels - viewWidth - margin).coerceAtLeast(margin)
        }

        ValueAnimator.ofInt(lp.x, targetX).apply {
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

    private fun makePrimaryTile(
        iconRes: Int,
        label: String,
        density: Float,
        endMarginDp: Float,
        onClick: () -> Unit,
    ): Triple<LinearLayout, ImageView, TextView> {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = (44 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (endMarginDp * density).toInt()
            }
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            background = roundedRect(COLOR_NEON_GREEN, 12 * density, density)
            setOnClickListener { onClick() }
        }
        val icon = ImageView(context).apply {
            val s = (18 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginEnd = (6 * density).toInt()
            }
            setImageResource(iconRes)
            setColorFilter(COLOR_DARK_TEXT)
        }
        val tv = TextView(context).apply {
            text = label
            setTextColor(COLOR_DARK_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
        }
        box.addView(icon)
        box.addView(tv)
        return Triple(box, icon, tv)
    }

    private fun makeToggleChip(
        iconRes: Int,
        label: String,
        density: Float,
        endMarginDp: Float,
        onClick: () -> Unit,
    ): Triple<LinearLayout, ImageView, TextView> {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (40 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (endMarginDp * density).toInt()
            }
            setPadding((8 * density).toInt(), (7 * density).toInt(), (8 * density).toInt(), (7 * density).toInt())
            background = roundedRect(Color.parseColor("#1CFFFFFF"), 12 * density, density)
            setOnClickListener { onClick() }
        }
        val icon = ImageView(context).apply {
            val s = (16 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginEnd = (5 * density).toInt()
            }
            setImageResource(iconRes)
            setColorFilter(Color.parseColor("#FF64D2FF"))
        }
        val tv = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        box.addView(icon)
        box.addView(tv)
        return Triple(box, icon, tv)
    }

    private fun makeQualityChip(
        text: String,
        density: Float,
        endMarginDp: Float,
        onClick: () -> Unit,
    ): TextView {
        return TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            minimumHeight = (32 * density).toInt()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (endMarginDp * density).toInt()
            }
            background = roundedRect(Color.parseColor("#1AFFFFFF"), 8 * density, density)
            setOnClickListener { onClick() }
        }
    }

    private fun makeFooterButton(
        text: String,
        iconRes: Int,
        tint: Int,
        bgColor: Int,
        strokeColor: Int,
        density: Float,
        weight: Float,
        endMarginDp: Float,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = (40 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                marginEnd = (endMarginDp * density).toInt()
            }
            background = roundedRect(bgColor, 12 * density, density, strokeColor)
            setPadding((8 * density).toInt(), (7 * density).toInt(), (8 * density).toInt(), (7 * density).toInt())
            addView(
                ImageView(context).apply {
                    val s = (16 * density).toInt()
                    layoutParams = LinearLayout.LayoutParams(s, s).apply {
                        marginEnd = (5 * density).toInt()
                    }
                    setImageResource(iconRes)
                    setColorFilter(tint)
                },
            )
            addView(
                TextView(context).apply {
                    this.text = text
                    setTextColor(tint)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    maxLines = 1
                },
            )
            setOnClickListener { onClick() }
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

    private fun roundedRect(
        fillColor: Int,
        radiusPx: Float,
        density: Float,
        strokeColor: Int = Color.TRANSPARENT,
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
            }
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

        private val COLOR_MENU_BG = Color.parseColor("#F20E1318")
        private val COLOR_NEON_GREEN = Color.parseColor("#FF00E676")
        private val COLOR_RED = Color.parseColor("#FFFF4D5A")
        private val COLOR_AMBER = Color.parseColor("#FFFFB020")
        private val COLOR_DARK_TEXT = Color.parseColor("#FF04140B")
    }
}
