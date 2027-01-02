package app.slap.stickers.ui.share

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerPack
import app.slap.stickers.ui.components.SlapSheetDragHandle
import app.slap.stickers.ui.preview.SLAP_PREVIEW_HEIGHT_DP
import app.slap.stickers.ui.preview.SLAP_PREVIEW_WIDTH_DP
import app.slap.stickers.ui.preview.SlapPreviewFixtures
import app.slap.stickers.ui.preview.SlapPreviewPhoneFrame
import app.slap.stickers.ui.preview.SlapPreviewSheetHost
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import app.slap.stickers.ui.vault.PackVaultScreenContent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareImportSheet(
    viewModel: ShareImportViewModel,
    onOpenInStudio: (packId: String, type: PackType, cachedFilePath: String) -> Unit,
    onQuickAdded: (packId: String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (!state.isVisible) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    val session = state.session

    ModalBottomSheet(
        onDismissRequest = {
            if (!state.isProcessing) {
                viewModel.dismiss()
            }
        },
        sheetState = sheetState,
        shape = SlapRadii.SheetTop,
        containerColor = SlapColors.Deck,
        contentColor = SlapColors.InkPrimary,
        dragHandle = { SlapSheetDragHandle() }
    ) {
        ShareImportSheetContent(
            state = state,
            defaultAuthor = viewModel.defaultAuthor,
            onDismiss = viewModel::dismiss,
            onCreateInlinePack = { name, author ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.createInlinePack(name, author)
            },
            onSelectPack = { packId ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.selectPack(packId)
            },
            onSetUseSmartCutout = { smart ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.setUseSmartCutout(smart)
            },
            onOpenInStudio = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val target = viewModel.openInStudioTarget()
                if (target != null && session != null) {
                    onOpenInStudio(target.first, session.targetPackType, target.second.cachedFile.absolutePath)
                }
            },
            onQuickAdd = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.quickAddToSelectedPack(onCompleted = onQuickAdded)
            }
        )
    }
}

