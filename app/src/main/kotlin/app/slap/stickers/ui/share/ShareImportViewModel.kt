package app.slap.stickers.ui.share

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.BitmapDecodeUtils
import app.slap.stickers.media.CutoutResult
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.StickerCanvasRenderer
import app.slap.stickers.media.SubjectCutoutEngine
import app.slap.stickers.media.WebpHeaderParser
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.model.StickerPack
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

data class ShareImportUiState(
    val isIngesting: Boolean = false,
    val session: SharedMediaSession? = null,
    val compatiblePacks: List<StickerPack> = emptyList(),
    val selectedPackId: String? = null,
    val useSmartCutout: Boolean = true,
    val isProcessing: Boolean = false,
    val progressText: String? = null,
    val errorMessage: String? = null
) {
    val isVisible: Boolean
        get() = isIngesting || session != null || !errorMessage.isNullOrBlank()

    val selectedPack: StickerPack?
        get() = compatiblePacks.firstOrNull { it.id == selectedPackId }

    val selectedPackRemainingSlots: Int
        get() = selectedPack?.let {
            (WhatsAppConstraints.MAX_STICKERS_PER_PACK - it.stickers.size).coerceAtLeast(0)
        } ?: 0

    val canActOnSelectedPack: Boolean
        get() = session != null && selectedPack != null && selectedPackRemainingSlots > 0 && !isProcessing
}

private data class ShareInternalState(
    val isIngesting: Boolean = false,
    val session: SharedMediaSession? = null,
    val selectedPackId: String? = null,
    val useSmartCutout: Boolean = true,
    val isProcessing: Boolean = false,
    val progressText: String? = null,
    val errorMessage: String? = null
)

class ShareImportViewModel(application: Application) : AndroidViewModel(application) {

    private val slapApp = application as SlapApplication
    private val repository = slapApp.packRepository
    private val userPreferences = slapApp.userPreferences
    private val internalState = MutableStateFlow(
        ShareInternalState(useSmartCutout = userPreferences.getPreferSmartCutout())
    )

    private var ingestJob: Job? = null
    private var quickAddJob: Job? = null

    internal var cutoutProvider: suspend (Bitmap) -> CutoutResult = SubjectCutoutEngine::extractForegroundMask
    internal var staticWebpEncoder: suspend (Bitmap, File) -> Long = MediaEncoder::encodeStaticStickerWebp

    val defaultAuthor: String
        get() = userPreferences.getLastPackAuthor()

