package com.nb3.studio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class StudioPalette(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val emerald: Color,
    val rose: Color,
)

private val P3GoldDark = Color(red = 0.90f, green = 0.73f, blue = 0.36f, alpha = 1f, colorSpace = ColorSpaces.DisplayP3)
private val P3EmeraldDark = Color(red = 0.25f, green = 0.84f, blue = 0.58f, alpha = 1f, colorSpace = ColorSpaces.DisplayP3)
private val P3RoseDark = Color(red = 0.95f, green = 0.39f, blue = 0.47f, alpha = 1f, colorSpace = ColorSpaces.DisplayP3)

val DarkStudioPalette = StudioPalette(
    isDark = true,
    canvas = Color(0xFF050608),          // Anti-smear deep OLED obsidian
    surface = Color(0xFF0B0E14),
    surfaceElevated = Color(0xFF121620),
    border = Color(0xFF1F2636),
    accent = P3GoldDark,
    accentSoft = Color(0x24E5B95C),
    onAccent = Color(0xFF0B0C0E),
    textPrimary = Color(0xFFF3F4F6),
    textSecondary = Color(0xFF9AA3B5),
    textMuted = Color(0xFF636C80),
    emerald = P3EmeraldDark,
    rose = P3RoseDark,
)

val LightStudioPalette = StudioPalette(
    isDark = false,
    canvas = Color(0xFFF6F5F0),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFEEECE5),
    border = Color(0xFFE0DDD4),
    accent = Color(0xFFB5821D),
    accentSoft = Color(0x1EB5821D),
    onAccent = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF13161C),
    textSecondary = Color(0xFF5D6575),
    textMuted = Color(0xFF8C94A4),
    emerald = Color(0xFF178A58),
    rose = Color(0xFFCC384E),
)

val LocalStudioPalette = staticCompositionLocalOf { DarkStudioPalette }

private val StudioTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = (-0.2).sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
    ),
)

@Composable
fun NB3StudioTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkStudioPalette else LightStudioPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.rose,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.rose,
        )
    }

    CompositionLocalProvider(LocalStudioPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = StudioTypography,
            content = content,
        )
    }
}
