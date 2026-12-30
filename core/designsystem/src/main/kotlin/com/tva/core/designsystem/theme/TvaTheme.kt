package com.tva.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object TvaColors {
    val BackgroundDeep = Color(0xFF0B0C10)
    val SurfaceDark = Color(0xFF12141C)
    val SurfaceCard = Color(0xFF181B26)
    val SurfaceGlass = Color(0xDD141720)
    val BorderSubtle = Color(0xFF282D3E)

    // Marvel TVA signature retro-terminal amber
    val TvaAmber = Color(0xFFF59E0B)
    val TvaAmberSoft = Color(0xFFFCD34D)
    val TvaAmberDim = Color(0x33F59E0B)

    val TimelineGreen = Color(0xFF22C55E)
    val TimelineGreenDim = Color(0x2622C55E)
    val PruneRed = Color(0xFFEF4444)
    val PruneRedDim = Color(0x26EF4444)

    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFF9CA3AF)
    val TextOnAmber = Color(0xFF0B0C10)
}

private val TvaDarkColorScheme = darkColorScheme(
    primary = TvaColors.TvaAmber,
    onPrimary = TvaColors.TextOnAmber,
    secondary = TvaColors.TvaAmberSoft,
    onSecondary = TvaColors.TextOnAmber,
    background = TvaColors.BackgroundDeep,
    onBackground = TvaColors.TextPrimary,
    surface = TvaColors.SurfaceCard,
    onSurface = TvaColors.TextPrimary,
    surfaceVariant = TvaColors.SurfaceDark,
    onSurfaceVariant = TvaColors.TextSecondary,
    error = TvaColors.PruneRed,
)

// 10-foot TV optimized typography (readable at 3m distance)
private val TvaTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 36.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleLarge = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium,
    ),
    bodyLarge = TextStyle(
        fontSize = 18.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodyMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
    ),
)

@Composable
fun TvaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TvaDarkColorScheme,
        typography = TvaTypography,
        content = content,
    )
}
