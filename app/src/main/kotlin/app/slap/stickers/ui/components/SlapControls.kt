package app.slap.stickers.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTypography

/**
 * Precision pocket-sampler horizontal slider with recessed track, crisp active fill,
 * tactile thumb cap, and built-in system gesture exclusion.
 */
@Composable
fun SlapSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeColor: Color = SlapColors.AcidLime,
    trackHeight: Dp = 5.dp,
    touchHeight: Dp = 44.dp
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-5f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentRange by rememberUpdatedState(valueRange)

    fun mapOffsetToValue(xPx: Float, widthPx: Float): Float {
        val usableW = widthPx.coerceAtLeast(1f)
        val frac = (xPx / usableW).coerceIn(0f, 1f)
        return currentRange.start + frac * (currentRange.endInclusive - currentRange.start)
    }

    Canvas(
        modifier = modifier
            .height(touchHeight)
            .systemGestureExclusion()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val thumbInset = 9.dp.toPx()
                    val mapped = mapOffsetToValue(offset.x - thumbInset, size.width - thumbInset * 2f)
                    currentOnValueChange(mapped)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val thumbInset = 9.dp.toPx()
                    val mapped = mapOffsetToValue(change.position.x - thumbInset, size.width - thumbInset * 2f)
                    currentOnValueChange(mapped)
                }
            }
    ) {
        val thumbRadius = 8.5.dp.toPx()
        val trackH = trackHeight.toPx()
        val trackLeft = thumbRadius
        val trackRight = (size.width - thumbRadius).coerceAtLeast(trackLeft + 1f)
        val trackW = trackRight - trackLeft
        val centerY = size.height / 2f
        val thumbX = trackLeft + fraction * trackW

        // Recessed track trough
        drawRoundRect(
            color = SlapColors.SurfaceControl,
            topLeft = Offset(trackLeft, centerY - trackH / 2f),
            size = Size(trackW, trackH),
            cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
        )

        // Active fill
        val activeW = (thumbX - trackLeft).coerceAtLeast(0f)
        if (activeW > 0.5f) {
            drawRoundRect(
                color = if (enabled) activeColor else SlapColors.InkDisabled,
                topLeft = Offset(trackLeft, centerY - trackH / 2f),
                size = Size(activeW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
            )
        }

        // Tactile thumb cap with subtle dark core & bright rim
        drawCircle(
            color = SlapColors.Void,
            radius = thumbRadius + 2.dp.toPx(),
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = if (enabled) activeColor else SlapColors.InkDisabled,
            radius = thumbRadius,
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = SlapColors.Void.copy(alpha = 0.28f),
            radius = thumbRadius * 0.36f,
            center = Offset(thumbX, centerY)
        )
        drawCircle(
            color = SlapColors.InkPrimary.copy(alpha = 0.22f),
            radius = thumbRadius,
            center = Offset(thumbX, centerY),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

/**
 * Recessed studio segmented tab rail with tonal active cap (no competing neon fill blocks).
 */
@Composable
fun <T> SlapStudioTabRail(
    tabs: List<T>,
    selectedTab: T,
    labelOf: (T) -> String,
    indicatorDotColorOf: (T) -> Color?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(SlapRadii.SegmentTrack)
            .background(SlapColors.SurfaceRecessed)
            .border(1.dp, SlapColors.Hairline, SlapRadii.SegmentTrack)
            .padding(4.dp)
    ) {
        tabs.forEach { tab ->
            val selected = tab == selectedTab
            val containerColor by animateColorAsState(
                targetValue = if (selected) SlapColors.SurfaceControl else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "studio_tab_bg"
            )
            val borderColor by animateColorAsState(
                targetValue = if (selected) SlapColors.BorderSubtle else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "studio_tab_border"
            )
            val labelColor by animateColorAsState(
                targetValue = if (selected) SlapColors.AcidLime else SlapColors.InkSecondary,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "studio_tab_fg"
            )
            val dotColor = indicatorDotColorOf(tab)

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(SlapRadii.SegmentPill)
                    .background(containerColor)
                    .border(1.dp, borderColor, SlapRadii.SegmentPill)
                    .clickable { onSelect(tab) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = labelOf(tab),
                        style = SlapTypography.labelLarge,
                        color = labelColor,
                        maxLines = 1,
                        softWrap = false
                    )
                    if (dotColor != null) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                }
            }
        }
    }
}
