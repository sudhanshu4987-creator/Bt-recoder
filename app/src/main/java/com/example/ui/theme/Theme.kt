package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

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

private val LightIosPalette = IosColors(
    groupedBackground = IosLightGroupedBackground,
    cardSurface = IosLightCardSurface,
    secondaryFill = IosLightSecondaryFill,
    separator = IosLightSeparator,
    labelPrimary = IosLightLabelPrimary,
    labelSecondary = IosLightLabelSecondary,
    labelTertiary = IosLightLabelTertiary,
    switchTrackOff = IosLightSwitchTrackOff,
    glassChrome = IosLightChromeGlass,
    blue = IosBlueLight,
    green = IosGreenLight,
    red = IosRedLight,
    orange = IosOrangeLight,
    indigo = IosIndigoLight,
    isDark = false,
)

private val DarkIosPalette = IosColors(
    groupedBackground = IosDarkGroupedBackground,
    cardSurface = IosDarkCardSurface,
    secondaryFill = IosDarkSecondaryFill,
    separator = IosDarkSeparator,
    labelPrimary = IosDarkLabelPrimary,
    labelSecondary = IosDarkLabelSecondary,
    labelTertiary = IosDarkLabelTertiary,
    switchTrackOff = IosDarkSwitchTrackOff,
    glassChrome = IosDarkChromeGlass,
    blue = IosBlueDark,
    green = IosGreenDark,
    red = IosRedDark,
    orange = IosOrangeDark,
    indigo = IosIndigoDark,
    isDark = true,
)

val LocalIosColors = staticCompositionLocalOf { LightIosPalette }

private val IosLightColorScheme = lightColorScheme(
    primary = IosBlueLight,
    onPrimary = Color.White,
    primaryContainer = IosBlueLight.copy(alpha = 0.14f),
    onPrimaryContainer = IosBlueLight,
    secondary = IosGreenLight,
    onSecondary = Color.White,
    secondaryContainer = IosGreenLight.copy(alpha = 0.14f),
    onSecondaryContainer = IosGreenLight,
    tertiary = IosOrangeLight,
    onTertiary = Color.White,
    error = IosRedLight,
    onError = Color.White,
    errorContainer = IosRedLight.copy(alpha = 0.14f),
    onErrorContainer = IosRedLight,
    background = IosLightGroupedBackground,
    onBackground = IosLightLabelPrimary,
    surface = IosLightCardSurface,
    onSurface = IosLightLabelPrimary,
    surfaceVariant = IosLightSecondaryFill,
    onSurfaceVariant = IosLightLabelSecondary,
    outline = IosLightSeparator,
    outlineVariant = IosLightSeparator.copy(alpha = 0.55f),
)

private val IosDarkColorScheme = darkColorScheme(
    primary = IosBlueDark,
    onPrimary = Color.White,
    primaryContainer = IosBlueDark.copy(alpha = 0.2f),
    onPrimaryContainer = IosBlueDark,
    secondary = IosGreenDark,
    onSecondary = Color.Black,
    secondaryContainer = IosGreenDark.copy(alpha = 0.2f),
    onSecondaryContainer = IosGreenDark,
    tertiary = IosOrangeDark,
    onTertiary = Color.Black,
    error = IosRedDark,
    onError = Color.White,
    errorContainer = IosRedDark.copy(alpha = 0.2f),
    onErrorContainer = IosRedDark,
    background = IosDarkGroupedBackground,
    onBackground = IosDarkLabelPrimary,
    surface = IosDarkCardSurface,
    onSurface = IosDarkLabelPrimary,
    surfaceVariant = IosDarkSecondaryFill,
    onSurfaceVariant = IosDarkLabelSecondary,
    outline = IosDarkSeparator,
    outlineVariant = IosDarkSeparator.copy(alpha = 0.65f),
)

val IosShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun BtMicRecorderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val iosColors = if (darkTheme) DarkIosPalette else LightIosPalette
    val colorScheme = if (darkTheme) IosDarkColorScheme else IosLightColorScheme

    CompositionLocalProvider(LocalIosColors provides iosColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = IosShapes,
            content = content,
        )
    }
}
