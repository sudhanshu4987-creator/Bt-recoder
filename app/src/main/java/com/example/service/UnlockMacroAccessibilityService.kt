package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.TapMarker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference

/**
 * AccessibilityService providing two opt-in user actions:
 * 1. Unlock Macro: wakes the screen if needed, optionally swipes up, and dispatches the user's
 *    saved normalized tap markers converted to real display pixels.
 * 2. Mobile Data toggle: opens Android's Internet Connectivity panel and locates & clicks
 *    the Mobile Data switch by its English/Hindi label.
 */
class UnlockMacroAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isServiceRunning.value = true
        Log.i(TAG, "UnlockMacroAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active inspection is performed on-demand when a voice command or Test Macro runs.
    }

    override fun onInterrupt() {
        Log.w(TAG, "UnlockMacroAccessibilityService interrupted")
    }

    override fun onDestroy() {
        _isServiceRunning.value = false
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun executeUnlockMacroInternal(
        markers: List<TapMarker>,
        tapDelayMs: Int,
        wakeAndSwipeFirst: Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        serviceScope.launch {
            var wakeLock: PowerManager.WakeLock? = null
            try {
                val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val wasScreenOff = powerManager != null && !powerManager.isInteractive

                if (wakeAndSwipeFirst || wasScreenOff) {
                    wakeLock = acquireBriefScreenWakeLock(powerManager)
                    delay(350L)
                }

                val (screenWidth, screenHeight) = getRealScreenSizePx()
                if (screenWidth <= 0 || screenHeight <= 0) {
                    onComplete(false)
                    return@launch
                }

                if (wakeAndSwipeFirst) {
                    val startX = screenWidth * 0.50f
                    val startY = screenHeight * 0.82f
                    val endY = screenHeight * 0.26f
                    performSwipeGesture(startX, startY, startX, endY, durationMs = 320L)
                    delay(550L)
                }

                val safeDelay = tapDelayMs.coerceIn(100, 1500).toLong()
                markers.forEachIndexed { index, marker ->
                    val px = (marker.xFraction.coerceIn(0.01f, 0.99f) * screenWidth)
                    val py = (marker.yFraction.coerceIn(0.01f, 0.99f) * screenHeight)
                    performTapGesture(px, py)
                    if (index < markers.lastIndex) {
                        delay(safeDelay)
                    }
                }
                onComplete(true)
            } catch (e: Exception) {
                Log.e(TAG, "Error executing Unlock Macro", e)
                onComplete(false)
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                }
            }
        }
    }

    private fun executeMobileDataPanelToggleInternal(onComplete: (Boolean) -> Unit) {
        serviceScope.launch {
            try {
                val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                } else {
                    Intent(Settings.ACTION_WIRELESS_SETTINGS)
                }.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                val opened = runCatching { startActivity(panelIntent) }.isSuccess
                if (!opened) {
                    val fallback = Intent(Settings.ACTION_WIRELESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { startActivity(fallback) }
                }

                // Wait for the Internet Connectivity panel to render and locate the Mobile Data switch
                var toggled = false
                repeat(16) {
                    delay(300L)
                    if (findAndEnableMobileDataSwitch()) {
                        toggled = true
                        return@repeat
                    }
                }
                onComplete(toggled)
            } catch (e: Exception) {
                Log.e(TAG, "Error toggling Mobile Data via AccessibilityService", e)
                onComplete(false)
            }
        }
    }

    private fun findAndEnableMobileDataSwitch(): Boolean {
        val candidateRoots = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { candidateRoots.add(it) }
        runCatching {
            windows?.forEach { win ->
                win.root?.let { root ->
                    if (candidateRoots.none { it == root }) {
                        candidateRoots.add(root)
                    }
                }
            }
        }

        val primaryLabels = listOf(
            "mobile data",
            "मोबाइल डेटा",
            "मोबाइल डाटा",
            "cellular data",
        )
        val secondaryLabels = listOf(
            "sim",
            "5g",
            "4g",
            "lte",
            "डेटा",
            "डाटा",
        )

        for (root in candidateRoots) {
            if (tryToggleMatchingRow(root, primaryLabels)) return true
        }
        for (root in candidateRoots) {
            if (tryToggleMatchingRow(root, secondaryLabels)) return true
        }
        return false
    }

    private fun tryToggleMatchingRow(
        root: AccessibilityNodeInfo,
        keywords: List<String>,
    ): Boolean {
        val matchedLabels = mutableListOf<AccessibilityNodeInfo>()
        collectNodesMatchingKeywords(root, keywords, matchedLabels)

        for (labelNode in matchedLabels) {
            val switchNode = findAssociatedSwitchNode(labelNode)
            if (switchNode != null) {
                if (switchNode.isChecked) {
                    Log.i(TAG, "Mobile Data switch is already ON")
                    return true
                }
                if (switchNode.isClickable && switchNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Log.i(TAG, "Clicked Mobile Data switch directly")
                    return true
                }
                val clickableContainer = findNearestClickableAncestor(switchNode)
                if (clickableContainer != null &&
                    clickableContainer.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                ) {
                    Log.i(TAG, "Clicked Mobile Data switch container")
                    return true
                }
            }

            // Fallback: tap the clickable row matching Mobile Data
            val rowContainer = findNearestClickableAncestor(labelNode)
            if (rowContainer != null &&
                rowContainer.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ) {
                Log.i(TAG, "Clicked Mobile Data label row")
                return true
            }
        }
        return false
    }

    private fun collectNodesMatchingKeywords(
        node: AccessibilityNodeInfo?,
        keywords: List<String>,
        out: MutableList<AccessibilityNodeInfo>,
    ) {
        if (node == null) return
        val combined = buildString {
            node.text?.let { append(it).append(' ') }
            node.contentDescription?.let { append(it) }
        }.lowercase()

        if (combined.isNotBlank() && keywords.any { combined.contains(it) }) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            collectNodesMatchingKeywords(node.getChild(i), keywords, out)
        }
    }

    private fun findAssociatedSwitchNode(labelNode: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (isSwitchLike(labelNode)) return labelNode

        var current: AccessibilityNodeInfo? = labelNode.parent
        var depth = 0
        while (current != null && depth < 4) {
            val found = findFirstSwitchInSubtree(current)
            if (found != null) return found
            current = current.parent
            depth += 1
        }
        return null
    }

    private fun findFirstSwitchInSubtree(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (isSwitchLike(node)) return node
        for (i in 0 until node.childCount) {
            val hit = findFirstSwitchInSubtree(node.getChild(i))
            if (hit != null) return hit
        }
        return null
    }

    private fun isSwitchLike(node: AccessibilityNodeInfo): Boolean {
        if (node.isCheckable) return true
        val cls = node.className?.toString().orEmpty()
        return cls.contains("Switch", ignoreCase = true) ||
            cls.contains("Toggle", ignoreCase = true) ||
            cls.contains("CheckBox", ignoreCase = true)
    }

    private fun findNearestClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth += 1
        }
        return null
    }

    private suspend fun performTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun performSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    deferred.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    deferred.complete(false)
                }
            },
            null,
        )
        if (!dispatched) return false
        return withTimeoutOrNull(2500L) { deferred.await() } ?: false
    }

    @Suppress("DEPRECATION")
    private fun acquireBriefScreenWakeLock(powerManager: PowerManager?): PowerManager.WakeLock? {
        if (powerManager == null) return null
        return runCatching {
            val wl = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "btmic:unlock_macro_wake",
            )
            wl.acquire(5_000L)
            wl
        }.getOrNull()
    }

    private fun getRealScreenSizePx(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return 0 to 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    companion object {
        private const val TAG = "UnlockMacroA11y"

        @Volatile
        private var instanceRef: WeakReference<UnlockMacroAccessibilityService>? = null

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        fun isAccessibilityEnabled(context: Context): Boolean {
            if (_isServiceRunning.value && instanceRef?.get() != null) return true
            val enabledServices = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            }.getOrNull().orEmpty()
            if (enabledServices.isBlank()) return false

            val expectedFlat = ComponentName(
                context.packageName,
                UnlockMacroAccessibilityService::class.java.name,
            ).flattenToString()
            val expectedShort = ComponentName(
                context.packageName,
                UnlockMacroAccessibilityService::class.java.name,
            ).flattenToShortString()

            return enabledServices.split(':').any { entry ->
                entry.equals(expectedFlat, ignoreCase = true) ||
                    entry.equals(expectedShort, ignoreCase = true)
            }
        }

        fun runUnlockMacro(
            markers: List<TapMarker>,
            tapDelayMs: Int,
            wakeAndSwipeFirst: Boolean,
            onComplete: (Boolean) -> Unit = {},
        ): Boolean {
            val service = instanceRef?.get() ?: return false
            if (markers.isEmpty()) return false
            service.executeUnlockMacroInternal(markers, tapDelayMs, wakeAndSwipeFirst, onComplete)
            return true
        }

        fun openAndEnableMobileData(
            context: Context,
            onComplete: (Boolean) -> Unit = {},
        ): Boolean {
            val service = instanceRef?.get()
            if (service != null) {
                service.executeMobileDataPanelToggleInternal(onComplete)
                return true
            }
            // Even if Accessibility Service is not enabled yet, still open the Internet Panel safely
            val panelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else {
                Intent(Settings.ACTION_WIRELESS_SETTINGS)
            }.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val opened = runCatching { context.startActivity(panelIntent) }.isSuccess
            onComplete(false)
            return opened
        }
    }
}
