package app.slap.stickers.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTypography

/**
 * Dark OLED studio SnackbarHost (`#1C1C22` surface, `#F5F5F7` text, `#CCFF00` action, `1.dp` `#2C2C36` border).
 */
@Composable
fun SlapSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
    ) { data ->
        val shape = SlapRadii.Button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clip(shape)
                .background(SlapColors.SurfaceElevated)
                .border(1.dp, SlapColors.BorderSubtle, shape)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = data.visuals.message,
                style = SlapTypography.bodyMedium,
                color = SlapColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            val actionLabel = data.visuals.actionLabel
            if (!actionLabel.isNullOrBlank()) {
                TextButton(onClick = { data.performAction() }) {
                    Text(
                        text = actionLabel,
                        style = SlapTypography.labelLarge,
                        color = SlapColors.AcidLime
                    )
                }
            }
        }
    }
}

/**
 * Dark OLED studio dialog (`#1C1C22` surface, `1.dp` `#2C2C36` border, `18.dp` radius, `0.dp` tonal elevation).
 */
@Composable
fun SlapAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    titleContentColor: Color = SlapColors.InkPrimary,
    textContentColor: Color = SlapColors.InkMuted,
    properties: DialogProperties = DialogProperties()
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties
    ) {
        val shape = SlapRadii.Dialog
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(SlapColors.SurfaceElevated)
                .border(1.dp, SlapColors.BorderSubtle, shape)
                .padding(20.dp)
        ) {
            if (icon != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    icon()
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                title()
            }

            Spacer(modifier = Modifier.height(10.dp))

            CompositionLocalProvider(LocalContentColor provides textContentColor) {
                text()
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (dismissButton != null) {
                    dismissButton()
                }
                confirmButton()
            }
        }
    }
}

/**
 * Minimal `36.dp × 4.dp` OLED drag handle pill for ModalBottomSheets.
 */
@Composable
fun SlapSheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(CircleShape)
                .background(SlapColors.BorderSubtle)
        )
    }
}

/**
 * Shared dark studio dialog for editing pack name & author (used in Pack Vault & Pack Detail).
 */
@Composable
fun EditPackInfoDialog(
    initialName: String,
    initialAuthor: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var author by remember { mutableStateOf(initialAuthor) }
    val canSave = name.isNotBlank()

    SlapAlertDialog(
        onDismissRequest = onDismiss,
        titleContentColor = SlapColors.InkPrimary,
        textContentColor = SlapColors.InkPrimary,
        title = { Text("Edit Pack", style = SlapTypography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    label = { Text("Pack Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SlapColors.AcidLime,
                        unfocusedBorderColor = SlapColors.Hairline,
                        focusedTextColor = SlapColors.InkPrimary,
                        unfocusedTextColor = SlapColors.InkPrimary,
                        focusedLabelColor = SlapColors.AcidLime,
                        unfocusedLabelColor = SlapColors.InkMuted,
                        cursorColor = SlapColors.AcidLime
                    )
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { if (it.length <= 40) author = it },
                    label = { Text("Author") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SlapColors.AcidLime,
                        unfocusedBorderColor = SlapColors.Hairline,
                        focusedTextColor = SlapColors.InkPrimary,
                        unfocusedTextColor = SlapColors.InkPrimary,
                        focusedLabelColor = SlapColors.AcidLime,
                        unfocusedLabelColor = SlapColors.InkMuted,
                        cursorColor = SlapColors.AcidLime
                    )
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = { onSave(name.trim(), author.trim()) }
            ) {
                Text(
                    text = "Save",
                    color = if (canSave) SlapColors.AcidLime else SlapColors.InkMuted,
                    style = SlapTypography.labelLarge
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = SlapColors.InkMuted, style = SlapTypography.labelLarge)
            }
        }
    )
}

/**
 * Compact dark studio confirmation dialog when leaving a Studio with unsaved edits.
 */
@Composable
fun DiscardChangesDialog(
    onKeepEditing: () -> Unit,
    onDiscard: () -> Unit
) {
    SlapAlertDialog(
        onDismissRequest = onKeepEditing,
        titleContentColor = SlapColors.InkPrimary,
        textContentColor = SlapColors.InkMuted,
        title = { Text("Discard changes?", style = SlapTypography.titleLarge) },
        text = {
            Text(
                text = "Your edits to this sticker have not been saved yet.",
                style = SlapTypography.bodyMedium
            )
        },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text("Discard", color = SlapColors.SignalRed, style = SlapTypography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) {
                Text("Keep Editing", color = SlapColors.AcidLime, style = SlapTypography.labelLarge)
            }
        }
    )
}
