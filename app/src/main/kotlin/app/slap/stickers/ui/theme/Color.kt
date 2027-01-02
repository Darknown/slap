package app.slap.stickers.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

object SlapColors {
    // Tonal surface ladder: OLED canvas -> recessed well -> raised card -> tactile control -> elevated overlay
    val Void = Color(0xFF0A0A0C)             // OLED primary canvas
    val SurfaceRecessed = Color(0xFF101014)  // Recessed tracks, waveform well, segmented rail trough
    val Deck = Color(0xFF16161C)             // Raised card & sheet base
    val SurfaceControl = Color(0xFF202029)   // Interactive secondary buttons & selected segment cap
    val DeckPressed = Color(0xFF282834)      // Tactile press state
    val SurfaceElevated = Color(0xFF1E1E26)  // Snackbars & dialogs

    // Structural borders
    val Hairline = Color(0xFF262632)         // Subtle 1.dp dividers & card seams
    val BorderSubtle = Color(0xFF353544)     // Prominent borders for sheets, dialogs & drag handles
    val SwatchBorderDark = Color(0xFF4A4A5C) // High-contrast border for dark swatches

    // Ink hierarchy
    val InkPrimary = Color(0xFFF5F5F7)       // Primary ink
    val InkSecondary = Color(0xFFB8B8C4)     // Secondary body & inactive control ink
    val InkMuted = Color(0xFF8C8C9A)         // Metadata, counts & captions
    val InkDisabled = Color(0xFF565664)      // Disabled labels & icons

    // Brand accents (used with deliberate restraint)
    val AcidLime = Color(0xFFCCFF00)         // Primary CTA, active waveform, trim handles
    val AcidLimeInk = Color(0xFF0A0A0C)      // High-contrast ink on acid lime
    val AcidLimeMuted = Color(0xFF1D240B)    // Subtle tonal fill for selected hardware toggles
    val SignalRed = Color(0xFFFF3B5C)        // Record & destructive accent
    val SignalRedMuted = Color(0xFF2A1219)   // Subtle tonal fill for active erase / warning

    // WhatsApp chat canvas preview backdrops
    val WhatsAppDarkBg = Color(0xFF0B141A)
    val WhatsAppDarkPattern = Color(0xFF132029)
    val WhatsAppLightBg = Color(0xFFEFEAE2)
    val WhatsAppLightPattern = Color(0xFFE2D9CC)
}

@Immutable
data class SlapExtendedColors(
    val canvas: Color,
    val recessed: Color,
    val raised: Color,
    val control: Color,
    val elevated: Color,
    val hairline: Color,
    val borderStrong: Color,
    val inkSecondary: Color,
    val inkDisabled: Color,
    val accentMuted: Color,
    val destructiveMuted: Color
)

val SlapDarkExtendedColors = SlapExtendedColors(
    canvas = SlapColors.Void,
    recessed = SlapColors.SurfaceRecessed,
    raised = SlapColors.Deck,
    control = SlapColors.SurfaceControl,
    elevated = SlapColors.SurfaceElevated,
    hairline = SlapColors.Hairline,
    borderStrong = SlapColors.BorderSubtle,
    inkSecondary = SlapColors.InkSecondary,
    inkDisabled = SlapColors.InkDisabled,
    accentMuted = SlapColors.AcidLimeMuted,
    destructiveMuted = SlapColors.SignalRedMuted
)

val LocalSlapExtendedColors = staticCompositionLocalOf { SlapDarkExtendedColors }
