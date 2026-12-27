package com.noiserecorder.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AppColors {
    val Background = Color(0xFF111312)
    val Card = Color(0xFF191C1A)
    val CardBorder = Color(0xFF262C28)
    val PlotBg = Color(0xFF0B0D0C)
    val SurfaceAlt = Color(0xFF212623)
    val Mint = Color(0xFF2BB68E)
    val MintBright = Color(0xFF34D399)
    val MintDim = Color(0xFF1E3A31)
    val Coral = Color(0xFFE05A47)
    val CoralDark = Color(0xFFB93F30)
    val Amber = Color(0xFFF59E0B)
    val Orange = Color(0xFFFB923C)
    val OrangeBg = Color(0xFF3D2414)
    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFF9CA3AF)
    val TextMuted = Color(0xFF6B7280)
    val DangerBg = Color(0xFF3B1B17)
    val DangerText = Color(0xFFFCA5A5)
    val WaveUnplayed = Color(0xFF34473F)
    val GridLine = Color(0xFF1D2320)
}

private val DarkColors = darkColorScheme(
    primary = AppColors.Mint,
    onPrimary = Color(0xFF061611),
    secondary = AppColors.Amber,
    onSecondary = Color(0xFF1F1300),
    background = AppColors.Background,
    onBackground = AppColors.TextPrimary,
    surface = AppColors.Card,
    onSurface = AppColors.TextPrimary,
    surfaceVariant = AppColors.SurfaceAlt,
    onSurfaceVariant = AppColors.TextSecondary,
    outline = AppColors.CardBorder,
    error = AppColors.Coral,
    onError = Color.White
)

private val AppTypography = Typography(
    displayLarge = TextStyle(
        fontSize = 48.sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
        letterSpacing = (-1).sp,
        color = AppColors.TextPrimary
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        color = AppColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        color = AppColors.TextSecondary
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        color = AppColors.TextMuted
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.SansSerif,
        color = AppColors.TextPrimary
    )
)

@Composable
fun NoiseRecorderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = AppTypography,
        content = content
    )
}
