package app.slap.stickers.ui.detail

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.media.BitmapDecodeUtils
import app.slap.stickers.media.CutoutResult
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.StickerCanvasRenderer
import app.slap.stickers.media.SubjectCutoutEngine
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.whatsapp.WhitelistCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.slap.stickers.data.StickerPackRepository
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

enum class BulkImportMode {
    SMART_CUTOUT_STROKE,
    KEEP_SQUARE
}

data class BulkImportProgress(
    val current: Int,
    val total: Int
)

data class UndoDeletePrompt(
    val token: Long,
    val message: String = "Sticker removed"
)

data class PackDetailUiState(
    val isLoading: Boolean = true,
    val pack: StickerPack? = null,
    val trayFile: File? = null,
    val syncState: WhatsAppSyncState = WhatsAppSyncState.NOT_ADDED,
    val audioState: AudioPlaybackState = AudioPlaybackState(),
    val isExporting: Boolean = false,
    val bulkImportProgress: BulkImportProgress? = null,
    val preferredBulkMode: BulkImportMode = BulkImportMode.SMART_CUTOUT_STROKE,
    val undoDeletePrompt: UndoDeletePrompt? = null,
    val statusMessage: String? = null
) {
    val isBulkImporting: Boolean
        get() = bulkImportProgress != null

    val remainingSlots: Int
        get() = (WhatsAppConstraints.MAX_STICKERS_PER_PACK - (pack?.stickers?.size ?: 0)).coerceAtLeast(0)
}

private data class PackSyncSnapshot(
    val isLoading: Boolean,
    val pack: StickerPack?,
    val trayFile: File?,
    val syncState: WhatsAppSyncState
)

private data class PackTransientState(
    val isExporting: Boolean = false,
    val bulkImportProgress: BulkImportProgress? = null,
    val preferredBulkMode: BulkImportMode = BulkImportMode.SMART_CUTOUT_STROKE,
    val undoDeletePrompt: UndoDeletePrompt? = null,
    val statusMessage: String? = null
)

class PackDetailViewModel(application: Application) : AndroidViewModel(application) {

