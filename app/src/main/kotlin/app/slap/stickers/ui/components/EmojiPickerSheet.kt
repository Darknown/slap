package app.slap.stickers.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import java.text.BreakIterator

private val CuratedStickersEmojis: List<String> = listOf(
    "🔥", "😂", "💀", "😭", "😍", "🤯", "😎", "🥳",
    "❤️", "💔", "💯", "✨", "👏", "🙌", "👍", "👎",
    "🙏", "🤝", "🫶", "👀", "🤡", "😈", "👻", "💩",
    "😡", "🤬", "😱", "🥶", "🥵", "😴", "🤮", "🤔",
    "🫡", "🥹", "😏", "🙄", "😬", "🫠", "🤪", "🤑",
    "🎉", "🎶", "🔊", "⚡", "💥", "☕", "🍕", "🐐"
)

/**
 * Compact `TopStart` pill on `ChatCanvasSurface` displaying the sticker's 1–3 WhatsApp search emojis.
 */
@Composable
fun EmojiTagPill(
    emojis: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val display = emojis.ifEmpty { listOf("🔥") }.take(3)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(SlapColors.Void.copy(alpha = 0.82f))
            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(8.dp))
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = display.joinToString(""),
            fontSize = 14.sp
        )
        if (display.size < 3) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Edit search emojis",
                tint = SlapColors.AcidLime,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

/**
 * Extracts the first non-whitespace Unicode grapheme cluster from [input] using [BreakIterator].
 */
fun extractFirstGraphemeCluster(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val iterator = BreakIterator.getCharacterInstance()
    iterator.setText(trimmed)
    val start = iterator.first()
    val end = iterator.next()
    if (end == BreakIterator.DONE || end <= start) return null
    return trimmed.substring(start, end).takeIf { it.isNotBlank() }
}

/**
 * WhatsApp sticker emoji search tag picker (strictly 1–3 emojis).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerSheet(
    selectedEmojis: List<String>,
    onEmojisChanged: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    val normalized = selectedEmojis.filter { it.isNotBlank() }.distinct().take(3).ifEmpty { listOf("🔥") }
    var customInput by remember { mutableStateOf("") }

    fun toggleEmoji(emoji: String) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (emoji in normalized) {
            if (normalized.size > 1) {
                onEmojisChanged(normalized.filterNot { it == emoji })
            }
        } else if (normalized.size < 3) {
            onEmojisChanged(normalized + emoji)
        }
    }

    fun submitCustom() {
        val grapheme = extractFirstGraphemeCluster(customInput) ?: return
        customInput = ""
        if (grapheme !in normalized && normalized.size < 3) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onEmojisChanged(normalized + grapheme)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SlapColors.Deck,
        contentColor = SlapColors.InkPrimary,
        dragHandle = { SlapSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp)
        ) {
            // Header row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Search Tags",
                        style = SlapTypography.titleLarge,
                        color = SlapColors.InkPrimary
                    )
                    Text(
                        text = "${normalized.size}/3",
                        style = SlapTabularStyle,
                        color = SlapColors.AcidLime
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Done",
                        style = SlapTypography.labelLarge,
                        color = SlapColors.AcidLime
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Selected removable pills (always keeping >= 1)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                normalized.forEach { emoji ->
                    val canRemove = normalized.size > 1
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(SlapColors.SurfaceElevated)
                            .border(1.dp, SlapColors.AcidLime, RoundedCornerShape(10.dp))
                            .clickable(enabled = canRemove) { toggleEmoji(emoji) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(text = emoji, fontSize = 18.sp)
                        if (canRemove) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove emoji",
                                tint = SlapColors.InkMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Custom emoji input
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = customInput,
                    onValueChange = { value ->
                        if (value.length <= 12) {
                            customInput = value
                            if (normalized.size < 3) {
                                val first = extractFirstGraphemeCluster(value)
                                if (first != null && first.any { Character.getType(it) == Character.SURROGATE.toInt() || it.code > 0x2000 }) {
                                    customInput = ""
                                    if (first !in normalized) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onEmojisChanged(normalized + first)
                                    }
                                }
                            }
                        }
                    },
                    placeholder = {
                        Text(
                            text = if (normalized.size >= 3) "Max 3 tags selected" else "Add custom emoji…",
                            color = SlapColors.InkMuted
                        )
                    },
                    enabled = normalized.size < 3,
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SlapColors.AcidLime,
                        unfocusedBorderColor = SlapColors.Hairline,
                        disabledBorderColor = SlapColors.Hairline,
                        focusedTextColor = SlapColors.InkPrimary,
                        unfocusedTextColor = SlapColors.InkPrimary,
                        cursorColor = SlapColors.AcidLime
                    ),
                    modifier = Modifier.weight(1f)
                )
                if (customInput.isNotBlank() && normalized.size < 3) {
                    TextButton(onClick = { submitCustom() }) {
                        Text("Add", style = SlapTypography.labelLarge, color = SlapColors.AcidLime)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 8-column curated emoji grid (48 emojis = 6 rows)
            val rows = remember { CuratedStickersEmojis.chunked(8) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { rowItems ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowItems.forEach { emoji ->
                            val selected = emoji in normalized
                            val enabled = selected || normalized.size < 3
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected) SlapColors.AcidLime.copy(alpha = 0.18f)
                                        else SlapColors.Void
                                    )
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable(enabled = enabled) { toggleEmoji(emoji) }
                            ) {
                                Text(
                                    text = emoji,
                                    fontSize = 19.sp
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}
