package app.slap.stickers.ui.detail

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.slap.stickers.data.PackBackupManager
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.ui.components.SlapAlertDialog
import app.slap.stickers.ui.components.SlapSheetDragHandle
import app.slap.stickers.ui.components.SlapSnackbarHost
import app.slap.stickers.ui.components.StickerArtwork
import app.slap.stickers.ui.components.formatKb
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import app.slap.stickers.whatsapp.PackValidationResult
import app.slap.stickers.whatsapp.WhatsAppBridge
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PackDetailScreen(
    packId: String,
    viewModel: PackDetailViewModel,
    onBack: () -> Unit,
    onAddSticker: (PackType) -> Unit,
    onEditSticker: (PackType, String) -> Unit
) {
    LaunchedEffect(packId) {
        viewModel.bindPack(packId)
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pack = state.pack
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showEditPackDialog by remember { mutableStateOf(false) }
    var actionSticker by remember { mutableStateOf<StickerItem?>(null) }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSyncStatus()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.stopAudio()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopAudio()
        }
    }

    val trayPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && pack != null) {
            viewModel.updateTrayIconFromUri(pack.id, uri)
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null && pack != null) {
            viewModel.exportPackBackup(pack.id, uri)
        }
    }

    val whatsAppLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val error = WhatsAppBridge.parseActivityResult(result.resultCode, result.data)
        if (error != null) {
            scope.launch { snackbarHostState.showSnackbar(error) }
        } else if (result.resultCode == Activity.RESULT_OK && pack != null) {
            viewModel.markPackSynced(pack.id)
            scope.launch { snackbarHostState.showSnackbar("Added to WhatsApp") }
        } else {
            viewModel.refreshSyncStatus()
        }
    }

    fun exportToWhatsApp(target: StickerPack) {
        when (val validation = WhatsAppBridge.validatePackBeforeExport(context, target)) {
            is PackValidationResult.Invalid -> {
                scope.launch { snackbarHostState.showSnackbar(validation.reason) }
            }
            PackValidationResult.Valid -> {
                val intent = WhatsAppBridge.createAddPackIntent(context, target)
                try {
                    whatsAppLauncher.launch(intent)
                } catch (_: Exception) {
                    scope.launch {
                        snackbarHostState.showSnackbar("WhatsApp is not installed on this device.")
                    }
                }
            }
        }
    }

    if (state.isLoading && pack == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(SlapColors.Void)
        ) {
            CircularProgressIndicator(color = SlapColors.AcidLime, strokeWidth = 2.5.dp)
        }
        return
    }

    if (pack == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(SlapColors.Void)
        ) {
            Text("Pack not found", color = SlapColors.InkMuted, style = SlapTypography.bodyLarge)
        }
        return
    }

    Scaffold(
        containerColor = SlapColors.Void,
        snackbarHost = { SlapSnackbarHost(snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = SlapColors.InkPrimary
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (pack.isAnimated) Icons.Rounded.Animation else Icons.Rounded.Image,
                            contentDescription = null,
                            tint = if (pack.isAnimated) SlapColors.AcidLime else SlapColors.InkMuted,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "${pack.stickers.size}/30",
                            style = SlapTabularStyle,
                            color = SlapColors.InkMuted
                        )
                    }
                    IconButton(
                        enabled = pack.stickers.isNotEmpty() && !state.isExporting,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            try {
                                backupExportLauncher.launch(PackBackupManager.suggestedBackupFileName(pack.name))
                            } catch (_: ActivityNotFoundException) {
                                scope.launch {
                                    snackbarHostState.showSnackbar("No file saver available on this device.")
                                }
                            }
                        }
                    ) {
                        if (state.isExporting) {
                            CircularProgressIndicator(
                                color = SlapColors.AcidLime,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.IosShare,
                                contentDescription = "Export pack backup",
                                tint = if (pack.stickers.isNotEmpty()) SlapColors.InkPrimary else SlapColors.InkMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Editable Pack Header: 96x96 tray icon + name + author
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SlapColors.Deck)
                            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(14.dp))
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                try {
                                    trayPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("No photo picker available on this device.")
                                    }
                                }
                            }
                    ) {
                        val trayFile = state.trayFile
                        if (trayFile != null && trayFile.exists()) {
                            val cacheKey = "tray_${pack.id}_${pack.imageDataVersion}"
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(trayFile)
                                    .memoryCacheKey(cacheKey)
                                    .diskCacheKey(cacheKey)
                                    .build(),
                                contentDescription = "Swap tray icon",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showEditPackDialog = true }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = pack.name,
                            style = SlapTypography.headlineMedium,
                            color = SlapColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = pack.publisher,
                            style = SlapTypography.bodyMedium,
                            color = SlapColors.InkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(onClick = { showEditPackDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit pack details",
                            tint = SlapColors.InkMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlapColors.Void)
                    .navigationBarsPadding()
            ) {
                HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    // + Add Sticker
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAddSticker(pack.type)
                        },
                        enabled = pack.stickers.size < 30,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.Deck,
                            contentColor = SlapColors.InkPrimary,
                            disabledContainerColor = SlapColors.Deck,
                            disabledContentColor = SlapColors.InkMuted
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(12.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = SlapColors.AcidLime,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Add Sticker",
                            style = SlapTypography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Primary WhatsApp CTA
                    val canExport = pack.canAddToWhatsApp
                    val ctaLabel = when {
                        !canExport -> "Add ${pack.missingStickerCount} more sticker${if (pack.missingStickerCount == 1) "" else "s"}"
                        state.syncState == WhatsAppSyncState.SYNCED -> "Added"
                        state.syncState == WhatsAppSyncState.NEEDS_UPDATE -> "Update in WhatsApp"
                        else -> "Add to WhatsApp"
                    }

                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            exportToWhatsApp(pack)
                        },
                        enabled = canExport,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.syncState == WhatsAppSyncState.SYNCED) SlapColors.Deck else SlapColors.AcidLime,
                            contentColor = if (state.syncState == WhatsAppSyncState.SYNCED) SlapColors.AcidLime else SlapColors.AcidLimeInk,
                            disabledContainerColor = SlapColors.Deck,
                            disabledContentColor = SlapColors.InkMuted
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        if (state.syncState == WhatsAppSyncState.SYNCED && canExport) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = ctaLabel,
                            style = SlapTypography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (pack.stickers.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(32.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (pack.isAnimated) "Drop your first clip" else "Drop your first photo",
                        style = SlapTypography.titleLarge,
                        color = SlapColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Minimum 3 stickers required for WhatsApp",
                        style = SlapTypography.bodyMedium,
                        color = SlapColors.InkMuted
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onAddSticker(pack.type) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.AcidLime,
                            contentColor = SlapColors.AcidLimeInk
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Sticker", style = SlapTypography.labelLarge)
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                itemsIndexed(pack.stickers, key = { _, s -> s.id }) { _, sticker ->
                    val file = viewModel.assetFile(pack.id, sticker.imageFileName)
                    val isPlaying = state.audioState.activeKey == sticker.id && state.audioState.isPlaying

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SlapColors.Deck)
                            .border(
                                width = if (isPlaying) 1.5.dp else 1.dp,
                                color = if (isPlaying) SlapColors.AcidLime else SlapColors.Hairline,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .combinedClickable(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.onStickerTapped(pack.id, sticker)
                                },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    actionSticker = sticker
                                }
                            )
                            .padding(8.dp)
                    ) {
                        StickerArtwork(
                            file = file,
                            contentDescription = sticker.accessibilityText,
                            hasSound = sticker.hasSound,
                            isPlayingSound = isPlaying,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Direct 1-tap Edit sticker icon anchored TopEnd
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(SlapColors.Void.copy(alpha = 0.84f))
                                .border(1.dp, SlapColors.Hairline, CircleShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.stopAudio()
                                    onEditSticker(pack.type, sticker.id)
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit sticker",
                                tint = SlapColors.InkPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showEditPackDialog) {
        EditPackInfoDialog(
            initialName = pack.name,
            initialAuthor = pack.publisher,
            onDismiss = { showEditPackDialog = false },
            onSave = { name, author ->
                viewModel.updatePackInfo(pack.id, name, author)
                showEditPackDialog = false
            }
        )
    }

    actionSticker?.let { sticker ->
        val idx = pack.stickers.indexOfFirst { it.id == sticker.id }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { actionSticker = null },
            sheetState = sheetState,
            containerColor = SlapColors.Deck,
            contentColor = SlapColors.InkPrimary,
            dragHandle = { SlapSheetDragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Sticker #${idx + 1}",
                        style = SlapTypography.titleLarge,
                        color = SlapColors.InkPrimary
                    )
                    Text(
                        text = buildString {
                            append(formatKb(sticker.fileSizeBytes))
                            if (sticker.hasSound) {
                                append(" · ")
                                append(formatKb(sticker.soundSizeBytes))
                                append(" opus")
                            }
                        },
                        style = SlapTabularStyle,
                        color = SlapColors.InkMuted
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Quick reorder row
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SheetActionChip(
                        label = "Move Earlier",
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        enabled = idx > 0,
                        onClick = {
                            viewModel.moveSticker(pack.id, sticker.id, -1)
                            actionSticker = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SheetActionChip(
                        label = "Move Later",
                        icon = Icons.AutoMirrored.Rounded.ArrowForward,
                        enabled = idx in 0 until pack.stickers.lastIndex,
                        onClick = {
                            viewModel.moveSticker(pack.id, sticker.id, 1)
                            actionSticker = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                SheetActionRow(
                    label = "Edit in Studio",
                    icon = Icons.Rounded.Edit,
                    onClick = {
                        val targetId = sticker.id
                        actionSticker = null
                        viewModel.stopAudio()
                        onEditSticker(pack.type, targetId)
                    }
                )
                SheetActionRow(
                    label = "Duplicate Sticker",
                    icon = Icons.Rounded.ContentCopy,
                    enabled = pack.stickers.size < 30,
                    onClick = {
                        viewModel.duplicateSticker(pack.id, sticker.id)
                        actionSticker = null
                    }
                )
                SheetActionRow(
                    label = "Use as Pack Tray Icon",
                    icon = Icons.Rounded.StarOutline,
                    onClick = {
                        viewModel.setStickerAsTrayIcon(pack.id, sticker.id)
                        actionSticker = null
                    }
                )
                SheetActionRow(
                    label = "Delete Sticker",
                    icon = Icons.Rounded.DeleteOutline,
                    tint = SlapColors.SignalRed,
                    onClick = {
                        viewModel.deleteSticker(pack.id, sticker.id)
                        actionSticker = null
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SheetActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SlapColors.Void)
            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) SlapColors.InkPrimary else SlapColors.InkMuted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = SlapTypography.labelLarge,
            color = if (enabled) SlapColors.InkPrimary else SlapColors.InkMuted
        )
    }
}

@Composable
private fun SheetActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color = SlapColors.InkPrimary,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else SlapColors.InkMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = SlapTypography.bodyLarge,
            color = if (enabled) tint else SlapColors.InkMuted
        )
    }
}

@Composable
private fun EditPackInfoDialog(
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
