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
import java.io.File
import java.util.UUID

enum class BulkImportMode {
    SMART_CUTOUT_STROKE,
    KEEP_SQUARE
}

data class BulkImportProgress(
    val current: Int,
    val total: Int
)

data class PackDetailUiState(
    val isLoading: Boolean = true,
    val pack: StickerPack? = null,
    val trayFile: File? = null,
    val syncState: WhatsAppSyncState = WhatsAppSyncState.NOT_ADDED,
    val audioState: AudioPlaybackState = AudioPlaybackState(),
    val isExporting: Boolean = false,
    val bulkImportProgress: BulkImportProgress? = null,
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

class PackDetailViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as SlapApplication).packRepository
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)

    private val packIdFlow = MutableStateFlow("")
    private val syncTick = MutableStateFlow(0)
    private val isExportingFlow = MutableStateFlow(false)
    private val bulkProgressFlow = MutableStateFlow<BulkImportProgress?>(null)
    private val statusMessageFlow = MutableStateFlow<String?>(null)

    private var bulkImportJob: Job? = null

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
        isExportingFlow,
        bulkProgressFlow,
        statusMessageFlow
    ) { snapshot, audio, exporting, bulkProgress, status ->
        PackDetailUiState(
            isLoading = snapshot.isLoading,
            pack = snapshot.pack,
            trayFile = snapshot.trayFile,
            syncState = snapshot.syncState,
            audioState = audio,
            isExporting = exporting,
            bulkImportProgress = bulkProgress,
            statusMessage = status ?: audio.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PackDetailUiState(isLoading = true)
    )

    fun bindPack(packId: String) {
        packIdFlow.value = packId
        syncTick.value += 1
    }

    fun refreshSyncStatus() {
        syncTick.value += 1
    }

    fun clearStatusMessage() {
        statusMessageFlow.value = null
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
                repository.updatePackMetadata(packId, name, publisher)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to update pack info."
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
                statusMessageFlow.value = "Tray icon updated (96×96)"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = "Tray icon update failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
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

        val pack = repository.getPackById(packId)
        if (pack == null || pack.isAnimated) return

        val remainingSlots = (WhatsAppConstraints.MAX_STICKERS_PER_PACK - pack.stickers.size).coerceAtLeast(0)
        if (remainingSlots <= 0) {
            statusMessageFlow.value = "Pack is full (30/30)."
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
                    bulkProgressFlow.value = BulkImportProgress(current = index + 1, total = clampedUris.size)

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

                statusMessageFlow.value = when {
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
            } catch (ce: CancellationException) {
                if (addedCount > 0) {
                    val noun = if (addedCount == 1) "sticker" else "stickers"
                    statusMessageFlow.value = "Bulk import cancelled ($addedCount $noun added)"
                }
                throw ce
            } finally {
                if (addedCount > 0) {
                    withContext(NonCancellable) {
                        repository.bumpPackVersion(packId)
                    }
                }
                bulkProgressFlow.value = null
                bulkImportJob = null
            }
        }
    }

    fun cancelBulkImport() {
        bulkImportJob?.cancel()
    }

    fun exportPackBackup(packId: String, uri: Uri) {
        if (isExportingFlow.value) return
        viewModelScope.launch {
            isExportingFlow.value = true
            try {
                withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open backup destination.")
                    stream.use { repository.exportPackBackup(packId, it) }
                }
                statusMessageFlow.value = "Backup exported (.zip)"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = "Export failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            } finally {
                isExportingFlow.value = false
            }
        }
    }

    fun setStickerAsTrayIcon(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                repository.updateTrayIconFromSticker(packId, stickerId)
                statusMessageFlow.value = "Tray icon updated"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to set tray icon."
            }
        }
    }

    fun moveSticker(packId: String, stickerId: String, delta: Int) {
        viewModelScope.launch {
            try {
                repository.moveSticker(packId, stickerId, delta)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to reorder sticker."
            }
        }
    }

    fun duplicateSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                repository.duplicateSticker(packId, stickerId)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to duplicate sticker."
            }
        }
    }

    fun deleteSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                if (audioPlayer.state.value.activeKey == stickerId) {
                    audioPlayer.stop()
                }
                repository.deleteSticker(packId, stickerId)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to delete sticker."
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
                statusMessageFlow.value = t.localizedMessage ?: "Failed to update sync state."
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        bulkImportJob?.cancel()
        audioPlayer.release()
    }
}
