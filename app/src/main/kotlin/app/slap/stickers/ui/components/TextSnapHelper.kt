package app.slap.stickers.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.dp
import app.slap.stickers.ui.theme.SlapColors
import kotlin.math.PI
import kotlin.math.abs

data class CenterSnapState(
    val snappedX: Boolean = false,
    val snappedY: Boolean = false
)

data class CenterSnapStepResult(
    val offsetXFraction: Float,
    val offsetYFraction: Float,
    val snapState: CenterSnapState,
    val enteredSnap: Boolean
)

object TextSnapHelper {
    const val MIN_OFFSET_FRACTION = -0.45f
    const val MAX_OFFSET_FRACTION = 0.45f
    const val DEFAULT_SNAP_THRESHOLD_DP = 12f
    const val DEFAULT_SNAP_THRESHOLD_FRACTION = 0.036f

    /**
     * Converts a ~12.dp snap threshold in pixels to a normalized canvas fraction.
     */
    fun snapThresholdFraction(canvasSizePx: Float, thresholdPx: Float): Float {
        if (canvasSizePx <= 0f || thresholdPx <= 0f) return DEFAULT_SNAP_THRESHOLD_FRACTION
        return (thresholdPx / canvasSizePx).coerceIn(0.015f, 0.08f)
    }

    /**
     * Snaps [rawXFraction] and [rawYFraction] softly to canvas center (0f, 0f) when within
     * [thresholdFraction]. Callers track the raw pointer offset separately during an active drag so
     * moving outside [thresholdFraction] releases cleanly without sticking.
     */
    fun evaluateCenterSnap(
        rawXFraction: Float,
        rawYFraction: Float,
        thresholdFraction: Float,
        previousState: CenterSnapState = CenterSnapState()
    ): CenterSnapStepResult {
        val clampedRawX = rawXFraction.coerceIn(MIN_OFFSET_FRACTION, MAX_OFFSET_FRACTION)
        val clampedRawY = rawYFraction.coerceIn(MIN_OFFSET_FRACTION, MAX_OFFSET_FRACTION)
        val safeThreshold = thresholdFraction.coerceAtLeast(0f)

        val snapX = abs(clampedRawX) <= safeThreshold
        val snapY = abs(clampedRawY) <= safeThreshold
        val outX = if (snapX) 0f else clampedRawX
        val outY = if (snapY) 0f else clampedRawY

        val enteredX = snapX && !previousState.snappedX
        val enteredY = snapY && !previousState.snappedY

        return CenterSnapStepResult(
            offsetXFraction = outX,
            offsetYFraction = outY,
            snapState = CenterSnapState(snappedX = snapX, snappedY = snapY),
            enteredSnap = enteredX || enteredY
        )
    }
}

/**
 * Transform gesture detector with explicit start and end callbacks so center snap guides appear
 * only during an active text drag and clear immediately on pointer release or cancellation.
 */
suspend fun PointerInputScope.detectTextTransformGestures(
    onGestureStart: () -> Unit = {},
    onGestureEnd: () -> Unit = {},
    onGesture: (pan: Offset, zoom: Float, rotation: Float) -> Unit
) {
    awaitEachGesture {
        var rotation = 0f
        var zoom = 1f
        var pan = Offset.Zero
        var pastTouchSlop = false
        val touchSlop = viewConfiguration.touchSlop
        var started = false

        awaitFirstDown(requireUnconsumed = false)
        try {
            do {
                val event = awaitPointerEvent()
                val canceled = event.changes.any { it.isConsumed }
                if (!canceled) {
                    val zoomChange = event.calculateZoom()
                    val rotationChange = event.calculateRotation()
                    val panChange = event.calculatePan()

                    if (!pastTouchSlop) {
                        zoom *= zoomChange
                        rotation += rotationChange
                        pan += panChange

                        val centroidSize = event.calculateCentroidSize(useCurrent = false)
                        val zoomMotion = abs(1f - zoom) * centroidSize
                        val rotationMotion = abs(rotation * PI.toFloat() * centroidSize / 180f)
                        val panMotion = pan.getDistance()

                        if (zoomMotion > touchSlop ||
                            rotationMotion > touchSlop ||
                            panMotion > touchSlop
                        ) {
                            pastTouchSlop = true
                            started = true
                            onGestureStart()
                        }
                    }

                    if (pastTouchSlop) {
                        if (rotationChange != 0f ||
                            zoomChange != 1f ||
                            panChange != Offset.Zero
                        ) {
                            onGesture(panChange, zoomChange, rotationChange)
                        }
                        event.changes.forEach {
                            if (it.positionChanged()) {
                                it.consume()
                            }
                        }
                    }
                }
            } while (!canceled && event.changes.any { it.pressed })
        } finally {
            if (started) {
                onGestureEnd()
            }
        }
    }
}

@Composable
fun TextCenterSnapGuides(
    snapState: CenterSnapState,
    modifier: Modifier = Modifier
) {
    if (!snapState.snappedX && !snapState.snappedY) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val strokePx = 1.dp.toPx()
        if (snapState.snappedX) {
            val cx = size.width / 2f
            drawLine(
                color = SlapColors.AcidLime.copy(alpha = 0.9f),
                start = Offset(cx, 0f),
                end = Offset(cx, size.height),
                strokeWidth = strokePx
            )
        }
        if (snapState.snappedY) {
            val cy = size.height / 2f
            drawLine(
                color = SlapColors.AcidLime.copy(alpha = 0.9f),
                start = Offset(0f, cy),
                end = Offset(size.width, cy),
                strokeWidth = strokePx
            )
        }
    }
}
