package com.slidex.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Brand green palette extracted to harmonize with slide-x-logo.png
val BrandGreen = Color(0xFF00C853)
val BrandEmerald = Color(0xFF0B8A4E)
val BrandForest = Color(0xFF0A5C33)
val MintTint = Color(0xFFE4F4EB)
val MintSoft = Color(0xFFBDF2D5)

val DarkCanvas = Color(0xFF0D1410)
val DarkCard = Color(0xFF15201A)
val DarkCardAlt = Color(0xFF1C2B22)
val DarkOutline = Color(0xFF284032)

val LightCanvas = Color(0xFFEEF6F1)
val LightCard = Color(0xFFFFFFFF)
val LightOutline = Color(0xFFD5E7DC)

val SafetyAmber = Color(0xFFD97706)
val SafetyRed = Color(0xFFDC2626)

private val DarkColors = darkColorScheme(
    primary = BrandGreen,
    onPrimary = Color(0xFF042111),
    primaryContainer = BrandForest,
    onPrimaryContainer = MintSoft,
    secondary = Color(0xFF10B981),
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
    onBackground = Color(0xFF0D1C14),
    surface = LightCard,
    onSurface = Color(0xFF0D1C14),
    surfaceVariant = MintTint,
    onSurfaceVariant = Color(0xFF3E5C4B),
    outline = LightOutline,
    error = SafetyRed,
    onError = Color.White
)

enum class AppThemeMode(val wireId: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromWireId(value: String?): AppThemeMode =
            values().firstOrNull { it.wireId == value } ?: SYSTEM
    }
}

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
