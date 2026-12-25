package com.slidex.android.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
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
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.slidex.android.R
import com.slidex.core.model.GuideShape
import com.slidex.core.model.SafetyDecision
import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs

/**
 * Hardened, leak-free WindowManager overlay controller:
 * - Zero race condition on cursor glide timing (suspends until exact animation duration returns)
 * - Cutout-aligned full-screen CursorOverlayView (exact pixel match to AccessibilityNodeInfo bounds)
 * - Draggable floating bubble with smooth spring snap-to-edge + safe screen clamping
 * - Auto-focused English text command pill with Close button
 * - Safe Tier-2 confirmation cancellation on detach/stop
 */
class FloatingOverlayController(
    private val context: Context,
    private val onVoiceTap: () -> Unit,
    private val onTextSubmit: (String) -> Unit,
    private val onStopTap: () -> Unit
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var cursorView: CursorOverlayView? = null
    private var bubbleView: FrameLayout? = null
    private var bubbleRingDrawable: GradientDrawable? = null
    private var inputOverlay: LinearLayout? = null
    private var confirmOverlay: LinearLayout? = null
    private var statusToastView: TextView? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null
    private var snapAnimator: ValueAnimator? = null
    private var runningState = false

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun attachOverlays() {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            ensureBubbleOverlay()
        }
    }

    fun dismissPendingConfirmation() {
        mainHandler.post {
            pendingConfirm?.complete(false)
            pendingConfirm = null
            safeRemove(confirmOverlay)
            confirmOverlay = null
        }
    }

    fun detachAll() {
        mainHandler.post {
            snapAnimator?.cancel()
            snapAnimator = null
            pendingConfirm?.complete(false)
            pendingConfirm = null
            safeRemove(inputOverlay); inputOverlay = null
            safeRemove(confirmOverlay); confirmOverlay = null
            safeRemove(statusToastView); statusToastView = null
            safeRemove(bubbleView); bubbleView = null
            cursorView?.hideAll()
            safeRemove(cursorView); cursorView = null
        }
    }

    fun setBubbleState(listening: Boolean, running: Boolean, blocked: Boolean = false) {
        runningState = running
        mainHandler.post {
            val strokeColor = when {
                blocked -> Color.parseColor("#EF4444")
                listening -> Color.parseColor("#00E676")
                running -> Color.parseColor("#10B981")
                else -> Color.parseColor("#00C853")
            }
            bubbleRingDrawable?.setStroke(dp(if (listening || running) 3 else 2), strokeColor)
            bubbleView?.animate()
                ?.scaleX(if (listening) 1.14f else if (running) 1.06f else 1.0f)
                ?.scaleY(if (listening) 1.14f else if (running) 1.06f else 1.0f)
                ?.setDuration(140L)
                ?.start()
        }
    }

    /** Suspends until cursor glide starts on main thread and returns exact duration in ms. */
    suspend fun moveCursorSmooth(x: Float, y: Float, speedMultiplier: Float): Long =
        suspendCoroutine { cont ->
            mainHandler.post {
                if (!canDrawOverlays()) {
                    cont.resume(0L)
                    return@post
                }
                ensureCursorOverlay()
                val duration = cursorView?.moveToSmooth(x, y, speedMultiplier) ?: 0L
                cont.resume(duration)
            }
        }

    fun moveCursorExactDuration(x: Float, y: Float, durationMs: Long) {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.moveToExactDuration(x, y, durationMs)
        }
    }

    fun triggerClickRing(x: Float, y: Float) {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.triggerClickRing(x, y)
        }
    }

    fun pulseTypingRing(x: Float, y: Float) {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.hideArrowAndPulseTypingRing(x, y)
        }
    }

    fun showGuide(
        shape: GuideShape,
        x: Float,
        y: Float,
        toX: Float,
        toY: Float,
        radiusPx: Float,
        widthPx: Float = 180f,
        heightPx: Float = 72f
    ) {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.showGuide(shape, x, y, toX, toY, radiusPx, widthPx, heightPx)
        }
    }

    fun flashBlocked(reason: String) {
        mainHandler.post {
            cursorView?.showBlockedFlash()
            setBubbleState(listening = false, running = false, blocked = true)
            showBriefPill(reason, Color.parseColor("#DC2626"))
            mainHandler.postDelayed({
                setBubbleState(listening = false, running = false, blocked = false)
            }, 1400L)
        }
    }

    fun runCursorDemo(speedMultiplier: Float) {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.runDemoSequence(speedMultiplier)
        }
    }

    suspend fun showConfirmOverlay(decision: SafetyDecision): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        mainHandler.post {
            if (!canDrawOverlays()) {
                deferred.complete(false)
                return@post
            }
            pendingConfirm?.complete(false)
            pendingConfirm = deferred
            safeRemove(confirmOverlay)

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F2111A15"))
                    cornerRadius = dp(20).toFloat()
                    setStroke(dp(1), Color.parseColor("#F59E0B"))
                }
            }
            val title = TextView(context).apply {
                text = "Safety Check"
                setTextColor(Color.parseColor("#FBBF24"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            }
            val desc = TextView(context).apply {
                text = if (decision.label.isNotBlank()) "${decision.reason}\nTarget: ${decision.label}" else decision.reason
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(6), 0, dp(12))
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val cancelBtn = Button(context).apply {
                text = "Cancel"
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2A362F"))
                    cornerRadius = dp(12).toFloat()
                }
                setOnClickListener {
                    pendingConfirm = null
                    safeRemove(confirmOverlay); confirmOverlay = null
                    deferred.complete(false)
                }
            }
            val allowBtn = Button(context).apply {
                text = "Allow"
                setTextColor(Color.BLACK)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#00C853"))
                    cornerRadius = dp(12).toFloat()
                }
                setOnClickListener {
                    pendingConfirm = null
                    safeRemove(confirmOverlay); confirmOverlay = null
                    deferred.complete(true)
                }
            }
            row.addView(cancelBtn, LinearLayout.LayoutParams(dp(96), dp(40)).apply { marginEnd = dp(8) })
            row.addView(allowBtn, LinearLayout.LayoutParams(dp(96), dp(40)))
            card.addView(title)
            card.addView(desc)
            card.addView(row)

            val params = WindowManager.LayoutParams(
                (context.resources.displayMetrics.widthPixels * 0.88f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(90)
            }
            confirmOverlay = card
            safeAdd(card, params)
        }
        return deferred.await()
    }

    private fun toggleCommandInputOverlay() {
        if (inputOverlay != null) {
            safeRemove(inputOverlay); inputOverlay = null
            return
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F4101A14"))
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.parseColor("#00C853"))
            }
        }
        val edit = EditText(context).apply {
            hint = "English command..."
            setHintTextColor(Color.parseColor("#8CA396"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setOnEditorActionListener { v, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    val text = v.text?.toString().orEmpty().trim()
                    safeRemove(inputOverlay); inputOverlay = null
                    if (text.isNotEmpty()) onTextSubmit(text)
                    true
                } else false
            }
        }
        val closeBtn = Button(context).apply {
            text = "X"
            setTextColor(Color.parseColor("#B8C9BF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2E24"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                safeRemove(inputOverlay); inputOverlay = null
            }
        }
        val micBtn = Button(context).apply {
            text = "Mic"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2E24"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                safeRemove(inputOverlay); inputOverlay = null
                onVoiceTap()
            }
        }
        val goBtn = Button(context).apply {
            text = "Go"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00C853"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                val text = edit.text?.toString().orEmpty().trim()
                safeRemove(inputOverlay); inputOverlay = null
                if (text.isNotEmpty()) onTextSubmit(text)
            }
        }
        box.addView(edit, LinearLayout.LayoutParams(0, dp(42), 1f))
        box.addView(micBtn, LinearLayout.LayoutParams(dp(50), dp(36)).apply { marginStart = dp(4) })
        box.addView(goBtn, LinearLayout.LayoutParams(dp(48), dp(36)).apply { marginStart = dp(4) })
        box.addView(closeBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(4) })

        val params = WindowManager.LayoutParams(
            (context.resources.displayMetrics.widthPixels * 0.94f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(76)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        }
        inputOverlay = box
        safeAdd(box, params)
        edit.postDelayed({
            edit.requestFocus()
            imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }, 80L)
    }

    private fun showBriefPill(msg: String, borderColor: Int) {
        safeRemove(statusToastView)
        val tv = TextView(context).apply {
            text = msg
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F0141A16"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), borderColor)
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(52)
        }
        statusToastView = tv
        safeAdd(tv, params)
        mainHandler.postDelayed({
            if (statusToastView === tv) {
                safeRemove(tv)
                statusToastView = null
            }
        }, 2000L)
    }

    private fun ensureCursorOverlay() {
        if (cursorView != null) return
        val view = CursorOverlayView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Align overlay (0,0) with true physical screen top-left so cursor matches getBoundsInScreen()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        cursorView = view
        safeAdd(view, params)
    }

    private fun ensureBubbleOverlay() {
        if (bubbleView != null) return
        val size = dp(54)
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels

        val ring = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(2), Color.parseColor("#00C853"))
        }
        bubbleRingDrawable = ring
        val container = FrameLayout(context).apply {
            background = ring
            elevation = dp(10).toFloat()
        }
        val logo = ImageView(context).apply {
            setImageResource(R.drawable.ic_logo_squircle)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(6)
            setPadding(pad, pad, pad, pad)
        }
        container.addView(logo, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - size - dp(10)
            y = (screenH * 0.42f).toInt()
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var longPressTriggered = false
        val longPressRunnable = Runnable {
            if (!moved) {
                longPressTriggered = true
                toggleCommandInputOverlay()
            }
        }

        container.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initX = params.x
                    initY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    moved = false
                    longPressTriggered = false
                    mainHandler.postDelayed(longPressRunnable, 360L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - touchX).toInt()
                    val dy = (ev.rawY - touchY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    params.x = (initX + dx).coerceIn(0, (screenW - size).coerceAtLeast(0))
                    params.y = (initY + dy).coerceIn(dp(28), (screenH - size - dp(40)).coerceAtLeast(dp(28)))
                    safeUpdate(container, params)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (moved) {
                        // Smooth edge-snap animation
                        val targetX = if (params.x + size / 2 < screenW / 2) dp(8) else screenW - size - dp(8)
                        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
                            duration = 220L
                            interpolator = DecelerateInterpolator(2.2f)
                            addUpdateListener { anim ->
                                params.x = anim.animatedValue as Int
                                safeUpdate(container, params)
                            }
                            start()
                        }
                    } else if (!longPressTriggered && ev.action == MotionEvent.ACTION_UP) {
                        if (runningState) onStopTap() else onVoiceTap()
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = container
        safeAdd(container, params)
    }

    private fun safeAdd(view: View, params: WindowManager.LayoutParams) {
        try {
            if (!view.isAttachedToWindow) wm.addView(view, params)
        } catch (_: Exception) {
        }
    }

    private fun safeUpdate(view: View, params: WindowManager.LayoutParams) {
        try {
            if (view.isAttachedToWindow) wm.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun safeRemove(view: View?) {
        if (view == null) return
        try {
            if (view.isAttachedToWindow) wm.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
