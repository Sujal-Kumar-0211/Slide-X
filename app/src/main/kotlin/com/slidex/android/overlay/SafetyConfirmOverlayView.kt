package com.slidex.android.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.slidex.android.R
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Compact, strictly modal Allow / Deny confirmation popup overlay modeled after
 * the Slide-X permission card design:
 * - Full-screen dimmed scrim absorbs all outside taps (cannot dismiss by tapping outside).
 * - Intercepts KEYCODE_BACK / KEYCODE_ESCAPE (user must explicitly choose Deny or Allow).
 * - Displays the Slide-X squircle logo, action-specific title, concise description, and
 *   equal-width Deny / Allow buttons.
 */
@SuppressLint("ViewConstructor")
class SafetyConfirmOverlayView(
    context: Context,
    title: String,
    description: String,
    onDecision: (Boolean) -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val resolved = AtomicBoolean(false)
    private val card: LinearLayout

    init {
        isSoundEffectsEnabled = false
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.parseColor("#6B000000"))
        // Strictly modal: tapping anywhere outside the card does nothing.
        setOnClickListener { }

        val screenWidthPx = context.resources.displayMetrics.widthPixels
        val cardWidthPx = minOf(
            (screenWidthPx - dp(56)).coerceAtLeast(dp(236)),
            dp(292)
        )
        val cardRadius = dpF(22f)

        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = false
            isSoundEffectsEnabled = false
            setPadding(dp(20), dp(22), dp(20), dp(18))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cardRadius)
                    outline.alpha = 1f
                }
            }
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = cardRadius
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#E2E8F0"))
            }
            elevation = dpF(16f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.argb(72, 0, 0, 0)
                outlineSpotShadowColor = Color.argb(110, 0, 0, 0)
            }
        }

        // Slide-X logo at top center
        val logoSize = dp(54)
        val logoRadius = dpF(13f)
        val logoWrap = FrameLayout(context).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, logoRadius)
                    outline.alpha = 1f
                }
            }
            clipToOutline = true
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = logoRadius
            }
            elevation = dpF(5f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.argb(55, 0, 0, 0)
                outlineSpotShadowColor = Color.argb(85, 0, 0, 0)
            }
        }
        val logoView = ImageView(context).apply {
            val scaled = decodeScaledLogo((logoSize * 1.4f).toInt().coerceAtLeast(logoSize))
            if (scaled != null) {
                setImageBitmap(scaled)
            } else {
                setImageResource(R.drawable.ic_logo_squircle)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Slide-X"
        }
        logoWrap.addView(logoView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        card.addView(logoWrap, LinearLayout.LayoutParams(logoSize, logoSize))

        // Main action title (e.g. "Uninstall App?", "Send Message?")
        val titleView = TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 2
        }
        card.addView(
            titleView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14)
            }
        )

        // Concise impact description
        val descView = TextView(context).apply {
            text = description
            setTextColor(Color.parseColor("#4B5563"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setLineSpacing(dpF(2f), 1.0f)
            maxLines = 4
        }
        card.addView(
            descView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        )

        // Equal-width Deny / Allow button row
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnHeight = dp(41)
        val btnRadius = dpF(11f)

        val denyBtn = buildButton(
            text = "Deny",
            textColor = Color.parseColor("#1E293B"),
            normalBg = Color.parseColor("#F3F5F8"),
            pressedBg = Color.parseColor("#E2E8F0"),
            strokeColor = Color.parseColor("#CBD5E1"),
            cornerRadius = btnRadius
        ) {
            if (resolved.compareAndSet(false, true)) {
                onDecision(false)
            }
        }
        btnRow.addView(
            denyBtn,
            LinearLayout.LayoutParams(0, btnHeight, 1f).apply {
                marginEnd = dp(5)
            }
        )

        val allowBtn = buildButton(
            text = "Allow",
            textColor = Color.WHITE,
            normalBg = Color.parseColor("#00C853"),
            pressedBg = Color.parseColor("#00AA47"),
            strokeColor = Color.parseColor("#00A844"),
            cornerRadius = btnRadius
        ) {
            if (resolved.compareAndSet(false, true)) {
                onDecision(true)
            }
        }
        btnRow.addView(
            allowBtn,
            LinearLayout.LayoutParams(0, btnHeight, 1f).apply {
                marginStart = dp(5)
            }
        )

        card.addView(
            btnRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(18)
            }
        )

        addView(
            card,
            LayoutParams(
                cardWidthPx,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        // Subtle fast pop-in animation
        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
        // Strictly modal: hardware/gesture Back and Escape must NOT dismiss the confirmation popup.
        if (event != null &&
            (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE)
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun buildButton(
        text: String,
        textColor: Int,
        normalBg: Int,
        pressedBg: Int,
        strokeColor: Int,
        cornerRadius: Float,
        onTap: () -> Unit
    ): TextView {
        val strokePx = dp(1).coerceAtLeast(1)
        val pressed = GradientDrawable().apply {
            setColor(pressedBg)
            this.cornerRadius = cornerRadius
            setStroke(strokePx, strokeColor)
        }
        val normal = GradientDrawable().apply {
            setColor(normalBg)
            this.cornerRadius = cornerRadius
            setStroke(strokePx, strokeColor)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
        return TextView(context).apply {
            this.text = text
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = true
            isSoundEffectsEnabled = false
            background = states
            setOnClickListener { onTap() }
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
