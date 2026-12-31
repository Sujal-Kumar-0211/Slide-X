package com.slidex.android.ui.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Crisp zero-dependency cached Canvas icons (zero per-frame allocations) matching our emerald design system. */
@Composable
fun EyeToggleIcon(
    visible: Boolean,
    tint: Color,
    modifier: Modifier = Modifier.size(20.dp)
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val eyePath = Path().apply {
                moveTo(w * 0.10f, h * 0.50f)
                quadraticBezierTo(w * 0.50f, h * 0.14f, w * 0.90f, h * 0.50f)
                quadraticBezierTo(w * 0.50f, h * 0.86f, w * 0.10f, h * 0.50f)
                close()
            }
            val center = Offset(w * 0.50f, h * 0.50f)
            val slashStart = Offset(w * 0.18f, h * 0.82f)
            val slashEnd = Offset(w * 0.82f, h * 0.18f)
            onDrawBehind {
                drawPath(eyePath, color = tint, style = stroke)
                if (visible) {
                    drawCircle(color = tint, radius = w * 0.14f, center = center)
                } else {
                    drawCircle(color = tint, radius = w * 0.12f, center = center, style = stroke)
                    drawLine(
                        color = tint,
                        start = slashStart,
                        end = slashEnd,
                        strokeWidth = w * 0.09f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    )
}

@Composable
fun ShieldCheckIcon(
    tint: Color,
    checkColor: Color = Color.White,
    filled: Boolean = true,
    sizeDp: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier
            .size(sizeDp)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.08f)
                    lineTo(w * 0.86f, h * 0.22f)
                    lineTo(w * 0.86f, h * 0.50f)
                    cubicTo(w * 0.86f, h * 0.72f, w * 0.70f, h * 0.86f, w * 0.50f, h * 0.93f)
                    cubicTo(w * 0.30f, h * 0.86f, w * 0.14f, h * 0.72f, w * 0.14f, h * 0.50f)
                    lineTo(w * 0.14f, h * 0.22f)
                    close()
                }
                val shieldStroke = Stroke(width = w * 0.085f, join = StrokeJoin.Round)
                val check = Path().apply {
                    moveTo(w * 0.34f, h * 0.50f)
                    lineTo(w * 0.45f, h * 0.61f)
                    lineTo(w * 0.67f, h * 0.38f)
                }
                val checkStroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    if (filled) {
                        drawPath(shield, color = tint)
                    } else {
                        drawPath(shield, color = tint, style = shieldStroke)
                    }
                    drawPath(
                        check,
                        color = if (filled) checkColor else tint,
                        style = checkStroke
                    )
                }
            }
    )
}

@Composable
fun StopSquareIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(18.dp)
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val pad = size.width * 0.18f
            val side = size.width - pad * 2f
            val topLeft = Offset(pad, pad)
            val rectSize = Size(side, side)
            val radius = CornerRadius(size.width * 0.14f, size.width * 0.14f)
            onDrawBehind {
                drawRoundRect(
                    color = tint,
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = radius
                )
            }
        }
    )
}

@Composable
fun KeyLineIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(16.dp)
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val strokeW = w * 0.11f
            val stroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val ringCenter = Offset(w * 0.30f, h * 0.50f)
            val shaftStart = Offset(w * 0.52f, h * 0.50f)
            val shaftEnd = Offset(w * 0.90f, h * 0.50f)
            val tooth1Start = Offset(w * 0.74f, h * 0.50f)
            val tooth1End = Offset(w * 0.74f, h * 0.69f)
            val tooth2Start = Offset(w * 0.88f, h * 0.50f)
            val tooth2End = Offset(w * 0.88f, h * 0.64f)
            onDrawBehind {
                drawCircle(color = tint, radius = w * 0.22f, center = ringCenter, style = stroke)
                drawLine(tint, shaftStart, shaftEnd, strokeWidth = strokeW, cap = StrokeCap.Round)
                drawLine(tint, tooth1Start, tooth1End, strokeWidth = strokeW, cap = StrokeCap.Round)
                drawLine(tint, tooth2Start, tooth2End, strokeWidth = strokeW, cap = StrokeCap.Round)
            }
        }
    )
}
