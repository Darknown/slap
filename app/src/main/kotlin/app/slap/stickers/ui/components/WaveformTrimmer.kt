package app.slap.stickers.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapEyebrowStyle
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Compact OLED pocket-sampler strip with Attached Audio Bar (Play/Pause, trim range, duration + exact
 * `.opus` KB size, 1-tap Audio FX presets, Remove), 3-zone window-panning waveform trimmer, long-audio
 * Start/Length scrubbers, Tap-to-Record / Tap-to-Stop button, and audio file import.
 */
@Composable
fun SoundStripControl(
    peaks: List<Float>,
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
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
    modifier: Modifier = Modifier,
    maxWindowMs: Long = WhatsAppConstraints.MAX_SOUND_DURATION_MS,
    encodedOpusSizeBytes: Long = 0L,
    isMasteringAudio: Boolean = false,
    audioFx: AudioFxPreset = AudioFxPreset.NORMAL,
    onSelectAudioFx: (AudioFxPreset) -> Unit = {},
    showCaptureControls: Boolean = true,
    showWaveformTrimmer: Boolean = true,
    showClearButton: Boolean = true,
    countdownRemaining: Int? = null,
    onCancelCountdown: () -> Unit = {}
) {
    val haptics = LocalHapticFeedback.current
    val isCountingDown = countdownRemaining != null
    val safeMaxWindow = maxWindowMs.coerceIn(300L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
    val safeDuration = durationMs.coerceAtLeast(100L)
    val (clampedStart, clampedEnd) = WhatsAppConstraints.clampAudioTrimWindow(
        startMs = trimStartMs,
        endMs = trimEndMs,
        totalDurationMs = safeDuration,
        maxWindowMs = safeMaxWindow
    )
    val spanMs = (clampedEnd - clampedStart).coerceAtLeast(0L)

    val pulseTransition = rememberInfiniteTransition(label = "rec_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 450),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rec_pulse_alpha"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(SlapRadii.Tile)
            .background(SlapColors.Deck)
            .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
            .padding(12.dp)
    ) {
        // Header: Countdown OR Recording Live Status OR Attached Audio Bar OR Empty prompt
        when {
            isCountingDown -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(SlapColors.AcidLime)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Starting in $countdownRemaining...",
                            style = SlapTabularStyle,
                            color = SlapColors.AcidLime
                        )
                    }
                    Text(
                        text = "Synced · ${formatMs(safeMaxWindow)}",
                        style = SlapTypography.labelSmall,
                        color = SlapColors.InkMuted
                    )
                }
            }

            isRecording -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(SlapColors.SignalRed)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "REC ${formatMs(recordingElapsedMs)} / ${formatMs(safeMaxWindow)}",
                            style = SlapTabularStyle,
                            color = SlapColors.SignalRed
                        )
                    }
                    Text(
                        text = "Tap Stop when done",
                        style = SlapTypography.labelSmall,
                        color = SlapColors.InkMuted
                    )
                }
            }

            hasAudio -> {
                val isOverBudget = encodedOpusSizeBytes > WhatsAppConstraints.MAX_SOUND_BYTES
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Play / Pause circle button
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (isPlaying) SlapColors.AcidLime else SlapColors.SurfaceControl)
                            .border(
                                width = 1.dp,
                                color = if (isPlaying) SlapColors.AcidLime else SlapColors.BorderSubtle,
                                shape = CircleShape
                            )
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onTogglePlay()
                            }
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                            tint = if (isPlaying) SlapColors.AcidLimeInk else SlapColors.AcidLime,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = audioLabel ?: "Attached Sound",
                            style = SlapTypography.labelLarge,
                            color = SlapColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${formatTimecode(clampedStart)} - ${formatTimecode(clampedEnd)} · ${formatMs(spanMs)}",
                                style = SlapTabularStyle,
                                color = SlapColors.InkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isMasteringAudio) {
                                CircularProgressIndicator(
                                    color = SlapColors.AcidLime,
                                    strokeWidth = 1.5.dp,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "Mastering...",
                                    style = SlapTypography.labelSmall,
                                    color = SlapColors.AcidLime,
                                    maxLines = 1
                                )
                            } else if (encodedOpusSizeBytes > 0L) {
                                Text(
                                    text = "· ${formatKb(encodedOpusSizeBytes)}",
                                    style = SlapTabularStyle,
                                    color = if (isOverBudget) SlapColors.SignalRed else SlapColors.AcidLime,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (showClearButton) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(SlapRadii.Chip)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onClearAudio()
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove sound",
                                tint = SlapColors.InkMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            else -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(SlapColors.InkMuted)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Sound Track (Optional · up to ${formatMs(safeMaxWindow)})",
                        style = SlapTypography.labelMedium,
                        color = SlapColors.InkMuted
                    )
                }
            }
        }

        // Waveform trimmer canvas (live recording meter OR interactive 3-zone window trimmer)
        if (isRecording || (hasAudio && showWaveformTrimmer && !isCountingDown)) {
            Spacer(modifier = Modifier.height(10.dp))
            WaveformTrimmerCanvas(
                peaks = if (isRecording) liveRecordingPeaks else peaks,
                durationMs = if (isRecording) safeMaxWindow else safeDuration,
                trimStartMs = if (isRecording) 0L else clampedStart,
                trimEndMs = if (isRecording) recordingElapsedMs.coerceAtLeast(100L) else clampedEnd,
                maxWindowMs = safeMaxWindow,
                isRecording = isRecording,
                isPlaying = isPlaying,
                playbackProgress = playbackProgress,
                onTrimChanged = onTrimChanged
            )

            if (!isRecording && hasAudio) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = formatTimecode(clampedStart),
                        style = SlapTabularStyle,
                        color = SlapColors.InkMuted
                    )
                    if (safeDuration > safeMaxWindow) {
                        Text(
                            text = "Drag window · ≤${formatMs(safeMaxWindow)}",
                            style = SlapTypography.labelSmall,
                            color = SlapColors.InkMuted
                        )
                    }
                    Text(
                        text = if (safeDuration > safeMaxWindow) {
                            "${formatTimecode(clampedEnd)} / ${formatTimecode(safeDuration)}"
                        } else {
                            formatTimecode(clampedEnd)
                        },
                        style = SlapTabularStyle,
                        color = SlapColors.InkMuted
                    )
                }

                // Precision Start Position + Clip Length sliders when track is longer than max window
                if (safeDuration > safeMaxWindow) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LongAudioScrubSliders(
                        totalDurationMs = safeDuration,
                        maxWindowMs = safeMaxWindow,
                        trimStartMs = clampedStart,
                        trimEndMs = clampedEnd,
                        onTrimChanged = onTrimChanged
                    )
                }
            }
        }

        // 1-Tap Audio FX Presets in a unified recessed strip (Normal, Chipmunk, Deep, Bass Boost)
        if (hasAudio && !isRecording && !isCountingDown) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SlapRadii.Well)
                    .background(SlapColors.SurfaceRecessed)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Well)
                    .padding(3.dp)
            ) {
                AudioFxPreset.entries.forEach { preset ->
                    val selected = audioFx == preset
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(SlapRadii.Badge)
                            .background(if (selected) SlapColors.SurfaceControl else Color.Transparent)
                            .border(
                                width = 1.dp,
                                color = if (selected) SlapColors.BorderSubtle else Color.Transparent,
                                shape = SlapRadii.Badge
                            )
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectAudioFx(preset)
                            }
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = preset.label,
                            style = SlapTypography.labelSmall,
                            color = if (selected) SlapColors.AcidLime else SlapColors.InkSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Tap-to-Record / Tap-to-Stop / Cancel Countdown + Import Audio buttons
        if (showCaptureControls) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(SlapRadii.Button)
                        .background(
                            when {
                                isRecording -> SlapColors.SignalRed
                                isCountingDown -> SlapColors.AcidLimeMuted
                                else -> SlapColors.SurfaceControl
                            }
                        )
                        .border(
                            width = if (isCountingDown) 1.5.dp else 1.dp,
                            color = when {
                                isRecording -> SlapColors.SignalRed
                                isCountingDown -> SlapColors.AcidLime
                                else -> SlapColors.BorderSubtle
                            },
                            shape = SlapRadii.Button
                        )
                        .clickable {
                            when {
                                isCountingDown -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onCancelCountdown()
                                }
                                isRecording -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStopRecord()
                                }
                                else -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartRecord()
                                }
                            }
                        }
                        .padding(horizontal = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            isCountingDown -> {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel countdown",
                                    tint = SlapColors.AcidLime,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Cancel ($countdownRemaining)",
                                    style = SlapTabularStyle,
                                    color = SlapColors.AcidLime,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            isRecording -> {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .alpha(pulseAlpha)
                                        .clip(CircleShape)
                                        .background(SlapColors.InkPrimary)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Stop,
                                    contentDescription = "Stop recording",
                                    tint = SlapColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Stop · ${formatMs(recordingElapsedMs)}",
                                    style = SlapTabularStyle,
                                    color = SlapColors.InkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Rounded.Mic,
                                    contentDescription = if (hasAudio) "Re-record voice" else "Record voice",
                                    tint = SlapColors.SignalRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (hasAudio) "Re-record" else "Record",
                                    style = SlapTypography.labelLarge,
                                    color = SlapColors.InkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(SlapRadii.Button)
                        .background(SlapColors.SurfaceControl)
                        .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
                        .clickable(enabled = !isRecording && !isCountingDown) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onImportAudio()
                        }
                        .padding(horizontal = 10.dp)
                ) {
                    val importDisabled = isRecording || isCountingDown
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.AudioFile,
                            contentDescription = "Import audio",
                            tint = if (importDisabled) SlapColors.InkDisabled else SlapColors.InkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Import Audio",
                            style = SlapTypography.labelLarge,
                            color = if (importDisabled) SlapColors.InkDisabled else SlapColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LongAudioScrubSliders(
    totalDurationMs: Long,
    maxWindowMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    onTrimChanged: (Long, Long) -> Unit
) {
    val minSpan = min(300L, totalDurationMs)
    val currentSpan = (trimEndMs - trimStartMs).coerceIn(minSpan, maxWindowMs)
    val maxStart = (totalDurationMs - currentSpan).coerceAtLeast(1L)

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "START",
                style = SlapEyebrowStyle,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(44.dp)
            )
            SlapSlider(
                value = trimStartMs.coerceIn(0L, maxStart).toFloat(),
                onValueChange = { newStartFloat ->
                    val newStart = newStartFloat.toLong().coerceIn(0L, maxStart)
                    val (s, e) = WhatsAppConstraints.clampAudioTrimWindow(
                        startMs = newStart,
                        endMs = newStart + currentSpan,
                        totalDurationMs = totalDurationMs,
                        maxWindowMs = maxWindowMs
                    )
                    onTrimChanged(s, e)
                },
                valueRange = 0f..maxStart.toFloat(),
                activeColor = SlapColors.AcidLime,
                trackHeight = 4.dp,
                touchHeight = 32.dp,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatTimecode(trimStartMs),
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.width(44.dp)
            )
        }

        val maxLen = min(maxWindowMs, (totalDurationMs - trimStartMs).coerceAtLeast(minSpan))
        val sliderMaxLen = max(minSpan + 100L, maxLen)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "LEN",
                style = SlapEyebrowStyle,
                color = SlapColors.InkMuted,
                modifier = Modifier.width(44.dp)
            )
            SlapSlider(
                value = currentSpan.coerceIn(minSpan, sliderMaxLen).toFloat(),
                onValueChange = { newLenFloat ->
                    val newLen = newLenFloat.toLong().coerceIn(minSpan, maxLen)
                    val (s, e) = WhatsAppConstraints.clampAudioTrimWindow(
                        startMs = trimStartMs,
                        endMs = trimStartMs + newLen,
                        totalDurationMs = totalDurationMs,
                        maxWindowMs = maxWindowMs
                    )
                    onTrimChanged(s, e)
                },
                valueRange = minSpan.toFloat()..sliderMaxLen.toFloat(),
                activeColor = SlapColors.InkPrimary,
                trackHeight = 4.dp,
                touchHeight = 32.dp,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatMs(currentSpan),
                style = SlapTabularStyle,
                color = SlapColors.InkPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.width(44.dp)
            )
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
    val safeMaxWindow = maxWindowMs.coerceIn(300L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
    val (clampedStart, clampedEnd) = WhatsAppConstraints.clampAudioTrimWindow(
        startMs = trimStartMs,
        endMs = trimEndMs,
        totalDurationMs = safeDuration,
        maxWindowMs = safeMaxWindow
    )
    val startFrac = (clampedStart.toFloat() / safeDuration).coerceIn(0f, 1f)
    val endFrac = (clampedEnd.toFloat() / safeDuration).coerceIn(startFrac, 1f)

    // Keep live state readable inside pointerInput without restarting mid-drag!
    val currentStart by rememberUpdatedState(clampedStart)
    val currentEnd by rememberUpdatedState(clampedEnd)
    val currentOnTrim by rememberUpdatedState(onTrimChanged)

    // 0 = none, 1 = left handle, 2 = right handle, 3 = center window pan
    var draggingHandle by remember { mutableIntStateOf(0) }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(SlapRadii.Well)
            .background(SlapColors.SurfaceRecessed)
            .systemGestureExclusion()
            .pointerInput(safeDuration, safeMaxWindow, isRecording) {
                if (isRecording) return@pointerInput
                detectTapGestures(
                    onTap = { offset ->
                        if (safeDuration > safeMaxWindow) {
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val tapMs = ((offset.x / w).coerceIn(0f, 1f) * safeDuration).toLong()
                            val span = (currentEnd - currentStart).coerceIn(300L, safeMaxWindow)
                            val desiredStart = (tapMs - span / 2L).coerceIn(0L, (safeDuration - span).coerceAtLeast(0L))
                            val (s, e) = WhatsAppConstraints.clampAudioTrimWindow(
                                startMs = desiredStart,
                                endMs = desiredStart + span,
                                totalDurationMs = safeDuration,
                                maxWindowMs = safeMaxWindow
                            )
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnTrim(s, e)
                        }
                    }
                )
            }
            .pointerInput(safeDuration, safeMaxWindow, isRecording) {
                if (isRecording) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val leftPx = (currentStart.toFloat() / safeDuration) * w
                        val rightPx = (currentEnd.toFloat() / safeDuration) * w
                        val hitSlopPx = 18.dp.toPx()
                        val distLeft = abs(offset.x - leftPx)
                        val distRight = abs(offset.x - rightPx)
                        draggingHandle = when {
                            safeDuration > safeMaxWindow && (rightPx - leftPx) < hitSlopPx * 1.6f -> {
                                // On long tracks, dragging anywhere near/inside the narrow window pans it smoothly
                                3
                            }
                            distLeft <= hitSlopPx && distLeft <= distRight -> 1
                            distRight <= hitSlopPx -> 2
                            else -> 3
                        }
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onDragEnd = { draggingHandle = 0 },
                    onDragCancel = { draggingHandle = 0 },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val deltaMs = ((dragAmount / w) * safeDuration).toLong()
                        if (deltaMs == 0L) return@detectHorizontalDragGestures
                        val minLen = min(300L, safeDuration)
                        when (draggingHandle) {
                            1 -> {
                                val maxStart = (currentEnd - minLen).coerceAtLeast(0L)
                                val newStart = (currentStart + deltaMs).coerceIn(0L, maxStart)
                                val (s, e) = WhatsAppConstraints.clampAudioTrimWindow(
                                    startMs = newStart,
                                    endMs = currentEnd,
                                    totalDurationMs = safeDuration,
                                    maxWindowMs = safeMaxWindow
                                )
                                currentOnTrim(s, e)
                            }
                            2 -> {
                                val (s, e) = WhatsAppConstraints.clampAudioTrimWindow(
                                    startMs = currentStart,
                                    endMs = currentEnd + deltaMs,
                                    totalDurationMs = safeDuration,
                                    maxWindowMs = safeMaxWindow
                                )
                                currentOnTrim(s, e)
                            }
                            3 -> {
                                val (s, e) = WhatsAppConstraints.translateAudioTrimWindow(
                                    currentStartMs = currentStart,
                                    currentEndMs = currentEnd,
                                    deltaMs = deltaMs,
                                    totalDurationMs = safeDuration,
                                    maxWindowMs = safeMaxWindow
                                )
                                currentOnTrim(s, e)
                            }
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

        val rawLeft = startFrac * size.width
        val rawRight = endFrac * size.width
        val minVisualWidth = 20.dp.toPx().coerceAtMost(size.width)
        val visualLeft: Float
        val visualRight: Float
        if (!isRecording && (rawRight - rawLeft) < minVisualWidth) {
            val mid = (rawLeft + rawRight) / 2f
            visualLeft = (mid - minVisualWidth / 2f).coerceIn(0f, (size.width - minVisualWidth).coerceAtLeast(0f))
            visualRight = (visualLeft + minVisualWidth).coerceAtMost(size.width)
        } else {
            visualLeft = rawLeft
            visualRight = rawRight
        }

        // Subtle highlight behind trimmed region
        drawRect(
            color = (if (isRecording) SlapColors.SignalRed else SlapColors.AcidLime).copy(alpha = 0.10f),
            topLeft = Offset(visualLeft, 0f),
            size = Size((visualRight - visualLeft).coerceAtLeast(2f), size.height)
        )

        barList.forEachIndexed { i, amp ->
            val x = i * (barW + gap)
            val barCenter = x + barW / 2f
            val inside = barCenter in visualLeft..visualRight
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
            val handleW = 5.dp.toPx()
            drawRoundRect(
                color = SlapColors.AcidLime,
                topLeft = Offset((visualLeft - handleW / 2f).coerceIn(0f, size.width - handleW), 2.dp.toPx()),
                size = Size(handleW, size.height - 4.dp.toPx()),
                cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
            )
            drawRoundRect(
                color = SlapColors.AcidLime,
                topLeft = Offset((visualRight - handleW / 2f).coerceIn(0f, size.width - handleW), 2.dp.toPx()),
                size = Size(handleW, size.height - 4.dp.toPx()),
                cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
            )
        }

        // Playhead
        if (isPlaying && !isRecording) {
            val playX = visualLeft + (visualRight - visualLeft) * playbackProgress.coerceIn(0f, 1f)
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

fun formatTimecode(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    if (clamped < 60_000L) {
        return formatMs(clamped)
    }
    val totalTenths = clamped / 100L
    val tenths = (totalTenths % 10L).toInt()
    val totalSecs = totalTenths / 10L
    val secs = (totalSecs % 60L).toInt()
    val mins = totalSecs / 60L
    return String.format(Locale.US, "%d:%02d.%d", mins, secs, tenths)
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
