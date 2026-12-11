package com.forge.studio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forge.studio.domain.model.ForgeThemeMode

/**
 * Calm, warm minimalist editorial design tokens inspired by Claude Code & Google Antigravity.
 * Enforces fill-over-stroke surface hierarchy and zero neon glows.
 */
@Immutable
data class ForgePalette(
    val background: Color,
    val surface: Color,
    val elevated: Color,
    val hairline: Color,
    val text: Color,
    val textSecondary: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val info: Color,
    val infoSoft: Color,
    val error: Color,
    val errorSoft: Color,
    val codeBg: Color,
    val isDark: Boolean
)

val DarkForgePalette = ForgePalette(
    background = Color(0xFF141413),
    surface = Color(0xFF1E1E1C),
    elevated = Color(0xFF262522),
    hairline = Color(0xFF2F2E2A),
    text = Color(0xFFF4F3EE),
    textSecondary = Color(0xFFC9C6BD),
    muted = Color(0xFF9C9A92),
    accent = Color(0xFFD97757),
    onAccent = Color(0xFF141413),
    accentSoft = Color(0x2ED97757),
    success = Color(0xFF6BA87D),
    successSoft = Color(0x246BA87D),
    warning = Color(0xFFD69F4C),
    warningSoft = Color(0x24D69F4C),
    info = Color(0xFF7B9BB8),
    infoSoft = Color(0x247B9BB8),
    error = Color(0xFFD46A6A),
    errorSoft = Color(0x24D46A6A),
    codeBg = Color(0xFF10100F),
    isDark = true
)

val LightForgePalette = ForgePalette(
    background = Color(0xFFF7F5F0),
    surface = Color(0xFFFFFFFF),
    elevated = Color(0xFFEFECE5),
    hairline = Color(0xFFE2DED4),
    text = Color(0xFF1F1E1C),
    textSecondary = Color(0xFF4A4843),
    muted = Color(0xFF747169),
    accent = Color(0xFFD97757),
    onAccent = Color(0xFFFFFFFF),
    accentSoft = Color(0x1FD97757),
    success = Color(0xFF3A7A4E),
    successSoft = Color(0x1C3A7A4E),
    warning = Color(0xFFA66E20),
    warningSoft = Color(0x1CA66E20),
    info = Color(0xFF3E6587),
    infoSoft = Color(0x1C3E6587),
    error = Color(0xFFB84343),
    errorSoft = Color(0x1CB84343),
    codeBg = Color(0xFFF0EDE6),
    isDark = false
)

object ForgeSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 40.dp
}

val LocalForgePalette = staticCompositionLocalOf { DarkForgePalette }

private fun ForgePalette.toMaterialColorScheme() = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = elevated,
        onPrimaryContainer = text,
        secondary = info,
        onSecondary = background,
        secondaryContainer = elevated,
        onSecondaryContainer = text,
        tertiary = success,
        onTertiary = background,
        background = background,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = elevated,
        onSurfaceVariant = muted,
        outline = hairline,
        outlineVariant = hairline,
        error = error,
        onError = onAccent
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = elevated,
        onPrimaryContainer = text,
        secondary = info,
        onSecondary = Color.White,
        secondaryContainer = elevated,
        onSecondaryContainer = text,
        tertiary = success,
        onTertiary = Color.White,
        background = background,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = elevated,
        onSurfaceVariant = muted,
        outline = hairline,
        outlineVariant = hairline,
        error = error,
        onError = Color.White
    )
}

private val ForgeTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 23.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.15).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        lineHeight = 14.sp
    )
)

object ForgeTheme {
    val palette: ForgePalette
        @Composable
        @ReadOnlyComposable
        get() = LocalForgePalette.current
}

/**
 * Dynamic alias preserved for existing sub-components while strictly reflecting the active Dark/Light palette.
 */
object ForgeColors {
    val MoltenOrange: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.accent
    val ObsidianBg: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.background
    val SurfaceDark: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.surface
    val SurfaceClay: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.elevated
    val SurfaceClayLight: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.elevated
    val BorderSubtle: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.hairline
    val BorderGlass: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.hairline
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.text
    val TextSecondary: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.textSecondary
    val TextMuted: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.muted
    val ElectricCyan: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.info
    val CyanSoft: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.infoSoft
    val EmeraldOk: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.success
    val EmeraldSoft: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.successSoft
    val AmberWarn: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.warning
    val RoseError: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.error
    val RoseSoft: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.errorSoft
    val IndigoAccent: Color @Composable @ReadOnlyComposable get() = ForgeTheme.palette.info
}

@Composable
fun ForgeTheme(
    themeMode: ForgeThemeMode = ForgeThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ForgeThemeMode.DARK -> true
        ForgeThemeMode.LIGHT -> false
        ForgeThemeMode.SYSTEM -> systemDark
    }
    val palette = if (useDark) DarkForgePalette else LightForgePalette

    CompositionLocalProvider(LocalForgePalette provides palette) {
        MaterialTheme(
            colorScheme = palette.toMaterialColorScheme(),
            typography = ForgeTypography,
            content = content
        )
    }
}
