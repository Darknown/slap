package app.slap.stickers.ui.studio

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.media.AudioRecorderController
import app.slap.stickers.media.BrushStroke
import app.slap.stickers.media.CutoutResult
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.StickerCanvasRenderer
import app.slap.stickers.media.SubjectCutoutEngine
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.CanvasBackgroundMode
import app.slap.stickers.model.TextOverlayState
import app.slap.stickers.model.TextOverlayStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

enum class StaticBrushTool {
    NONE,
    ERASE,
    RESTORE
}

enum class StaticStudioTab(val label: String) {
    CUTOUT("Cutout"),
    OUTLINE("Outline"),
    TEXT("Text"),
    SOUND("Sound")
}

data class StaticStudioUiState(
    val packId: String = "",
    val editingStickerId: String? = null,
    val sourceBitmap: Bitmap? = null,
    val cutoutMask: Bitmap? = null,
    val isCutoutEnabled: Boolean = false,
    val isRunningCutout: Boolean = false,
    val brushTool: StaticBrushTool = StaticBrushTool.NONE,
    val brushRadiusNormalized: Float = 0.055f,
    val brushStrokes: List<BrushStroke> = emptyList(),
    val redoStrokes: List<BrushStroke> = emptyList(),
    val activeStroke: BrushStroke? = null,
    val outlineWidthPx: Float = 8f,
    val outlineColorArgb: Int = 0xFFFFFFFF.toInt(),
    val textOverlays: List<TextOverlayState> = emptyList(),
    val selectedTextId: String? = null,
    val canvasBackground: CanvasBackgroundMode = CanvasBackgroundMode.WHATSAPP_DARK,
    val activeTab: StaticStudioTab = StaticStudioTab.CUTOUT,
    val renderedPreview: Bitmap? = null,
    // Sound state
    val audioSourceFile: File? = null,
    val audioLabel: String? = null,
    val audioDurationMs: Long = 0L,
    val audioTrimStartMs: Long = 0L,
    val audioTrimEndMs: Long = 0L,
    val audioPeaks: List<Float> = emptyList(),
    val isRecording: Boolean = false,
    val recordingElapsedMs: Long = 0L,
    val liveRecordingPeaks: List<Float> = emptyList(),
    val audioPlayback: AudioPlaybackState = AudioPlaybackState(),
    // Saving & messaging
    val isSaving: Boolean = false,
    val statusMessage: String? = null
)

class StaticStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as SlapApplication).packRepository
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)
    private val audioRecorder = AudioRecorderController(application, viewModelScope)

    private val _uiState = MutableStateFlow(StaticStudioUiState())
    val uiState: StateFlow<StaticStudioUiState> = _uiState.asStateFlow()

    private var renderJob: Job? = null

    init {
        viewModelScope.launch {
            audioPlayer.state.collect { playback ->
                _uiState.update { state ->
                    state.copy(
                        audioPlayback = playback,
                        statusMessage = playback.errorMessage ?: state.statusMessage
                    )
                }
            }
        }
        viewModelScope.launch {
            audioRecorder.isRecording.collect { rec ->
                _uiState.update { it.copy(isRecording = rec) }
            }
        }
        viewModelScope.launch {
            audioRecorder.elapsedMs.collect { ms ->
                _uiState.update { it.copy(recordingElapsedMs = ms) }
            }
        }
        viewModelScope.launch {
            audioRecorder.liveAmplitudes.collect { peaks ->
                _uiState.update { it.copy(liveRecordingPeaks = peaks) }
            }
        }
    }

    fun initialize(packId: String, stickerId: String?) {
        if (_uiState.value.packId == packId && _uiState.value.editingStickerId == stickerId && _uiState.value.sourceBitmap != null) {
            return
        }
        _uiState.update { it.copy(packId = packId, editingStickerId = stickerId) }

        if (stickerId != null) {
            val pack = repository.getPackById(packId)
            val existing = pack?.stickers?.firstOrNull { it.id == stickerId }
            if (existing != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val imgFile = repository.assetFile(packId, existing.imageFileName)
                        val decoded = if (imgFile.exists()) BitmapFactory.decodeFile(imgFile.absolutePath) else null
                        val soundFile = existing.soundFileName?.let { repository.assetFile(packId, it) }?.takeIf { it.exists() }
                        val peaks = if (soundFile != null) {
                            MediaEncoder.extractWaveformPeaks(getApplication(), soundFile)
                        } else emptyList()
                        val soundDur = existing.soundDurationMs.takeIf { it > 0L } ?: 3_000L

                        _uiState.update {
                            it.copy(
                                sourceBitmap = decoded,
                                outlineWidthPx = 0f,
                                audioSourceFile = soundFile,
                                audioLabel = if (soundFile != null) "Attached Opus" else null,
                                audioDurationMs = if (soundFile != null) soundDur else 0L,
                                audioTrimStartMs = 0L,
                                audioTrimEndMs = if (soundFile != null) soundDur else 0L,
                                audioPeaks = peaks
                            )
                        }
                        schedulePreviewRender()
                    } catch (t: Throwable) {
                        _uiState.update { it.copy(statusMessage = "Could not open sticker: ${t.localizedMessage}") }
                    }
                }
            }
        }
    }

    fun loadImageFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val decoded = decodeSampledBitmap(uri, 1024)
                if (decoded == null) {
                    _uiState.update { it.copy(statusMessage = "Unable to decode selected image.") }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        sourceBitmap = decoded,
                        cutoutMask = null,
                        isCutoutEnabled = false,
                        brushStrokes = emptyList(),
                        redoStrokes = emptyList(),
                        activeStroke = null,
                        outlineWidthPx = 8f,
                        statusMessage = null
                    )
                }
                schedulePreviewRender()
            } catch (t: Throwable) {
                _uiState.update { it.copy(statusMessage = "Could not load photo: ${t.localizedMessage ?: t.javaClass.simpleName}") }
            }
        }
    }

    private fun decodeSampledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val resolver = getApplication<Application>().contentResolver
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val maxSide = max(opts.outWidth, opts.outHeight).coerceAtLeast(1)
        var sampleSize = 1
        while (maxSide / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    fun cycleCanvasBackground() {
        _uiState.update { it.copy(canvasBackground = it.canvasBackground.next()) }
    }

    fun selectTab(tab: StaticStudioTab) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                brushTool = if (tab != StaticStudioTab.CUTOUT) StaticBrushTool.NONE else it.brushTool
            )
        }
    }

    fun toggleSmartCutout() {
        val current = _uiState.value
        val source = current.sourceBitmap ?: return

        if (current.isCutoutEnabled) {
            _uiState.update { it.copy(isCutoutEnabled = false) }
            schedulePreviewRender()
            return
        }

        if (current.cutoutMask != null) {
            _uiState.update { it.copy(isCutoutEnabled = true) }
            schedulePreviewRender()
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isRunningCutout = true, statusMessage = null) }
            when (val result = SubjectCutoutEngine.extractForegroundMask(source)) {
                is CutoutResult.Success -> {
                    _uiState.update {
                        it.copy(
                            cutoutMask = result.alphaMask,
                            isCutoutEnabled = true,
                            isRunningCutout = false
                        )
                    }
                    schedulePreviewRender()
                }
                is CutoutResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isRunningCutout = false,
                            statusMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun setBrushTool(tool: StaticBrushTool) {
        _uiState.update { it.copy(brushTool = if (it.brushTool == tool) StaticBrushTool.NONE else tool) }
    }

    fun setBrushRadius(radiusNormalized: Float) {
        _uiState.update { it.copy(brushRadiusNormalized = radiusNormalized.coerceIn(0.02f, 0.14f)) }
    }

    fun beginBrushStroke(normX: Float, normY: Float) {
        val tool = _uiState.value.brushTool
        if (tool == StaticBrushTool.NONE) return
        val stroke = BrushStroke(
            points = listOf(normX.coerceIn(0f, 1f) to normY.coerceIn(0f, 1f)),
            radiusNormalized = _uiState.value.brushRadiusNormalized,
            isErase = tool == StaticBrushTool.ERASE
        )
        _uiState.update { it.copy(activeStroke = stroke) }
        schedulePreviewRender()
    }

    fun appendBrushPoint(normX: Float, normY: Float) {
        val current = _uiState.value.activeStroke ?: return
        val updated = current.copy(points = current.points + (normX.coerceIn(0f, 1f) to normY.coerceIn(0f, 1f)))
        _uiState.update { it.copy(activeStroke = updated) }
        schedulePreviewRender()
    }

    fun commitBrushStroke() {
        val current = _uiState.value.activeStroke ?: return
        _uiState.update {
            it.copy(
                brushStrokes = it.brushStrokes + current,
                redoStrokes = emptyList(),
                activeStroke = null
            )
        }
        schedulePreviewRender()
    }

    fun undoStroke() {
        val strokes = _uiState.value.brushStrokes
        if (strokes.isEmpty()) return
        _uiState.update {
            it.copy(
                brushStrokes = strokes.dropLast(1),
                redoStrokes = it.redoStrokes + strokes.last()
            )
        }
        schedulePreviewRender()
    }

    fun redoStroke() {
        val redo = _uiState.value.redoStrokes
        if (redo.isEmpty()) return
        _uiState.update {
            it.copy(
                brushStrokes = it.brushStrokes + redo.last(),
                redoStrokes = redo.dropLast(1)
            )
        }
        schedulePreviewRender()
    }

    fun setOutlineWidth(widthPx: Float) {
        _uiState.update { it.copy(outlineWidthPx = widthPx.coerceIn(0f, 24f)) }
        schedulePreviewRender()
    }

    fun setOutlineColor(argb: Int) {
        _uiState.update { it.copy(outlineColorArgb = argb) }
        schedulePreviewRender()
    }

    fun addOrUpdateTextOverlay(text: String, style: TextOverlayStyle, textColorArgb: Int, strokeColorArgb: Int) {
        val current = _uiState.value
        val existingId = current.selectedTextId
        val clean = text.trim()

        if (clean.isEmpty()) {
            if (existingId != null) {
                removeSelectedTextOverlay()
            }
            return
        }

        if (existingId != null && current.textOverlays.any { it.id == existingId }) {
            _uiState.update { state ->
                state.copy(
                    textOverlays = state.textOverlays.map { overlay ->
                        if (overlay.id == existingId) {
                            overlay.copy(
                                text = clean,
                                style = style,
                                textColorArgb = textColorArgb,
                                strokeColorArgb = strokeColorArgb
                            )
                        } else overlay
                    }
                )
            }
        } else {
            val newId = UUID.randomUUID().toString().take(8)
            val overlay = TextOverlayState(
                id = newId,
                text = clean,
                style = style,
                textColorArgb = textColorArgb,
                strokeColorArgb = strokeColorArgb
            )
            _uiState.update {
                it.copy(
                    textOverlays = it.textOverlays + overlay,
                    selectedTextId = newId
                )
            }
        }
        schedulePreviewRender()
    }

    fun transformSelectedText(panXFraction: Float, panYFraction: Float, zoomChange: Float, rotationDelta: Float) {
        val targetId = _uiState.value.selectedTextId ?: _uiState.value.textOverlays.lastOrNull()?.id ?: return
        _uiState.update { state ->
            state.copy(
                selectedTextId = targetId,
                textOverlays = state.textOverlays.map { item ->
                    if (item.id == targetId) {
                        item.copy(
                            offsetXFraction = (item.offsetXFraction + panXFraction).coerceIn(-0.45f, 0.45f),
                            offsetYFraction = (item.offsetYFraction + panYFraction).coerceIn(-0.45f, 0.45f),
                            scale = (item.scale * zoomChange).coerceIn(0.45f, 2.8f),
                            rotationDegrees = item.rotationDegrees + rotationDelta
                        )
                    } else item
                }
            )
        }
        schedulePreviewRender()
    }

    fun removeSelectedTextOverlay() {
        val targetId = _uiState.value.selectedTextId ?: _uiState.value.textOverlays.lastOrNull()?.id ?: return
        _uiState.update { state ->
            val remaining = state.textOverlays.filterNot { it.id == targetId }
            state.copy(
                textOverlays = remaining,
                selectedTextId = remaining.lastOrNull()?.id
            )
        }
        schedulePreviewRender()
    }

    // --- Sound Strip Controls ---

    fun importAudioFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                audioPlayer.stop()
                val localFile = MediaEncoder.copyUriToTempFile(getApplication(), uri, "imp_audio", "m4a")
                val info = MediaEncoder.probeMediaInfo(localFile)
                val peaks = MediaEncoder.extractWaveformPeaks(getApplication(), localFile)
                val dur = info.durationMs.coerceAtLeast(300L)
                _uiState.update {
                    it.copy(
                        audioSourceFile = localFile,
                        audioLabel = "Imported Audio",
                        audioDurationMs = dur,
                        audioTrimStartMs = 0L,
                        audioTrimEndMs = min(dur, WhatsAppConstraints.MAX_SOUND_DURATION_MS),
                        audioPeaks = peaks,
                        statusMessage = null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(statusMessage = "Failed to import audio: ${t.localizedMessage ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    fun startVoiceRecording() {
        audioPlayer.stop()
        when (
            val result = audioRecorder.startRecording(
                maxDurationMs = WhatsAppConstraints.MAX_SOUND_DURATION_MS
            ) { clip ->
                if (clip != null) {
                    applyRecordedClip(clip.file, clip.durationMs, clip.waveformPeaks)
                }
            }
        ) {
            app.slap.stickers.media.StartRecordingResult.Started -> Unit
            is app.slap.stickers.media.StartRecordingResult.Failed -> {
                _uiState.update { it.copy(statusMessage = result.reason) }
            }
        }
    }

    fun stopVoiceRecording() {
        val clip = audioRecorder.stopRecording() ?: return
        applyRecordedClip(clip.file, clip.durationMs, clip.waveformPeaks)
    }

    private fun applyRecordedClip(file: File, durationMs: Long, peaks: List<Float>) {
        val safeDur = durationMs.coerceIn(250L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        _uiState.update {
            it.copy(
                audioSourceFile = file,
                audioLabel = "Voice Recording",
                audioDurationMs = safeDur,
                audioTrimStartMs = 0L,
                audioTrimEndMs = safeDur,
                audioPeaks = peaks,
                statusMessage = null
            )
        }
    }

    fun updateAudioTrim(startMs: Long, endMs: Long) {
        val maxDur = _uiState.value.audioDurationMs.coerceAtLeast(100L)
        val safeStart = startMs.coerceIn(0L, maxDur)
        val safeEnd = endMs.coerceIn(safeStart, maxDur)
        _uiState.update {
            it.copy(
                audioTrimStartMs = safeStart,
                audioTrimEndMs = safeEnd
            )
        }
    }

    fun toggleAudioPreview() {
        val state = _uiState.value
        val file = state.audioSourceFile ?: return
        audioPlayer.playFile(
            key = "static_sound_preview",
            file = file,
            startMs = state.audioTrimStartMs,
            endMs = state.audioTrimEndMs.takeIf { it > state.audioTrimStartMs }
        )
    }

    fun clearAudio() {
        audioPlayer.stop()
        _uiState.update {
            it.copy(
                audioSourceFile = null,
                audioLabel = null,
                audioDurationMs = 0L,
                audioTrimStartMs = 0L,
                audioTrimEndMs = 0L,
                audioPeaks = emptyList()
            )
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun schedulePreviewRender() {
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            try {
                val s = _uiState.value
                val source = s.sourceBitmap ?: return@launch
                val allStrokes = if (s.activeStroke != null) s.brushStrokes + s.activeStroke else s.brushStrokes
                val bitmap = withContext(Dispatchers.Default) {
                    StickerCanvasRenderer.renderStaticSticker(
                        source = source,
                        cutoutMask = if (s.isCutoutEnabled) s.cutoutMask else null,
                        brushStrokes = allStrokes,
                        outlineWidthPx = s.outlineWidthPx,
                        outlineColorArgb = s.outlineColorArgb,
                        textOverlays = s.textOverlays,
                        outputSize = WhatsAppConstraints.STICKER_DIMENSION_PX
                    )
                }
                _uiState.update { it.copy(renderedPreview = bitmap) }
            } catch (t: Throwable) {
                _uiState.update { it.copy(statusMessage = "Preview render failed: ${t.localizedMessage}") }
            }
        }
    }

    fun saveSticker(onSaved: () -> Unit) {
        val state = _uiState.value
        val source = state.sourceBitmap
        if (source == null || state.isSaving) return

        viewModelScope.launch {
            audioPlayer.stop()
            _uiState.update { it.copy(isSaving = true, statusMessage = null) }
            try {
                val finalBitmap = withContext(Dispatchers.Default) {
                    StickerCanvasRenderer.renderStaticSticker(
                        source = source,
                        cutoutMask = if (state.isCutoutEnabled) state.cutoutMask else null,
                        brushStrokes = state.brushStrokes,
                        outlineWidthPx = state.outlineWidthPx,
                        outlineColorArgb = state.outlineColorArgb,
                        textOverlays = state.textOverlays,
                        outputSize = WhatsAppConstraints.STICKER_DIMENSION_PX
                    )
                }

                val workDir = MediaEncoder.workDir(getApplication())
                val tempWebp = File(workDir, "static_${System.currentTimeMillis()}.webp")
                MediaEncoder.encodeStaticStickerWebp(finalBitmap, tempWebp)
                finalBitmap.recycle()

                var opusFile: File? = null
                var opusDurationMs = 0L
                val rawAudio = state.audioSourceFile
                if (rawAudio != null && rawAudio.exists()) {
                    val tempOpus = File(workDir, "sound_${System.currentTimeMillis()}.opus")
                    val clipDur = (state.audioTrimEndMs - state.audioTrimStartMs)
                        .takeIf { it > 200L }
                        ?: state.audioDurationMs.coerceIn(300L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                    val encodedSound = MediaEncoder.encodeSoundToOpus(
                        inputFile = rawAudio,
                        outputFile = tempOpus,
                        startMs = state.audioTrimStartMs,
                        durationMs = clipDur
                    )
                    opusFile = encodedSound.outputFile
                    opusDurationMs = encodedSound.durationMs
                }

                repository.saveSticker(
                    packId = state.packId,
                    stickerId = state.editingStickerId,
                    webpFile = tempWebp,
                    soundOpusFile = opusFile,
                    soundDurationMs = opusDurationMs
                )

                tempWebp.delete()
                opusFile?.delete()

                _uiState.update { it.copy(isSaving = false) }
                onSaved()
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        statusMessage = t.localizedMessage ?: "Failed to save sticker (${t.javaClass.simpleName})."
                    )
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
        audioRecorder.release()
    }
}
