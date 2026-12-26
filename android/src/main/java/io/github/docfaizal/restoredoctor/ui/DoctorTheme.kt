package io.github.docfaizal.restoredoctor.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Single source of truth for the Material 3 AMOLED Black palette.
 * The app is always black regardless of the system light/dark setting.
 * Change [Accent] (and [OnAccent]) to recolour the whole app.
 */
object RdPalette {
    val Black = Color(0xFF000000)

    // Tonal dark surfaces, no elevation shadows
    val CardLow = Color(0xFF0A0A0A)
    val Card = Color(0xFF121212)
    val CardHigh = Color(0xFF181818)
    val CardRaised = Color(0xFF1F1F1F)
    val Hairline = Color(0xFF222222)
    val Outline = Color(0xFF2A2A2A)

    // High-contrast text
    val TextPrimary = Color(0xFFF5F5F5)
    val TextSecondary = Color(0xFFA3A3A3)
    val TextDisabled = Color(0xFF5C5C5C)

    // Sharp accent
    val Accent = Color(0xFF5EEAD4)
    val OnAccent = Color(0xFF00372F)

    // Status colours (chips + inline notices)
    val Ok = Accent
    val OkContainer = Color(0xFF0B2E29)
    val Root = Color(0xFF6EE7A0)
    val RootContainer = Color(0xFF0D2A1B)
    val Warn = Color(0xFFFFC857)
    val WarnContainer = Color(0xFF2E2306)
    val Error = Color(0xFFFF7A7A)
    val ErrorContainer = Color(0xFF331313)
    val Info = Color(0xFF9ECBFF)
    val InfoContainer = Color(0xFF0F2233)
}

private val AmoledBlackScheme: ColorScheme = darkColorScheme(
    primary = RdPalette.Accent,
    onPrimary = RdPalette.OnAccent,
    primaryContainer = RdPalette.OkContainer,
    onPrimaryContainer = RdPalette.Accent,
    inversePrimary = Color(0xFF00705F),
    secondary = Color(0xFFB3B3B3),
    onSecondary = Color(0xFF141414),
    secondaryContainer = RdPalette.CardRaised,
    onSecondaryContainer = RdPalette.TextPrimary,
    tertiary = RdPalette.Root,
    onTertiary = Color(0xFF00391C),
    tertiaryContainer = RdPalette.RootContainer,
    onTertiaryContainer = RdPalette.Root,
    background = RdPalette.Black,
    onBackground = RdPalette.TextPrimary,
    surface = RdPalette.Black,
    onSurface = RdPalette.TextPrimary,
    surfaceVariant = RdPalette.CardHigh,
    onSurfaceVariant = RdPalette.TextSecondary,
    // Flat design: never tint elevated surfaces with the accent.
    surfaceTint = RdPalette.Black,
    inverseSurface = Color(0xFFE6E6E6),
    inverseOnSurface = Color(0xFF141414),
    error = RdPalette.Error,
    onError = Color(0xFF4A0A0A),
    errorContainer = RdPalette.ErrorContainer,
    onErrorContainer = RdPalette.Error,
    outline = RdPalette.Outline,
    outlineVariant = RdPalette.Hairline,
    scrim = RdPalette.Black,
    surfaceBright = RdPalette.Outline,
    surfaceDim = RdPalette.Black,
    surfaceContainerLowest = RdPalette.Black,
    surfaceContainerLow = RdPalette.CardLow,
    surfaceContainer = RdPalette.Card,
    surfaceContainerHigh = RdPalette.CardHigh,
    surfaceContainerHighest = RdPalette.CardRaised,
)

/**
 * Material 3 AMOLED Black theme: true #000000 background and surfaces,
 * tonal dark cards with hairline borders instead of shadows.
 */
@Composable
fun RestoreDoctorTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AmoledBlackScheme, content = content)
}
