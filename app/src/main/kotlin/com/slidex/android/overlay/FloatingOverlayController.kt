package com.slidex.android.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import com.slidex.android.service.SlideXAccessibilityService

/**
 * Permanent overlay controller for Slide-X:
 * - Prefers WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY via active SlideXAccessibilityService
 *   so the cursor, logo, and "Ready"/"Working" pill NEVER vanish when opening Android Settings,
 *   permission prompts, or system panels (Android 12+ HIDE_NON_SYSTEM_OVERLAY_WINDOWS).
 * - Automatically falls back to TYPE_APPLICATION_OVERLAY if Accessibility is temporarily unavailable,
 *   and auto-upgrades/re-attaches on Accessibility connection or window change until Stop is pressed.
 * - Shows a compact, strictly modal Allow / Deny safety popup on top when an OFF Safety toggle triggers,
 *   freezing the cursor, logo, and Working pill until the user explicitly chooses Allow or Deny.
 */
class FloatingOverlayController(
    private val context: Context
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var cursorView: CursorOverlayView? = null
    private var cursorWm: WindowManager? = null
    private var cursorIsA11y = false
    @Volatile
    private var cursorVisibleExpected = false
    private var lastCursorX = 0f
    private var lastCursorY = 0f

    private var workingHudView: WorkingHudOverlayView? = null
    private var workingHudWm: WindowManager? = null
    private var hudIsA11y = false
    @Volatile
    private var workingHudVisible = false
    private var workingHudState = HudState.READY
    private var workingHudBottomPx = 0

    private var confirmOverlayView: SafetyConfirmOverlayView? = null
    private var confirmOverlayWm: WindowManager? = null
    private var confirmDismissCallback: (() -> Unit)? = null

    private var onStopWorking: (() -> Unit)? = null

    fun setOnStopWorkingListener(listener: (() -> Unit)?) {
        onStopWorking = listener
    }

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun canAttachOverlays(): Boolean = SlideXAccessibilityService.instance != null || canDrawOverlays()

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun showWorkingHud(isWorking: Boolean = workingHudState == HudState.WORKING) {
        showHud(if (isWorking) HudState.WORKING else HudState.READY)
    }

    fun showHud(state: HudState = workingHudState) {
        runOnMain {
            if (!canAttachOverlays()) return@runOnMain
            workingHudVisible = true
            workingHudState = state
            val existing = workingHudView
            val a11yAvailable = SlideXAccessibilityService.instance != null
            if (existing != null &&
                existing.parent != null &&
                existing.isAttachedToWindow &&
                (!a11yAvailable || hudIsA11y)
            ) {
                existing.alpha = 1f
                existing.setHudState(state)
                return@runOnMain
            }
            if (existing != null) {
                safeRemove(existing, workingHudWm)
                workingHudView = null
                workingHudWm = null
                hudIsA11y = false
            }

            val view = WorkingHudOverlayView(
                context = context,
                initialState = state,
                onStopClick = { onStopWorking?.invoke() }
            )
            view.alpha = 1f
            val hudY = computeWorkingHudY(view)
            val attached = addWithBestHost(view) { overlayType ->
                WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = hudY
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                    }
                }
            }
            if (attached != null) {
                workingHudView = view
                workingHudWm = attached.first
                hudIsA11y = attached.second
                workingHudBottomPx = hudY + view.hudTopPaddingPx + view.hudContentHeightPx
            }
        }
    }

    fun setWorkingHudState(isWorking: Boolean) {
        setHudState(if (isWorking) HudState.WORKING else HudState.READY)
    }

    fun setHudState(state: HudState) {
        runOnMain {
            workingHudState = state
            val existing = workingHudView
            if (existing != null && existing.parent != null && existing.isAttachedToWindow) {
                existing.setHudState(state)
            } else if (workingHudVisible) {
                showHud(state)
            }
        }
    }

    fun updateListeningLevel(level: Float) {
        runOnMain {
            workingHudView?.updateVoiceLevel(level)
        }
    }

    fun hideWorkingHud() {
        runOnMain {
            workingHudVisible = false
            workingHudState = HudState.READY
            workingHudBottomPx = 0
            val view = workingHudView ?: return@runOnMain
            val hostWm = workingHudWm
            workingHudView = null
            workingHudWm = null
            hudIsA11y = false
            safeRemove(view, hostWm)
        }
    }

    fun attachAndShowCursor() {
        runOnMain {
            cursorVisibleExpected = true
            if (!canAttachOverlays()) return@runOnMain
            ensureCursorOverlay()
            cursorView?.showIdleCursor()
        }
    }

    fun showIdleCursor() {
        runOnMain {
            cursorVisibleExpected = true
            if (!canAttachOverlays()) return@runOnMain
            ensureCursorOverlay()
            cursorView?.showIdleCursor()
        }
    }

    fun needsPermanentEnsure(): Boolean {
        if (confirmOverlayView != null) return false
        val a11yUp = SlideXAccessibilityService.instance != null
        val c = cursorView
        val cursorNeed = cursorVisibleExpected &&
            (c == null || c.parent == null || !c.isAttachedToWindow || (a11yUp && !cursorIsA11y))
        val h = workingHudView
        val hudNeed = workingHudVisible &&
            (h == null || h.parent == null || !h.isAttachedToWindow || (a11yUp && !hudIsA11y))
        return cursorNeed || hudNeed
    }

    fun ensureOverlaysPermanent() {
        runOnMain {
            if (!canAttachOverlays() || confirmOverlayView != null) return@runOnMain
            if (cursorVisibleExpected) {
                val c = cursorView
                val a11yUp = SlideXAccessibilityService.instance != null
                if (c == null || c.parent == null || !c.isAttachedToWindow || (a11yUp && !cursorIsA11y)) {
                    ensureCursorOverlay()
                    cursorView?.showIdleCursor()
                }
            }
            if (workingHudVisible) {
                val h = workingHudView
                val a11yUp = SlideXAccessibilityService.instance != null
                if (h == null || h.parent == null || !h.isAttachedToWindow || (a11yUp && !hudIsA11y)) {
                    showHud(workingHudState)
                }
            }
        }
    }

    /** Moves any active Accessibility overlays cleanly back to app overlay if Accessibility unbinds. */
    fun migrateBeforeAccessibilityDetach() {
        runOnMain {
            if (confirmOverlayView != null) {
                dismissConfirmOverlayLocked(notify = true)
            }
            if (!cursorIsA11y && !hudIsA11y) return@runOnMain
            cursorView?.let { c ->
                val (px, py) = c.currentPosition()
                if (px > 0f || py > 0f) {
                    lastCursorX = px
                    lastCursorY = py
                }
                if (cursorIsA11y) {
                    safeRemove(c, cursorWm)
                    cursorView = null
                    cursorWm = null
                    cursorIsA11y = false
                }
            }
            workingHudView?.let { h ->
                if (hudIsA11y) {
                    safeRemove(h, workingHudWm)
                    workingHudView = null
                    workingHudWm = null
                    hudIsA11y = false
                }
            }
            if (canDrawOverlays()) {
                if (cursorVisibleExpected) {
                    ensureCursorOverlay(allowA11y = false)
                    cursorView?.showIdleCursor()
                }
                if (workingHudVisible) {
                    showWorkingHudFallbackOnly(workingHudState)
                }
            }
        }
    }

    fun detachAll() {
        runOnMain {
            dismissConfirmOverlayLocked(notify = true)
            cursorVisibleExpected = false
            workingHudVisible = false
            workingHudState = HudState.READY
            workingHudBottomPx = 0
            safeRemove(workingHudView, workingHudWm)
            workingHudView = null
            workingHudWm = null
            hudIsA11y = false
            onStopWorking = null
            cursorView?.hideAll()
            safeRemove(cursorView, cursorWm)
            cursorView = null
            cursorWm = null
            cursorIsA11y = false
        }
    }

    /** Suspends until cursor glide starts on main thread and returns exact duration in ms. */
    suspend fun moveCursorSmooth(x: Float, y: Float): Long =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val runnable = Runnable {
                if (!cont.isActive) return@Runnable
                if (!canAttachOverlays()) {
                    cont.resumeWith(Result.success(0L))
                    return@Runnable
                }
                cursorVisibleExpected = true
                lastCursorX = x
                lastCursorY = y
                ensureCursorOverlay()
                val duration = cursorView?.moveToSmooth(x, y) ?: 0L
                cont.resumeWith(Result.success(duration))
            }
            cont.invokeOnCancellation { mainHandler.removeCallbacks(runnable) }
            mainHandler.post(runnable)
        }

    fun moveCursorExactDuration(x: Float, y: Float, durationMs: Long) {
        mainHandler.post {
            if (!canAttachOverlays()) return@post
            cursorVisibleExpected = true
            lastCursorX = x
            lastCursorY = y
            ensureCursorOverlay()
            cursorView?.moveToExactDuration(x, y, durationMs)
        }
    }

    suspend fun moveCursorExactDurationAndWait(x: Float, y: Float, durationMs: Long) {
        val startedDuration = kotlinx.coroutines.suspendCancellableCoroutine<Long> { cont ->
            val runnable = Runnable {
                if (!cont.isActive) return@Runnable
                if (!canAttachOverlays()) {
                    cont.resumeWith(Result.success(0L))
                    return@Runnable
                }
                cursorVisibleExpected = true
                lastCursorX = x
                lastCursorY = y
                ensureCursorOverlay()
                val view = cursorView
                if (view != null) {
                    view.moveToExactDuration(x, y, durationMs)
                    cont.resumeWith(Result.success(durationMs.coerceIn(60L, 1_200L)))
                } else {
                    cont.resumeWith(Result.success(0L))
                }
            }
            cont.invokeOnCancellation { mainHandler.removeCallbacks(runnable) }
            mainHandler.post(runnable)
        }
        if (startedDuration > 0L) {
            kotlinx.coroutines.delay(startedDuration)
        }
    }

    fun triggerClickRing(x: Float, y: Float) {
        mainHandler.post {
            if (!canAttachOverlays()) return@post
            cursorVisibleExpected = true
            lastCursorX = x
            lastCursorY = y
            ensureCursorOverlay()
            cursorView?.triggerClickRing(x, y)
        }
    }

    fun pulseTypingRing(x: Float, y: Float) {
        mainHandler.post {
            if (!canAttachOverlays()) return@post
            cursorVisibleExpected = true
            lastCursorX = x
            lastCursorY = y
            ensureCursorOverlay()
            cursorView?.hideArrowAndPulseTypingRing(x, y)
        }
    }

    fun restoreCursorAfterTyping() {
        mainHandler.post {
            if (!canAttachOverlays()) return@post
            cursorVisibleExpected = true
            ensureCursorOverlay()
            cursorView?.restoreCursorAfterTyping()
        }
    }

    /**
     * Shows a strictly modal Allow / Deny safety popup on top of the screen while freezing the
     * cursor, logo, and Working pill until the user explicitly taps Deny or Allow.
     */
    suspend fun awaitSafetyConfirmation(title: String, description: String): Boolean =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
            fun finish(approved: Boolean) {
                if (resumed.compareAndSet(false, true)) {
                    if (cont.isActive) {
                        cont.resumeWith(Result.success(approved))
                    }
                }
            }
            val showRunnable = Runnable {
                if (!cont.isActive || resumed.get()) return@Runnable
                dismissConfirmOverlayLocked(notify = true)
                if (!canAttachOverlays()) {
                    finish(false)
                    return@Runnable
                }
                cursorView?.setFrozen(true)
                workingHudView?.setFrozen(true)

                val view = SafetyConfirmOverlayView(
                    context = context,
                    title = title,
                    description = description,
                    onDecision = { approved ->
                        dismissConfirmOverlayLocked(notify = false)
                        finish(approved)
                    }
                )
                confirmDismissCallback = { finish(false) }

                val attached = addWithBestHost(view) { overlayType ->
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        overlayType,
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                            } else {
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                            }
                        }
                    }
                }
                if (attached != null) {
                    confirmOverlayView = view
                    confirmOverlayWm = attached.first
                } else {
                    confirmDismissCallback = null
                    cursorView?.setFrozen(false)
                    workingHudView?.setFrozen(false)
                    finish(false)
                }
            }
            cont.invokeOnCancellation {
                mainHandler.removeCallbacks(showRunnable)
                runOnMain {
                    dismissConfirmOverlayLocked(notify = false)
                }
            }
            mainHandler.post(showRunnable)
        }

    private fun dismissConfirmOverlayLocked(notify: Boolean) {
        val view = confirmOverlayView
        val hostWm = confirmOverlayWm
        val cb = confirmDismissCallback
        confirmOverlayView = null
        confirmOverlayWm = null
        confirmDismissCallback = null
        if (view != null) {
            safeRemove(view, hostWm)
        }
        cursorView?.setFrozen(false)
        workingHudView?.setFrozen(false)
        if (notify) {
            cb?.invoke()
        }
    }

    fun flashBlocked(@Suppress("UNUSED_PARAMETER") reason: String) {
        // Intentionally silent on screen: only cursor, HUD pill, and logo appear over other apps.
    }

    fun flashError(@Suppress("UNUSED_PARAMETER") reason: String) {
        // Intentionally silent on screen: only cursor, HUD pill, and logo appear over other apps.
    }

    private fun showWorkingHudFallbackOnly(state: HudState) {
        if (!canDrawOverlays()) return
        val view = WorkingHudOverlayView(
            context = context,
            initialState = state,
            onStopClick = { onStopWorking?.invoke() }
        )
        view.alpha = 1f
        val hudY = computeWorkingHudY(view)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = hudY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        if (safeAdd(wm, view, params)) {
            workingHudView = view
            workingHudWm = wm
            hudIsA11y = false
            workingHudBottomPx = hudY + view.hudTopPaddingPx + view.hudContentHeightPx
        }
    }

    private fun ensureCursorOverlay(allowA11y: Boolean = true) {
        val existing = cursorView
        val a11yAvailable = allowA11y && SlideXAccessibilityService.instance != null
        if (existing != null &&
            existing.parent != null &&
            existing.isAttachedToWindow &&
            (!a11yAvailable || cursorIsA11y)
        ) {
            return
        }
        if (existing != null) {
            val (px, py) = existing.currentPosition()
            if (px > 0f || py > 0f) {
                lastCursorX = px
                lastCursorY = py
            }
            safeRemove(existing, cursorWm)
            cursorView = null
            cursorWm = null
            cursorIsA11y = false
        }
        val view = CursorOverlayView(context).apply {
            if (lastCursorX > 0f || lastCursorY > 0f) {
                setInitialPosition(lastCursorX, lastCursorY)
            }
        }
        val attached = addWithBestHost(view, allowA11y = allowA11y) { overlayType ->
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
        }
        if (attached != null) {
            cursorView = view
            cursorWm = attached.first
            cursorIsA11y = attached.second
        }
    }

    private fun addWithBestHost(
        view: View,
        allowA11y: Boolean = true,
        buildParams: (overlayType: Int) -> WindowManager.LayoutParams
    ): Pair<WindowManager, Boolean>? {
        if (allowA11y) {
            val a11y = SlideXAccessibilityService.instance
            val a11yWm = a11y?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (a11yWm != null) {
                val params = buildParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                if (safeAdd(a11yWm, view, params)) {
                    return a11yWm to true
                }
            }
        }
        if (canDrawOverlays()) {
            val params = buildParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            if (safeAdd(wm, view, params)) {
                return wm to false
            }
        }
        return null
    }

    private fun safeAdd(hostWm: WindowManager, view: View, params: WindowManager.LayoutParams): Boolean {
        return try {
            if (!view.isAttachedToWindow) hostWm.addView(view, params)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun safeRemove(view: View?, hostWm: WindowManager?) {
        if (view == null) return
        val preferred = hostWm ?: wm
        try {
            if (view.parent != null || view.isAttachedToWindow) {
                preferred.removeViewImmediate(view)
            }
        } catch (_: Exception) {
            if (preferred !== wm) {
                try {
                    if (view.parent != null || view.isAttachedToWindow) wm.removeViewImmediate(view)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun computeSafeTopPx(): Int {
        val statusResId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val fallbackTop = if (statusResId > 0) {
            context.resources.getDimensionPixelSize(statusResId)
        } else {
            dp(28)
        }
        val insetTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                wm.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                    )
                    .top
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }
        return maxOf(insetTop, fallbackTop).coerceAtLeast(dp(24))
    }

    private fun computeWorkingHudY(view: WorkingHudOverlayView): Int {
        val safeTop = computeSafeTopPx()
        // Place the visible top edge of the logo cleanly 8dp below the status bar / camera cutout
        return (safeTop + dp(8) - view.hudTopPaddingPx).coerceAtLeast(safeTop + dp(2))
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