    val uiState: StateFlow<ShareImportUiState> = combine(
        internalState,
        repository.packs
    ) { state, allPacks ->
        val session = state.session
        val compatible = if (session != null) {
            allPacks.filter { it.type == session.targetPackType }
        } else {
            emptyList()
        }
        val resolvedSelectedId = resolveSelectedPackId(state.selectedPackId, compatible)
        ShareImportUiState(
            isIngesting = state.isIngesting,
            session = session,
            compatiblePacks = compatible,
            selectedPackId = resolvedSelectedId,
            useSmartCutout = state.useSmartCutout,
            isProcessing = state.isProcessing,
            progressText = state.progressText,
            errorMessage = state.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ShareImportUiState(useSmartCutout = userPreferences.getPreferSmartCutout())
    )

    fun ingestIntent(intent: Intent) {
        if (!ShareIntentParser.isSupportedShareIntent(intent)) return

        ingestJob?.cancel()
        quickAddJob?.cancel()
        deleteSessionFiles(internalState.value.session)

        val preferCutout = userPreferences.getPreferSmartCutout()
        internalState.value = ShareInternalState(
            isIngesting = true,
            useSmartCutout = preferCutout
        )
        ingestJob = viewModelScope.launch {
            try {
                val session = ShareIntentParser.ingestIntentToCache(getApplication(), intent)
                if (session == null || session.items.isEmpty()) {
                    internalState.value = ShareInternalState(
                        isIngesting = false,
                        useSmartCutout = preferCutout,
                        errorMessage = "Could not read shared media. Try sharing a photo, GIF, or video."
                    )
                    return@launch
                }

                val compatible = repository.packs.value.filter { it.type == session.targetPackType }
                val autoSelected = compatible
                    .firstOrNull { it.stickers.size < WhatsAppConstraints.MAX_STICKERS_PER_PACK }
                    ?.id
                    ?: compatible.firstOrNull()?.id

                internalState.value = ShareInternalState(
                    isIngesting = false,
                    session = session,
                    selectedPackId = autoSelected,
                    useSmartCutout = preferCutout
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                internalState.value = ShareInternalState(
                    isIngesting = false,
                    useSmartCutout = preferCutout,
                    errorMessage = "Failed to import shared media: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun selectPack(packId: String) {
        val current = internalState.value
        if (current.isProcessing) return
        internalState.value = current.copy(selectedPackId = packId, errorMessage = null)
    }

    fun setUseSmartCutout(enabled: Boolean) {
        val current = internalState.value
        if (current.isProcessing) return
        userPreferences.setPreferSmartCutout(enabled)
        internalState.value = current.copy(useSmartCutout = enabled)
    }

    fun createInlinePack(name: String, publisher: String) {
        val current = internalState.value
        val session = current.session ?: return
        if (current.isProcessing) return

        viewModelScope.launch {
            try {
                userPreferences.setLastPackAuthor(publisher)
                val created = repository.createPack(
                    name = name,
                    publisher = publisher,
                    type = session.targetPackType
                )
                internalState.value = internalState.value.copy(
                    selectedPackId = created.id,
                    errorMessage = null
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                internalState.value = internalState.value.copy(
                    errorMessage = t.localizedMessage ?: "Could not create pack."
                )
            }
        }
    }

    fun openInStudioTarget(): Pair<String, SharedMediaItem>? {
        val current = uiState.value
        val session = current.session ?: return null
        val pack = current.selectedPack ?: return null
        if (current.selectedPackRemainingSlots <= 0 || current.isProcessing) return null
        val firstItem = session.items.firstOrNull() ?: return null

        // Clean up any extra multi-share files not opened in Studio
        session.items.drop(1).forEach { item ->
            safeDelete(item.cachedFile)
        }
        internalState.value = ShareInternalState()
        return pack.id to firstItem
    }

    fun quickAddToSelectedPack(onCompleted: (packId: String) -> Unit) {
        val snapshot = uiState.value
        val session = snapshot.session ?: return
        val pack = snapshot.selectedPack ?: return
        val remaining = snapshot.selectedPackRemainingSlots
        if (remaining <= 0 || snapshot.isProcessing) return
        if (quickAddJob?.isActive == true) return

        quickAddJob = viewModelScope.launch {
            internalState.value = internalState.value.copy(
                isProcessing = true,
                progressText = "Converting sticker...",
                errorMessage = null
            )

            try {
                if (session.targetPackType == PackType.STATIC) {
                    quickAddStaticItems(
                        packId = pack.id,
                        items = session.items.take(remaining),
                        useSmartCutout = snapshot.useSmartCutout
                    )
                } else {
                    quickAddAnimatedItem(pack.id, session.items.first())
                }

                deleteSessionFiles(session)
                internalState.value = ShareInternalState(useSmartCutout = userPreferences.getPreferSmartCutout())
                onCompleted(pack.id)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                internalState.value = internalState.value.copy(
                    isProcessing = false,
                    progressText = null,
                    errorMessage = t.localizedMessage ?: "Quick Add failed."
                )
            } finally {
                quickAddJob = null
            }
        }
    }

    fun dismiss() {
        ingestJob?.cancel()
        quickAddJob?.cancel()
        ingestJob = null
        quickAddJob = null
        deleteSessionFiles(internalState.value.session)
        internalState.value = ShareInternalState(useSmartCutout = userPreferences.getPreferSmartCutout())
    }

    private suspend fun quickAddStaticItems(
        packId: String,
        items: List<SharedMediaItem>,
        useSmartCutout: Boolean
    ) = withContext(Dispatchers.IO) {
        val workDir = MediaEncoder.workDir(getApplication())
        var addedCount = 0

        try {
            for ((idx, item) in items.withIndex()) {
                coroutineContext.ensureActive()
                val label = if (items.size > 1) {
                    "Adding ${idx + 1} / ${items.size}..."
                } else {
                    if (useSmartCutout) "Cutting out photo..." else "Converting photo..."
                }
                internalState.value = internalState.value.copy(progressText = label)

                val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
                val tempWebp = File(workDir, "quick_static_${System.currentTimeMillis()}_$nonce.webp")
                val tempDraftSrc = File(workDir, "quick_src_${System.currentTimeMillis()}_$nonce.png")
                var tempDraftMask: File? = null
                var sourceBitmap: Bitmap? = null
                var cutoutMask: Bitmap? = null
                var renderedBitmap: Bitmap? = null

                try {
                    sourceBitmap = BitmapDecodeUtils.decodeSampledOrientedBitmap(item.cachedFile, maxDim = 1024)
                    val src = sourceBitmap ?: continue

                    var resolvedCutoutMode = CutoutMode.ORIGINAL
                    var outlineWidthPx = 0f

                    if (useSmartCutout) {
                        outlineWidthPx = 8f
                        when (val cutout = cutoutProvider(src)) {
                            is CutoutResult.Success -> {
                                resolvedCutoutMode = CutoutMode.SMART_AI
                                cutoutMask = cutout.alphaMask
                            }
                            is CutoutResult.Failure -> {
                                resolvedCutoutMode = CutoutMode.ORIGINAL
                                cutoutMask = null
                            }
                        }
                    }

                    val maskForRender = cutoutMask
                    renderedBitmap = withContext(Dispatchers.Default) {
                        StickerCanvasRenderer.renderStaticSticker(
                            source = src,
                            cutoutMask = if (resolvedCutoutMode == CutoutMode.SMART_AI) maskForRender else null,
                            outlineWidthPx = outlineWidthPx,
                            outlineColorArgb = 0xFFFFFFFF.toInt(),
                            outputSize = WhatsAppConstraints.STICKER_DIMENSION_PX,
                            useCutout = resolvedCutoutMode != CutoutMode.ORIGINAL,
                            cutoutMode = resolvedCutoutMode
                        )
                    }

                    staticWebpEncoder(renderedBitmap, tempWebp)
                    MediaEncoder.saveBitmapAsPng(src, tempDraftSrc)
                    if (maskForRender != null) {
                        val maskFile = File(workDir, "quick_mask_${System.currentTimeMillis()}_$nonce.png")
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
                    if (items.size == 1) throw t
                } finally {
                    renderedBitmap?.recycle()
                    cutoutMask?.recycle()
                    sourceBitmap?.recycle()
                    tempWebp.delete()
                    tempDraftSrc.delete()
                    tempDraftMask?.delete()
                }
            }

            if (addedCount == 0) {
                throw IllegalStateException("Could not convert shared photos into WhatsApp stickers.")
            }
        } finally {
            if (addedCount > 0) {
                withContext(NonCancellable) {
                    repository.bumpPackVersion(packId)
                }
            }
        }
    }

    private suspend fun quickAddAnimatedItem(
        packId: String,
        item: SharedMediaItem
    ) = withContext(Dispatchers.IO) {
        val workDir = MediaEncoder.workDir(getApplication())
        val nonce = UUID.randomUUID().toString().replace("-", "").take(6)

        if (item.kind == SharedMediaKind.ANIMATED_WEBP) {
            val info = WebpHeaderParser.inspect(item.cachedFile)
            val isCompliant = info.isValidWebp &&
                info.isAnimated &&
                info.width == WhatsAppConstraints.STICKER_DIMENSION_PX &&
                info.height == WhatsAppConstraints.STICKER_DIMENSION_PX &&
                WhatsAppConstraints.isValidAnimatedStickerSize(item.cachedFile.length())
            if (!isCompliant) {
                throw IllegalArgumentException(
                    "Animated WebP is outside WhatsApp 512×512 / 500 KB limits. Share a video or GIF instead."
                )
            }
            internalState.value = internalState.value.copy(progressText = "Saving animated sticker...")
            repository.saveSticker(
                packId = packId,
                stickerId = null,
                webpFile = item.cachedFile,
                soundOpusFile = null,
                soundDurationMs = 0L,
                bumpVersion = true
            )
            return@withContext
        }

        val tempWebp = File(workDir, "quick_anim_${System.currentTimeMillis()}_$nonce.webp")
        var tempOpus: File? = null
        try {
            internalState.value = internalState.value.copy(progressText = "Encoding animated sticker...")
            val probe = MediaEncoder.probeMediaInfo(item.cachedFile)
            val targetEndMs = probe.durationMs
                .takeIf { it > 0L }
                ?.coerceIn(300L, WhatsAppConstraints.DEFAULT_ANIMATED_WINDOW_MS)
                ?: WhatsAppConstraints.DEFAULT_ANIMATED_WINDOW_MS

            val encoded = MediaEncoder.encodeAnimatedStickerWebp(
                inputFile = item.cachedFile,
                outputFile = tempWebp,
                startMs = 0L,
                endMs = targetEndMs,
                firstFrameMs = 0L,
                squareCrop = true,
                cornerRadiusPx = 0,
                isGifInput = item.kind == SharedMediaKind.GIF
            )

            var soundFile: File? = null
            var soundDurationMs = 0L
            if (item.kind == SharedMediaKind.VIDEO && probe.hasAudio) {
                internalState.value = internalState.value.copy(progressText = "Mastering audio track...")
                val candidateOpus = File(workDir, "quick_snd_${System.currentTimeMillis()}_$nonce.opus")
                tempOpus = candidateOpus
                try {
                    val opusResult = MediaEncoder.encodeSoundToOpus(
                        inputFile = item.cachedFile,
                        outputFile = candidateOpus,
                        startMs = 0L,
                        durationMs = targetEndMs
                    )
                    soundFile = opusResult.outputFile
                    soundDurationMs = opusResult.durationMs
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    // Best-effort audio: keep silent animated sticker save succeeding
                    candidateOpus.delete()
                }
            }

            repository.saveSticker(
                packId = packId,
                stickerId = null,
                webpFile = encoded.outputFile,
                soundOpusFile = soundFile,
                soundDurationMs = soundDurationMs,
                bumpVersion = true
            )
        } finally {
            tempWebp.delete()
            tempOpus?.delete()
        }
    }

    private fun resolveSelectedPackId(
        preferredId: String?,
        compatible: List<StickerPack>
    ): String? {
        if (preferredId != null && compatible.any { it.id == preferredId }) {
            return preferredId
        }
        return compatible
            .firstOrNull { it.stickers.size < WhatsAppConstraints.MAX_STICKERS_PER_PACK }
            ?.id
            ?: compatible.firstOrNull()?.id
    }

    private fun deleteSessionFiles(session: SharedMediaSession?) {
        session?.items?.forEach { item ->
            safeDelete(item.cachedFile)
        }
    }

    private fun safeDelete(file: File) {
        try {
            if (file.exists()) file.delete()
        } catch (_: Throwable) {
        }
    }

    override fun onCleared() {
        super.onCleared()
        ingestJob?.cancel()
        quickAddJob?.cancel()
        deleteSessionFiles(internalState.value.session)
    }
}
