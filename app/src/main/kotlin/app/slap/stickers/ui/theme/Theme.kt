package app.slap.stickers.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val SlapDarkColorScheme = darkColorScheme(
    primary = SlapColors.AcidLime,
    onPrimary = SlapColors.AcidLimeInk,
    primaryContainer = SlapColors.Deck,
    onPrimaryContainer = SlapColors.AcidLime,
    secondary = SlapColors.InkPrimary,
    onSecondary = SlapColors.Void,
    tertiary = SlapColors.SignalRed,
    onTertiary = SlapColors.InkPrimary,
    background = SlapColors.Void,
    onBackground = SlapColors.InkPrimary,
    surface = SlapColors.Deck,
    onSurface = SlapColors.InkPrimary,
    surfaceVariant = SlapColors.Deck,
    onSurfaceVariant = SlapColors.InkMuted,
    outline = SlapColors.Hairline,
    outlineVariant = SlapColors.Hairline,
    error = SlapColors.SignalRed,
    onError = SlapColors.InkPrimary
)

@Composable
fun SlapTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SlapDarkColorScheme,
        typography = SlapTypography,
        content = content
    )
}
