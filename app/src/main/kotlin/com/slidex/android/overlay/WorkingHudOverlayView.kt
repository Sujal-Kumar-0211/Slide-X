package com.slidex.android.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.CornerPathEffect
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.slidex.android.R
import kotlin.math.ceil
import kotlin.math.sin

enum class HudState {
    READY,
    LISTENING,
    WORKING
}

/**
 * Compact, fixed-position Slide-X status HUD anchored just below the camera cutout / status bar:
 * - Original curvy squircle Slide-X logo (56dp, corner 12.5dp, frosted mint-tinted translucency ~88% matching the pill)
 * - Logo lowered slightly (-3dp overlap) onto the top edge of the pill
 * - Matched frosted mint-glass fixed-width pill with crisp dark edge elevation shadow showing:
 *   * READY: "Ready" + passive Play triangle (0% click response)
 *   * LISTENING: "Listening" + 5 tall animated white soundwave bars pulsing with voice volume
 *   * WORKING: "Working" + Stop square (stops active AI task)
 */
class WorkingHudOverlayView(
    context: Context,
    initialState: HudState = HudState.READY,
    private val onStopClick: () -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val label: TextView
    private val logoImage: ImageView
    private val actionButton: FrameLayout
    private val actionIconView: HudActionIconView

    var hudState: HudState = initialState
        private set

    private var frozen = false

    val isWorking: Boolean
        get() = hudState == HudState.WORKING

    val hudContentHeightPx: Int
    val hudTopPaddingPx: Int

    init {
        val padH = dp(12)
        val padV = dp(8)
        hudTopPaddingPx = padV
        isSoundEffectsEnabled = false
        clipChildren = false
        clipToPadding = false
        setPadding(padH, padV, padH, padV)

        val logoSize = dp(56)
        val logoRadius = dpF(12.5f)
        val logoDrop = dp(6)
        val gap = dp(0)
        val pillHeight = dp(34)
        val buttonSize = dp(24)
        val iconBounds = dp(20)
        hudContentHeightPx = logoDrop + logoSize + gap + pillHeight

        val pillPadStart = dp(11)
        val pillPadEnd = dp(8)
        val labelMarginEnd = dp(7)

        // Layer 1: Frosted mint-glass pill with explicit rounded outline so Android casts full dark edge shadows
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = pillHeight
            setPadding(pillPadStart, 0, pillPadEnd, 0)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, pillHeight / 2f)
                    outline.alpha = 1f
                }
            }
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#DAE0FBEC"),
                    Color.parseColor("#D4C4F7DA")
                )
            ).apply {
                cornerRadius = pillHeight / 2f
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#6EEAFFEF"))
            }
            elevation = dpF(6f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.argb(155, 0, 0, 0)
                outlineSpotShadowColor = Color.argb(195, 0, 0, 0)
            }
        }

        label = TextView(context).apply {
            setTextColor(Color.parseColor("#062316"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            letterSpacing = -0.01f
            maxLines = 1
            gravity = Gravity.CENTER
        }
        val maxLabelWidthPx = maxOf(
            ceil(label.paint.measureText("Working").toDouble()).toInt(),
            ceil(label.paint.measureText("Listening").toDouble()).toInt()
        )
        val fixedPillWidth = pillPadStart + maxLabelWidthPx + labelMarginEnd + buttonSize + pillPadEnd + dp(5)
        pill.minimumWidth = fixedPillWidth
        pill.addView(
            label,
            LinearLayout.LayoutParams(
                0,
                LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = labelMarginEnd
            }
        )

        actionIconView = HudActionIconView(context, density)
        actionButton = buildActionButton(iconBounds)
        pill.addView(actionButton, LinearLayout.LayoutParams(buttonSize, buttonSize))

        val pillParams = LayoutParams(
            fixedPillWidth,
            pillHeight,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = logoDrop + logoSize + gap
        }
        addView(pill, pillParams)

        // Layer 2: Original curvy squircle logo on a 100% opaque matched mint-white backing & crisp rim
        val logoContainer = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFDEFCED"))
                cornerRadius = logoRadius
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, logoRadius)
                    outline.alpha = 1f
                }
            }
            clipToOutline = true
            alpha = 1.0f
            elevation = dpF(7f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.argb(140, 0, 0, 0)
                outlineSpotShadowColor = Color.argb(180, 0, 0, 0)
            }
        }

        val mintFrostFilter = ColorMatrixColorFilter(
            ColorMatrix().apply {
                setScale(0.87f, 0.99f, 0.93f, 1.0f)
            }
        )
        logoImage = ImageView(context).apply {
            val scaledLogo = decodeScaledLogo((logoSize * 1.25f).toInt().coerceAtLeast(logoSize))
            if (scaledLogo != null) {
                setImageBitmap(scaledLogo)
            } else {
                setImageResource(R.drawable.ic_logo_squircle)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            colorFilter = mintFrostFilter
        }
        logoContainer.addView(logoImage, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val logoRim = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = logoRadius
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#66EAFFF3"))
            }
        }
        logoContainer.addView(logoRim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val logoParams = LayoutParams(
            logoSize,
            logoSize,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = logoDrop
        }
        addView(logoContainer, logoParams)

        setHudState(initialState)
    }

    fun setFrozen(shouldFreeze: Boolean) {
        if (frozen == shouldFreeze) return
        frozen = shouldFreeze
        actionIconView.frozen = shouldFreeze
        actionButton.isEnabled = !shouldFreeze
        actionButton.isClickable = !shouldFreeze
        actionButton.importantForAccessibility = if (!shouldFreeze && hudState == HudState.WORKING) {
            View.IMPORTANT_FOR_ACCESSIBILITY_YES
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (!shouldFreeze && hudState == HudState.LISTENING) {
            actionIconView.invalidate()
        }
    }

    fun setHudState(state: HudState) {
        hudState = state
        label.text = when (state) {
            HudState.READY -> "Ready"
            HudState.LISTENING -> "Listening"
            HudState.WORKING -> "Working"
        }
        actionIconView.state = state
        actionButton.isSoundEffectsEnabled = false
        actionButton.isHapticFeedbackEnabled = false
        actionButton.isEnabled = !frozen
        actionButton.isClickable = !frozen
        actionButton.importantForAccessibility = if (!frozen && state == HudState.WORKING) {
            View.IMPORTANT_FOR_ACCESSIBILITY_YES
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        actionButton.contentDescription = when (state) {
            HudState.WORKING -> "Stop AI action"
            HudState.LISTENING -> "Listening to voice"
            HudState.READY -> "AI idle indicator"
        }
        logoImage.contentDescription = when (state) {
            HudState.WORKING -> "Slide-X working"
            HudState.LISTENING -> "Slide-X listening"
            HudState.READY -> "Slide-X ready"
        }
    }

    fun setWorking(working: Boolean) {
        setHudState(if (working) HudState.WORKING else HudState.READY)
    }

    fun updateVoiceLevel(level: Float) {
        actionIconView.setVoiceLevel(level)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildActionButton(iconSize: Int): FrameLayout {
        return FrameLayout(context).apply {
            isClickable = true
            isFocusable = false
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            stateListAnimator = null
            foreground = null
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#050505"))
            }

            addView(actionIconView, LayoutParams(iconSize, iconSize, Gravity.CENTER))

            setOnClickListener {
                // Only Stop/Pause cancels active AI work; disabled while frozen behind Allow/Deny popup.
                if (!frozen && hudState == HudState.WORKING) {
                    onStopClick()
                }
            }
        }
    }

    private class HudActionIconView(
        context: Context,
        private val density: Float
    ) : View(context) {
        private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val trianglePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
            pathEffect = CornerPathEffect(1.0f * density)
        }
        private val trianglePath = Path()
        private val barRect = RectF()
        private val barPhases = floatArrayOf(0.0f, 1.35f, 2.70f, 0.75f, 2.05f)
        private val barProfile = floatArrayOf(0.42f, 0.72f, 1.00f, 0.72f, 0.42f)

        private var targetLevel = 0.45f
        private var smoothedLevel = 0.45f
        private var waveStartMs = SystemClock.uptimeMillis()

        var frozen: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    if (!value && state == HudState.LISTENING) {
                        waveStartMs = SystemClock.uptimeMillis()
                        invalidate()
                    }
                }
            }

        var state: HudState = HudState.READY
            set(value) {
                if (field != value) {
                    field = value
                    if (value == HudState.LISTENING) {
                        waveStartMs = SystemClock.uptimeMillis()
                        smoothedLevel = 0.45f
                        targetLevel = 0.62f
                    }
                    invalidate()
                }
            }

        fun setVoiceLevel(level: Float) {
            targetLevel = level.coerceIn(0.24f, 1.0f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            when (state) {
                HudState.WORKING -> {
                    val half = 4.1f * density
                    val r = 2.0f * density
                    barRect.set(cx - half, cy - half, cx + half, cy + half)
                    canvas.drawRoundRect(barRect, r, r, whitePaint)
                }
                HudState.READY -> {
                    val halfH = 4.6f * density
                    val triW = 8.0f * density
                    val left = cx - triW / 2f + 0.8f * density
                    val right = left + triW
                    trianglePath.reset()
                    trianglePath.moveTo(left, cy - halfH)
                    trianglePath.lineTo(right, cy)
                    trianglePath.lineTo(left, cy + halfH)
                    trianglePath.close()
                    canvas.drawPath(trianglePath, trianglePaint)
                }
                HudState.LISTENING -> {
                    // Balanced wave sizing inside the 24dp circle: expressive motion with clean edge margin
                    smoothedLevel = if (targetLevel > smoothedLevel) {
                        smoothedLevel + (targetLevel - smoothedLevel) * 0.45f
                    } else {
                        smoothedLevel + (targetLevel - smoothedLevel) * 0.14f
                    }
                    val tSec = (SystemClock.uptimeMillis() - waveStartMs) / 1000f
                    val barW = 1.6f * density
                    val gapW = 1.1f * density
                    val totalW = barW * 5f + gapW * 4f
                    val startX = cx - totalW / 2f
                    val minH = 3.8f * density
                    val maxH = 13.6f * density
                    val radius = barW / 2f

                    for (i in 0 until 5) {
                        val pulse = 0.5f + 0.5f * sin((tSec * 10.5f + barPhases[i]).toDouble()).toFloat()
                        val dynamicWeight = (0.48f + smoothedLevel * 0.52f) * (0.68f + 0.32f * pulse)
                        val barH = (minH + (maxH - minH) * barProfile[i] * dynamicWeight)
                            .coerceIn(minH, maxH)
                        val left = startX + i * (barW + gapW)
                        val halfH = barH / 2f
                        barRect.set(left, cy - halfH, left + barW, cy + halfH)
                        canvas.drawRoundRect(barRect, radius, radius, whitePaint)
                    }
                    if (!frozen && isAttachedToWindow) {
                        postInvalidateOnAnimation()
                    }
                }
            }
        }
    }

    private fun decodeScaledLogo(targetPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(resources, R.drawable.ic_logo_squircle, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inScaled = false
            }
            val decoded = BitmapFactory.decodeResource(resources, R.drawable.ic_logo_squircle, opts) ?: return null
            if (decoded.width > targetPx && decoded.height > targetPx) {
                Bitmap.createScaledBitmap(decoded, targetPx, targetPx, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
    private fun dpF(value: Float): Float = value * density
}
