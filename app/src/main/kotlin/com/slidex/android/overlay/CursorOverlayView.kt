package com.slidex.android.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import android.view.View
import com.slidex.android.R
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Full-screen NON-TOUCHABLE Choreographer-driven (60/90/120Hz) overlay rendering:
 * 1. Exact black pointer cursor (exported pixel-for-pixel from reference PNG, pre-scaled for low GPU cost)
 *    - Idle / Moving: cursor arrow ONLY (no circle!)
 *    - On Click / Double-Tap: exact concentric white/gray click ring synced at hotspot tip
 * 2. Typing mode: black arrow HIDDEN, exact white/gray ring pulses over each typed character
 */
class CursorOverlayView(context: Context) : View(context), Choreographer.FrameCallback {

    private val density = resources.displayMetrics.density
    private val cursorDrawWidthPx = 22f * density
    private val baseRingSizePx = 24f * density
    private val typingRingSizePx = 18f * density

    private val arrowBitmap: Bitmap = decodeScaledBitmap(
        R.drawable.cursor_arrow,
        ceil(cursorDrawWidthPx * 1.5f).toInt().coerceAtLeast(32)
    )
    private val ringBitmap: Bitmap = decodeScaledBitmap(
        R.drawable.cursor_click_ring,
        ceil(baseRingSizePx * 1.6f).toInt().coerceAtLeast(32)
    )

    // Exact normalized tip hotspot measured from exported cursor_arrow.png
    private val hotspotNormX = 0.0582f
    private val hotspotNormY = 0.0539f

    private val cursorDrawHeightPx = cursorDrawWidthPx * (arrowBitmap.height.toFloat() / arrowBitmap.width.coerceAtLeast(1))

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Cursor state
    private var cursorVisible = false
    private var curX = 0f
    private var curY = 0f
    private var startX = 0f
    private var startY = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var moveStartNanos = 0L
    private var moveDurationNanos = 0L
    private var moving = false
    private var cursorAlpha = 0f
    private var arrowScale = 1f

    // Click ring state (shown ONLY during tap/double-tap/long-press!)
    private var clickRingActive = false
    private var clickRingX = 0f
    private var clickRingY = 0f
    private var clickRingStartNanos = 0L
    private val clickRingDurationNanos = 380_000_000L

    // Typing ring state (shown ONLY per letter while typing, arrow hidden!)
    private var typingRingActive = false
    private var typingRingX = 0f
    private var typingRingY = 0f
    private var typingRingStartNanos = 0L
    private val typingRingDurationNanos = 220_000_000L

    private val dstRect = RectF()
    private val pendingRunnables = mutableListOf<Runnable>()

    private var frameScheduled = false
    private var lastFrameTimeNanos = 0L
    private var stayVisibleWhenIdle = true
    private var idleHideTimeNanos = 0L
    private var frozen = false

    private val choreographer = Choreographer.getInstance()

    fun currentPosition(): Pair<Float, Float> = curX to curY

    /** Freezes cursor position and cancels any active glide/ring animation while a modal popup is shown. */
    fun setFrozen(shouldFreeze: Boolean) {
        if (frozen == shouldFreeze) return
        frozen = shouldFreeze
        if (shouldFreeze) {
            cancelPendingDemo()
            moving = false
            clickRingActive = false
            typingRingActive = false
            stopFrameLoop()
            invalidate()
        } else {
            invalidate()
        }
    }

    fun setInitialPosition(x: Float, y: Float) {
        if (x > 0f || y > 0f) {
            curX = x
            curY = y
        }
    }

    /** Shows the exact black pointer arrow immediately and keeps it visible while Slide-X is ON. */
    fun showIdleCursor() {
        stayVisibleWhenIdle = true
        val w = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        if (curX == 0f && curY == 0f) {
            curX = w * 0.72f
            curY = h * 0.46f
        }
        cursorVisible = true
        cursorAlpha = 1f
        if (!clickRingActive) {
            arrowScale = 1f
        }
        moving = false
        idleHideTimeNanos = 0L
        ensureFrameLoop()
    }

    private fun resolvedStartPoint(targetX: Float, targetY: Float): Pair<Float, Float> {
        if (cursorVisible || (curX != 0f || curY != 0f)) return curX to curY
        return if (width > 0 && height > 0) (width * 0.5f) to (height * 0.62f) else targetX to targetY
    }

    /** Computes visible, silky-smooth pointer glide duration (210-520ms at 60-120Hz). */
    fun estimateMoveDurationMs(x: Float, y: Float): Long {
        val (sx, sy) = resolvedStartPoint(x, y)
        val distance = hypot(x - sx, y - sy)
        if (distance < 4f) return 60L
        return (210f + distance * 0.30f).toLong().coerceIn(210L, 520L)
    }

