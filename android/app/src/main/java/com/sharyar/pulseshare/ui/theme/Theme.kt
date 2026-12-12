package com.sharyar.pulseshare.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sharyar.pulseshare.data.local.ThemePreference

// High-Contrast Cyber & Glassmorphic Antigravity Palette
val CyberBlack = Color(0xFF06090F)
val DarkCanvas = Color(0xFF080C14)
val DarkSurface = Color(0xFF0E1626)
val DarkSurfaceElevated = Color(0xFF141F33)
val GlassSurface = Color(0xD90E1728)
val GlassSurfaceSubtle = Color(0x66101B2E)

val NeonCyan = Color(0xFF00F2FE)
val ElectricTeal = Color(0xFF00E5FF)
val NeonGreen = Color(0xFF00F5A0)
val PlasmaOrange = Color(0xFFFF9100)
val NeonRose = Color(0xFFFF2A6D)
val CyberViolet = Color(0xFF7C3AED)
val CyberBlue = Color(0xFF2563EB)

// Backward-compatible color aliases
val CyanPrimary = ElectricTeal
val CyanBright = NeonCyan
val VioletAccent = CyberViolet
val EmeraldOnline = NeonGreen
val AmberHotspot = PlasmaOrange
val RoseAlert = NeonRose

val GlassBorder = Color(0x4000F2FE)
val GlassBorderSubtle = Color(0x24FFFFFF)
val GlassBorderGlow = Color(0x6600F2FE)

val HeroGlowGradient = Brush.linearGradient(
    colors = listOf(
        Color(0xFF031628),
        Color(0xFF0A2240),
        Color(0xFF08152D)
    )
)

val GlassCardGradient = Brush.linearGradient(
    colors = listOf(
        Color(0xFF111C30),
        Color(0xFF0B1424)
    )
)

val CyberTileGradient = Brush.linearGradient(
    colors = listOf(
        Color(0xFF131F36),
        Color(0xFF0A1220)
    )
)

val NeonCyanBorderStroke = BorderStroke(1.dp, GlassBorder)
val SubtleBorderStroke = BorderStroke(1.dp, GlassBorderSubtle)

data class PulseThemeTokens(
    val isDark: Boolean,
    val canvasBackground: Color,
    val surfaceGlass: Color,
    val surfaceCard: Color,
    val surfaceElevated: Color,
    val borderGlass: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val heroGradient: Brush,
    val cardGradient: Brush,
    val dockBackground: Color,
    val dockBorder: Color,
    val accentPrimary: Color,
    val accentSuccess: Color,
    val accentDanger: Color,
    val accentContainer: Color
)

val DarkTokens = PulseThemeTokens(
    isDark = true,
    canvasBackground = Color(0xFF050811),
    surfaceGlass = Color(0xCC111827),
    surfaceCard = Color(0xCC101726),
    surfaceElevated = Color(0xE6182235),
    borderGlass = Color(0x28FFFFFF),
    borderSubtle = Color(0x1EFFFFFF),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    heroGradient = Brush.linearGradient(
        listOf(
            Color(0xFF072B49),
            Color(0xFF1D114D),
            Color(0xFF050811)
        )
    ),
    cardGradient = Brush.linearGradient(
        listOf(Color(0xCC151E30), Color(0xCC0D1322))
    ),
    dockBackground = Color(0xEB0E1524),
    dockBorder = Color(0x2EFFFFFF),
    accentPrimary = Color(0xFF00E5FF),
    accentSuccess = Color(0xFF10B981),
    accentDanger = Color(0xFFFF2A6D),
    accentContainer = Color(0xFF132238)
)

val LightTokens = PulseThemeTokens(
    isDark = false,
    canvasBackground = Color(0xFFEBF3FF),
    surfaceGlass = Color(0xE0FFFFFF),
    surfaceCard = Color(0xE6FFFFFF),
    surfaceElevated = Color(0xFFDCEAFE),
    borderGlass = Color(0x660284C7),
    borderSubtle = Color(0x407C3AED),
    textPrimary = Color(0xFF0B132B),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF64748B),
    heroGradient = Brush.linearGradient(
        listOf(
            Color(0xFFBAE6FD),
            Color(0xFFDDD6FE),
            Color(0xFFEBF3FF)
        )
    ),
    cardGradient = Brush.linearGradient(
        listOf(Color(0xF0FFFFFF), Color(0xF0F3E8FF))
    ),
    dockBackground = Color(0xF2FFFFFF),
    dockBorder = Color(0x660284C7),
    accentPrimary = Color(0xFF0284C7),
    accentSuccess = Color(0xFF059669),
    accentDanger = Color(0xFFE11D48),
    accentContainer = Color(0xFFE0F2FE)
)

val LocalPulseTheme = androidx.compose.runtime.staticCompositionLocalOf { DarkTokens }

object PulseTheme {
    val tokens: PulseThemeTokens
        @Composable
        @androidx.compose.runtime.ReadOnlyComposable
        get() = LocalPulseTheme.current
}

private val DarkColors = darkColorScheme(
    primary = DarkTokens.accentPrimary,
    onPrimary = Color(0xFF041627),
    primaryContainer = DarkTokens.accentContainer,
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF02201C),
    secondaryContainer = Color(0xFF132A42),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = DarkTokens.accentSuccess,
    onTertiary = Color(0xFF012010),
    background = DarkTokens.canvasBackground,
    onBackground = DarkTokens.textPrimary,
    surface = DarkTokens.surfaceCard,
    onSurface = DarkTokens.textPrimary,
    surfaceVariant = DarkTokens.surfaceElevated,
    onSurfaceVariant = DarkTokens.textSecondary,
    outline = DarkTokens.borderGlass,
    error = DarkTokens.accentDanger
)

private val LightColors = lightColorScheme(
    primary = LightTokens.accentPrimary,
    onPrimary = Color.White,
    primaryContainer = LightTokens.accentContainer,
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF0D9488),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0F172A),
    tertiary = LightTokens.accentSuccess,
    background = LightTokens.canvasBackground,
    onBackground = LightTokens.textPrimary,
    surface = LightTokens.surfaceCard,
    onSurface = LightTokens.textPrimary,
    surfaceVariant = Color(0xFFF8FAFC),
    onSurfaceVariant = LightTokens.textSecondary,
    outline = LightTokens.borderGlass,
    error = LightTokens.accentDanger
)

private val PulseTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 28.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.75).sp
    ),
    headlineMedium = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.25).sp
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.15.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.2.sp
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.25.sp
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp
    ),
    labelSmall = TextStyle(
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp
    )
)

@Composable
fun PulseShareTheme(
    themePreference: ThemePreference = ThemePreference.SYSTEM,
    content: @Composable () -> Unit
) {
    val dark = when (themePreference) {
        ThemePreference.SYSTEM -> true
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? android.app.Activity)?.window
            if (window != null) {
                androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
                androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val tokens = if (dark) DarkTokens else LightTokens
    androidx.compose.runtime.CompositionLocalProvider(LocalPulseTheme provides tokens) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = PulseTypography,
            content = content
        )
    }
}
