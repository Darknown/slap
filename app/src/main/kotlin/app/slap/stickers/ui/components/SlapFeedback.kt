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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.slap.stickers.ui.theme.SlapColors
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
        val shape = RoundedCornerShape(12.dp)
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
        val shape = RoundedCornerShape(18.dp)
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
