package app.slap.stickers.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Intentional corner-radius hierarchy by semantic role:
 * - Sheets: 28.dp top corners
 * - Hero cards & editor canvas: 20.dp
 * - Sticker tiles, buttons & control rails: 14.dp
 * - Inner pills, chips & mosaic wells: 10.dp
 * - Micro badges & waveform troughs: 6-8.dp
 */
val SlapShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

object SlapRadii {
    val SheetTop = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val Card = RoundedCornerShape(20.dp)
    val Canvas = RoundedCornerShape(20.dp)
    val Dialog = RoundedCornerShape(22.dp)
    val Tile = RoundedCornerShape(14.dp)
    val Button = RoundedCornerShape(14.dp)
    val SegmentTrack = RoundedCornerShape(14.dp)
    val SegmentPill = RoundedCornerShape(10.dp)
    val Chip = RoundedCornerShape(10.dp)
    val Well = RoundedCornerShape(10.dp)
    val Badge = RoundedCornerShape(8.dp)
}
