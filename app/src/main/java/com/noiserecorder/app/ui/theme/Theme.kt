package com.noiserecorder.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class AppPalette(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val cardBorder: Color,
    val plotBg: Color,
    val surfaceAlt: Color,
    val mint: Color,
    val mintBright: Color,
    val mintDim: Color,
    val onMint: Color,
    val coral: Color,
    val coralDark: Color,
    val amber: Color,
    val orange: Color,
    val orangeBg: Color,
    val orangeFg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val dangerBg: Color,
    val dangerText: Color,
    val waveUnplayed: Color,
    val gridLine: Color,
    val playheadColor: Color
)

// Default clean minimalist Light theme (consumer-friendly)
val LightPalette = AppPalette(
    isDark = false,
    background = Color(0xFFF4F7F6),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE8EEEB),
    plotBg = Color(0xFFF4F8F6),
    surfaceAlt = Color(0xFFEEF3F1),
    mint = Color(0xFF0D9488),
    mintBright = Color(0xFF0F766E),
    mintDim = Color(0xFFE3F5F2),
    onMint = Color(0xFFFFFFFF),
    coral = Color(0xFFE55347),
    coralDark = Color(0xFFC63D32),
    amber = Color(0xFFD97706),
    orange = Color(0xFFEA580C),
    orangeBg = Color(0xFFFFF1E6),
    orangeFg = Color(0xFF9A3412),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF4B5563),
    textMuted = Color(0xFF8A94A3),
    dangerBg = Color(0xFFFEECEB),
    dangerText = Color(0xFFB91C1C),
    waveUnplayed = Color(0xFFC4D4CF),
    gridLine = Color(0xFFE2E9E6),
    playheadColor = Color(0xFF0F172A)
)

// Night-friendly Dark theme (one-tap switchable)
val DarkPalette = AppPalette(
    isDark = true,
    background = Color(0xFF111312),
    card = Color(0xFF191C1A),
    cardBorder = Color(0xFF262C28),
    plotBg = Color(0xFF0D100F),
    surfaceAlt = Color(0xFF212623),
    mint = Color(0xFF2BB68E),
    mintBright = Color(0xFF34D399),
    mintDim = Color(0xFF1E3A31),
    onMint = Color(0xFF061611),
    coral = Color(0xFFE05A47),
    coralDark = Color(0xFFB93F30),
    amber = Color(0xFFF59E0B),
    orange = Color(0xFFFB923C),
    orangeBg = Color(0xFF3D2414),
    orangeFg = Color(0xFFFED7AA),
    textPrimary = Color(0xFFF3F4F6),
    textSecondary = Color(0xFF9CA3AF),
    textMuted = Color(0xFF6B7280),
    dangerBg = Color(0xFF3B1B17),
    dangerText = Color(0xFFFCA5A5),
    waveUnplayed = Color(0xFF34473F),
    gridLine = Color(0xFF1D2320),
    playheadColor = Color(0xFFFFFFFF)
)

val LocalAppPalette = staticCompositionLocalOf { LightPalette }

object AppTheme {
    val colors: AppPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalAppPalette.current
}

/**
 * Cohesive flagship card modifier:
 * - Light mode: gentle ambient shadow + ultra-subtle hairline border on pure white
 * - Dark mode: crisp elevated dark surface with clean border
 */
fun Modifier.softCard(palette: AppPalette, cornerRadius: Dp = 22.dp): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    return if (palette.isDark) {
        this
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.cardBorder, shape)
    } else {
        this
            .shadow(
                elevation = 3.dp,
                shape = shape,
                ambientColor = Color(0x140F172A),
                spotColor = Color(0x120F172A)
            )
            .clip(shape)
            .background(palette.card)
            .border(0.75.dp, palette.cardBorder, shape)
    }
}

private val AppTypography = Typography(
    displayLarge = TextStyle(
        fontSize = 52.sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
        letterSpacing = (-1).sp
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.SansSerif
    )
)

@Composable
fun NoiseRecorderTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.mint,
            onPrimary = palette.onMint,
            secondary = palette.amber,
            onSecondary = Color(0xFF1F1300),
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceAlt,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.cardBorder,
            error = palette.coral,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = palette.mint,
            onPrimary = palette.onMint,
            secondary = palette.amber,
            onSecondary = Color.White,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.card,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceAlt,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.cardBorder,
            error = palette.coral,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalAppPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            content = content
        )
    }
}
