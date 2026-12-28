package app.slap.stickers.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTypography
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Compact pocket-sampler waveform trimmer with dual haptic trim handles,
 * active acid-lime waveform region, playhead, hold-to-record button, and audio file import.
 */
@Composable
fun SoundStripControl(
    peaks: List<Float>,
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    maxWindowMs: Long = 10_000L,
    isRecording: Boolean,
    recordingElapsedMs: Long,
    liveRecordingPeaks: List<Float>,
    isPlaying: Boolean,
    playbackProgress: Float,
    hasAudio: Boolean,
    audioLabel: String?,
    onTrimChanged: (Long, Long) -> Unit,
    onTogglePlay: () -> Unit,
    onImportAudio: () -> Unit,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onClearAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val currentOnStartRecord by androidx.compose.runtime.rememberUpdatedState(onStartRecord)
    val currentOnStopRecord by androidx.compose.runtime.rememberUpdatedState(onStopRecord)
    val currentOnImportAudio by androidx.compose.runtime.rememberUpdatedState(onImportAudio)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SlapColors.Deck)
            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isRecording -> SlapColors.SignalRed
                                hasAudio -> SlapColors.AcidLime
                                else -> SlapColors.InkMuted
                            }
                        )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        isRecording -> "REC ${formatMs(recordingElapsedMs)} / 10.0s"
                        hasAudio -> "${audioLabel ?: "Sound"} · ${formatMs((trimEndMs - trimStartMs).coerceAtLeast(0L))}"
                        else -> "Sound Track (Optional)"
                    },
                    style = SlapTypography.labelMedium,
                    color = if (isRecording) SlapColors.SignalRed else SlapColors.InkPrimary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasAudio && !isRecording) {
                    IconButton(
                        onClick = onTogglePlay,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Stop preview" else "Play preview",
                            tint = SlapColors.AcidLime,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onClearAudio,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Remove sound",
                            tint = SlapColors.InkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (isRecording || hasAudio) {
            Spacer(modifier = Modifier.height(10.dp))
            WaveformTrimmerCanvas(
                peaks = if (isRecording) liveRecordingPeaks else peaks,
                durationMs = if (isRecording) maxWindowMs.coerceAtLeast(100L) else durationMs.coerceAtLeast(100L),
                trimStartMs = if (isRecording) 0L else trimStartMs,
                trimEndMs = if (isRecording) recordingElapsedMs.coerceAtLeast(100L) else trimEndMs,
                maxWindowMs = maxWindowMs.coerceAtLeast(100L),
                isRecording = isRecording,
                isPlaying = isPlaying,
                playbackProgress = playbackProgress,
                onTrimChanged = onTrimChanged
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            // Hold-to-record tactile button
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isRecording) SlapColors.SignalRed else SlapColors.Void)
                    .border(
                        1.dp,
                        if (isRecording) SlapColors.SignalRed else SlapColors.Hairline,
                        RoundedCornerShape(10.dp)
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnStartRecord()
                                tryAwaitRelease()
                                currentOnStopRecord()
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        )
                    }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = "Hold to record voice",
                        tint = if (isRecording) SlapColors.InkPrimary else SlapColors.SignalRed,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isRecording) "Release to Stop" else "Hold to Record",
                        style = SlapTypography.labelLarge,
                        color = SlapColors.InkPrimary
                    )
                }
            }

            // Import audio file button
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SlapColors.Void)
                    .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { currentOnImportAudio() })
                    }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AudioFile,
                        contentDescription = "Import audio",
                        tint = SlapColors.InkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Import Audio",
                        style = SlapTypography.labelLarge,
                        color = SlapColors.InkPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun WaveformTrimmerCanvas(
    peaks: List<Float>,
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    maxWindowMs: Long,
    isRecording: Boolean,
    isPlaying: Boolean,
    playbackProgress: Float,
    onTrimChanged: (Long, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val safeDuration = durationMs.coerceAtLeast(100L)
    val minLen = min(300L, safeDuration)
    val clampedStart = trimStartMs.coerceIn(0L, (safeDuration - minLen).coerceAtLeast(0L))
    val clampedEnd = trimEndMs.coerceIn((clampedStart + minLen).coerceAtMost(safeDuration), safeDuration)
    val startFrac = (clampedStart.toFloat() / safeDuration).coerceIn(0f, 1f)
    val endFrac = (clampedEnd.toFloat() / safeDuration).coerceIn(startFrac, 1f)

    // 0 = none, 1 = left handle, 2 = right handle
    var draggingHandle by remember { mutableIntStateOf(0) }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(SlapColors.Void)
            .pointerInput(safeDuration, clampedStart, clampedEnd, maxWindowMs, isRecording) {
                if (isRecording) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        draggingHandle = if (abs(frac - startFrac) <= abs(frac - endFrac)) 1 else 2
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onDragEnd = { draggingHandle = 0 },
                    onDragCancel = { draggingHandle = 0 },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val deltaMs = ((dragAmount / size.width.coerceAtLeast(1)) * safeDuration).toLong()
                        val safeMaxWindow = maxWindowMs.coerceAtLeast(minLen)
                        if (draggingHandle == 1) {
                            val maxStart = (clampedEnd - minLen).coerceAtLeast(0L)
                            val newStart = (clampedStart + deltaMs).coerceIn(0L, maxStart)
                            val maxEnd = min(safeDuration, newStart + safeMaxWindow)
                            val newEnd = clampedEnd.coerceIn(min(safeDuration, newStart + minLen), maxEnd.coerceAtLeast(min(safeDuration, newStart + minLen)))
                            onTrimChanged(newStart, newEnd)
                        } else if (draggingHandle == 2) {
                            val minEnd = min(safeDuration, clampedStart + minLen)
                            val maxEnd = min(safeDuration, clampedStart + safeMaxWindow).coerceAtLeast(minEnd)
                            val newEnd = (clampedEnd + deltaMs).coerceIn(minEnd, maxEnd)
                            onTrimChanged(clampedStart, newEnd)
                        }
                    }
                )
            }
    ) {
        val barList = if (peaks.isEmpty()) List(48) { 0.14f } else peaks
        val barCount = barList.size
        val gap = 2.dp.toPx()
        val barW = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
        val centerY = size.height / 2f

        val activeLeft = startFrac * size.width
        val activeRight = endFrac * size.width

        // Subtle highlight behind trimmed region
        drawRect(
            color = (if (isRecording) SlapColors.SignalRed else SlapColors.AcidLime).copy(alpha = 0.08f),
            topLeft = Offset(activeLeft, 0f),
            size = Size((activeRight - activeLeft).coerceAtLeast(2f), size.height)
        )

        barList.forEachIndexed { i, amp ->
            val x = i * (barW + gap)
            val barCenter = x + barW / 2f
            val inside = barCenter in activeLeft..activeRight
            val barH = (amp.coerceIn(0.08f, 1f) * (size.height * 0.76f)).coerceAtLeast(4f)
            val color = when {
                isRecording -> SlapColors.SignalRed
                inside -> SlapColors.AcidLime
                else -> SlapColors.Hairline
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }

        // Trim handles
        if (!isRecording) {
            val handleW = 4.dp.toPx()
            drawRoundRect(
                color = SlapColors.AcidLime,
                topLeft = Offset((activeLeft - handleW / 2f).coerceIn(0f, size.width - handleW), 2.dp.toPx()),
                size = Size(handleW, size.height - 4.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
            drawRoundRect(
                color = SlapColors.AcidLime,
                topLeft = Offset((activeRight - handleW / 2f).coerceIn(0f, size.width - handleW), 2.dp.toPx()),
                size = Size(handleW, size.height - 4.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }

        // Playhead
        if (isPlaying && !isRecording) {
            val playX = activeLeft + (activeRight - activeLeft) * playbackProgress.coerceIn(0f, 1f)
            drawLine(
                color = SlapColors.InkPrimary,
                start = Offset(playX, 0f),
                end = Offset(playX, size.height),
                strokeWidth = 2.dp.toPx()
            )
        }
    }
}

fun formatMs(ms: Long): String {
    val sec = ms.coerceAtLeast(0L) / 1000.0
    return String.format(Locale.US, "%.1fs", sec)
}

fun formatKb(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    return if (kb < 10.0) {
        String.format(Locale.US, "%.1f KB", kb)
    } else {
        "${(bytes / 1024L)} KB"
    }
}
