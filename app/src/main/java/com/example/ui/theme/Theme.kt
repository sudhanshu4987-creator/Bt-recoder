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
data class StudioExtendedColors(
    val recordActive: Color,
    val recordActiveContainer: Color,
    val onRecordActiveContainer: Color,
    val scoConnected: Color,
    val scoConnectedContainer: Color,
    val scoConnecting: Color,
    val scoConnectingContainer: Color,
    val meterSafe: Color,
    val meterWarn: Color,
    val meterClip: Color,
    val meterTrack: Color,
    val deckSurface: Color,
)

private val DarkStudioExtended = StudioExtendedColors(
    recordActive = StudioVermilion,
    recordActiveContainer = StudioVermilionContainer,
    onRecordActiveContainer = StudioVermilionOnContainer,
    scoConnected = PhosphorEmerald,
    scoConnectedContainer = PhosphorEmeraldContainer,
    scoConnecting = PeakAmber,
    scoConnectingContainer = PeakAmberContainer,
    meterSafe = PhosphorEmerald,
    meterWarn = PeakAmber,
    meterClip = StudioVermilion,
    meterTrack = Color(0xFF1F2A3C),
    deckSurface = Color(0xFF101622),
)

private val LightStudioExtended = StudioExtendedColors(
    recordActive = VermilionLight,
    recordActiveContainer = VermilionLightContainer,
    onRecordActiveContainer = VermilionLightOnContainer,
    scoConnected = EmeraldLight,
    scoConnectedContainer = EmeraldLightContainer,
    scoConnecting = AmberLight,
    scoConnectingContainer = AmberLightContainer,
    meterSafe = EmeraldLight,
    meterWarn = AmberLight,
    meterClip = VermilionLight,
    meterTrack = Color(0xFFE2E8F0),
    deckSurface = Color(0xFFF8FAFC),
)

val LocalStudioColors = staticCompositionLocalOf { DarkStudioExtended }

private val DarkColorScheme = darkColorScheme(
    primary = SignalCobalt,
    onPrimary = Color(0xFF041B40),
    primaryContainer = SignalCobaltContainer,
    onPrimaryContainer = SignalCobaltOnContainer,
    secondary = PhosphorEmerald,
    onSecondary = Color(0xFF042612),
    secondaryContainer = PhosphorEmeraldContainer,
    onSecondaryContainer = Color(0xFFBBF7D0),
    tertiary = PeakAmber,
    onTertiary = Color(0xFF2B1900),
    tertiaryContainer = PeakAmberContainer,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = StudioVermilion,
    onError = Color.White,
    errorContainer = StudioVermilionContainer,
    onErrorContainer = StudioVermilionOnContainer,
    background = StudioObsidian,
    onBackground = InkLightPrimary,
    surface = StudioSurface,
    onSurface = InkLightPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = InkLightSecondary,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceElevated,
    surfaceContainerHigh = StudioSurfaceHighest,
    surfaceContainerHighest = Color(0xFF2C3850),
    outline = StudioOutline,
    outlineVariant = StudioOutlineSubtle,
)

private val LightColorScheme = lightColorScheme(
    primary = CobaltLightPrimary,
    onPrimary = Color.White,
    primaryContainer = CobaltLightContainer,
    onPrimaryContainer = CobaltLightOnContainer,
    secondary = EmeraldLight,
    onSecondary = Color.White,
    secondaryContainer = EmeraldLightContainer,
    onSecondaryContainer = Color(0xFF052E16),
    tertiary = AmberLight,
    onTertiary = Color.White,
    tertiaryContainer = AmberLightContainer,
    onTertiaryContainer = Color(0xFF78350F),
    error = VermilionLight,
    onError = Color.White,
    errorContainer = VermilionLightContainer,
    onErrorContainer = VermilionLightOnContainer,
    background = AlabasterCanvas,
    onBackground = InkDarkPrimary,
    surface = AlabasterSurface,
    onSurface = InkDarkPrimary,
    surfaceVariant = AlabasterSurfaceVariant,
    onSurfaceVariant = InkDarkSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = AlabasterSurfaceVariant,
    surfaceContainerHighest = Color(0xFFDCE3EE),
    outline = AlabasterOutline,
    outlineVariant = Color(0xFFE2E8F0),
)

val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun BtMicRecorderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkStudioExtended else LightStudioExtended

    CompositionLocalProvider(LocalStudioColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = StudioShapes,
            content = content,
        )
    }
}
