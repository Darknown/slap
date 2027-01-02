package app.slap.stickers.ui.detail

import android.app.Activity
import android.content.ActivityNotFoundException
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.slap.stickers.data.PackBackupManager
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.ui.components.EditPackInfoDialog
import app.slap.stickers.ui.components.SlapSheetDragHandle
import app.slap.stickers.ui.components.SlapSnackbarHost
import app.slap.stickers.ui.components.StickerArtwork
import app.slap.stickers.ui.components.formatKb
import app.slap.stickers.ui.preview.PreviewStickerArt
import app.slap.stickers.ui.preview.SLAP_PREVIEW_HEIGHT_DP
import app.slap.stickers.ui.preview.SLAP_PREVIEW_WIDTH_DP
import app.slap.stickers.ui.preview.SlapPreviewFixtures
import app.slap.stickers.ui.preview.SlapPreviewPhoneFrame
import app.slap.stickers.ui.preview.SlapPreviewSheetHost
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapRadii
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import app.slap.stickers.whatsapp.PackValidationResult
import app.slap.stickers.whatsapp.WhatsAppBridge
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.launch
import java.io.File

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
    var previewSticker by remember { mutableStateOf<StickerItem?>(null) }
    var showBulkSheet by remember { mutableStateOf(false) }
    var selectedBulkMode by remember { mutableStateOf(state.preferredBulkMode) }

    LaunchedEffect(state.preferredBulkMode) {
        selectedBulkMode = state.preferredBulkMode
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(state.undoDeletePrompt?.token) {
        val prompt = state.undoDeletePrompt ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = prompt.message,
            actionLabel = "Undo",
            duration = SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.undoLastDelete()
        } else {
            viewModel.dismissPendingUndoDelete(prompt.token)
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

    val multiBulkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(
            maxItems = WhatsAppConstraints.MAX_STICKERS_PER_PACK
        )
    ) { uris ->
        if (uris.isNotEmpty() && pack != null) {
            viewModel.bulkImportPhotos(pack.id, uris, selectedBulkMode)
        }
    }

    val singleBulkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && pack != null) {
            viewModel.bulkImportPhotos(pack.id, listOf(uri), selectedBulkMode)
        }
    }

    fun launchBulkPhotoPicker(mode: BulkImportMode) {
        val slots = state.remainingSlots
        if (slots <= 0) {
            scope.launch { snackbarHostState.showSnackbar("Pack is full (30/30).") }
            return
        }
        selectedBulkMode = mode
        viewModel.setPreferredBulkMode(mode)
        try {
            if (slots == 1) {
                singleBulkPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                val safeMax = computeBulkPickerMaxItems(slots)
                multiBulkPicker.launch(
                    PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        .setMaxItems(safeMax)
                        .build()
                )
            }
        } catch (_: ActivityNotFoundException) {
            scope.launch {
                snackbarHostState.showSnackbar("No photo picker available on this device.")
            }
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

    PackDetailScreenContent(
        state = state,
        stickerFileProvider = { sticker -> viewModel.assetFile(pack.id, sticker.imageFileName) },
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onExportBackup = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            try {
                backupExportLauncher.launch(PackBackupManager.suggestedBackupFileName(pack.name))
            } catch (_: ActivityNotFoundException) {
                scope.launch {
                    snackbarHostState.showSnackbar("No file saver available on this device.")
                }
            }
        },
        onSwapTrayIcon = {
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
        },
        onEditPackClick = { showEditPackDialog = true },
        onCancelBulkImport = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.cancelBulkImport()
        },
        onAddSticker = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onAddSticker(pack.type)
        },
        onOpenBulkSheet = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            showBulkSheet = true
        },
        onExportWhatsApp = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            exportToWhatsApp(pack)
        },
        onStickerClick = { sticker ->
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (sticker.hasSound) {
                viewModel.onStickerTapped(pack.id, sticker)
            } else {
                viewModel.stopAudio()
                previewSticker = sticker
            }
        },
        onStickerLongPress = { sticker ->
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            actionSticker = sticker
        }
    )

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
        val stickerFile = viewModel.assetFile(pack.id, sticker.imageFileName)
        ModalBottomSheet(
            onDismissRequest = { actionSticker = null },
            sheetState = sheetState,
            shape = SlapRadii.SheetTop,
            containerColor = SlapColors.Deck,
            contentColor = SlapColors.InkPrimary,
            dragHandle = { SlapSheetDragHandle() }
        ) {
            StickerActionSheetContent(
                sticker = sticker,
                stickerFile = stickerFile,
                stickerIndex = idx,
                totalStickers = pack.stickers.size,
                onMoveEarlier = {
                    viewModel.moveSticker(pack.id, sticker.id, -1)
                    actionSticker = null
                },
                onMoveLater = {
                    viewModel.moveSticker(pack.id, sticker.id, 1)
                    actionSticker = null
                },
                onEditInStudio = {
                    val targetId = sticker.id
                    actionSticker = null
                    viewModel.stopAudio()
                    onEditSticker(pack.type, targetId)
                },
                onDuplicate = {
                    viewModel.duplicateSticker(pack.id, sticker.id)
                    actionSticker = null
                },
                onUseAsTrayIcon = {
                    viewModel.setStickerAsTrayIcon(pack.id, sticker.id)
                    actionSticker = null
                },
                onDelete = {
                    viewModel.deleteSticker(pack.id, sticker.id)
                    actionSticker = null
                }
            )
        }
    }

    previewSticker?.let { sticker ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val previewFile = viewModel.assetFile(pack.id, sticker.imageFileName)
        ModalBottomSheet(
            onDismissRequest = { previewSticker = null },
            sheetState = sheetState,
            shape = SlapRadii.SheetTop,
            containerColor = SlapColors.Deck,
            contentColor = SlapColors.InkPrimary,
            dragHandle = { SlapSheetDragHandle() }
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(204.dp)
                        .clip(SlapRadii.Card)
                        .background(SlapColors.SurfaceRecessed)
                        .border(1.dp, SlapColors.Hairline, SlapRadii.Card)
                        .padding(14.dp)
                ) {
                    StickerArtwork(
                        file = previewFile,
                        contentDescription = sticker.accessibilityText,
                        hasSound = false,
                        isPlayingSound = false,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = buildString {
                        if (sticker.emojis.isNotEmpty()) {
                            append(sticker.emojis.joinToString(""))
                            append(" · ")
                        }
                        append(formatKb(sticker.fileSizeBytes))
                    },
                    style = SlapTabularStyle,
                    color = SlapColors.InkMuted
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = {
                            val targetId = sticker.id
                            previewSticker = null
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.stopAudio()
                            onEditSticker(pack.type, targetId)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.AcidLime,
                            contentColor = SlapColors.AcidLimeInk
                        ),
                        shape = SlapRadii.Button,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Edit", style = SlapTypography.labelLarge)
                    }

                    Button(
                        onClick = {
                            val targetId = sticker.id
                            previewSticker = null
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.setStickerAsTrayIcon(pack.id, targetId)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.SurfaceControl,
                            contentColor = SlapColors.InkPrimary
                        ),
                        shape = SlapRadii.Button,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.StarOutline,
                            contentDescription = null,
                            tint = SlapColors.InkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Pack Icon",
                            style = SlapTypography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = {
                            val targetId = sticker.id
                            previewSticker = null
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.deleteSticker(pack.id, targetId)
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(SlapRadii.Button)
                            .background(SlapColors.SurfaceControl)
                            .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete sticker",
                            tint = SlapColors.SignalRed,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    if (showBulkSheet && !pack.isAnimated) {
        BulkImportOptionsSheet(
            remainingSlots = state.remainingSlots,
            selectedMode = selectedBulkMode,
            onSelectMode = { mode ->
                selectedBulkMode = mode
                viewModel.setPreferredBulkMode(mode)
            },
            onDismiss = { showBulkSheet = false },
            onPickPhotos = { mode ->
                showBulkSheet = false
                launchBulkPhotoPicker(mode)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PackDetailScreenContent(
    state: PackDetailUiState,
    stickerFileProvider: (StickerItem) -> File,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onExportBackup: () -> Unit,
    onSwapTrayIcon: () -> Unit,
    onEditPackClick: () -> Unit,
    onCancelBulkImport: () -> Unit,
    onAddSticker: () -> Unit,
    onOpenBulkSheet: () -> Unit,
    onExportWhatsApp: () -> Unit,
    onStickerClick: (StickerItem) -> Unit,
    onStickerLongPress: (StickerItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val pack = state.pack ?: return
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current

    Scaffold(
        modifier = modifier,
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
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = SlapColors.InkPrimary
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(
                        enabled = pack.stickers.isNotEmpty() && !state.isExporting,
                        onClick = onExportBackup,
                        modifier = Modifier.size(48.dp)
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
                                tint = if (pack.stickers.isNotEmpty()) SlapColors.InkPrimary else SlapColors.InkDisabled,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Editable Pack Hero Header: 96x96 tray icon + name + author + count metadata
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(SlapRadii.Tile)
                            .background(SlapColors.Deck)
                            .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Tile)
                            .clickable(onClick = onSwapTrayIcon)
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
                                    .padding(7.dp)
                            )
                        } else if (isPreview) {
                            PreviewStickerArt(
                                seed = pack.id.hashCode(),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(7.dp)
                            )
                        }

                        // Subtle tray-swap cue at bottom-end
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(SlapColors.SurfaceControl)
                                .border(1.dp, SlapColors.BorderSubtle, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = SlapColors.InkSecondary,
                                modifier = Modifier.size(10.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(SlapRadii.Chip)
                            .clickable(onClick = onEditPackClick)
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = pack.name,
                            style = SlapTypography.headlineMedium,
                            color = SlapColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = pack.publisher,
                                style = SlapTypography.bodyMedium,
                                color = SlapColors.InkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                text = "·",
                                style = SlapTypography.bodyMedium,
                                color = SlapColors.InkDisabled
                            )
                            Icon(
                                imageVector = if (pack.isAnimated) Icons.Rounded.Animation else Icons.Rounded.Image,
                                contentDescription = null,
                                tint = if (pack.isAnimated) SlapColors.AcidLime else SlapColors.InkMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${pack.stickers.size}/30",
                                style = SlapTabularStyle,
                                color = SlapColors.InkSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    IconButton(
                        onClick = onEditPackClick,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(SlapRadii.Button)
                            .background(SlapColors.SurfaceControl)
                            .border(1.dp, SlapColors.Hairline, SlapRadii.Button)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit pack details",
                            tint = SlapColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (!pack.canAddToWhatsApp && pack.stickers.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                    ) {
                        repeat(3) { step ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (step < pack.stickers.size) SlapColors.AcidLime else SlapColors.Hairline
                                    )
                            )
                        }
                    }
                }

                HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)

                state.bulkImportProgress?.let { progress ->
                    val fraction = if (progress.total > 0) {
                        (progress.current.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SlapColors.Deck)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
                        ) {
                            Text(
                                text = "Adding ${progress.current} / ${progress.total}...",
                                style = SlapTabularStyle,
                                color = SlapColors.InkPrimary
                            )
                            TextButton(onClick = onCancelBulkImport) {
                                Text(
                                    text = "Cancel",
                                    style = SlapTypography.labelLarge,
                                    color = SlapColors.SignalRed
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = SlapColors.AcidLime,
                            trackColor = SlapColors.Hairline,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    }
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlapColors.SurfaceRecessed)
                    .navigationBarsPadding()
            ) {
                HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    val canAddMore = state.remainingSlots > 0 && !state.isBulkImporting
                    Button(
                        onClick = onAddSticker,
                        enabled = canAddMore,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.SurfaceControl,
                            contentColor = SlapColors.InkPrimary,
                            disabledContainerColor = SlapColors.Deck,
                            disabledContentColor = SlapColors.InkDisabled
                        ),
                        shape = SlapRadii.Button,
                        contentPadding = PaddingValues(horizontal = if (pack.isAnimated) 16.dp else 13.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = if (canAddMore) SlapColors.InkPrimary else SlapColors.InkDisabled,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (pack.isAnimated) "Add Sticker" else "Add",
                            style = SlapTypography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!pack.isAnimated) {
                        Button(
                            onClick = onOpenBulkSheet,
                            enabled = canAddMore,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SlapColors.SurfaceControl,
                                contentColor = SlapColors.InkPrimary,
                                disabledContainerColor = SlapColors.Deck,
                                disabledContentColor = SlapColors.InkDisabled
                            ),
                            shape = SlapRadii.Button,
                            contentPadding = PaddingValues(horizontal = 13.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .border(1.dp, SlapColors.BorderSubtle, SlapRadii.Button)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = "Bulk add photos",
                                tint = if (canAddMore) SlapColors.InkPrimary else SlapColors.InkDisabled,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Bulk",
                                style = SlapTypography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val canExport = pack.canAddToWhatsApp && !state.isBulkImporting
                    val isSynced = state.syncState == WhatsAppSyncState.SYNCED
                    val ctaLabel = when {
                        !pack.canAddToWhatsApp -> "Add ${pack.missingStickerCount} more"
                        isSynced -> "Added"
                        state.syncState == WhatsAppSyncState.NEEDS_UPDATE -> "Update in WhatsApp"
                        else -> "Add to WhatsApp"
                    }

                    Button(
                        onClick = onExportWhatsApp,
                        enabled = canExport,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSynced) SlapColors.Deck else SlapColors.AcidLime,
                            contentColor = if (isSynced) SlapColors.AcidLime else SlapColors.AcidLimeInk,
                            disabledContainerColor = SlapColors.Deck,
                            disabledContentColor = SlapColors.InkMuted
                        ),
                        shape = SlapRadii.Button,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .then(
                                if (isSynced || !canExport) {
                                    Modifier.border(1.dp, SlapColors.Hairline, SlapRadii.Button)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        if (isSynced && canExport) {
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
                        style = SlapTypography.headlineMedium,
                        color = SlapColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Minimum 3 stickers required for WhatsApp",
                        style = SlapTypography.bodyMedium,
                        color = SlapColors.InkMuted
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onAddSticker,
                        enabled = !state.isBulkImporting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SlapColors.AcidLime,
                            contentColor = SlapColors.AcidLimeInk
                        ),
                        shape = SlapRadii.Button,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Sticker", style = SlapTypography.labelLarge)
                    }
                    if (!pack.isAnimated) {
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(
                            onClick = onOpenBulkSheet,
                            enabled = !state.isBulkImporting,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                tint = SlapColors.AcidLime,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Bulk Add Photos",
                                style = SlapTypography.labelLarge,
                                color = SlapColors.InkPrimary
                            )
                        }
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
                    val file = stickerFileProvider(sticker)
                    val isPlaying = state.audioState.activeKey == sticker.id && state.audioState.isPlaying
                    val tileBg by animateColorAsState(
                        targetValue = if (isPlaying) SlapColors.AcidLimeMuted else SlapColors.Deck,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "sticker_tile_bg"
                    )
                    val tileBorder by animateColorAsState(
                        targetValue = if (isPlaying) SlapColors.AcidLime else SlapColors.Hairline,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "sticker_tile_border"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(SlapRadii.Tile)
                            .background(tileBg)
                            .border(
                                width = if (isPlaying) 1.5.dp else 1.dp,
                                color = tileBorder,
                                shape = SlapRadii.Tile
                            )
                            .combinedClickable(
                                onClick = { onStickerClick(sticker) },
                                onLongClick = { onStickerLongPress(sticker) }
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
                    }
                }
            }
        }
    }
}

@Composable
fun StickerActionSheetContent(
    sticker: StickerItem,
    stickerFile: File,
    stickerIndex: Int,
    totalStickers: Int,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onEditInStudio: () -> Unit,
    onDuplicate: () -> Unit,
    onUseAsTrayIcon: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(SlapRadii.Well)
                    .background(SlapColors.SurfaceRecessed)
                    .border(1.dp, SlapColors.Hairline, SlapRadii.Well)
                    .padding(4.dp)
            ) {
                StickerArtwork(
                    file = stickerFile,
                    contentDescription = sticker.accessibilityText,
                    hasSound = false,
                    isPlayingSound = false,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Sticker #${stickerIndex + 1}",
                    style = SlapTypography.titleLarge,
                    color = SlapColors.InkPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = buildString {
                        if (sticker.emojis.isNotEmpty()) {
                            append(sticker.emojis.joinToString(""))
                            append(" · ")
                        }
                        append(formatKb(sticker.fileSizeBytes))
                        if (sticker.hasSound) {
                            append(" · ")
                            append(formatKb(sticker.soundSizeBytes))
                            append(" opus")
                        }
                    },
                    style = SlapTabularStyle,
                    color = SlapColors.InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            SheetActionChip(
                label = "Move Earlier",
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                enabled = stickerIndex > 0,
                onClick = onMoveEarlier,
                modifier = Modifier.weight(1f)
            )
            SheetActionChip(
                label = "Move Later",
                icon = Icons.AutoMirrored.Rounded.ArrowForward,
                enabled = stickerIndex in 0 until (totalStickers - 1),
                onClick = onMoveLater,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        SheetActionRow(
            label = "Edit in Studio",
            icon = Icons.Rounded.Edit,
            onClick = onEditInStudio
        )
        SheetActionRow(
            label = "Duplicate Sticker",
            icon = Icons.Rounded.ContentCopy,
            enabled = totalStickers < 30,
            onClick = onDuplicate
        )
        SheetActionRow(
            label = "Use as Pack Tray Icon",
            icon = Icons.Rounded.StarOutline,
            onClick = onUseAsTrayIcon
        )

        HorizontalDivider(
            color = SlapColors.Hairline,
            thickness = 1.dp,
            modifier = Modifier.padding(vertical = 6.dp)
        )

        SheetActionRow(
            label = "Delete Sticker",
            icon = Icons.Rounded.DeleteOutline,
            tint = SlapColors.SignalRed,
            onClick = onDelete
        )
        Spacer(modifier = Modifier.height(12.dp))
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
            .height(48.dp)
            .clip(SlapRadii.Button)
            .background(if (enabled) SlapColors.SurfaceControl else SlapColors.SurfaceRecessed)
            .border(
                width = 1.dp,
                color = if (enabled) SlapColors.BorderSubtle else SlapColors.Hairline,
                shape = SlapRadii.Button
            )
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) SlapColors.InkPrimary else SlapColors.InkDisabled,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = SlapTypography.labelLarge,
            color = if (enabled) SlapColors.InkPrimary else SlapColors.InkDisabled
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
            .heightIn(min = 48.dp)
            .clip(SlapRadii.Chip)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else SlapColors.InkDisabled,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = SlapTypography.bodyLarge,
            color = if (enabled) tint else SlapColors.InkDisabled
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BulkImportOptionsSheet(
    remainingSlots: Int,
    selectedMode: BulkImportMode,
    onSelectMode: (BulkImportMode) -> Unit,
    onDismiss: () -> Unit,
    onPickPhotos: (BulkImportMode) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    val slotNoun = if (remainingSlots == 1) "photo" else "photos"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = SlapRadii.SheetTop,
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
            Text(
                text = "Bulk Add Photos",
                style = SlapTypography.headlineMedium,
                color = SlapColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Select up to $remainingSlots $slotNoun. Every sticker stays editable afterward.",
                style = SlapTypography.bodyMedium,
                color = SlapColors.InkMuted
            )

            Spacer(modifier = Modifier.height(16.dp))

            BulkModeOptionRow(
                title = "Smart Cutout + 8px White Stroke",
                subtitle = "Auto subject cutout with crisp sticker outline",
                icon = Icons.Rounded.AutoFixHigh,
                selected = selectedMode == BulkImportMode.SMART_CUTOUT_STROKE,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectMode(BulkImportMode.SMART_CUTOUT_STROKE)
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            BulkModeOptionRow(
                title = "Keep Square",
                subtitle = "Fit full photo into 512×512 with no cutout",
                icon = Icons.Rounded.CropSquare,
                selected = selectedMode == BulkImportMode.KEEP_SQUARE,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectMode(BulkImportMode.KEEP_SQUARE)
                }
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPickPhotos(selectedMode)
                },
                enabled = remainingSlots > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlapColors.AcidLime,
                    contentColor = SlapColors.AcidLimeInk,
                    disabledContainerColor = SlapColors.SurfaceRecessed,
                    disabledContentColor = SlapColors.InkMuted
                ),
                shape = SlapRadii.Button,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    text = if (remainingSlots == 1) "Pick 1 Photo" else "Pick Photos (up to $remainingSlots)",
                    style = SlapTypography.labelLarge
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun BulkModeOptionRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlapRadii.Button)
            .background(if (selected) SlapColors.AcidLimeMuted else SlapColors.SurfaceRecessed)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                shape = SlapRadii.Button
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) SlapColors.AcidLime else SlapColors.InkMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = SlapTypography.titleMedium,
                color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = SlapTypography.bodyMedium,
                color = SlapColors.InkMuted
            )
        }
    }
}

internal fun computeBulkPickerMaxItems(
    remainingSlots: Int,
    systemMaxLimit: Int = resolveSafePhotoPickerMaxLimit()
): Int {
    val upperBound = systemMaxLimit.coerceIn(2, WhatsAppConstraints.MAX_STICKERS_PER_PACK)
    return remainingSlots.coerceIn(2, upperBound)
}

private fun resolveSafePhotoPickerMaxLimit(): Int {
    val supportsPickLimit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2)
    if (!supportsPickLimit) {
        return WhatsAppConstraints.MAX_STICKERS_PER_PACK
    }
    return try {
        MediaStore.getPickImagesMaxLimit().coerceIn(2, WhatsAppConstraints.MAX_STICKERS_PER_PACK)
    } catch (_: Throwable) {
        WhatsAppConstraints.MAX_STICKERS_PER_PACK
    }
}

@Preview(
    name = "Pack Detail - Grid",
    widthDp = SLAP_PREVIEW_WIDTH_DP,
    heightDp = SLAP_PREVIEW_HEIGHT_DP,
    showBackground = true,
    backgroundColor = 0xFF0A0A0C
)
@Composable
fun PackDetailGridPreview() {
    val pack = SlapPreviewFixtures.detailPack
    SlapPreviewPhoneFrame {
        PackDetailScreenContent(
            state = PackDetailUiState(
                isLoading = false,
                pack = pack,
                syncState = WhatsAppSyncState.NEEDS_UPDATE
            ),
            stickerFileProvider = { File(it.imageFileName) },
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onExportBackup = {},
            onSwapTrayIcon = {},
            onEditPackClick = {},
            onCancelBulkImport = {},
            onAddSticker = {},
            onOpenBulkSheet = {},
            onExportWhatsApp = {},
            onStickerClick = {},
            onStickerLongPress = {}
        )
    }
}

@Preview(
    name = "Pack Detail - Action Sheet",
    widthDp = SLAP_PREVIEW_WIDTH_DP,
    heightDp = SLAP_PREVIEW_HEIGHT_DP,
    showBackground = true,
    backgroundColor = 0xFF0A0A0C
)
@Composable
fun PackDetailActionSheetPreview() {
    val pack = SlapPreviewFixtures.detailPack
    val target = pack.stickers.first()
    SlapPreviewPhoneFrame {
        SlapPreviewSheetHost(
            backgroundContent = {
                PackDetailScreenContent(
                    state = PackDetailUiState(
                        isLoading = false,
                        pack = pack,
                        syncState = WhatsAppSyncState.NEEDS_UPDATE
                    ),
                    stickerFileProvider = { File(it.imageFileName) },
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onExportBackup = {},
                    onSwapTrayIcon = {},
                    onEditPackClick = {},
                    onCancelBulkImport = {},
                    onAddSticker = {},
                    onOpenBulkSheet = {},
                    onExportWhatsApp = {},
                    onStickerClick = {},
                    onStickerLongPress = {}
                )
            },
            sheetContent = {
                StickerActionSheetContent(
                    sticker = target,
                    stickerFile = File(target.imageFileName),
                    stickerIndex = 0,
                    totalStickers = pack.stickers.size,
                    onMoveEarlier = {},
                    onMoveLater = {},
                    onEditInStudio = {},
                    onDuplicate = {},
                    onUseAsTrayIcon = {},
                    onDelete = {}
                )
            }
        )
    }
}
