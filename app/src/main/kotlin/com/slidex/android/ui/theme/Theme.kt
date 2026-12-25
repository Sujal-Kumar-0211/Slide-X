package com.slidex.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Brand green palette extracted to harmonize with slide-x-logo.png
val BrandGreen = Color(0xFF00C853)
val BrandEmerald = Color(0xFF10B981)
val BrandForest = Color(0xFF045D33)
val MintTint = Color(0xFFE6F9EF)
val MintSoft = Color(0xFFBDF2D5)

val DarkCanvas = Color(0xFF0D1410)
val DarkCard = Color(0xFF15201A)
val DarkCardAlt = Color(0xFF1C2B22)
val DarkOutline = Color(0xFF284032)

val LightCanvas = Color(0xFFF6FBF8)
val LightCard = Color(0xFFFFFFFF)
val LightOutline = Color(0xFFD2E8DA)

val SafetyAmber = Color(0xFFF59E0B)
val SafetyRed = Color(0xFFEF4444)

private val DarkColors = darkColorScheme(
    primary = BrandGreen,
    onPrimary = Color(0xFF042111),
    primaryContainer = BrandForest,
    onPrimaryContainer = MintSoft,
    secondary = BrandEmerald,
    onSecondary = Color(0xFF031F14),
    background = DarkCanvas,
    onBackground = Color(0xFFEBF5EE),
    surface = DarkCard,
    onSurface = Color(0xFFEBF5EE),
    surfaceVariant = DarkCardAlt,
    onSurfaceVariant = Color(0xFFA8C2B3),
    outline = DarkOutline,
    error = SafetyRed,
    onError = Color.White
)

private val LightColors = lightColorScheme(
    primary = BrandForest,
    onPrimary = Color.White,
    primaryContainer = MintTint,
    onPrimaryContainer = BrandForest,
    secondary = BrandEmerald,
    onSecondary = Color.White,
    background = LightCanvas,
    onBackground = Color(0xFF0E1B13),
    surface = LightCard,
    onSurface = Color(0xFF0E1B13),
    surfaceVariant = MintTint,
    onSurfaceVariant = Color(0xFF3A5A47),
    outline = LightOutline,
    error = SafetyRed,
    onError = Color.White
)

@Composable
fun SlideXTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
