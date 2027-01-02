package app.slap.stickers.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import app.slap.stickers.model.CanvasBackgroundMode
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTypography

/**
 * Editor canvas surface with a 1-tap toggle cycling between:
 * WhatsApp Dark Wallpaper, WhatsApp Light Wallpaper, and Transparency Checkerboard.
 */
@Composable
fun ChatCanvasSurface(
    mode: CanvasBackgroundMode,
    onCycleMode: () -> Unit,
    modifier: Modifier = Modifier,
    topStartContent: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val haptics = LocalHapticFeedback.current

    Box(
        modifier = modifier
            .clip(SlapRadii.Canvas)
            .border(1.dp, SlapColors.Hairline, SlapRadii.Canvas)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            when (mode) {
                CanvasBackgroundMode.CHECKERBOARD -> {
                    val cell = 16.dp.toPx()
                    val cols = (size.width / cell).toInt() + 1
                    val rows = (size.height / cell).toInt() + 1
                    val dark = Color(0xFF1A1A20)
                    val light = Color(0xFF26262F)
                    for (r in 0..rows) {
                        for (c in 0..cols) {
                            drawRect(
                                color = if ((r + c) % 2 == 0) dark else light,
                                topLeft = Offset(c * cell, r * cell),
                                size = Size(cell, cell)
                            )
                        }
                    }
                }
                CanvasBackgroundMode.WHATSAPP_DARK -> {
                    drawRect(color = SlapColors.WhatsAppDarkBg)
                    // Subtle WhatsApp chat doodle dot-grid motif
                    val step = 28.dp.toPx()
                    val cols = (size.width / step).toInt() + 1
                    val rows = (size.height / step).toInt() + 1
                    for (r in 0..rows) {
                        for (c in 0..cols) {
                            val offsetX = if (r % 2 == 0) 0f else step / 2f
                            drawCircle(
                                color = SlapColors.WhatsAppDarkPattern,
                                radius = 2.2.dp.toPx(),
                                center = Offset(c * step + offsetX, r * step)
                            )
                        }
                    }
                }
                CanvasBackgroundMode.WHATSAPP_LIGHT -> {
                    drawRect(color = SlapColors.WhatsAppLightBg)
                    val step = 28.dp.toPx()
                    val cols = (size.width / step).toInt() + 1
                    val rows = (size.height / step).toInt() + 1
                    for (r in 0..rows) {
                        for (c in 0..cols) {
                            val offsetX = if (r % 2 == 0) 0f else step / 2f
                            drawCircle(
                                color = SlapColors.WhatsAppLightPattern,
                                radius = 2.2.dp.toPx(),
                                center = Offset(c * step + offsetX, r * step)
                            )
                        }
                    }
                }
            }
        }

        content()

        if (topStartContent != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                topStartContent()
            }
        }

        // 1-tap background switcher anchored cleanly top-end
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .clip(SlapRadii.Badge)
                .background(SlapColors.Void.copy(alpha = 0.86f))
                .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Badge)
                .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCycleMode()
                }
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Contrast,
                contentDescription = "Cycle chat background",
                tint = SlapColors.AcidLime,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = mode.label,
                style = SlapTypography.labelSmall,
                color = SlapColors.InkPrimary
            )
        }
    }
}
