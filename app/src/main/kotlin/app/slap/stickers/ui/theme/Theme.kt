package app.slap.stickers.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

private val SlapDarkColorScheme = darkColorScheme(
    primary = SlapColors.AcidLime,
    onPrimary = SlapColors.AcidLimeInk,
    primaryContainer = SlapColors.AcidLimeMuted,
    onPrimaryContainer = SlapColors.AcidLime,
    secondary = SlapColors.InkPrimary,
    onSecondary = SlapColors.Void,
    tertiary = SlapColors.SignalRed,
    onTertiary = SlapColors.InkPrimary,
    background = SlapColors.Void,
    onBackground = SlapColors.InkPrimary,
    surface = SlapColors.Deck,
    onSurface = SlapColors.InkPrimary,
    surfaceVariant = SlapColors.SurfaceControl,
    onSurfaceVariant = SlapColors.InkMuted,
    surfaceContainerLowest = SlapColors.Void,
    surfaceContainerLow = SlapColors.SurfaceRecessed,
    surfaceContainer = SlapColors.Deck,
    surfaceContainerHigh = SlapColors.SurfaceControl,
    surfaceContainerHighest = SlapColors.SurfaceElevated,
    inverseSurface = SlapColors.SurfaceElevated,
    inverseOnSurface = SlapColors.InkPrimary,
    inversePrimary = SlapColors.AcidLime,
    outline = SlapColors.Hairline,
    outlineVariant = SlapColors.BorderSubtle,
    error = SlapColors.SignalRed,
    onError = SlapColors.InkPrimary
)

@Composable
fun SlapTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalSlapExtendedColors provides SlapDarkExtendedColors
    ) {
        MaterialTheme(
            colorScheme = SlapDarkColorScheme,
            typography = SlapTypography,
            shapes = SlapShapes,
            content = content
        )
    }
}

object SlapThemeTokens {
    val extendedColors: SlapExtendedColors
        @Composable get() = LocalSlapExtendedColors.current
}
