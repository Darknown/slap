package app.slap.stickers.ui.studio

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.media.AudioRecorderController
import app.slap.stickers.media.BitmapDecodeUtils
import app.slap.stickers.media.BrushStroke
import app.slap.stickers.media.CutoutResult
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.StartRecordingResult
import app.slap.stickers.media.StickerCanvasRenderer
import app.slap.stickers.media.SubjectCutoutEngine
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CanvasBackgroundMode
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.model.TextOverlayState
import app.slap.stickers.model.TextOverlayStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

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
    val cutoutMode: CutoutMode = CutoutMode.ORIGINAL,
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
    val emojis: List<String> = listOf("🔥"),
    val canvasBackground: CanvasBackgroundMode = CanvasBackgroundMode.WHATSAPP_DARK,
    val activeTab: StaticStudioTab = StaticStudioTab.CUTOUT,
    val renderedPreview: Bitmap? = null,
    // Sound state + eager Opus mastering
    val audioSourceFile: File? = null,
    val audioLabel: String? = null,
    val audioDurationMs: Long = 0L,
    val audioTrimStartMs: Long = 0L,
    val audioTrimEndMs: Long = 0L,
    val audioPeaks: List<Float> = emptyList(),
    val audioFx: AudioFxPreset = AudioFxPreset.NORMAL,
    val masteredOpusFile: File? = null,
    val masteredOpusSizeBytes: Long = 0L,
    val masteredOpusDurationMs: Long = 0L,
    val isMasteringAudio: Boolean = false,
    val audioModified: Boolean = false,
    val isRecording: Boolean = false,
    val recordingElapsedMs: Long = 0L,
    val liveRecordingPeaks: List<Float> = emptyList(),
    val audioPlayback: AudioPlaybackState = AudioPlaybackState(),
    // Saving & messaging
    val hasUnsavedChanges: Boolean = false,
    val isSaving: Boolean = false,
    val statusMessage: String? = null
)

class StaticStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SlapApplication
    private val repository = app.packRepository
    private val userPreferences = app.userPreferences
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)
    private val audioRecorder = AudioRecorderController(application, viewModelScope)

    private val _uiState = MutableStateFlow(
        StaticStudioUiState(
            canvasBackground = userPreferences.getCanvasBackgroundMode(),
            outlineWidthPx = userPreferences.getStaticOutlineWidthPx(),
            outlineColorArgb = userPreferences.getStaticOutlineColorArgb()
        )
    )
    val uiState: StateFlow<StaticStudioUiState> = _uiState.asStateFlow()

    private var renderJob: Job? = null
    private var cutoutJob: Job? = null
    private var masterAudioJob: Job? = null
    private var existingPersistedAudioFile: File? = null
    private var lastInitialMediaPath: String? = null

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
        viewModelScope.launch {
            audioRecorder.lastStopTooShort.collect { tooShort ->
                if (tooShort) {
                    _uiState.update {
                        it.copy(statusMessage = "Recording too short. Tap Record, speak, then tap Stop.")
                    }
                    audioRecorder.clearLastStopError()
                }
            }
        }
        viewModelScope.launch {
            audioRecorder.lastStopError.collect { err ->
                if (!err.isNullOrBlank()) {
                    _uiState.update { it.copy(statusMessage = err) }
                    audioRecorder.clearLastStopError()
                }
            }
        }
    }

    fun initialize(packId: String, stickerId: String?, initialMediaPath: String? = null) {
        val sameTarget = _uiState.value.packId == packId &&
            _uiState.value.editingStickerId == stickerId &&
            lastInitialMediaPath == initialMediaPath &&
            _uiState.value.sourceBitmap != null
        if (sameTarget) {
            return
        }
        _uiState.update {
            it.copy(
                packId = packId,
                editingStickerId = stickerId,
                canvasBackground = userPreferences.getCanvasBackgroundMode(),
                hasUnsavedChanges = false
            )
        }

        if (stickerId == null && !initialMediaPath.isNullOrBlank()) {
            lastInitialMediaPath = initialMediaPath
            val file = File(initialMediaPath)
            if (file.exists() && file.isFile) {
                loadImageFromFile(file, markDirty = false)
            } else {
                _uiState.update { it.copy(statusMessage = "Shared photo could not be found.") }
            }
            return
        }

        if (stickerId != null) {
            val pack = repository.getPackById(packId)
            val existing = pack?.stickers?.firstOrNull { it.id == stickerId }
            if (existing != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val draft = existing.staticDraft
                        val draftSourceFile = draft?.sourceImageFileName
                            ?.let { repository.draftFile(packId, it) }
                            ?.takeIf { it.exists() }
                        val draftMaskFile = draft?.cutoutMaskFileName
                            ?.let { repository.draftFile(packId, it) }
                            ?.takeIf { it.exists() }
                        val imgFile = repository.assetFile(packId, existing.imageFileName)

                        val decodedSource = when {
                            draftSourceFile != null -> BitmapFactory.decodeFile(draftSourceFile.absolutePath)
                            imgFile.exists() -> BitmapFactory.decodeFile(imgFile.absolutePath)
                            else -> null
                        }
                        val decodedMask = draftMaskFile?.let { BitmapFactory.decodeFile(it.absolutePath) }

                        val soundFile = existing.soundFileName
                            ?.let { repository.assetFile(packId, it) }
                            ?.takeIf { it.exists() }
                        existingPersistedAudioFile = soundFile

                        val peaks = if (soundFile != null) {
                            MediaEncoder.extractWaveformPeaks(getApplication(), soundFile)
                        } else emptyList()

                        val soundDur = if (soundFile != null) {
                            existing.soundDurationMs.takeIf { it > 0L }
                                ?: MediaEncoder.probeMediaInfo(soundFile).durationMs
                                    .coerceIn(300L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                        } else 0L

                        val soundSize = if (soundFile != null) {
                            existing.soundSizeBytes.takeIf { it > 0L } ?: soundFile.length()
                        } else 0L

                        val restoredEmojis = existing.emojis.filter { it.isNotBlank() }.take(3).ifEmpty { listOf("🔥") }

                        val restoredCutoutMode = if (draft != null && draftSourceFile != null) {
                            if (draft.cutoutMode == CutoutMode.SMART_AI && decodedMask == null) {
                                CutoutMode.ORIGINAL
                            } else {
                                draft.cutoutMode
                            }
                        } else {
                            CutoutMode.ORIGINAL
                        }

                        _uiState.update {
                            it.copy(
                                sourceBitmap = decodedSource,
                                cutoutMask = decodedMask,
                                cutoutMode = restoredCutoutMode,
                                outlineWidthPx = if (draft != null && draftSourceFile != null) draft.outlineWidthPx else 0f,
                                outlineColorArgb = draft?.outlineColorArgb ?: 0xFFFFFFFF.toInt(),
                                textOverlays = if (draft != null && draftSourceFile != null) draft.textOverlays else emptyList(),
                                selectedTextId = if (draft != null && draftSourceFile != null) draft.textOverlays.lastOrNull()?.id else null,
                                emojis = restoredEmojis,
                                audioSourceFile = soundFile,
                                audioLabel = if (soundFile != null) "Attached Sound" else null,
                                audioDurationMs = soundDur,
                                audioTrimStartMs = 0L,
                                audioTrimEndMs = soundDur,
                                audioPeaks = peaks,
                                audioFx = existing.audioFx,
                                masteredOpusFile = soundFile,
                                masteredOpusSizeBytes = soundSize,
                                masteredOpusDurationMs = soundDur,
                                isMasteringAudio = false,
                                audioModified = false,
                                hasUnsavedChanges = false
                            )
                        }
                        schedulePreviewRender(debounceMs = 0L)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        _uiState.update { it.copy(statusMessage = "Could not open sticker: ${t.localizedMessage}") }
                    }
                }
            }
        }
    }

    fun loadImageFromUri(uri: Uri) {
        cutoutJob?.cancel()
        cutoutJob = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val decoded = BitmapDecodeUtils.decodeSampledOrientedBitmap(getApplication(), uri, maxDim = 1024)
                if (decoded == null) {
                    _uiState.update { it.copy(statusMessage = "Unable to decode selected image.") }
                    return@launch
                }
                applyDecodedSourceBitmap(decoded, markDirty = true)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(statusMessage = "Could not load photo: ${t.localizedMessage ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    fun loadImageFromFile(file: File, markDirty: Boolean = true) {
        cutoutJob?.cancel()
        cutoutJob = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val decoded = BitmapDecodeUtils.decodeSampledOrientedBitmap(file, maxDim = 1024)
                if (decoded == null) {
                    _uiState.update { it.copy(statusMessage = "Unable to decode shared image.") }
                    return@launch
                }
                applyDecodedSourceBitmap(decoded, markDirty = markDirty)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(statusMessage = "Could not load shared photo: ${t.localizedMessage ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    private fun applyDecodedSourceBitmap(decoded: Bitmap, markDirty: Boolean) {
        _uiState.update {
            it.copy(
                sourceBitmap = decoded,
                cutoutMask = null,
                cutoutMode = CutoutMode.ORIGINAL,
                isRunningCutout = false,
                brushStrokes = emptyList(),
                redoStrokes = emptyList(),
                activeStroke = null,
                outlineWidthPx = userPreferences.getStaticOutlineWidthPx(),
                outlineColorArgb = userPreferences.getStaticOutlineColorArgb(),
                hasUnsavedChanges = if (markDirty) true else it.hasUnsavedChanges,
                statusMessage = null
            )
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun cycleCanvasBackground() {
        val next = _uiState.value.canvasBackground.next()
        userPreferences.setCanvasBackgroundMode(next)
        _uiState.update { it.copy(canvasBackground = next) }
    }

    fun selectTab(tab: StaticStudioTab) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                brushTool = if (tab != StaticStudioTab.CUTOUT) StaticBrushTool.NONE else it.brushTool
            )
        }
    }

    fun setEmojis(emojis: List<String>) {
        val clean = emojis.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3).ifEmpty { listOf("🔥") }
        if (clean == _uiState.value.emojis) return
        _uiState.update { it.copy(emojis = clean, hasUnsavedChanges = true) }
    }

    fun selectCutoutMode(mode: CutoutMode) {
        val current = _uiState.value
        val source = current.sourceBitmap ?: return

        if (mode != CutoutMode.SMART_AI) {
            cutoutJob?.cancel()
            cutoutJob = null
            if (current.cutoutMode == mode && !current.isRunningCutout) return
            _uiState.update { it.copy(cutoutMode = mode, isRunningCutout = false, hasUnsavedChanges = true) }
            schedulePreviewRender(debounceMs = 0L)
            return
        }

        if (current.cutoutMode == CutoutMode.SMART_AI && current.cutoutMask != null) {
            return
        }

        if (current.cutoutMask != null) {
            _uiState.update { it.copy(cutoutMode = CutoutMode.SMART_AI, hasUnsavedChanges = true) }
            schedulePreviewRender(debounceMs = 0L)
            return
        }

        if (current.isRunningCutout) return

        cutoutJob?.cancel()
        cutoutJob = viewModelScope.launch {
            _uiState.update { it.copy(isRunningCutout = true, statusMessage = null) }
            try {
                when (val result = SubjectCutoutEngine.extractForegroundMask(source)) {
                    is CutoutResult.Success -> {
                        _uiState.update {
                            it.copy(
                                cutoutMask = result.alphaMask,
                                cutoutMode = CutoutMode.SMART_AI,
                                isRunningCutout = false,
                                hasUnsavedChanges = true
                            )
                        }
                        schedulePreviewRender(debounceMs = 0L)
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
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isRunningCutout = false,
                        statusMessage = t.localizedMessage ?: "Smart Cutout failed."
                    )
                }
            }
        }
    }

    fun setBrushTool(tool: StaticBrushTool) {
        if (_uiState.value.sourceBitmap == null) return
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
        schedulePreviewRender(debounceMs = 0L)
    }

    fun appendBrushPoint(normX: Float, normY: Float) {
        val current = _uiState.value.activeStroke ?: return
        val updated = current.copy(points = current.points + (normX.coerceIn(0f, 1f) to normY.coerceIn(0f, 1f)))
        _uiState.update { it.copy(activeStroke = updated) }
        schedulePreviewRender(debounceMs = 50L)
    }

    fun commitBrushStroke() {
        val current = _uiState.value.activeStroke ?: return
        _uiState.update {
            it.copy(
                brushStrokes = it.brushStrokes + current,
                redoStrokes = emptyList(),
                activeStroke = null,
                hasUnsavedChanges = true
            )
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun undoStroke() {
        val strokes = _uiState.value.brushStrokes
        if (strokes.isEmpty()) return
        _uiState.update {
            it.copy(
                brushStrokes = strokes.dropLast(1),
                redoStrokes = it.redoStrokes + strokes.last(),
                hasUnsavedChanges = true
            )
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun redoStroke() {
        val redo = _uiState.value.redoStrokes
        if (redo.isEmpty()) return
        _uiState.update {
            it.copy(
                brushStrokes = it.brushStrokes + redo.last(),
                redoStrokes = redo.dropLast(1),
                hasUnsavedChanges = true
            )
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun setOutlineWidth(widthPx: Float) {
        val clamped = widthPx.coerceIn(0f, 24f)
        if (clamped == _uiState.value.outlineWidthPx) return
        userPreferences.setStaticOutlineWidthPx(clamped)
        _uiState.update { it.copy(outlineWidthPx = clamped, hasUnsavedChanges = true) }
        schedulePreviewRender(debounceMs = 50L)
    }

    fun setOutlineColor(argb: Int) {
        if (argb == _uiState.value.outlineColorArgb) return
        userPreferences.setStaticOutlineColorArgb(argb)
        _uiState.update { it.copy(outlineColorArgb = argb, hasUnsavedChanges = true) }
        schedulePreviewRender(debounceMs = 0L)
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
                    },
                    hasUnsavedChanges = true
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
                    selectedTextId = newId,
                    hasUnsavedChanges = true
                )
            }
        }
        schedulePreviewRender(debounceMs = 50L)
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
                },
                hasUnsavedChanges = true
            )
        }
        schedulePreviewRender(debounceMs = 50L)
    }

    fun setSelectedTextTransform(
        offsetXFraction: Float,
        offsetYFraction: Float,
        zoomChange: Float,
        rotationDelta: Float
    ) {
        val targetId = _uiState.value.selectedTextId ?: _uiState.value.textOverlays.lastOrNull()?.id ?: return
        val clampedX = offsetXFraction.coerceIn(-0.45f, 0.45f)
        val clampedY = offsetYFraction.coerceIn(-0.45f, 0.45f)
        _uiState.update { state ->
            state.copy(
                selectedTextId = targetId,
                textOverlays = state.textOverlays.map { item ->
                    if (item.id == targetId) {
                        item.copy(
                            offsetXFraction = clampedX,
                            offsetYFraction = clampedY,
                            scale = (item.scale * zoomChange).coerceIn(0.45f, 2.8f),
                            rotationDegrees = item.rotationDegrees + rotationDelta
                        )
                    } else item
                },
                hasUnsavedChanges = true
            )
        }
        schedulePreviewRender(debounceMs = 50L)
    }

    fun removeSelectedTextOverlay() {
        val targetId = _uiState.value.selectedTextId ?: _uiState.value.textOverlays.lastOrNull()?.id ?: return
        _uiState.update { state ->
            val remaining = state.textOverlays.filterNot { it.id == targetId }
            state.copy(
                textOverlays = remaining,
                selectedTextId = remaining.lastOrNull()?.id,
                hasUnsavedChanges = true
            )
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    // --- Sound Strip Controls + Eager Opus Mastering ---

    fun importAudioFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                audioPlayer.stop()
                val label = resolveAudioDisplayName(uri)
                val localFile = MediaEncoder.copyUriToTempFile(getApplication(), uri, "imp_audio", "m4a")
                val info = MediaEncoder.probeMediaInfo(localFile)
                if (!info.hasAudio || info.durationMs <= 0L) {
                    localFile.delete()
                    _uiState.update {
                        it.copy(statusMessage = "Selected file has no valid audio track.")
                    }
                    return@launch
                }
                val peaks = MediaEncoder.extractWaveformPeaks(getApplication(), localFile)
                val dur = info.durationMs.coerceAtLeast(300L)
                val (startMs, endMs) = WhatsAppConstraints.clampAudioTrimWindow(
                    startMs = 0L,
                    endMs = dur,
                    totalDurationMs = dur,
                    maxWindowMs = WhatsAppConstraints.MAX_SOUND_DURATION_MS
                )
                _uiState.update {
                    it.copy(
                        audioSourceFile = localFile,
                        audioLabel = label,
                        audioDurationMs = dur,
                        audioTrimStartMs = startMs,
                        audioTrimEndMs = endMs,
                        audioPeaks = peaks,
                        audioModified = true,
                        hasUnsavedChanges = true,
                        statusMessage = null
                    )
                }
                scheduleAudioMaster(debounceMs = 0L)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(statusMessage = "Failed to import audio: ${t.localizedMessage ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    private fun resolveAudioDisplayName(uri: Uri): String {
        return try {
            val cursor = getApplication<Application>().contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )
            cursor?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val raw = c.getString(idx)?.trim()
                        if (!raw.isNullOrBlank()) {
                            return raw.take(24)
                        }
                    }
                }
            }
            "Imported Audio"
        } catch (_: Throwable) {
            "Imported Audio"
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
            StartRecordingResult.Started -> Unit
            is StartRecordingResult.Failed -> {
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
                audioLabel = "Voice Clip",
                audioDurationMs = safeDur,
                audioTrimStartMs = 0L,
                audioTrimEndMs = safeDur,
                audioPeaks = peaks,
                audioModified = true,
                hasUnsavedChanges = true,
                statusMessage = null
            )
        }
        scheduleAudioMaster(debounceMs = 0L)
    }

    fun updateAudioTrim(startMs: Long, endMs: Long) {
        val state = _uiState.value
        val maxDur = state.audioDurationMs.coerceAtLeast(100L)
        val (safeStart, safeEnd) = WhatsAppConstraints.clampAudioTrimWindow(
            startMs = startMs,
            endMs = endMs,
            totalDurationMs = maxDur,
            maxWindowMs = WhatsAppConstraints.MAX_SOUND_DURATION_MS
        )
        if (safeStart == state.audioTrimStartMs && safeEnd == state.audioTrimEndMs) return
        _uiState.update {
            it.copy(
                audioTrimStartMs = safeStart,
                audioTrimEndMs = safeEnd,
                audioModified = true,
                hasUnsavedChanges = true
            )
        }
        scheduleAudioMaster(debounceMs = 120L)
    }

    fun selectAudioFx(fx: AudioFxPreset) {
        val current = _uiState.value
        if (current.audioFx == fx) return
        _uiState.update { it.copy(audioFx = fx, audioModified = true, hasUnsavedChanges = true) }
        if (current.audioSourceFile != null) {
            scheduleAudioMaster(debounceMs = 0L)
        }
    }

    private fun scheduleAudioMaster(debounceMs: Long) {
        masterAudioJob?.cancel()
        val snapshot = _uiState.value
        val rawFile = snapshot.audioSourceFile ?: return
        if (!rawFile.exists()) return

        audioPlayer.stop()
        masterAudioJob = viewModelScope.launch {
            _uiState.update { it.copy(isMasteringAudio = true) }
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                val s = _uiState.value
                val src = s.audioSourceFile ?: return@launch
                if (!src.exists()) return@launch
                val clipDur = (s.audioTrimEndMs - s.audioTrimStartMs)
                    .coerceIn(250L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                val workDir = MediaEncoder.workDir(getApplication())
                val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
                val outOpus = File(workDir, "static_master_${System.currentTimeMillis()}_$nonce.opus")

                val result = MediaEncoder.encodeSoundToOpus(
                    inputFile = src,
                    outputFile = outOpus,
                    startMs = s.audioTrimStartMs,
                    durationMs = clipDur,
                    fxPreset = s.audioFx
                )

                val previousMaster = _uiState.value.masteredOpusFile
                _uiState.update {
                    it.copy(
                        masteredOpusFile = result.outputFile,
                        masteredOpusSizeBytes = result.sizeBytes,
                        masteredOpusDurationMs = result.durationMs,
                        isMasteringAudio = false
                    )
                }
                deleteTempMasterIfNotPersisted(previousMaster, keep = result.outputFile)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isMasteringAudio = false,
                        statusMessage = "Audio mastering failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    private fun deleteTempMasterIfNotPersisted(file: File?, keep: File? = null) {
        if (file == null || file == keep) return
        if (existingPersistedAudioFile != null && file.absolutePath == existingPersistedAudioFile?.absolutePath) return
        try {
            file.delete()
        } catch (_: Throwable) {
        }
    }

    fun toggleAudioPreview() {
        val state = _uiState.value
        val mastered = state.masteredOpusFile
        if (mastered != null && mastered.exists() && !state.isMasteringAudio) {
            audioPlayer.togglePlayPause(
                key = "static_sound_preview_${mastered.name}",
                file = mastered,
                startMs = 0L,
                endMs = null
            )
            return
        }
        val raw = state.audioSourceFile ?: return
        audioPlayer.togglePlayPause(
            key = "static_sound_preview_raw",
            file = raw,
            startMs = state.audioTrimStartMs,
            endMs = state.audioTrimEndMs.takeIf { it > state.audioTrimStartMs }
        )
    }

    fun stopAudioPreview() {
        audioPlayer.stop()
    }

    fun clearAudio() {
        val hadAudio = _uiState.value.audioSourceFile != null || _uiState.value.masteredOpusFile != null
        masterAudioJob?.cancel()
        masterAudioJob = null
        audioPlayer.stop()
        deleteTempMasterIfNotPersisted(_uiState.value.masteredOpusFile)
        _uiState.update {
            it.copy(
                audioSourceFile = null,
                audioLabel = null,
                audioDurationMs = 0L,
                audioTrimStartMs = 0L,
                audioTrimEndMs = 0L,
                audioPeaks = emptyList(),
                audioFx = AudioFxPreset.NORMAL,
                masteredOpusFile = null,
                masteredOpusSizeBytes = 0L,
                masteredOpusDurationMs = 0L,
                isMasteringAudio = false,
                audioModified = true,
                hasUnsavedChanges = if (hadAudio) true else it.hasUnsavedChanges
            )
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun schedulePreviewRender(debounceMs: Long = 50L) {
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                val s = _uiState.value
                val source = s.sourceBitmap ?: return@launch
                val allStrokes = if (s.activeStroke != null) s.brushStrokes + s.activeStroke else s.brushStrokes
                val bitmap = withContext(Dispatchers.Default) {
                    StickerCanvasRenderer.renderStaticSticker(
                        source = source,
                        cutoutMask = if (s.cutoutMode == CutoutMode.SMART_AI) s.cutoutMask else null,
                        brushStrokes = allStrokes,
                        outlineWidthPx = s.outlineWidthPx,
                        outlineColorArgb = s.outlineColorArgb,
                        textOverlays = s.textOverlays,
                        outputSize = WhatsAppConstraints.STICKER_DIMENSION_PX,
                        useCutout = s.cutoutMode != CutoutMode.ORIGINAL,
                        cutoutMode = s.cutoutMode
                    )
                }
                _uiState.update { it.copy(renderedPreview = bitmap) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Preview render failed: ${t.localizedMessage}") }
            }
        }
    }

    fun saveSticker(onSaved: () -> Unit) {
        val initial = _uiState.value
        val source = initial.sourceBitmap
        if (source == null || initial.isSaving) return

        viewModelScope.launch {
            if (_uiState.value.isRecording) {
                stopVoiceRecording()
            }
            audioPlayer.stop()
            _uiState.update { it.copy(isSaving = true, statusMessage = null) }

            val workDir = MediaEncoder.workDir(getApplication())
            val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
            val tempWebp = File(workDir, "static_${System.currentTimeMillis()}_$nonce.webp")
            var tempOpus: File? = null
            var tempDraftSrc: File? = null
            var tempDraftMask: File? = null

            try {
                // Wait for any in-flight eager audio mastering so we reuse the exact mastered .opus
                if (masterAudioJob?.isActive == true) {
                    masterAudioJob?.join()
                }
                val state = _uiState.value

                val finalBitmap = withContext(Dispatchers.Default) {
                    StickerCanvasRenderer.renderStaticSticker(
                        source = source,
                        cutoutMask = if (state.cutoutMode == CutoutMode.SMART_AI) state.cutoutMask else null,
                        brushStrokes = state.brushStrokes,
                        outlineWidthPx = state.outlineWidthPx,
                        outlineColorArgb = state.outlineColorArgb,
                        textOverlays = state.textOverlays,
                        outputSize = WhatsAppConstraints.STICKER_DIMENSION_PX,
                        useCutout = state.cutoutMode != CutoutMode.ORIGINAL,
                        cutoutMode = state.cutoutMode
                    )
                }

                try {
                    MediaEncoder.encodeStaticStickerWebp(finalBitmap, tempWebp)
                } finally {
                    finalBitmap.recycle()
                }

                var opusFileToSave: File? = null
                var opusDurationMs = 0L
                val rawAudio = state.audioSourceFile
                if (rawAudio != null && rawAudio.exists()) {
                    val existingMaster = state.masteredOpusFile
                    if (existingMaster != null && existingMaster.exists() && existingMaster.length() > 0L) {
                        opusFileToSave = existingMaster
                        opusDurationMs = state.masteredOpusDurationMs.takeIf { it > 0L }
                            ?: (state.audioTrimEndMs - state.audioTrimStartMs)
                                .coerceIn(250L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                    } else {
                        tempOpus = File(workDir, "sound_${System.currentTimeMillis()}_$nonce.opus")
                        val clipDur = (state.audioTrimEndMs - state.audioTrimStartMs)
                            .takeIf { it > 200L }
                            ?: state.audioDurationMs.coerceIn(300L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                        val encodedSound = MediaEncoder.encodeSoundToOpus(
                            inputFile = rawAudio,
                            outputFile = tempOpus,
                            startMs = state.audioTrimStartMs,
                            durationMs = clipDur,
                            fxPreset = state.audioFx
                        )
                        opusFileToSave = encodedSound.outputFile
                        opusDurationMs = encodedSound.durationMs
                    }
                }

                // Save non-destructive draft PNGs for clean future re-editing (private drafts/ dir, excluded from WhatsApp)
                tempDraftSrc = File(workDir, "draft_src_${System.currentTimeMillis()}_$nonce.png")
                MediaEncoder.saveBitmapAsPng(source, tempDraftSrc)
                val maskBmp = state.cutoutMask
                if (maskBmp != null) {
                    tempDraftMask = File(workDir, "draft_mask_${System.currentTimeMillis()}_$nonce.png")
                    MediaEncoder.saveBitmapAsPng(maskBmp, tempDraftMask)
                }

                val staticDraft = StaticEditDraft(
                    cutoutMode = state.cutoutMode,
                    outlineWidthPx = state.outlineWidthPx,
                    outlineColorArgb = state.outlineColorArgb,
                    textOverlays = state.textOverlays
                )

                repository.saveSticker(
                    packId = state.packId,
                    stickerId = state.editingStickerId,
                    webpFile = tempWebp,
                    soundOpusFile = opusFileToSave,
                    soundDurationMs = opusDurationMs,
                    emojis = state.emojis,
                    staticDraft = staticDraft,
                    draftSourcePng = tempDraftSrc,
                    draftMaskPng = tempDraftMask,
                    audioFx = state.audioFx
                )

                _uiState.update { it.copy(isSaving = false, hasUnsavedChanges = false) }
                onSaved()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        statusMessage = t.localizedMessage ?: "Failed to save sticker (${t.javaClass.simpleName})."
                    )
                }
            } finally {
                tempWebp.delete()
                tempOpus?.delete()
                tempDraftSrc?.delete()
                tempDraftMask?.delete()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        masterAudioJob?.cancel()
        cutoutJob?.cancel()
        renderJob?.cancel()
        deleteTempMasterIfNotPersisted(_uiState.value.masteredOpusFile)
        audioPlayer.release()
        audioRecorder.release()
    }
}