@Composable
fun ShareImportSheetContent(
    state: ShareImportUiState,
    defaultAuthor: String,
    onDismiss: () -> Unit,
    onCreateInlinePack: (String, String) -> Unit,
    onSelectPack: (String) -> Unit,
    onSetUseSmartCutout: (Boolean) -> Unit,
    onOpenInStudio: () -> Unit,
    onQuickAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val session = state.session

    var showInlineCreate by remember { mutableStateOf(false) }
    var newPackName by remember { mutableStateOf("") }
    var newPackAuthor by remember(session, defaultAuthor) { mutableStateOf(defaultAuthor) }

    LaunchedEffect(session, state.compatiblePacks.size) {
        if (session != null && state.compatiblePacks.isEmpty()) {
            showInlineCreate = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        if (state.isIngesting) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp)
            ) {
                CircularProgressIndicator(
                    color = SlapColors.AcidLime,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = "Preparing shared media...",
                    style = SlapTypography.titleMedium,
                    color = SlapColors.InkPrimary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            return
        }

        if (session == null) {
            Text(
                text = "Unable to Import",
                style = SlapTypography.headlineMedium,
                color = SlapColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = state.errorMessage ?: "Shared media could not be read.",
                style = SlapTypography.bodyMedium,
                color = SlapColors.SignalRed
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlapColors.SurfaceControl,
                    contentColor = SlapColors.InkPrimary
                ),
                shape = SlapRadii.Button,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
            ) {
                Text("Close", style = SlapTypography.labelLarge)
            }
            Spacer(modifier = Modifier.height(16.dp))
            return
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Add to Pack",
                    style = SlapTypography.headlineMedium,
                    color = SlapColors.InkPrimary
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = buildMediaSummary(session),
                    style = SlapTabularStyle,
                    color = SlapColors.InkMuted
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(44.dp)
                    .clip(SlapRadii.Button)
                    .background(SlapColors.SurfaceControl)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Button)
                    .clickable(enabled = !state.isProcessing) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showInlineCreate = !showInlineCreate
                    }
                    .padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = SlapColors.AcidLime,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "New Pack",
                    style = SlapTypography.labelLarge,
                    color = SlapColors.InkPrimary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (showInlineCreate) {
            val typeLabel = if (session.targetPackType == PackType.ANIMATED) {
                "New Animated Pack"
            } else {
                "New Static Pack"
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SlapRadii.Tile)
                    .background(SlapColors.SurfaceRecessed)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Tile)
                    .padding(12.dp)
            ) {
                Text(
                    text = typeLabel,
                    style = SlapTypography.labelLarge,
                    color = SlapColors.AcidLime
                )
                OutlinedTextField(
                    value = newPackName,
                    onValueChange = { if (it.length <= 40) newPackName = it },
                    label = { Text("Pack Name") },
                    placeholder = {
                        Text(
                            if (session.targetPackType == PackType.ANIMATED) "Reaction Loops" else "Squad Cutouts"
                        )
                    },
                    singleLine = true,
                    shape = SlapRadii.Button,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SlapColors.AcidLime,
                        unfocusedBorderColor = SlapColors.Hairline,
                        focusedTextColor = SlapColors.InkPrimary,
                        unfocusedTextColor = SlapColors.InkPrimary,
                        focusedLabelColor = SlapColors.AcidLime,
                        unfocusedLabelColor = SlapColors.InkMuted,
                        cursorColor = SlapColors.AcidLime
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPackAuthor,
                    onValueChange = { if (it.length <= 40) newPackAuthor = it },
                    label = { Text("Author") },
                    singleLine = true,
                    shape = SlapRadii.Button,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SlapColors.AcidLime,
                        unfocusedBorderColor = SlapColors.Hairline,
                        focusedTextColor = SlapColors.InkPrimary,
                        unfocusedTextColor = SlapColors.InkPrimary,
                        focusedLabelColor = SlapColors.AcidLime,
                        unfocusedLabelColor = SlapColors.InkMuted,
                        cursorColor = SlapColors.AcidLime
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.compatiblePacks.isNotEmpty()) {
                        TextButton(onClick = { showInlineCreate = false }) {
                            Text("Cancel", color = SlapColors.InkMuted, style = SlapTypography.labelLarge)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Button(
                        onClick = {
                            onCreateInlinePack(newPackName, newPackAuthor)
                            newPackName = ""
                            showInlineCreate = false
                        },
                        enabled = !state.isProcessing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.AcidLime,
                            contentColor = SlapColors.AcidLimeInk
                        ),
                        shape = SlapRadii.Button,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text("Create & Select", style = SlapTypography.labelLarge)
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (state.compatiblePacks.isEmpty()) {
            if (!showInlineCreate) {
                val kindWord = if (session.targetPackType == PackType.ANIMATED) "animated" else "static"
                Text(
                    text = "No $kindWord packs yet. Tap + New Pack above to create one.",
                    style = SlapTypography.bodyMedium,
                    color = SlapColors.InkMuted,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                state.compatiblePacks.forEach { pack ->
                    SharePackRow(
                        pack = pack,
                        selected = pack.id == state.selectedPackId,
                        enabled = !state.isProcessing && pack.stickers.size < WhatsAppConstraints.MAX_STICKERS_PER_PACK,
                        onClick = { onSelectPack(pack.id) }
                    )
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = state.errorMessage.orEmpty(),
                style = SlapTypography.bodyMedium,
                color = SlapColors.SignalRed
            )
        }

        if (state.isProcessing) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = state.progressText ?: "Processing...",
                style = SlapTypography.labelMedium,
                color = SlapColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                color = SlapColors.AcidLime,
                trackColor = SlapColors.Hairline,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
            )
        }

        // Unified recessed segmented cutout toggle for shared static photos
        if (session.targetPackType == PackType.STATIC) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SlapRadii.SegmentTrack)
                    .background(SlapColors.SurfaceRecessed)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.SegmentTrack)
                    .padding(4.dp)
            ) {
                ShareCutoutChip(
                    label = "Smart Cutout + 8px",
                    icon = Icons.Rounded.AutoFixHigh,
                    selected = state.useSmartCutout,
                    enabled = !state.isProcessing,
                    onClick = { onSetUseSmartCutout(true) },
                    modifier = Modifier.weight(1f)
                )
                ShareCutoutChip(
                    label = "Keep Square",
                    icon = Icons.Rounded.CropSquare,
                    selected = !state.useSmartCutout,
                    enabled = !state.isProcessing,
                    onClick = { onSetUseSmartCutout(false) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        val isMulti = session.items.size > 1
        val addableCount = minOf(session.items.size, state.selectedPackRemainingSlots)
        val studioLabel = if (isMulti) "Edit 1st in Studio" else "Open in Studio"
        val quickAddLabel = if (isMulti && addableCount > 0) "Quick Add ($addableCount)" else "Quick Add"

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = onOpenInStudio,
                enabled = state.canActOnSelectedPack,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlapColors.SurfaceControl,
                    contentColor = SlapColors.InkPrimary,
                    disabledContainerColor = SlapColors.SurfaceRecessed,
                    disabledContentColor = SlapColors.InkDisabled
                ),
                shape = SlapRadii.Button,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
            ) {
                Text(
                    text = studioLabel,
                    style = SlapTypography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Button(
                onClick = onQuickAdd,
                enabled = state.canActOnSelectedPack,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlapColors.AcidLime,
                    contentColor = SlapColors.AcidLimeInk,
                    disabledContainerColor = SlapColors.SurfaceRecessed,
                    disabledContentColor = SlapColors.InkDisabled
                ),
                shape = SlapRadii.Button,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                if (state.isProcessing) {
                    CircularProgressIndicator(
                        color = SlapColors.AcidLimeInk,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text(
                        text = quickAddLabel,
                        style = SlapTypography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ShareCutoutChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(42.dp)
            .clip(SlapRadii.SegmentPill)
            .background(if (selected) SlapColors.SurfaceControl else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) SlapColors.BorderSubtle else Color.Transparent,
                shape = SlapRadii.SegmentPill
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) SlapColors.AcidLime else SlapColors.InkMuted,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = SlapTypography.labelSmall,
            color = if (selected) SlapColors.AcidLime else SlapColors.InkSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SharePackRow(
    pack: StickerPack,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val isFull = pack.stickers.size >= WhatsAppConstraints.MAX_STICKERS_PER_PACK
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlapRadii.Tile)
            .background(
                when {
                    selected && enabled -> SlapColors.SurfaceControl
                    else -> SlapColors.SurfaceRecessed
                }
            )
            .border(
                width = 1.dp,
                color = if (selected && enabled) SlapColors.BorderSubtle else SlapColors.Hairline,
                shape = SlapRadii.Tile
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(SlapRadii.Badge)
                .background(if (selected && enabled) SlapColors.AcidLimeMuted else SlapColors.Deck)
        ) {
            Icon(
                imageVector = if (pack.isAnimated) Icons.Rounded.Animation else Icons.Rounded.Image,
                contentDescription = null,
                tint = when {
                    isFull -> SlapColors.InkDisabled
                    selected -> SlapColors.AcidLime
                    else -> SlapColors.InkMuted
                },
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pack.name,
                style = SlapTypography.titleMedium,
                color = if (isFull) SlapColors.InkDisabled else SlapColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (isFull) "Full 30/30" else "${pack.stickers.size}/30 stickers",
                style = SlapTabularStyle,
                color = if (isFull) SlapColors.InkDisabled else SlapColors.InkMuted
            )
        }
        if (selected && !isFull) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(SlapColors.AcidLime)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = SlapColors.AcidLimeInk,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

private fun buildMediaSummary(session: SharedMediaSession): String {
    val count = session.items.size
    val base = if (count > 1) {
        "$count photos"
    } else {
        when (session.items.firstOrNull()?.kind) {
            SharedMediaKind.VIDEO -> "Video clip"
            SharedMediaKind.GIF -> "Animated GIF"
            SharedMediaKind.ANIMATED_WEBP -> "Animated sticker"
            else -> "1 photo"
        }
    }
    val notes = buildList {
        if (session.truncatedFromCount > 0) add("capped at 30")
        if (session.skippedCount > 0) add("${session.skippedCount} skipped")
    }
    return if (notes.isNotEmpty()) "$base (${notes.joinToString(", ")})" else base
}

@Preview(
    name = "Share Import Sheet",
    widthDp = SLAP_PREVIEW_WIDTH_DP,
    heightDp = SLAP_PREVIEW_HEIGHT_DP,
    showBackground = true,
    backgroundColor = 0xFF0A0A0C
)
@Composable
fun ShareImportSheetPreview() {
    val packs = SlapPreviewFixtures.sharePacks
    SlapPreviewPhoneFrame {
        SlapPreviewSheetHost(
            backgroundContent = {
                PackVaultScreenContent(
                    items = SlapPreviewFixtures.vaultItems,
                    isImporting = false,
                    importProgressText = null,
                    snackbarHostState = remember { SnackbarHostState() },
                    onImportClick = {},
                    onCreateClick = {},
                    onOpenPack = {},
                    onWhatsAppAction = {},
                    onPackLongPress = {}
                )
            },
            sheetContent = {
                ShareImportSheetContent(
                    state = ShareImportUiState(
                        session = SlapPreviewFixtures.shareSession,
                        compatiblePacks = packs,
                        selectedPackId = packs.first().id,
                        useSmartCutout = true
                    ),
                    defaultAuthor = "Darknown",
                    onDismiss = {},
                    onCreateInlinePack = { _, _ -> },
                    onSelectPack = {},
                    onSetUseSmartCutout = {},
                    onOpenInStudio = {},
                    onQuickAdd = {}
                )
            }
        )
    }
}
