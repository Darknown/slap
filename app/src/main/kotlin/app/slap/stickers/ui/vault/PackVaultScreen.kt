package app.slap.stickers.ui.vault

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.slap.stickers.R
import app.slap.stickers.data.PackBackupManager
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.ui.components.EditPackInfoDialog
import app.slap.stickers.ui.components.SlapAlertDialog
import app.slap.stickers.ui.components.SlapSheetDragHandle
import app.slap.stickers.ui.components.SlapSnackbarHost
import app.slap.stickers.ui.components.StickerArtwork
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTabularStyle
import app.slap.stickers.ui.theme.SlapTypography
import app.slap.stickers.whatsapp.PackValidationResult
import app.slap.stickers.whatsapp.WhatsAppBridge
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PackVaultScreen(
    viewModel: PackVaultViewModel,
    onOpenPack: (String) -> Unit
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val isExporting by viewModel.isExporting.collectAsStateWithLifecycle()
    val importProgressText by viewModel.importProgressText.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showCreateSheet by remember { mutableStateOf(false) }
    var actionPack by remember { mutableStateOf<StickerPack?>(null) }
    var editingPack by remember { mutableStateOf<StickerPack?>(null) }
    var pendingExportPackId by remember { mutableStateOf<String?>(null) }
    var pendingDeletePack by remember { mutableStateOf<StickerPack?>(null) }
    var pendingSyncPackId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage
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
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPackBackup(uri)
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val targetPackId = pendingExportPackId
        pendingExportPackId = null
        if (uri != null && targetPackId != null) {
            viewModel.exportPackBackup(targetPackId, uri)
        }
    }

    fun launchBackupImport() {
        try {
            backupImportLauncher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            scope.launch {
                snackbarHostState.showSnackbar("No file picker available on this device.")
            }
        }
    }

    fun launchBackupExport(pack: StickerPack) {
        pendingExportPackId = pack.id
        try {
            backupExportLauncher.launch(PackBackupManager.suggestedBackupFileName(pack.name))
        } catch (_: ActivityNotFoundException) {
            pendingExportPackId = null
            scope.launch {
                snackbarHostState.showSnackbar("No file saver available on this device.")
            }
        }
    }

    val whatsAppLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val error = WhatsAppBridge.parseActivityResult(result.resultCode, result.data)
        val packId = pendingSyncPackId
        pendingSyncPackId = null
        if (error != null) {
            scope.launch { snackbarHostState.showSnackbar(error) }
        } else if (result.resultCode == Activity.RESULT_OK && packId != null) {
            viewModel.markPackSynced(packId)
            scope.launch { snackbarHostState.showSnackbar("Synced to WhatsApp") }
        } else {
            viewModel.refreshSyncStatus()
        }
    }

    fun triggerWhatsAppExport(pack: StickerPack) {
        when (val validation = WhatsAppBridge.validatePackBeforeExport(context, pack)) {
            is PackValidationResult.Invalid -> {
                scope.launch { snackbarHostState.showSnackbar(validation.reason) }
            }
            PackValidationResult.Valid -> {
                pendingSyncPackId = pack.id
                val intent = WhatsAppBridge.createAddPackIntent(context, pack)
                try {
                    whatsAppLauncher.launch(intent)
                } catch (_: Exception) {
                    pendingSyncPackId = null
                    scope.launch {
                        snackbarHostState.showSnackbar("WhatsApp is not installed on this device.")
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = SlapColors.Void,
        snackbarHost = { SlapSnackbarHost(snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.slap_brand_mark),
                        contentDescription = "SLAP",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(38.dp)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Import pack (.zip / .wastickers / .stickify)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SlapColors.Deck)
                                .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                                .clickable(enabled = !isImporting) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    launchBackupImport()
                                }
                                .padding(horizontal = 12.dp)
                        ) {
                            if (isImporting) {
                                CircularProgressIndicator(
                                    color = SlapColors.AcidLime,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.FileDownload,
                                    contentDescription = "Import pack",
                                    tint = SlapColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Import",
                                    style = SlapTypography.labelLarge,
                                    color = SlapColors.InkPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        // + New Pack CTA
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SlapColors.AcidLime)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showCreateSheet = true
                                }
                                .padding(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = SlapColors.AcidLimeInk,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "New Pack",
                                style = SlapTypography.labelLarge,
                                color = SlapColors.AcidLimeInk,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (isImporting) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SlapColors.Deck)
                    ) {
                        HorizontalDivider(color = SlapColors.Hairline, thickness = 1.dp)
                        Text(
                            text = importProgressText ?: "Importing pack...",
                            style = SlapTypography.labelMedium,
                            color = SlapColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                        )
                        LinearProgressIndicator(
                            color = SlapColors.AcidLime,
                            trackColor = SlapColors.Hairline,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (items.isEmpty()) {
            VaultEmptyState(
                isImporting = isImporting,
                importProgressText = importProgressText,
                onCreateClick = { showCreateSheet = true },
                onImportClick = { launchBackupImport() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 28.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                items(items, key = { it.pack.id }) { item ->
                    PackVaultTile(
                        item = item,
                        onOpen = { onOpenPack(item.pack.id) },
                        onWhatsAppAction = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            triggerWhatsAppExport(item.pack)
                        },
                        onLongPress = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            actionPack = item.pack
                        }
                    )
                }
            }
        }
    }

    if (showCreateSheet) {
        CreatePackSheet(
            initialAuthor = viewModel.defaultAuthor,
            onDismiss = { showCreateSheet = false },
            onCreate = { name, author, type ->
                showCreateSheet = false
                viewModel.createPack(name, author, type) { created ->
                    onOpenPack(created.id)
                }
            }
        )
    }

    actionPack?.let { pack ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { actionPack = null },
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = pack.name,
                            style = SlapTypography.titleLarge,
                            color = SlapColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${pack.publisher} · ${pack.stickers.size}/30",
                            style = SlapTabularStyle,
                            color = SlapColors.InkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                VaultActionRow(
                    label = "Edit Name & Author",
                    icon = Icons.Rounded.Edit,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        actionPack = null
                        editingPack = pack
                    }
                )
                VaultActionRow(
                    label = "Export .zip Backup",
                    icon = Icons.Rounded.IosShare,
                    enabled = pack.stickers.isNotEmpty() && !isExporting,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        actionPack = null
                        launchBackupExport(pack)
                    }
                )
                VaultActionRow(
                    label = "Duplicate Pack",
                    icon = Icons.Rounded.ContentCopy,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        actionPack = null
                        viewModel.duplicatePack(pack.id)
                    }
                )
                VaultActionRow(
                    label = "Delete Pack",
                    icon = Icons.Rounded.DeleteOutline,
                    tint = SlapColors.SignalRed,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        actionPack = null
                        pendingDeletePack = pack
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    editingPack?.let { pack ->
        EditPackInfoDialog(
            initialName = pack.name,
            initialAuthor = pack.publisher,
            onDismiss = { editingPack = null },
            onSave = { name, author ->
                viewModel.updatePackInfo(pack.id, name, author)
                editingPack = null
            }
        )
    }

    pendingDeletePack?.let { pack ->
        SlapAlertDialog(
            onDismissRequest = { pendingDeletePack = null },
            titleContentColor = SlapColors.InkPrimary,
            textContentColor = SlapColors.InkMuted,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = SlapColors.SignalRed
                )
            },
            title = { Text("Delete \"${pack.name}\"?", style = SlapTypography.titleLarge) },
            text = {
                Text(
                    text = "Removes all ${pack.stickers.size} stickers and sound clips in this pack from your device.",
                    style = SlapTypography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deletePack(pack.id)
                        pendingDeletePack = null
                    }
                ) {
                    Text("Delete", color = SlapColors.SignalRed, style = SlapTypography.labelLarge)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePack = null }) {
                    Text("Cancel", color = SlapColors.InkMuted, style = SlapTypography.labelLarge)
                }
            }
        )
    }
}

