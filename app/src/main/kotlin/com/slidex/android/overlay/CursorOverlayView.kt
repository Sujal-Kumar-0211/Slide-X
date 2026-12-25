package com.slidex.android.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Choreographer
import android.view.View
import com.slidex.android.R
import com.slidex.core.model.GuideShape
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Full-screen NON-TOUCHABLE Choreographer-driven (60/90/120Hz) overlay rendering:
 * 1. Exact black pointer cursor (exported pixel-for-pixel from reference PNG)
 *    - Idle / Moving: cursor arrow ONLY (no circle!)
 *    - On Click / Double-Tap: exact concentric white/gray click ring synced at hotspot tip
 * 2. Typing mode: black arrow HIDDEN, exact white/gray ring pulses over each typed character
 * 3. Visual guide annotations (point / circle / arrow / rect box)
 */
class CursorOverlayView(context: Context) : View(context), Choreographer.FrameCallback {

    private val arrowBitmap: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.cursor_arrow)
    private val ringBitmap: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.cursor_click_ring)

    // Exact normalized tip hotspot measured from exported cursor_arrow.png
    private val hotspotNormX = 0.0582f
    private val hotspotNormY = 0.0539f

    private val density = resources.displayMetrics.density
    private val cursorDrawWidthPx = 42f * density
    private val cursorDrawHeightPx = cursorDrawWidthPx * (arrowBitmap.height.toFloat() / arrowBitmap.width.coerceAtLeast(1))
    private val baseRingSizePx = 38f * density
    private val typingRingSizePx = 28f * density

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val guideStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        color = Color.parseColor("#00C853")
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val guideFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(46, 0, 200, 83)
    }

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
    private val clickRingDurationNanos = 420_000_000L

    // Typing ring state (shown ONLY per letter while typing, arrow hidden!)
    private var typingRingActive = false
    private var typingRingX = 0f
    private var typingRingY = 0f
    private var typingRingStartNanos = 0L
    private val typingRingDurationNanos = 240_000_000L

    // Guide annotation state
    private var guideActive = false
    private var guideShape = GuideShape.POINT
    private var guideX = 0f
    private var guideY = 0f
    private var guideToX = 0f
    private var guideToY = 0f
    private var guideRadius = 64f
    private var guideWidth = 180f
    private var guideHeight = 72f
    private var guideStartNanos = 0L
    private val guideDurationNanos = 2_000_000_000L

    private val dstRect = RectF()
    private val guideRect = RectF()
    private val arrowPath = Path()
    private val pendingRunnables = mutableListOf<Runnable>()

    private var frameScheduled = false
    private var stayVisibleWhenIdle = false
    private var idleHideTimeNanos = 0L

    private val choreographer = Choreographer.getInstance()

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
        arrowScale = 1f
        moving = false
        clickRingActive = false
        idleHideTimeNanos = 0L
        ensureFrameLoop()
    }

    /** Computes exact deterministic glide duration matching the Choreographer curve. */
    fun estimateMoveDurationMs(x: Float, y: Float, speedMultiplier: Float): Long {
        val sx = if (cursorVisible) curX else x
        val sy = if (cursorVisible) curY else y
        val distance = hypot(x - sx, y - sy)
        val baseMs = (135f + distance * 0.24f).coerceIn(120f, 400f)
        return (baseMs / speedMultiplier.coerceIn(0.6f, 2.0f)).toLong().coerceIn(85L, 620L)
    }

    fun moveToSmooth(x: Float, y: Float, speedMultiplier: Float = 1.0f): Long {
        val durationMs = estimateMoveDurationMs(x, y, speedMultiplier)
        moveToExactDuration(x, y, durationMs)
        return durationMs
    }

    fun moveToExactDuration(x: Float, y: Float, durationMs: Long) {
        if (!cursorVisible) {
            if (curX == 0f && curY == 0f) {
                curX = x
                curY = y
            }
            cursorVisible = true
            cursorAlpha = 1f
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
        guideShape = shape
        guideX = x
        guideY = y
        guideToX = toX
        guideToY = toY
        guideRadius = radiusPx
        guideWidth = widthPx
        guideHeight = heightPx
        guideStartNanos = System.nanoTime()
        guideActive = true
        ensureFrameLoop()
    }

    fun showBlockedFlash() {
        cancelPendingDemo()
        cursorVisible = false
        cursorAlpha = 0f
        clickRingActive = false
        typingRingActive = false
        guideActive = false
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
        guideActive = false
        stopFrameLoop()
        invalidate()
    }

    fun runDemoSequence(speedMultiplier: Float) {
        cancelPendingDemo()
        val w = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val p1x = w * 0.24f
        val p1y = h * 0.40f
        val p2x = w * 0.74f
        val p2y = h * 0.56f

        val d1 = moveToSmooth(p1x, p1y, speedMultiplier)
        scheduleDemo(d1) {
            triggerClickRing(p1x, p1y)
            scheduleDemo(340L) {
                val d2 = moveToSmooth(p2x, p2y, speedMultiplier)
                scheduleDemo(d2) {
                    triggerClickRing(p2x, p2y)
                    scheduleDemo(380L) {
                        // Show green Skydive box annotation preview
                        showGuide(GuideShape.RECT, w * 0.50f, h * 0.72f, w * 0.50f, h * 0.72f, 64f, w * 0.62f, 52f * density)
                        // Demo typing ring sequence with black arrow hidden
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
        if (!frameScheduled) {
            frameScheduled = true
            choreographer.postFrameCallback(this)
        }
    }

    private fun stopFrameLoop() {
        if (frameScheduled) {
            frameScheduled = false
            choreographer.removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        var keepRunning = false

        if (moving) {
            val t = ((frameTimeNanos - moveStartNanos).toFloat() / moveDurationNanos.coerceAtLeast(1L)).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t) * (1f - t) * (1f - t)
            curX = startX + (targetX - startX) * eased
            curY = startY + (targetY - startY) * eased
            if (t >= 1f) moving = false else keepRunning = true
        }

        if (arrowScale < 0.999f) {
            arrowScale += (1f - arrowScale) * 0.24f
            keepRunning = true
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

        if (guideActive) {
            val p = (frameTimeNanos - guideStartNanos).toFloat() / guideDurationNanos
            if (p >= 1f) guideActive = false else keepRunning = true
        }

        if (!stayVisibleWhenIdle && cursorVisible && !moving && !clickRingActive && idleHideTimeNanos > 0L) {
            if (frameTimeNanos > idleHideTimeNanos) {
                cursorAlpha = (cursorAlpha - 0.06f).coerceAtLeast(0f)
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
        val now = System.nanoTime()

        // Layer 1: Skydive visual guide annotations (point / circle / arrow / rect box)
        if (guideActive) {
            val p = ((now - guideStartNanos).toFloat() / guideDurationNanos).coerceIn(0f, 1f)
            val alpha = when {
                p < 0.12f -> p / 0.12f
                p > 0.78f -> (1f - p) / 0.22f
                else -> 1f
            }
            val pulse = 1f + 0.055f * sin(p * 12f)
            guideStrokePaint.alpha = (alpha * 245).toInt()
            guideFillPaint.alpha = (alpha * 44).toInt()
            when (guideShape) {
                GuideShape.POINT -> {
                    val r = 22f * density * pulse
                    canvas.drawCircle(guideX, guideY, r, guideFillPaint)
                    canvas.drawCircle(guideX, guideY, r, guideStrokePaint)
                }
                GuideShape.CIRCLE -> {
                    val r = guideRadius * pulse
                    canvas.drawCircle(guideX, guideY, r, guideFillPaint)
                    canvas.drawCircle(guideX, guideY, r, guideStrokePaint)
                }
                GuideShape.RECT -> {
                    val hw = (guideWidth / 2f) * pulse
                    val hh = (guideHeight / 2f) * pulse
                    guideRect.set(guideX - hw, guideY - hh, guideX + hw, guideY + hh)
                    val corner = 16f * density
                    canvas.drawRoundRect(guideRect, corner, corner, guideFillPaint)
                    canvas.drawRoundRect(guideRect, corner, corner, guideStrokePaint)
                }
                GuideShape.ARROW -> {
                    canvas.drawLine(guideX, guideY, guideToX, guideToY, guideStrokePaint)
                    val angle = atan2((guideToY - guideY).toDouble(), (guideToX - guideX).toDouble())
                    val head = 16f * density
                    arrowPath.reset()
                    arrowPath.moveTo(guideToX, guideToY)
                    arrowPath.lineTo((guideToX - head * cos(angle - 0.5)).toFloat(), (guideToY - head * sin(angle - 0.5)).toFloat())
                    arrowPath.moveTo(guideToX, guideToY)
                    arrowPath.lineTo((guideToX - head * cos(angle + 0.5)).toFloat(), (guideToY - head * sin(angle + 0.5)).toFloat())
                    canvas.drawPath(arrowPath, guideStrokePaint)
                }
            }
        }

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

    override fun onDetachedFromWindow() {
        cancelPendingDemo()
        stopFrameLoop()
        super.onDetachedFromWindow()
    }
}