    fun moveToSmooth(x: Float, y: Float): Long {
        val durationMs = estimateMoveDurationMs(x, y)
        moveToExactDuration(x, y, durationMs)
        return durationMs
    }

    fun moveToExactDuration(x: Float, y: Float, durationMs: Long) {
        if (!cursorVisible) {
            if (curX == 0f && curY == 0f) {
                val (sx, sy) = resolvedStartPoint(x, y)
                curX = sx
                curY = sy
            }
            cursorVisible = true
            cursorAlpha = 1f
            arrowScale = 1f
        }
        startX = curX
        startY = curY
        targetX = x
        targetY = y
        moveStartNanos = System.nanoTime()
        moveDurationNanos = durationMs.coerceIn(60L, 1_200L) * 1_000_000L
        moving = true
        idleHideTimeNanos = if (stayVisibleWhenIdle) 0L else moveStartNanos + moveDurationNanos + 2_200_000_000L
        ensureFrameLoop()
    }

    fun triggerClickRing(x: Float, y: Float) {
        curX = x
        curY = y
        clickRingX = x
        clickRingY = y
        clickRingStartNanos = System.nanoTime()
        clickRingActive = true
        arrowScale = 0.88f
        cursorVisible = true
        cursorAlpha = 1f
        idleHideTimeNanos = if (stayVisibleWhenIdle) 0L else clickRingStartNanos + 2_200_000_000L
        ensureFrameLoop()
    }

    fun hideArrowAndPulseTypingRing(x: Float, y: Float) {
        // Keep cursor position synced to the active typing spot so it NEVER snaps back afterwards!
        curX = x
        curY = y
        // Strictly hide black arrow cursor while typing!
        cursorVisible = false
        cursorAlpha = 0f
        moving = false
        clickRingActive = false

        typingRingX = x
        typingRingY = y
        typingRingStartNanos = System.nanoTime()
        typingRingActive = true
        ensureFrameLoop()
    }

    /** Restores the pointer arrow right after typing finishes without cancelling active ring fades. */
    fun restoreCursorAfterTyping() {
        stayVisibleWhenIdle = true
        cursorVisible = true
        cursorAlpha = 1f
        arrowScale = 1f
        moving = false
        idleHideTimeNanos = 0L
        ensureFrameLoop()
    }

    fun showBlockedFlash() {
        cancelPendingDemo()
        cursorVisible = false
        cursorAlpha = 0f
        clickRingActive = false
        typingRingActive = false
        invalidate()
    }

    fun hideAll() {
        cancelPendingDemo()
        stayVisibleWhenIdle = false
        cursorVisible = false
        cursorAlpha = 0f
        moving = false
        clickRingActive = false
        typingRingActive = false
        stopFrameLoop()
        invalidate()
    }

