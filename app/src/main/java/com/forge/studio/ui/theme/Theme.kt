package com.forge.studio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object ForgeColors {
    val ObsidianBg = Color(0xFF080A11)
    val MidnightMeshTop = Color(0xFF13192B)
    val SurfaceDark = Color(0xFF101522)
    val SurfaceGlass = Color(0xCC141A29)
    val SurfaceClay = Color(0xFF1A2133)
    val SurfaceClayLight = Color(0xFF232C42)
    val BorderGlass = Color(0x28FFFFFF)
    val BorderSubtle = Color(0xFF2A334B)

    val MoltenOrange = Color(0xFFFF6B4A)
    val MoltenSoft = Color(0x2EFF6B4A)
    val IndigoAccent = Color(0xFF6366F1)
    val IndigoSoft = Color(0x2E6366F1)
    val ElectricCyan = Color(0xFF38BDF8)
    val CyanSoft = Color(0x2938BDF8)
    val EmeraldOk = Color(0xFF10D9A1)
    val EmeraldSoft = Color(0x2610D9A1)
    val VioletThink = Color(0xFFA78BFA)
    val VioletSoft = Color(0x28A78BFA)
    val AmberWarn = Color(0xFFF59E0B)
    val RoseError = Color(0xFFF43F5E)
    val RoseSoft = Color(0x26F43F5E)

    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFFA5B4CE)
    val TextMuted = Color(0xFF6B7C99)
}

private val ForgeDarkScheme = darkColorScheme(
    primary = ForgeColors.MoltenOrange,
    onPrimary = Color(0xFF090B12),
    primaryContainer = Color(0xFF3F1F18),
    onPrimaryContainer = Color(0xFFFFDBD2),
    secondary = ForgeColors.ElectricCyan,
    onSecondary = Color(0xFF061E2B),
    secondaryContainer = Color(0xFF122C3B),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = ForgeColors.IndigoAccent,
    onTertiary = Color.White,
    background = ForgeColors.ObsidianBg,
    onBackground = ForgeColors.TextPrimary,
    surface = ForgeColors.SurfaceDark,
    onSurface = ForgeColors.TextPrimary,
    surfaceVariant = ForgeColors.SurfaceClay,
    onSurfaceVariant = ForgeColors.TextSecondary,
    outline = ForgeColors.BorderSubtle,
    error = ForgeColors.RoseError,
    onError = Color.White
)

private val ForgeTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun ForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ForgeDarkScheme,
        typography = ForgeTypography,
        content = content
    )
}