    private val slapApp = application as SlapApplication
    private val repository = slapApp.packRepository
    private val userPreferences = slapApp.userPreferences
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)

    private val packIdFlow = MutableStateFlow("")
    private val syncTick = MutableStateFlow(0)
    private val transientState = MutableStateFlow(
        PackTransientState(
            preferredBulkMode = if (userPreferences.getPreferSmartCutout()) {
                BulkImportMode.SMART_CUTOUT_STROKE
            } else {
                BulkImportMode.KEEP_SQUARE
            }
        )
    )

    private var bulkImportJob: Job? = null
    private val undoTokenCounter = AtomicLong(0L)
    private var pendingUndoToken: Long? = null
    private var pendingUndoBackup: StickerPackRepository.DeletedStickerBackup? = null

    /**
     * Upstream pack + WhatsApp sync snapshot flow.
     * Deliberately excludes `audioPlayer.state` so 40ms audio playback progress updates
     * NEVER trigger cross-process WhatsApp ContentProvider IPC!
     */
    private val packSnapshotFlow = combine(
        repository.packs,
        packIdFlow,
        syncTick
    ) { packs, id, _ ->
        if (id.isBlank()) {
            PackSyncSnapshot(isLoading = true, pack = null, trayFile = null, syncState = WhatsAppSyncState.NOT_ADDED)
        } else {
            val pack = packs.firstOrNull { it.id == id }
            if (pack == null) {
                PackSyncSnapshot(isLoading = false, pack = null, trayFile = null, syncState = WhatsAppSyncState.NOT_ADDED)
            } else {
                val sync = withContext(Dispatchers.IO) {
                    WhitelistCheck.resolveSyncState(getApplication(), pack)
                }
                val tray = repository.assetFile(pack.id, pack.trayImageFile)
                PackSyncSnapshot(isLoading = false, pack = pack, trayFile = tray, syncState = sync)
            }
        }
    }

    val uiState: StateFlow<PackDetailUiState> = combine(
        packSnapshotFlow,
        audioPlayer.state,
        transientState
    ) { snapshot, audio, transient ->
        PackDetailUiState(
            isLoading = snapshot.isLoading,
            pack = snapshot.pack,
            trayFile = snapshot.trayFile,
            syncState = snapshot.syncState,
            audioState = audio,
            isExporting = transient.isExporting,
            bulkImportProgress = transient.bulkImportProgress,
            preferredBulkMode = transient.preferredBulkMode,
            undoDeletePrompt = transient.undoDeletePrompt,
            statusMessage = transient.statusMessage ?: audio.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PackDetailUiState(
            isLoading = true,
            preferredBulkMode = transientState.value.preferredBulkMode
        )
    )

    fun bindPack(packId: String) {
        packIdFlow.value = packId
        val prefMode = if (userPreferences.getPreferSmartCutout()) {
            BulkImportMode.SMART_CUTOUT_STROKE
        } else {
            BulkImportMode.KEEP_SQUARE
        }
        transientState.value = transientState.value.copy(preferredBulkMode = prefMode)
        syncTick.value += 1
    }

    fun setPreferredBulkMode(mode: BulkImportMode) {
        userPreferences.setPreferSmartCutout(mode == BulkImportMode.SMART_CUTOUT_STROKE)
        transientState.value = transientState.value.copy(preferredBulkMode = mode)
    }

    fun refreshSyncStatus() {
        syncTick.value += 1
    }

    fun clearStatusMessage() {
        transientState.value = transientState.value.copy(statusMessage = null)
        if (audioPlayer.state.value.errorMessage != null) {
            audioPlayer.stop()
        }
    }

    fun assetFile(packId: String, fileName: String): File = repository.assetFile(packId, fileName)

    fun onStickerTapped(packId: String, sticker: StickerItem) {
        val soundName = sticker.soundFileName
        if (!soundName.isNullOrBlank()) {
            val soundFile = repository.assetFile(packId, soundName)
            audioPlayer.playFile(key = sticker.id, file = soundFile)
        } else {
            audioPlayer.stop()
        }
    }

    fun stopAudio() {
        audioPlayer.stop()
    }

    fun updatePackInfo(packId: String, name: String, publisher: String) {
        viewModelScope.launch {
            try {
                userPreferences.setLastPackAuthor(publisher)
                repository.updatePackMetadata(packId, name, publisher)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Failed to update pack info."
                )
            }
        }
    }

    internal var cutoutProvider: suspend (Bitmap) -> CutoutResult = SubjectCutoutEngine::extractForegroundMask
    internal var staticWebpEncoder: suspend (Bitmap, File) -> Long = MediaEncoder::encodeStaticStickerWebp

    fun updateTrayIconFromUri(packId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bitmap = BitmapDecodeUtils.decodeSampledOrientedBitmap(getApplication(), uri, maxDim = 256)
                    ?: throw IllegalStateException("Could not decode selected image.")
                try {
                    repository.updateTrayIconFromBitmap(packId, bitmap)
                } finally {
                    bitmap.recycle()
                }
                transientState.value = transientState.value.copy(statusMessage = "Tray icon updated (96×96)")
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = "Tray icon update failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun bulkImportPhotos(
        packId: String,
        uris: List<Uri>,
        mode: BulkImportMode
    ) {
        if (bulkImportJob?.isActive == true) return
        if (uris.isEmpty()) return

        setPreferredBulkMode(mode)
        val pack = repository.getPackById(packId)
        if (pack == null || pack.isAnimated) return

        val remainingSlots = (WhatsAppConstraints.MAX_STICKERS_PER_PACK - pack.stickers.size).coerceAtLeast(0)
        if (remainingSlots <= 0) {
            transientState.value = transientState.value.copy(statusMessage = "Pack is full (30/30).")
            return
        }

        val clampedUris = uris.take(remainingSlots)
        val wasClamped = uris.size > clampedUris.size

        bulkImportJob = viewModelScope.launch(Dispatchers.IO) {
            var addedCount = 0
            var failedCount = 0
            val workDir = MediaEncoder.workDir(getApplication())

            try {
                for ((index, uri) in clampedUris.withIndex()) {
                    coroutineContext.ensureActive()
                    transientState.value = transientState.value.copy(
                        bulkImportProgress = BulkImportProgress(current = index + 1, total = clampedUris.size)
                    )

                    val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
                    val tempWebp = File(workDir, "bulk_${System.currentTimeMillis()}_$nonce.webp")
                    val tempDraftSrc = File(workDir, "bulk_src_${System.currentTimeMillis()}_$nonce.png")
                    var tempDraftMask: File? = null
                    var sourceBitmap: Bitmap? = null
                    var cutoutMask: Bitmap? = null
                    var renderedBitmap: Bitmap? = null

                    try {
                        sourceBitmap = BitmapDecodeUtils.decodeSampledOrientedBitmap(getApplication(), uri, maxDim = 1024)
                        val source = sourceBitmap
                        if (source == null) {
                            failedCount++
                            continue
                        }

                        var resolvedCutoutMode = CutoutMode.ORIGINAL
                        var outlineWidthPx = 0f

                        if (mode == BulkImportMode.SMART_CUTOUT_STROKE) {
                            outlineWidthPx = 8f
                            when (val cutout = cutoutProvider(source)) {
                                is CutoutResult.Success -> {
                                    resolvedCutoutMode = CutoutMode.SMART_AI
                                    cutoutMask = cutout.alphaMask
                                }
                                is CutoutResult.Failure -> {
                                    // Graceful fallback: keep ORIGINAL photo with 8px white stroke
                                    resolvedCutoutMode = CutoutMode.ORIGINAL
                                    cutoutMask = null
                                }
                            }
                        }

                        val maskForRender = cutoutMask
                        renderedBitmap = withContext(Dispatchers.Default) {
                            StickerCanvasRenderer.renderStaticSticker(
                                source = source,
                                cutoutMask = if (resolvedCutoutMode == CutoutMode.SMART_AI) maskForRender else null,
                                outlineWidthPx = outlineWidthPx,
                                outlineColorArgb = 0xFFFFFFFF.toInt(),
                                outputSize = WhatsAppConstraints.STICKER_DIMENSION_PX,
                                useCutout = resolvedCutoutMode != CutoutMode.ORIGINAL,
                                cutoutMode = resolvedCutoutMode
                            )
                        }

                        staticWebpEncoder(renderedBitmap, tempWebp)
                        MediaEncoder.saveBitmapAsPng(source, tempDraftSrc)
                        if (maskForRender != null) {
                            val maskFile = File(workDir, "bulk_mask_${System.currentTimeMillis()}_$nonce.png")
                            tempDraftMask = maskFile
                            MediaEncoder.saveBitmapAsPng(maskForRender, maskFile)
                        }

                        val draft = StaticEditDraft(
                            cutoutMode = resolvedCutoutMode,
                            outlineWidthPx = outlineWidthPx,
                            outlineColorArgb = 0xFFFFFFFF.toInt()
                        )

                        repository.saveSticker(
                            packId = packId,
                            stickerId = null,
                            webpFile = tempWebp,
                            soundOpusFile = null,
                            soundDurationMs = 0L,
                            staticDraft = draft,
                            draftSourcePng = tempDraftSrc,
                            draftMaskPng = tempDraftMask,
                            bumpVersion = false
                        )
                        addedCount++
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        failedCount++
                    } finally {
                        renderedBitmap?.recycle()
                        cutoutMask?.recycle()
                        sourceBitmap?.recycle()
                        tempWebp.delete()
                        tempDraftSrc.delete()
                        tempDraftMask?.delete()
                    }
                }

                val summary = when {
                    addedCount > 0 -> {
                        val noun = if (addedCount == 1) "sticker" else "stickers"
                        val notes = buildList {
                            if (failedCount > 0) add("$failedCount failed")
                            if (wasClamped) add("capped at 30")
                        }
                        val suffix = if (notes.isNotEmpty()) " (${notes.joinToString(", ")})" else ""
                        "Added $addedCount $noun$suffix"
                    }
                    failedCount > 0 -> "Could not import selected photos."
                    else -> null
                }
                transientState.value = transientState.value.copy(statusMessage = summary)
            } catch (ce: CancellationException) {
                if (addedCount > 0) {
                    val noun = if (addedCount == 1) "sticker" else "stickers"
                    transientState.value = transientState.value.copy(
                        statusMessage = "Bulk import cancelled ($addedCount $noun added)"
                    )
                }
                throw ce
            } finally {
                if (addedCount > 0) {
                    withContext(NonCancellable) {
                        repository.bumpPackVersion(packId)
                    }
                }
                transientState.value = transientState.value.copy(bulkImportProgress = null)
                bulkImportJob = null
            }
        }
    }

    fun cancelBulkImport() {
        bulkImportJob?.cancel()
    }

    fun exportPackBackup(packId: String, uri: Uri) {
        if (transientState.value.isExporting) return
        viewModelScope.launch {
            transientState.value = transientState.value.copy(isExporting = true)
            try {
                withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open backup destination.")
                    stream.use { repository.exportPackBackup(packId, it) }
                }
                transientState.value = transientState.value.copy(statusMessage = "Backup exported (.zip)")
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = "Export failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            } finally {
                transientState.value = transientState.value.copy(isExporting = false)
            }
        }
    }

    fun setStickerAsTrayIcon(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                repository.updateTrayIconFromSticker(packId, stickerId)
                transientState.value = transientState.value.copy(statusMessage = "Tray icon updated")
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Failed to set tray icon."
                )
            }
        }
    }

    fun moveSticker(packId: String, stickerId: String, delta: Int) {
        viewModelScope.launch {
            try {
                repository.moveSticker(packId, stickerId, delta)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Failed to reorder sticker."
                )
            }
        }
    }

    fun duplicateSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                repository.duplicateSticker(packId, stickerId)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Failed to duplicate sticker."
                )
            }
        }
    }

    fun deleteSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                if (audioPlayer.state.value.activeKey == stickerId) {
                    audioPlayer.stop()
                }
                cleanupPendingUndoLocked()
                val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
                val backupDir = File(
                    MediaEncoder.workDir(getApplication()),
                    "undo_delete_${System.currentTimeMillis()}_$nonce"
                )
                val backup = repository.deleteStickerWithBackup(packId, stickerId, backupDir)
                if (backup != null) {
                    val token = undoTokenCounter.incrementAndGet()
                    pendingUndoToken = token
                    pendingUndoBackup = backup
                    transientState.value = transientState.value.copy(
                        undoDeletePrompt = UndoDeletePrompt(token = token, message = "Sticker removed")
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Failed to delete sticker."
                )
            }
        }
    }

    fun undoLastDelete() {
        val backup = pendingUndoBackup ?: return
        pendingUndoBackup = null
        pendingUndoToken = null
        transientState.value = transientState.value.copy(undoDeletePrompt = null)

        viewModelScope.launch {
            try {
                val restored = repository.restoreSticker(backup)
                if (!restored) {
                    transientState.value = transientState.value.copy(
                        statusMessage = "Could not restore sticker."
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Could not restore sticker."
                )
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    backup.cleanup()
                }
            }
        }
    }

    fun dismissPendingUndoDelete(token: Long? = null) {
        val currentToken = pendingUndoToken
        if (token != null && currentToken != null && token != currentToken) {
            return
        }
        val backup = pendingUndoBackup
        pendingUndoBackup = null
        pendingUndoToken = null
        if (transientState.value.undoDeletePrompt?.token == token || token == null) {
            transientState.value = transientState.value.copy(undoDeletePrompt = null)
        }
        if (backup != null) {
            viewModelScope.launch(Dispatchers.IO) {
                backup.cleanup()
            }
        }
    }

    private suspend fun cleanupPendingUndoLocked() {
        val old = pendingUndoBackup
        pendingUndoBackup = null
        pendingUndoToken = null
        if (transientState.value.undoDeletePrompt != null) {
            transientState.value = transientState.value.copy(undoDeletePrompt = null)
        }
        if (old != null) {
            withContext(Dispatchers.IO) {
                old.cleanup()
            }
        }
    }

    fun markPackSynced(packId: String) {
        viewModelScope.launch {
            try {
                repository.markPackSynced(packId)
                refreshSyncStatus()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                transientState.value = transientState.value.copy(
                    statusMessage = t.localizedMessage ?: "Failed to update sync state."
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        bulkImportJob?.cancel()
        pendingUndoBackup?.cleanup()
        pendingUndoBackup = null
        pendingUndoToken = null
        audioPlayer.release()
    }
}