@Composable
private fun VaultActionRow(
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
            tint = if (enabled) tint else SlapColors.InkMuted.copy(alpha = 0.45f),
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = SlapTypography.bodyLarge,
            color = if (enabled) tint else SlapColors.InkMuted.copy(alpha = 0.45f)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PackVaultTile(
    item: PackVaultItemUi,
    onOpen: () -> Unit,
    onWhatsAppAction: () -> Unit,
    onLongPress: () -> Unit
) {
    val pack = item.pack
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SlapColors.Deck)
            .border(1.dp, SlapColors.Hairline, RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongPress
            )
            .padding(12.dp)
    ) {
        // 2x2 Sticker Mosaic
        PackMosaicGrid(
            files = item.mosaicFiles,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Pack Name + Count & Type Icon
        Text(
            text = pack.name,
            style = SlapTypography.titleMedium,
            color = SlapColors.InkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (pack.isAnimated) Icons.Rounded.Animation else Icons.Rounded.Image,
                contentDescription = if (pack.isAnimated) "Animated pack" else "Static pack",
                tint = if (pack.isAnimated) SlapColors.AcidLime else SlapColors.InkMuted,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "${pack.stickers.size}/30",
                style = SlapTabularStyle,
                color = SlapColors.InkMuted
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Single clean WhatsApp CTA button
        val canSync = pack.canAddToWhatsApp
        val (bgColor, fgColor, label, icon) = when {
            !canSync -> Quadruple(
                SlapColors.Void,
                SlapColors.InkMuted,
                "Add ${pack.missingStickerCount} more",
                null
            )
            item.syncState == WhatsAppSyncState.SYNCED -> Quadruple(
                SlapColors.Void,
                SlapColors.AcidLime,
                "Added",
                Icons.Rounded.Check
            )
            item.syncState == WhatsAppSyncState.NEEDS_UPDATE -> Quadruple(
                SlapColors.AcidLime,
                SlapColors.AcidLimeInk,
                "Update",
                Icons.Rounded.Sync
            )
            else -> Quadruple(
                SlapColors.AcidLime,
                SlapColors.AcidLimeInk,
                "Add to WhatsApp",
                null
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bgColor)
                .then(
                    if (!canSync || item.syncState == WhatsAppSyncState.SYNCED) {
                        Modifier.border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    }
                )
                .clickable(enabled = canSync) { onWhatsAppAction() }
                .padding(horizontal = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = fgColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = label,
                    style = SlapTypography.labelLarge,
                    color = fgColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun PackMosaicGrid(
    files: List<File?>,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
    ) {
        for (row in 0 until 2) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                for (col in 0 until 2) {
                    val file = files.getOrNull(row * 2 + col)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SlapColors.Void)
                    ) {
                        if (file != null && file.exists()) {
                            StickerArtwork(
                                file = file,
                                contentDescription = null,
                                hasSound = false,
                                isPlayingSound = false,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultEmptyState(
    isImporting: Boolean,
    importProgressText: String?,
    onCreateClick: () -> Unit,
    onImportClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.padding(32.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(SlapColors.Deck)
                    .border(1.dp, SlapColors.Hairline, RoundedCornerShape(18.dp))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = SlapColors.AcidLime,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "No packs yet",
                style = SlapTypography.titleLarge,
                color = SlapColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onCreateClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlapColors.AcidLime,
                    contentColor = SlapColors.AcidLimeInk
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text("Create First Pack", style = SlapTypography.labelLarge)
            }
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(
                onClick = onImportClick,
                enabled = !isImporting
            ) {
                Text(
                    text = if (isImporting) {
                        importProgressText ?: "Importing pack..."
                    } else {
                        "Import Pack (.zip / .wastickers)"
                    },
                    style = SlapTypography.labelLarge,
                    color = SlapColors.InkMuted
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreatePackSheet(
    initialAuthor: String,
    onDismiss: () -> Unit,
    onCreate: (String, String, PackType) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    var selectedType by remember { mutableStateOf(PackType.STATIC) }
    var packName by remember { mutableStateOf("") }
    var author by remember(initialAuthor) { mutableStateOf(initialAuthor) }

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
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = "New Sticker Pack",
                style = SlapTypography.headlineMedium,
                color = SlapColors.InkPrimary
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                PackTypeOption(
                    title = "Static Pack",
                    icon = Icons.Rounded.Image,
                    selected = selectedType == PackType.STATIC,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedType = PackType.STATIC
                    },
                    modifier = Modifier.weight(1f)
                )
                PackTypeOption(
                    title = "Animated Pack",
                    icon = Icons.Rounded.Animation,
                    selected = selectedType == PackType.ANIMATED,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedType = PackType.ANIMATED
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = packName,
                onValueChange = { if (it.length <= 40) packName = it },
                label = { Text("Pack Name") },
                placeholder = { Text(if (selectedType == PackType.ANIMATED) "Reaction Loops" else "Squad Cutouts") },
                singleLine = true,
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

            Spacer(modifier = Modifier.height(12.dp))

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
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCreate(packName, author, selectedType)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SlapColors.AcidLime,
                    contentColor = SlapColors.AcidLimeInk
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text("Create Pack", style = SlapTypography.labelLarge)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PackTypeOption(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) SlapColors.AcidLime.copy(alpha = 0.14f) else SlapColors.Void)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) SlapColors.AcidLime else SlapColors.Hairline,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) SlapColors.AcidLime else SlapColors.InkMuted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = SlapTypography.labelLarge,
            color = if (selected) SlapColors.AcidLime else SlapColors.InkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
