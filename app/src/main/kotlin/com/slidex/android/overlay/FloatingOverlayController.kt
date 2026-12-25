package com.slidex.android.overlay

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
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.slidex.core.model.GuideShape
import com.slidex.core.model.SafetyDecision
import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Clean, zero-bubble WindowManager overlay controller:
 * - NO floating app logo icon on screen — ONLY the exact pointer cursor!
 * - Cutout-aligned full-screen NON-TOUCHABLE CursorOverlayView
 * - Transient Tier-2 confirmation overlay when sensitive non-payment actions need approval
 * - Brief top pill only when a payment/policy action is blocked
 */
class FloatingOverlayController(
    private val context: Context
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var cursorView: CursorOverlayView? = null
    private var confirmOverlay: LinearLayout? = null
    private var statusToastView: TextView? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun attachAndShowCursor() {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.showIdleCursor()
        }
    }

    fun showIdleCursor() {
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            ensureCursorOverlay()
            cursorView?.showIdleCursor()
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
            pendingConfirm?.complete(false)
            pendingConfirm = null
            safeRemove(confirmOverlay); confirmOverlay = null
            safeRemove(statusToastView); statusToastView = null
            cursorView?.hideAll()
            safeRemove(cursorView); cursorView = null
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
            showBriefPill(reason, Color.parseColor("#DC2626"))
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

    private fun safeAdd(view: View, params: WindowManager.LayoutParams) {
        try {
            if (!view.isAttachedToWindow) wm.addView(view, params)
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
