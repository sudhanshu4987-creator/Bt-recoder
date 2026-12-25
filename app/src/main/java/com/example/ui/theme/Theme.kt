package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Semantic theme palette shared across all screens (preserves LocalIosColors name
 * so existing Voice/UnlockMacro/Record components seamlessly adopt the dark gaming theme).
 */
@Immutable
data class IosColors(
    val groupedBackground: Color,
    val cardSurface: Color,
    val secondaryFill: Color,
    val separator: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val switchTrackOff: Color,
    val glassChrome: Color,
    val blue: Color,
    val green: Color,
    val red: Color,
    val orange: Color,
    val indigo: Color,
    val isDark: Boolean,
)

private val GamingDarkPalette = IosColors(
    groupedBackground = GameObsidianBg,
    cardSurface = GameCardSurface,
    secondaryFill = GameSecondaryFill,
    separator = GameSeparator,
    labelPrimary = GameLabelPrimary,
    labelSecondary = GameLabelSecondary,
    labelTertiary = GameLabelTertiary,
    switchTrackOff = GameSwitchTrackOff,
    glassChrome = GameChromeGlass,
    blue = NeonGreen,          // Primary brand accent -> Neon Green across all existing screens
    green = NeonGreen,
    red = NeonRed,
    orange = NeonAmber,
    indigo = NeonCyan,
    isDark = true,
)

val LocalIosColors = staticCompositionLocalOf { GamingDarkPalette }

private val GamingColorScheme = darkColorScheme(
    primary = NeonGreen,
    onPrimary = Color(0xFF04140B),
    primaryContainer = NeonGreen.copy(alpha = 0.16f),
    onPrimaryContainer = NeonGreen,
    secondary = NeonCyan,
    onSecondary = Color(0xFF041418),
    secondaryContainer = NeonCyan.copy(alpha = 0.16f),
    onSecondaryContainer = NeonCyan,
    tertiary = NeonAmber,
    onTertiary = Color(0xFF1A1000),
    error = NeonRed,
    onError = Color.White,
    errorContainer = NeonRed.copy(alpha = 0.16f),
    onErrorContainer = NeonRed,
    background = GameObsidianBg,
    onBackground = GameLabelPrimary,
    surface = GameCardSurface,
    onSurface = GameLabelPrimary,
    surfaceVariant = GameSecondaryFill,
    onSurfaceVariant = GameLabelSecondary,
    outline = GameSeparator,
    outlineVariant = GameSeparator.copy(alpha = 0.6f),
)

val IosShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun BtMicRecorderTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalIosColors provides GamingDarkPalette) {
        MaterialTheme(
            colorScheme = GamingColorScheme,
            typography = AppTypography,
            shapes = IosShapes,
            content = content,
        )
    }
}