    fun runDemoSequence() {
        cancelPendingDemo()
        val w = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val p1x = w * 0.24f
        val p1y = h * 0.40f
        val p2x = w * 0.74f
        val p2y = h * 0.56f

        val d1 = moveToSmooth(p1x, p1y)
        scheduleDemo(d1) {
            triggerClickRing(p1x, p1y)
            scheduleDemo(340L) {
                val d2 = moveToSmooth(p2x, p2y)
                scheduleDemo(d2) {
                    triggerClickRing(p2x, p2y)
                    scheduleDemo(380L) {
                        for (i in 0..6) {
                            scheduleDemo(i * 105L) {
                                hideArrowAndPulseTypingRing(w * 0.26f + i * 24f * density, h * 0.72f)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun scheduleDemo(delayMs: Long, block: () -> Unit) {
        val r = object : Runnable {
            override fun run() {
                pendingRunnables.remove(this)
                if (isAttachedToWindow) block()
            }
        }
        pendingRunnables.add(r)
        postDelayed(r, delayMs)
    }

    private fun cancelPendingDemo() {
        pendingRunnables.forEach { removeCallbacks(it) }
        pendingRunnables.clear()
    }

    private fun ensureFrameLoop() {
        if (frozen) {
            invalidate()
            return
        }
        if (!frameScheduled) {
            frameScheduled = true
            lastFrameTimeNanos = 0L
            choreographer.postFrameCallback(this)
        }
    }

    private fun stopFrameLoop() {
        if (frameScheduled) {
            frameScheduled = false
            lastFrameTimeNanos = 0L
            choreographer.removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (frozen) {
            frameScheduled = false
            return
        }
        val dtSec = if (lastFrameTimeNanos > 0L) {
            ((frameTimeNanos - lastFrameTimeNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        } else {
            1f / 60f
        }
        lastFrameTimeNanos = frameTimeNanos

        var keepRunning = false

        if (moving) {
            val t = ((frameTimeNanos - moveStartNanos).toFloat() / moveDurationNanos.coerceAtLeast(1L)).coerceIn(0f, 1f)
            // Smooth cubic ease-in-out so the cursor visibly glides and settles softly on target
            val eased = if (t < 0.5f) {
                4f * t * t * t
            } else {
                val f = -2f * t + 2f
                1f - (f * f * f) / 2f
            }
            curX = startX + (targetX - startX) * eased
            curY = startY + (targetY - startY) * eased
            if (t >= 1f) moving = false else keepRunning = true
        }

        if (arrowScale < 0.999f) {
            val factor = 1f - exp(-18f * dtSec)
            arrowScale += (1f - arrowScale) * factor
            if (arrowScale >= 0.999f) arrowScale = 1f else keepRunning = true
        } else {
            arrowScale = 1f
        }

        if (clickRingActive) {
            val p = (frameTimeNanos - clickRingStartNanos).toFloat() / clickRingDurationNanos
            if (p >= 1f) clickRingActive = false else keepRunning = true
        }

        if (typingRingActive) {
            val p = (frameTimeNanos - typingRingStartNanos).toFloat() / typingRingDurationNanos
            if (p >= 1f) typingRingActive = false else keepRunning = true
        }

        if (!stayVisibleWhenIdle && cursorVisible && !moving && !clickRingActive && idleHideTimeNanos > 0L) {
            if (frameTimeNanos > idleHideTimeNanos) {
                cursorAlpha = (cursorAlpha - 3.6f * dtSec).coerceAtLeast(0f)
                if (cursorAlpha <= 0f) cursorVisible = false else keepRunning = true
            } else {
                keepRunning = true
            }
        }

        invalidate()

        if (keepRunning) {
            choreographer.postFrameCallback(this)
        } else {
            frameScheduled = false
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = if (lastFrameTimeNanos > 0L) lastFrameTimeNanos else System.nanoTime()

        // Layer 2: Click ring (ONLY when clicking, hotspot centered)
        if (clickRingActive) {
            val p = ((now - clickRingStartNanos).toFloat() / clickRingDurationNanos).coerceIn(0f, 1f)
            val eased = 1f - (1f - p) * (1f - p)
            val size = baseRingSizePx * (0.72f + 0.56f * eased)
            val half = size / 2f
            bitmapPaint.alpha = ((1f - p * p) * 255).toInt().coerceIn(0, 255)
            dstRect.set(clickRingX - half, clickRingY - half, clickRingX + half, clickRingY + half)
            canvas.drawBitmap(ringBitmap, null, dstRect, bitmapPaint)
        }

        // Layer 3: Typing ring (ONLY per typed letter, arrow hidden!)
        if (typingRingActive) {
            val p = ((now - typingRingStartNanos).toFloat() / typingRingDurationNanos).coerceIn(0f, 1f)
            val size = typingRingSizePx * (0.76f + 0.34f * p)
            val half = size / 2f
            bitmapPaint.alpha = ((1f - p) * 255).toInt().coerceIn(0, 255)
            dstRect.set(typingRingX - half, typingRingY - half, typingRingX + half, typingRingY + half)
            canvas.drawBitmap(ringBitmap, null, dstRect, bitmapPaint)
        }

        // Layer 4: Exact black pointer cursor arrow
        if (cursorVisible && cursorAlpha > 0.01f) {
            val w = cursorDrawWidthPx * arrowScale
            val h = cursorDrawHeightPx * arrowScale
            val drawLeft = curX - w * hotspotNormX
            val drawTop = curY - h * hotspotNormY
            bitmapPaint.alpha = (cursorAlpha * 255).toInt().coerceIn(0, 255)
            dstRect.set(drawLeft, drawTop, drawLeft + w, drawTop + h)
            canvas.drawBitmap(arrowBitmap, null, dstRect, bitmapPaint)
        }
    }

    private fun decodeScaledBitmap(resId: Int, targetWidthPx: Int): Bitmap {
        val raw = BitmapFactory.decodeResource(
            resources,
            resId,
            BitmapFactory.Options().apply { inScaled = false }
        ) ?: return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        if (raw.width <= targetWidthPx) return raw
        val targetHeightPx = (targetWidthPx * (raw.height.toFloat() / raw.width.coerceAtLeast(1)))
            .toInt()
            .coerceAtLeast(1)
        return Bitmap.createScaledBitmap(raw, targetWidthPx, targetHeightPx, true).also {
            if (it !== raw) raw.recycle()
        }
    }

    override fun onDetachedFromWindow() {
        cancelPendingDemo()
        stopFrameLoop()
        super.onDetachedFromWindow()
    }
}
