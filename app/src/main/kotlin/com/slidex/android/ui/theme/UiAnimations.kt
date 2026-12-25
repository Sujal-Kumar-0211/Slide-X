package com.slidex.android.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * GSAP-style silky spring press feedback at native 60/90/120Hz with zero WebView overhead.
 */
fun Modifier.springPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Ambient emerald aurora glow background inspired by Three.js shaders, rendered natively on GPU.
 */
@Composable
fun AuroraGlowBackdrop(modifier: Modifier = Modifier, active: Boolean) {
    val transition = rememberInfiniteTransition()
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        )
    )
    Canvas(modifier = modifier) {
        val baseAlpha = if (active) 0.22f else 0.09f
        val x1 = size.width * (0.18f + 0.14f * drift)
        val y1 = size.height * (0.28f + 0.08f * drift)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(BrandGreen.copy(alpha = baseAlpha), Color.Transparent),
                center = Offset(x1, y1),
                radius = size.maxDimension * 0.72f
            ),
            radius = size.maxDimension * 0.72f,
            center = Offset(x1, y1)
        )
        val x2 = size.width * (0.86f - 0.10f * drift)
        val y2 = size.height * 0.72f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(BrandEmerald.copy(alpha = baseAlpha * 0.65f), Color.Transparent),
                center = Offset(x2, y2),
                radius = size.maxDimension * 0.56f
            ),
            radius = size.maxDimension * 0.56f,
            center = Offset(x2, y2)
        )
    }
}

@Composable
fun PulsingStatusDot(color: Color, active: Boolean, size: Dp = 10.dp) {
    val transition = rememberInfiniteTransition()
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        )
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        )
    )
    Box(modifier = Modifier.size(size * 2), contentAlignment = Alignment.Center) {
        if (active) {
            Box(
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = pulse
                        scaleY = pulse
                        alpha = ringAlpha
                    }
                    .clip(CircleShape)
                    .background(color)
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
    }
}

@Composable
fun rememberPressSource(): MutableInteractionSource = remember { MutableInteractionSource() }
