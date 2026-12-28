package app.slap.stickers.ui.studio

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.media.AudioRecorderController
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.StartRecordingResult
import app.slap.stickers.media.StickerCanvasRenderer
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AnimatedSoundMode
import app.slap.stickers.model.CanvasBackgroundMode
import app.slap.stickers.model.FrameFitMode
import app.slap.stickers.model.TextOverlayState
import app.slap.stickers.model.TextOverlayStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.min

enum class AnimatedStudioTab(val label: String) {
    TRIM("Trim"),
    FRAME("Frame"),
    TEXT("Text"),
    SOUND("Sound")
}

data class AnimatedStudioUiState(
    val packId: String = "",
    val editingStickerId: String? = null,
    val sourceFile: File? = null,
    val isGifSource: Boolean = false,
    val sourceHasAudio: Boolean = false,
    val sourceDurationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val firstFrameMs: Long = 0L,
    val filmstripFrames: List<Bitmap> = emptyList(),
    val scrubPreviewFrame: Bitmap? = null,
    val frameFitMode: FrameFitMode = FrameFitMode.SQUARE_CROP,
    val cornerRadiusPx: Int = 0,
    val textOverlays: List<TextOverlayState> = emptyList(),
    val selectedTextId: String? = null,
    val overlayPreviewBitmap: Bitmap? = null,
    val canvasBackground: CanvasBackgroundMode = CanvasBackgroundMode.WHATSAPP_DARK,
    val activeTab: AnimatedStudioTab = AnimatedStudioTab.TRIM,
    // 4-mode Sound Track Strip
    val soundMode: AnimatedSoundMode = AnimatedSoundMode.MUTE,
    val customAudioFile: File? = null,
    val customAudioLabel: String? = null,
    val customAudioDurationMs: Long = 0L,
    val customAudioTrimStartMs: Long = 0L,
    val customAudioTrimEndMs: Long = 0L,
    val customAudioPeaks: List<Float> = emptyList(),
    val isRecording: Boolean = false,
    val recordingElapsedMs: Long = 0L,
    val liveRecordingPeaks: List<Float> = emptyList(),
    val audioPlayback: AudioPlaybackState = AudioPlaybackState(),
    val isSyncedPreviewPlaying: Boolean = false,
    // Encoding progress & errors
    val isSaving: Boolean = false,
    val encodingStatus: String? = null,
    val statusMessage: String? = null
) {
    val trimmedDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceIn(0L, WhatsAppConstraints.MAX_ANIMATED_DURATION_MS)
}

class AnimatedStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as SlapApplication).packRepository
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)
    private val audioRecorder = AudioRecorderController(application, viewModelScope)

    private val _uiState = MutableStateFlow(AnimatedStudioUiState())
    val uiState: StateFlow<AnimatedStudioUiState> = _uiState.asStateFlow()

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
        if (_uiState.value.packId == packId && _uiState.value.editingStickerId == stickerId && _uiState.value.sourceFile != null) {
            return
        }
        _uiState.update { it.copy(packId = packId, editingStickerId = stickerId) }

        if (stickerId != null) {
            val pack = repository.getPackById(packId)
            val existing = pack?.stickers?.firstOrNull { it.id == stickerId }
            if (existing != null) {
                viewModelScope.launch {
                    try {
                        val imgFile = repository.assetFile(packId, existing.imageFileName)
                        val soundFile = existing.soundFileName?.let { repository.assetFile(packId, it) }?.takeIf { it.exists() }
                        val peaks = if (soundFile != null) MediaEncoder.extractWaveformPeaks(getApplication(), soundFile) else emptyList()
                        val soundDur = existing.soundDurationMs.takeIf { it > 0L } ?: 3_000L
                        _uiState.update {
                            it.copy(
                                sourceFile = imgFile.takeIf { f -> f.exists() },
                                isGifSource = true,
                                sourceHasAudio = false,
                                sourceDurationMs = 5_000L,
                                trimStartMs = 0L,
                                trimEndMs = 5_000L,
                                firstFrameMs = 0L,
                                soundMode = if (soundFile != null) AnimatedSoundMode.IMPORT else AnimatedSoundMode.MUTE,
                                customAudioFile = soundFile,
                                customAudioLabel = if (soundFile != null) "Attached Opus" else null,
                                customAudioDurationMs = if (soundFile != null) soundDur else 0L,
                                customAudioTrimStartMs = 0L,
                                customAudioTrimEndMs = if (soundFile != null) soundDur else 0L,
                                customAudioPeaks = peaks
                            )
                        }
                    } catch (t: Throwable) {
                        _uiState.update { it.copy(statusMessage = "Could not open sticker: ${t.localizedMessage}") }
                    }
                }
            }
        }
    }

    fun loadMediaFromUri(uri: Uri) {
        viewModelScope.launch {
            stopSyncedPreview()
            _uiState.update { it.copy(encodingStatus = "Loading clip...", statusMessage = null) }
            try {
                val localFile = MediaEncoder.copyUriToTempFile(getApplication(), uri, "anim_src", "mp4")
                val info = MediaEncoder.probeMediaInfo(localFile)
                val safeDuration = info.durationMs.coerceAtLeast(100L)
                val clampedEnd = min(safeDuration, WhatsAppConstraints.DEFAULT_ANIMATED_WINDOW_MS)
                    .coerceIn(min(100L, safeDuration), safeDuration)

                val thumbs = if (!info.isGif) {
                    MediaEncoder.extractFilmstripThumbnails(localFile, safeDuration, count = 8)
                } else {
                    emptyList()
                }
                val firstFrameBitmap = if (!info.isGif) {
                    MediaEncoder.extractSingleFrame(localFile, 0L)
                } else {
                    null
                }

                _uiState.update {
                    it.copy(
                        sourceFile = localFile,
                        isGifSource = info.isGif,
                        sourceHasAudio = info.hasAudio,
                        sourceDurationMs = safeDuration,
                        trimStartMs = 0L,
                        trimEndMs = clampedEnd,
                        firstFrameMs = 0L,
                        filmstripFrames = thumbs,
                        scrubPreviewFrame = firstFrameBitmap,
                        soundMode = if (info.hasAudio) AnimatedSoundMode.ORIGINAL else AnimatedSoundMode.MUTE,
                        encodingStatus = null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        encodingStatus = null,
                        statusMessage = "Could not load video/GIF: ${t.localizedMessage ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun cycleCanvasBackground() {
        _uiState.update { it.copy(canvasBackground = it.canvasBackground.next()) }
    }

    fun selectTab(tab: AnimatedStudioTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val state = _uiState.value
        val maxDur = state.sourceDurationMs.coerceAtLeast(100L)
        val minSpan = min(300L, maxDur)
        val maxStart = (maxDur - minSpan).coerceAtLeast(0L)
        val safeStart = startMs.coerceIn(0L, maxStart)
        val minEnd = min(maxDur, safeStart + minSpan)
        val maxEnd = min(maxDur, safeStart + WhatsAppConstraints.MAX_ANIMATED_DURATION_MS).coerceAtLeast(minEnd)
        val safeEnd = endMs.coerceIn(minEnd, maxEnd)
        val clampedFirstFrame = state.firstFrameMs.coerceIn(safeStart, safeEnd)
        _uiState.update {
            it.copy(
                trimStartMs = safeStart,
                trimEndMs = safeEnd,
                firstFrameMs = clampedFirstFrame
            )
        }
    }

    fun setFirstFrameMs(timeMs: Long) {
        val state = _uiState.value
        val start = state.trimStartMs.coerceAtLeast(0L)
        val end = state.trimEndMs.coerceAtLeast(start)
        val clamped = timeMs.coerceIn(start, end)
        _uiState.update { it.copy(firstFrameMs = clamped) }
        val file = state.sourceFile
        if (file != null && !state.isGifSource) {
            viewModelScope.launch {
                val frame = MediaEncoder.extractSingleFrame(file, clamped)
                if (frame != null) {
                    _uiState.update { it.copy(scrubPreviewFrame = frame) }
                }
            }
        }
    }

    fun setFrameFitMode(mode: FrameFitMode) {
        _uiState.update { it.copy(frameFitMode = mode) }
    }

    fun setCornerRadiusPx(radius: Int) {
        _uiState.update { it.copy(cornerRadiusPx = radius.coerceIn(0, 128)) }
    }

    fun addOrUpdateTextOverlay(text: String, style: TextOverlayStyle, textColorArgb: Int, strokeColorArgb: Int) {
        val current = _uiState.value
        val clean = text.trim()
        val existingId = current.selectedTextId

        if (clean.isEmpty()) {
            if (existingId != null) removeSelectedTextOverlay()
            return
        }

        val updatedList = if (existingId != null && current.textOverlays.any { it.id == existingId }) {
            current.textOverlays.map {
                if (it.id == existingId) {
                    it.copy(text = clean, style = style, textColorArgb = textColorArgb, strokeColorArgb = strokeColorArgb)
                } else it
            }
        } else {
            val newId = UUID.randomUUID().toString().take(8)
            current.textOverlays + TextOverlayState(
                id = newId,
                text = clean,
                style = style,
                textColorArgb = textColorArgb,
                strokeColorArgb = strokeColorArgb
            )
        }

        val newSelectedId = updatedList.lastOrNull()?.id
        val overlayBitmap = StickerCanvasRenderer.renderTextOverlayOnlyBitmap(updatedList)
        _uiState.update {
            it.copy(
                textOverlays = updatedList,
                selectedTextId = newSelectedId,
                overlayPreviewBitmap = overlayBitmap
            )
        }
    }

    fun transformSelectedText(panXFraction: Float, panYFraction: Float, zoomChange: Float, rotationDelta: Float) {
        val current = _uiState.value
        val targetId = current.selectedTextId ?: current.textOverlays.lastOrNull()?.id ?: return
        val updated = current.textOverlays.map { item ->
            if (item.id == targetId) {
                item.copy(
                    offsetXFraction = (item.offsetXFraction + panXFraction).coerceIn(-0.45f, 0.45f),
                    offsetYFraction = (item.offsetYFraction + panYFraction).coerceIn(-0.45f, 0.45f),
                    scale = (item.scale * zoomChange).coerceIn(0.45f, 2.8f),
                    rotationDegrees = item.rotationDegrees + rotationDelta
                )
            } else item
        }
        val overlayBitmap = StickerCanvasRenderer.renderTextOverlayOnlyBitmap(updated)
        _uiState.update {
            it.copy(
                selectedTextId = targetId,
                textOverlays = updated,
                overlayPreviewBitmap = overlayBitmap
            )
        }
    }

    fun removeSelectedTextOverlay() {
        val current = _uiState.value
        val targetId = current.selectedTextId ?: current.textOverlays.lastOrNull()?.id ?: return
        val remaining = current.textOverlays.filterNot { it.id == targetId }
        val overlayBitmap = if (remaining.isEmpty()) null else StickerCanvasRenderer.renderTextOverlayOnlyBitmap(remaining)
        _uiState.update {
            it.copy(
                textOverlays = remaining,
                selectedTextId = remaining.lastOrNull()?.id,
                overlayPreviewBitmap = overlayBitmap
            )
        }
    }

    // --- 4-Mode Sound Track Strip ---

    fun selectSoundMode(mode: AnimatedSoundMode) {
        stopSyncedPreview()
        if (mode == AnimatedSoundMode.ORIGINAL && !_uiState.value.sourceHasAudio) {
            _uiState.update { it.copy(statusMessage = "This clip has no original audio track.") }
            return
        }
        _uiState.update { it.copy(soundMode = mode) }
    }

    fun importCustomAudio(uri: Uri) {
        viewModelScope.launch {
            stopSyncedPreview()
            try {
                val localFile = MediaEncoder.copyUriToTempFile(getApplication(), uri, "anim_aud", "m4a")
                val info = MediaEncoder.probeMediaInfo(localFile)
                val peaks = MediaEncoder.extractWaveformPeaks(getApplication(), localFile)
                val clipTarget = _uiState.value.trimmedDurationMs.coerceIn(500L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                val dur = info.durationMs.coerceAtLeast(300L)
                _uiState.update {
                    it.copy(
                        soundMode = AnimatedSoundMode.IMPORT,
                        customAudioFile = localFile,
                        customAudioLabel = "Imported Sound",
                        customAudioDurationMs = dur,
                        customAudioTrimStartMs = 0L,
                        customAudioTrimEndMs = min(dur, clipTarget),
                        customAudioPeaks = peaks,
                        statusMessage = null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(statusMessage = "Failed to import sound: ${t.localizedMessage ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    fun startVoiceRecording() {
        stopSyncedPreview()
        val maxCap = _uiState.value.trimmedDurationMs.coerceIn(1_000L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        when (
            val result = audioRecorder.startRecording(maxDurationMs = maxCap) { clip ->
                if (clip != null) {
                    applyVoiceClip(clip.file, clip.durationMs, clip.waveformPeaks)
                }
            }
        ) {
            StartRecordingResult.Started -> {
                _uiState.update { it.copy(soundMode = AnimatedSoundMode.RECORD) }
            }
            is StartRecordingResult.Failed -> {
                _uiState.update { it.copy(statusMessage = result.reason) }
            }
        }
    }

    fun stopVoiceRecording() {
        val clip = audioRecorder.stopRecording() ?: return
        applyVoiceClip(clip.file, clip.durationMs, clip.waveformPeaks)
    }

    private fun applyVoiceClip(file: File, durationMs: Long, peaks: List<Float>) {
        val safeDur = durationMs.coerceIn(250L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        _uiState.update {
            it.copy(
                soundMode = AnimatedSoundMode.RECORD,
                customAudioFile = file,
                customAudioLabel = "Voice Overlay",
                customAudioDurationMs = safeDur,
                customAudioTrimStartMs = 0L,
                customAudioTrimEndMs = safeDur,
                customAudioPeaks = peaks,
                statusMessage = null
            )
        }
    }

    fun updateCustomAudioTrim(startMs: Long, endMs: Long) {
        val maxDur = _uiState.value.customAudioDurationMs.coerceAtLeast(100L)
        val safeStart = startMs.coerceIn(0L, maxDur)
        val safeEnd = endMs.coerceIn(safeStart, maxDur)
        _uiState.update {
            it.copy(customAudioTrimStartMs = safeStart, customAudioTrimEndMs = safeEnd)
        }
    }

    fun clearCustomAudio() {
        audioPlayer.stop()
        _uiState.update {
            it.copy(
                customAudioFile = null,
                customAudioLabel = null,
                customAudioDurationMs = 0L,
                customAudioTrimStartMs = 0L,
                customAudioTrimEndMs = 0L,
                customAudioPeaks = emptyList(),
                soundMode = if (it.sourceHasAudio) AnimatedSoundMode.ORIGINAL else AnimatedSoundMode.MUTE
            )
        }
    }

    fun toggleCustomAudioPreview() {
        val s = _uiState.value
        val file = s.customAudioFile ?: return
        audioPlayer.playFile(
            key = "anim_custom_audio",
            file = file,
            startMs = s.customAudioTrimStartMs,
            endMs = s.customAudioTrimEndMs.takeIf { it > s.customAudioTrimStartMs }
        )
    }

    fun toggleSyncedPreview() {
        val s = _uiState.value
        if (s.sourceFile == null) return
        val next = !s.isSyncedPreviewPlaying
        _uiState.update { it.copy(isSyncedPreviewPlaying = next) }
        if (next) {
            if ((s.soundMode == AnimatedSoundMode.RECORD || s.soundMode == AnimatedSoundMode.IMPORT) &&
                s.customAudioFile != null
            ) {
                audioPlayer.playFile(
                    key = "synced_overlay_audio",
                    file = s.customAudioFile,
                    startMs = s.customAudioTrimStartMs,
                    endMs = s.customAudioTrimEndMs.takeIf { it > s.customAudioTrimStartMs }
                )
            } else {
                audioPlayer.stop()
            }
        } else {
            audioPlayer.stop()
        }
    }

    fun stopSyncedPreview() {
        audioPlayer.stop()
        _uiState.update { it.copy(isSyncedPreviewPlaying = false) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun saveAnimatedSticker(onSaved: () -> Unit) {
        val state = _uiState.value
        val source = state.sourceFile
        if (source == null || state.isSaving) return

        viewModelScope.launch {
            stopSyncedPreview()
            _uiState.update { it.copy(isSaving = true, encodingStatus = "Preparing...", statusMessage = null) }
            val workDir = MediaEncoder.workDir(getApplication())
            var overlayPng: File? = null
            var tempWebp: File? = null
            var tempOpus: File? = null

            try {
                if (state.textOverlays.isNotEmpty()) {
                    overlayPng = File(workDir, "txt_ov_${System.currentTimeMillis()}.png")
                    withContext(Dispatchers.Default) {
                        val bmp = StickerCanvasRenderer.renderTextOverlayOnlyBitmap(state.textOverlays)
                        FileOutputStream(overlayPng).use { fos ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                        }
                        bmp.recycle()
                    }
                }

                tempWebp = File(workDir, "anim_${System.currentTimeMillis()}.webp")
                val webpResult = MediaEncoder.encodeAnimatedStickerWebp(
                    inputFile = source,
                    outputFile = tempWebp,
                    startMs = state.trimStartMs,
                    endMs = state.trimEndMs,
                    firstFrameMs = state.firstFrameMs,
                    squareCrop = state.frameFitMode == FrameFitMode.SQUARE_CROP,
                    cornerRadiusPx = state.cornerRadiusPx,
                    overlayPngFile = overlayPng,
                    onTierAttempt = { tier ->
                        _uiState.update {
                            it.copy(encodingStatus = "Encoding ${tier.fps} fps · q${tier.quality}...")
                        }
                    }
                )

                var opusDurationMs = 0L
                val soundCandidate: Triple<File, Long, Long>? = when (state.soundMode) {
                    AnimatedSoundMode.ORIGINAL -> if (state.sourceHasAudio) {
                        Triple(source, state.trimStartMs, state.trimmedDurationMs)
                    } else null
                    AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                        val f = state.customAudioFile
                        if (f != null && f.exists()) {
                            val dur = (state.customAudioTrimEndMs - state.customAudioTrimStartMs)
                                .takeIf { it > 200L } ?: state.trimmedDurationMs
                            Triple(f, state.customAudioTrimStartMs, min(dur, WhatsAppConstraints.MAX_SOUND_DURATION_MS))
                        } else null
                    }
                    AnimatedSoundMode.MUTE -> null
                }

                if (soundCandidate != null) {
                    _uiState.update { it.copy(encodingStatus = "Mastering Opus sound...") }
                    tempOpus = File(workDir, "anim_snd_${System.currentTimeMillis()}.opus")
                    val opusResult = MediaEncoder.encodeSoundToOpus(
                        inputFile = soundCandidate.first,
                        outputFile = tempOpus,
                        startMs = soundCandidate.second,
                        durationMs = soundCandidate.third
                    )
                    opusDurationMs = opusResult.durationMs
                }

                repository.saveSticker(
                    packId = state.packId,
                    stickerId = state.editingStickerId,
                    webpFile = webpResult.outputFile,
                    soundOpusFile = tempOpus,
                    soundDurationMs = opusDurationMs
                )

                _uiState.update { it.copy(isSaving = false, encodingStatus = null) }
                onSaved()
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        encodingStatus = null,
                        statusMessage = t.localizedMessage ?: "Failed to encode animated sticker (${t.javaClass.simpleName})."
                    )
                }
            } finally {
                overlayPng?.delete()
                tempWebp?.delete()
                tempOpus?.delete()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
        audioRecorder.release()
    }
}
