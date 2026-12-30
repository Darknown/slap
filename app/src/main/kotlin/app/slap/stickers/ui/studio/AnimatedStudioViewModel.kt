package app.slap.stickers.ui.studio

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.media.AudioRecorderController
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.RecordedAudioClip
import app.slap.stickers.media.StartRecordingResult
import app.slap.stickers.media.StickerCanvasRenderer
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AnimatedSoundMode
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CanvasBackgroundMode
import app.slap.stickers.model.FrameFitMode
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PlaybackSpeed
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
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToLong

enum class AnimatedStudioTab(val label: String) {
    TRIM("Trim"),
    FRAME("Frame"),
    TEXT("Text"),
    SOUND("Sound")
}

internal interface VoiceRecorderGateway {
    fun hasMicPermission(): Boolean
    fun startRecording(
        maxDurationMs: Long,
        onAutoStopped: (RecordedAudioClip?) -> Unit
    ): StartRecordingResult
    fun stopRecording(): RecordedAudioClip?
}

private class DefaultVoiceRecorderGateway(
    private val controller: AudioRecorderController
) : VoiceRecorderGateway {
    override fun hasMicPermission(): Boolean = controller.hasMicPermission()
    override fun startRecording(
        maxDurationMs: Long,
        onAutoStopped: (RecordedAudioClip?) -> Unit
    ): StartRecordingResult = controller.startRecording(maxDurationMs, onAutoStopped)
    override fun stopRecording(): RecordedAudioClip? = controller.stopRecording()
}

data class AnimatedStudioUiState(
    val packId: String = "",
    val editingStickerId: String? = null,
    val sourceFile: File? = null,
    val isGifSource: Boolean = false,
    val isExistingAnimatedWebp: Boolean = false,
    val sourceHasAudio: Boolean = false,
    val sourceDurationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val firstFrameMs: Long = 0L,
    val playbackSpeed: PlaybackSpeed = PlaybackSpeed.NORMAL,
    val loopMode: LoopMode = LoopMode.NORMAL,
    val filmstripFrames: List<Bitmap> = emptyList(),
    val isLoadingFilmstrip: Boolean = false,
    val scrubPreviewFrame: Bitmap? = null,
    val frameFitMode: FrameFitMode = FrameFitMode.SQUARE_CROP,
    val cornerRadiusPx: Int = 0,
    val textOverlays: List<TextOverlayState> = emptyList(),
    val selectedTextId: String? = null,
    val overlayPreviewBitmap: Bitmap? = null,
    val emojis: List<String> = listOf("🔥"),
    val canvasBackground: CanvasBackgroundMode = CanvasBackgroundMode.WHATSAPP_DARK,
    val activeTab: AnimatedStudioTab = AnimatedStudioTab.TRIM,
    // 4-mode Sound Track Strip + Eager Opus Mastering
    val soundMode: AnimatedSoundMode = AnimatedSoundMode.MUTE,
    val customAudioFile: File? = null,
    val customAudioLabel: String? = null,
    val customAudioDurationMs: Long = 0L,
    val customAudioTrimStartMs: Long = 0L,
    val customAudioTrimEndMs: Long = 0L,
    val customAudioPeaks: List<Float> = emptyList(),
    val audioFx: AudioFxPreset = AudioFxPreset.NORMAL,
    val masteredOpusFile: File? = null,
    val masteredOpusSizeBytes: Long = 0L,
    val masteredOpusDurationMs: Long = 0L,
    val isMasteringAudio: Boolean = false,
    val audioModified: Boolean = false,
    val isRecording: Boolean = false,
    val recordingElapsedMs: Long = 0L,
    val liveRecordingPeaks: List<Float> = emptyList(),
    val voiceCountdownRemaining: Int? = null,
    val previewRestartToken: Int = 0,
    val recordingSyncedWithPreview: Boolean = false,
    val micLatencyTrimMs: Long = WhatsAppConstraints.DEFAULT_MIC_LATENCY_TRIM_MS,
    val audioPlayback: AudioPlaybackState = AudioPlaybackState(),
    val isSyncedPreviewPlaying: Boolean = false,
    // Encoding progress & errors
    val hasUnsavedChanges: Boolean = false,
    val isSaving: Boolean = false,
    val encodingStatus: String? = null,
    val statusMessage: String? = null
) {
    val isCountdownActive: Boolean
        get() = voiceCountdownRemaining != null

    val maxSourceSpanMs: Long
        get() = WhatsAppConstraints.maxAnimatedSourceSpanMs(playbackSpeed, loopMode)

    val trimmedDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceIn(0L, maxSourceSpanMs)

    val effectiveOutputDurationMs: Long
        get() {
            if (trimmedDurationMs <= 0L) return 0L
            return (WhatsAppConstraints.effectiveAnimatedOutputDurationSec(
                sourceSpanSec = trimmedDurationMs / 1000.0,
                speed = playbackSpeed,
                loopMode = loopMode
            ) * 1000.0).roundToLong().coerceIn(250L, WhatsAppConstraints.MAX_ANIMATED_DURATION_MS)
        }

    val voiceoverMaxDurationMs: Long
        get() = if (sourceFile != null && effectiveOutputDurationMs > 0L) {
            effectiveOutputDurationMs.coerceIn(
                WhatsAppConstraints.MIN_VOICEOVER_DURATION_MS,
                WhatsAppConstraints.MAX_SOUND_DURATION_MS
            )
        } else {
            WhatsAppConstraints.MAX_SOUND_DURATION_MS
        }

    val audioMaxWindowMs: Long
        get() = voiceoverMaxDurationMs

    val hasAttachedSound: Boolean
        get() = when (soundMode) {
            AnimatedSoundMode.ORIGINAL -> sourceHasAudio
            AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> customAudioFile != null
            AnimatedSoundMode.MUTE -> false
        }
}

class AnimatedStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SlapApplication
    private val repository = app.packRepository
    private val userPreferences = app.userPreferences
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)
    private val audioRecorder = AudioRecorderController(application, viewModelScope)

    internal var voiceRecorderGateway: VoiceRecorderGateway = DefaultVoiceRecorderGateway(audioRecorder)
    internal var countdownTickMs: Long = DEFAULT_COUNTDOWN_TICK_MS

    private val _uiState = MutableStateFlow(
        AnimatedStudioUiState(
            canvasBackground = userPreferences.getCanvasBackgroundMode()
        )
    )
    val uiState: StateFlow<AnimatedStudioUiState> = _uiState.asStateFlow()

    private var filmstripJob: Job? = null
    private var countdownJob: Job? = null
    private var frameScrubJob: Job? = null
    private var overlayRenderJob: Job? = null
    private var masterAudioJob: Job? = null
    private var existingPersistedAudioFile: File? = null
    private var lastLoadedInitialMediaPath: String? = null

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
                if (voiceRecorderGateway is DefaultVoiceRecorderGateway) {
                    _uiState.update { it.copy(isRecording = rec) }
                }
            }
        }
        viewModelScope.launch {
            audioRecorder.elapsedMs.collect { ms ->
                if (voiceRecorderGateway is DefaultVoiceRecorderGateway) {
                    _uiState.update { it.copy(recordingElapsedMs = ms) }
                }
            }
        }
        viewModelScope.launch {
            audioRecorder.liveAmplitudes.collect { peaks ->
                if (voiceRecorderGateway is DefaultVoiceRecorderGateway) {
                    _uiState.update { it.copy(liveRecordingPeaks = peaks) }
                }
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
            _uiState.value.sourceFile != null &&
            (initialMediaPath.isNullOrBlank() || initialMediaPath == lastLoadedInitialMediaPath)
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

        if (stickerId != null) {
            val pack = repository.getPackById(packId)
            val existing = pack?.stickers?.firstOrNull { it.id == stickerId }
            if (existing != null) {
                viewModelScope.launch {
                    try {
                        val imgFile = repository.assetFile(packId, existing.imageFileName)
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

                        _uiState.update {
                            it.copy(
                                sourceFile = imgFile.takeIf { f -> f.exists() },
                                isGifSource = true,
                                isExistingAnimatedWebp = imgFile.exists(),
                                sourceHasAudio = false,
                                sourceDurationMs = 5_000L,
                                trimStartMs = 0L,
                                trimEndMs = 5_000L,
                                firstFrameMs = 0L,
                                filmstripFrames = emptyList(),
                                isLoadingFilmstrip = false,
                                emojis = restoredEmojis,
                                soundMode = if (soundFile != null) AnimatedSoundMode.IMPORT else AnimatedSoundMode.MUTE,
                                customAudioFile = soundFile,
                                customAudioLabel = if (soundFile != null) "Attached Sound" else null,
                                customAudioDurationMs = soundDur,
                                customAudioTrimStartMs = 0L,
                                customAudioTrimEndMs = soundDur,
                                customAudioPeaks = peaks,
                                audioFx = existing.audioFx,
                                masteredOpusFile = soundFile,
                                masteredOpusSizeBytes = soundSize,
                                masteredOpusDurationMs = soundDur,
                                isMasteringAudio = false,
                                audioModified = false,
                                hasUnsavedChanges = false
                            )
                        }
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        _uiState.update { it.copy(statusMessage = "Could not open sticker: ${t.localizedMessage}") }
                    }
                }
            }
        } else if (!initialMediaPath.isNullOrBlank() && initialMediaPath != lastLoadedInitialMediaPath) {
            val sharedFile = File(initialMediaPath)
            if (sharedFile.exists() && sharedFile.isFile) {
                lastLoadedInitialMediaPath = initialMediaPath
                loadMediaFromFile(sharedFile, markDirty = false)
            } else {
                _uiState.update { it.copy(statusMessage = "Shared media file is no longer available.") }
            }
        }
    }

    fun loadMediaFromUri(uri: Uri) {
        cancelVoiceCountdown()
        filmstripJob?.cancel()
        frameScrubJob?.cancel()
        viewModelScope.launch {
            stopSyncedPreview()
            _uiState.update { it.copy(encodingStatus = "Loading clip...", statusMessage = null) }
            try {
                val localFile = MediaEncoder.copyUriToTempFile(getApplication(), uri, "anim_src", "mp4")
                loadResolvedMediaFile(localFile, markDirty = true)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        encodingStatus = null,
                        isLoadingFilmstrip = false,
                        statusMessage = "Could not load video/GIF: ${t.localizedMessage ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun loadMediaFromFile(file: File, markDirty: Boolean = true) {
        cancelVoiceCountdown()
        filmstripJob?.cancel()
        frameScrubJob?.cancel()
        viewModelScope.launch {
            stopSyncedPreview()
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                _uiState.update {
                    it.copy(
                        encodingStatus = null,
                        isLoadingFilmstrip = false,
                        statusMessage = "Selected media file is empty or unreadable."
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(encodingStatus = "Loading clip...", statusMessage = null) }
            try {
                loadResolvedMediaFile(file, markDirty = markDirty)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        encodingStatus = null,
                        isLoadingFilmstrip = false,
                        statusMessage = "Could not load video/GIF: ${t.localizedMessage ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    private suspend fun loadResolvedMediaFile(localFile: File, markDirty: Boolean) {
        if (MediaEncoder.isAnimatedWebpFile(localFile)) {
            if (!WhatsAppConstraints.isValidAnimatedStickerSize(localFile.length())) {
                _uiState.update {
                    it.copy(
                        encodingStatus = null,
                        isLoadingFilmstrip = false,
                        statusMessage = "Animated WebP exceeds WhatsApp's 500 KB limit. Pick a GIF or video instead."
                    )
                }
                return
            }
            _uiState.update {
                it.copy(
                    sourceFile = localFile,
                    isGifSource = true,
                    isExistingAnimatedWebp = true,
                    sourceHasAudio = false,
                    sourceDurationMs = 5_000L,
                    trimStartMs = 0L,
                    trimEndMs = 5_000L,
                    firstFrameMs = 0L,
                    filmstripFrames = emptyList(),
                    isLoadingFilmstrip = false,
                    scrubPreviewFrame = null,
                    soundMode = AnimatedSoundMode.MUTE,
                    audioModified = true,
                    hasUnsavedChanges = if (markDirty) true else it.hasUnsavedChanges,
                    encodingStatus = null
                )
            }
            return
        }

        val info = MediaEncoder.probeMediaInfo(localFile)
        val safeDuration = info.durationMs.coerceAtLeast(300L)
        val currentSpeed = _uiState.value.playbackSpeed
        val currentLoop = _uiState.value.loopMode
        val maxSpan = WhatsAppConstraints.maxAnimatedSourceSpanMs(currentSpeed, currentLoop)
        val initialWindow = min(WhatsAppConstraints.DEFAULT_ANIMATED_WINDOW_MS, maxSpan)
        val clampedEnd = min(safeDuration, initialWindow)
            .coerceIn(min(300L, safeDuration), safeDuration)

        val firstFrameBitmap = if (!info.isGif) {
            MediaEncoder.extractSingleFrame(localFile, 0L)
        } else {
            null
        }

        val nextSoundMode = if (info.hasAudio) AnimatedSoundMode.ORIGINAL else AnimatedSoundMode.MUTE
        _uiState.update {
            it.copy(
                sourceFile = localFile,
                isGifSource = info.isGif,
                isExistingAnimatedWebp = false,
                sourceHasAudio = info.hasAudio,
                sourceDurationMs = safeDuration,
                trimStartMs = 0L,
                trimEndMs = clampedEnd,
                firstFrameMs = 0L,
                filmstripFrames = emptyList(),
                isLoadingFilmstrip = !info.isGif,
                scrubPreviewFrame = firstFrameBitmap,
                soundMode = nextSoundMode,
                audioModified = true,
                hasUnsavedChanges = if (markDirty) true else it.hasUnsavedChanges,
                encodingStatus = null
            )
        }
        if (nextSoundMode == AnimatedSoundMode.ORIGINAL) {
            scheduleAudioMaster(debounceMs = 0L)
        }
        if (!info.isGif) {
            startAsyncFilmstripExtraction(localFile, safeDuration)
        }
    }

    private fun startAsyncFilmstripExtraction(file: File, durationMs: Long) {
        filmstripJob?.cancel()
        val expectedPath = file.absolutePath
        filmstripJob = viewModelScope.launch {
            try {
                val thumbs = MediaEncoder.extractFilmstripThumbnails(file, durationMs, count = 8)
                if (_uiState.value.sourceFile?.absolutePath == expectedPath) {
                    _uiState.update { state ->
                        state.copy(
                            filmstripFrames = thumbs,
                            scrubPreviewFrame = state.scrubPreviewFrame ?: thumbs.firstOrNull(),
                            isLoadingFilmstrip = false
                        )
                    }
                } else {
                    thumbs.forEach { bmp ->
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (_uiState.value.sourceFile?.absolutePath == expectedPath) {
                    _uiState.update { it.copy(isLoadingFilmstrip = false) }
                }
            }
        }
    }

    fun cycleCanvasBackground() {
        val next = _uiState.value.canvasBackground.next()
        userPreferences.setCanvasBackgroundMode(next)
        _uiState.update { it.copy(canvasBackground = next) }
    }

    fun selectTab(tab: AnimatedStudioTab) {
        if (_uiState.value.activeTab != tab) {
            cancelVoiceCountdown()
        }
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setEmojis(emojis: List<String>) {
        val clean = emojis.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(3).ifEmpty { listOf("🔥") }
        if (clean == _uiState.value.emojis) return
        _uiState.update { it.copy(emojis = clean, hasUnsavedChanges = true) }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val state = _uiState.value
        val maxDur = state.sourceDurationMs.coerceAtLeast(100L)
        val minSpan = min(300L, maxDur)
        val maxSpan = state.maxSourceSpanMs.coerceAtLeast(minSpan)
        val maxStart = (maxDur - minSpan).coerceAtLeast(0L)
        val safeStart = startMs.coerceIn(0L, maxStart)
        val minEnd = min(maxDur, safeStart + minSpan)
        val maxEnd = min(maxDur, safeStart + maxSpan).coerceAtLeast(minEnd)
        val safeEnd = endMs.coerceIn(minEnd, maxEnd)
        val clampedFirstFrame = state.firstFrameMs.coerceIn(safeStart, safeEnd)

        if (safeStart == state.trimStartMs && safeEnd == state.trimEndMs && clampedFirstFrame == state.firstFrameMs) {
            return
        }

        if (state.isSyncedPreviewPlaying && !state.isRecording) {
            stopSyncedPreview()
        }

        _uiState.update {
            it.copy(
                trimStartMs = safeStart,
                trimEndMs = safeEnd,
                firstFrameMs = clampedFirstFrame,
                audioModified = if (it.soundMode == AnimatedSoundMode.ORIGINAL) true else it.audioModified,
                hasUnsavedChanges = true
            )
        }
        val scrubTargetMs = if (safeStart != state.trimStartMs) safeStart else safeEnd
        scheduleFrameScrub(scrubTargetMs)
        clampCustomAudioToEffectiveWindow()
        if (_uiState.value.soundMode == AnimatedSoundMode.ORIGINAL && _uiState.value.sourceHasAudio) {
            scheduleAudioMaster(debounceMs = 120L)
        }
    }

    fun setPlaybackSpeed(speed: PlaybackSpeed) {
        val state = _uiState.value
        if (state.playbackSpeed == speed) return
        val maxSpan = WhatsAppConstraints.maxAnimatedSourceSpanMs(speed, state.loopMode)
        val maxDur = state.sourceDurationMs.coerceAtLeast(100L)
        val minSpan = min(300L, maxDur)
        val maxEnd = min(maxDur, state.trimStartMs + maxSpan).coerceAtLeast(min(maxDur, state.trimStartMs + minSpan))
        val clampedEnd = state.trimEndMs.coerceIn(min(maxDur, state.trimStartMs + minSpan), maxEnd)
        val clampedFirst = state.firstFrameMs.coerceIn(state.trimStartMs, clampedEnd)
        _uiState.update {
            it.copy(
                playbackSpeed = speed,
                trimEndMs = clampedEnd,
                firstFrameMs = clampedFirst,
                audioModified = if (it.soundMode == AnimatedSoundMode.ORIGINAL) true else it.audioModified,
                hasUnsavedChanges = true
            )
        }
        clampCustomAudioToEffectiveWindow()
        if (_uiState.value.soundMode == AnimatedSoundMode.ORIGINAL && _uiState.value.sourceHasAudio) {
            scheduleAudioMaster(debounceMs = 0L)
        }
    }

    fun setLoopMode(mode: LoopMode) {
        val state = _uiState.value
        if (state.loopMode == mode) return
        val maxSpan = WhatsAppConstraints.maxAnimatedSourceSpanMs(state.playbackSpeed, mode)
        val maxDur = state.sourceDurationMs.coerceAtLeast(100L)
        val minSpan = min(300L, maxDur)
        val maxEnd = min(maxDur, state.trimStartMs + maxSpan).coerceAtLeast(min(maxDur, state.trimStartMs + minSpan))
        val clampedEnd = state.trimEndMs.coerceIn(min(maxDur, state.trimStartMs + minSpan), maxEnd)
        val clampedFirst = state.firstFrameMs.coerceIn(state.trimStartMs, clampedEnd)
        _uiState.update {
            it.copy(
                loopMode = mode,
                trimEndMs = clampedEnd,
                firstFrameMs = clampedFirst,
                audioModified = if (it.soundMode == AnimatedSoundMode.ORIGINAL) true else it.audioModified,
                hasUnsavedChanges = true
            )
        }
        clampCustomAudioToEffectiveWindow()
        if (_uiState.value.soundMode == AnimatedSoundMode.ORIGINAL && _uiState.value.sourceHasAudio) {
            scheduleAudioMaster(debounceMs = 0L)
        }
    }

    private fun clampCustomAudioToEffectiveWindow() {
        val s = _uiState.value
        if (s.customAudioFile == null || s.customAudioDurationMs <= 0L) return
        val (newStart, newEnd) = WhatsAppConstraints.clampAudioTrimWindow(
            startMs = s.customAudioTrimStartMs,
            endMs = s.customAudioTrimEndMs,
            totalDurationMs = s.customAudioDurationMs,
            maxWindowMs = s.audioMaxWindowMs
        )
        if (newStart != s.customAudioTrimStartMs || newEnd != s.customAudioTrimEndMs) {
            _uiState.update {
                it.copy(
                    customAudioTrimStartMs = newStart,
                    customAudioTrimEndMs = newEnd,
                    audioModified = true
                )
            }
            if (s.soundMode == AnimatedSoundMode.RECORD || s.soundMode == AnimatedSoundMode.IMPORT) {
                scheduleAudioMaster(debounceMs = 120L)
            }
        }
    }

    fun setFirstFrameMs(timeMs: Long) {
        val state = _uiState.value
        val start = state.trimStartMs.coerceAtLeast(0L)
        val end = state.trimEndMs.coerceAtLeast(start)
        val clamped = timeMs.coerceIn(start, end)
        if (clamped == state.firstFrameMs) return
        _uiState.update { it.copy(firstFrameMs = clamped, hasUnsavedChanges = true) }
        scheduleFrameScrub(clamped)
    }

    private fun scheduleFrameScrub(timeMs: Long) {
        val state = _uiState.value
        val file = state.sourceFile
        if (file == null || state.isGifSource) return
        val expectedPath = file.absolutePath
        frameScrubJob?.cancel()
        frameScrubJob = viewModelScope.launch {
            try {
                delay(50L)
                val frame = MediaEncoder.extractSingleFrame(file, timeMs)
                if (frame != null && _uiState.value.sourceFile?.absolutePath == expectedPath) {
                    _uiState.update { it.copy(scrubPreviewFrame = frame) }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            }
        }
    }

    fun setFrameFitMode(mode: FrameFitMode) {
        if (_uiState.value.frameFitMode == mode) return
        _uiState.update { it.copy(frameFitMode = mode, hasUnsavedChanges = true) }
    }

    fun setCornerRadiusPx(radius: Int) {
        val clamped = radius.coerceIn(0, 128)
        if (_uiState.value.cornerRadiusPx == clamped) return
        _uiState.update { it.copy(cornerRadiusPx = clamped, hasUnsavedChanges = true) }
    }

    fun addOrUpdateTextOverlay(text: String, style: TextOverlayStyle, textColorArgb: Int, strokeColorArgb: Int) {
        val current = _uiState.value
        val clean = text.trim()
        val existingId = current.selectedTextId

        if (clean.isEmpty()) {
            if (existingId != null) removeSelectedTextOverlay()
            return
        }

        val updatedPair: Pair<List<TextOverlayState>, String> =
            if (existingId != null && current.textOverlays.any { it.id == existingId }) {
                val list = current.textOverlays.map {
                    if (it.id == existingId) {
                        it.copy(
                            text = clean,
                            style = style,
                            textColorArgb = textColorArgb,
                            strokeColorArgb = strokeColorArgb
                        )
                    } else it
                }
                list to existingId
            } else {
                val newId = UUID.randomUUID().toString().take(8)
                val list = current.textOverlays + TextOverlayState(
                    id = newId,
                    text = clean,
                    style = style,
                    textColorArgb = textColorArgb,
                    strokeColorArgb = strokeColorArgb
                )
                list to newId
            }

        _uiState.update {
            it.copy(
                textOverlays = updatedPair.first,
                selectedTextId = updatedPair.second,
                hasUnsavedChanges = true
            )
        }
        scheduleOverlayBitmapRender(debounceMs = 50L)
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
        _uiState.update {
            it.copy(
                selectedTextId = targetId,
                textOverlays = updated,
                hasUnsavedChanges = true
            )
        }
        scheduleOverlayBitmapRender(debounceMs = 50L)
    }

    fun setSelectedTextTransform(
        offsetXFraction: Float,
        offsetYFraction: Float,
        zoomChange: Float,
        rotationDelta: Float
    ) {
        val current = _uiState.value
        val targetId = current.selectedTextId ?: current.textOverlays.lastOrNull()?.id ?: return
        val clampedX = offsetXFraction.coerceIn(-0.45f, 0.45f)
        val clampedY = offsetYFraction.coerceIn(-0.45f, 0.45f)
        val updated = current.textOverlays.map { item ->
            if (item.id == targetId) {
                item.copy(
                    offsetXFraction = clampedX,
                    offsetYFraction = clampedY,
                    scale = (item.scale * zoomChange).coerceIn(0.45f, 2.8f),
                    rotationDegrees = item.rotationDegrees + rotationDelta
                )
            } else item
        }
        _uiState.update {
            it.copy(
                selectedTextId = targetId,
                textOverlays = updated,
                hasUnsavedChanges = true
            )
        }
        scheduleOverlayBitmapRender(debounceMs = 50L)
    }

    fun removeSelectedTextOverlay() {
        val current = _uiState.value
        val targetId = current.selectedTextId ?: current.textOverlays.lastOrNull()?.id ?: return
        val remaining = current.textOverlays.filterNot { it.id == targetId }
        _uiState.update {
            it.copy(
                textOverlays = remaining,
                selectedTextId = remaining.lastOrNull()?.id,
                hasUnsavedChanges = true
            )
        }
        scheduleOverlayBitmapRender(debounceMs = 0L)
    }

    private fun scheduleOverlayBitmapRender(debounceMs: Long) {
        overlayRenderJob?.cancel()
        overlayRenderJob = viewModelScope.launch {
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                val overlays = _uiState.value.textOverlays
                val bitmap = if (overlays.isEmpty()) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        StickerCanvasRenderer.renderTextOverlayOnlyBitmap(overlays)
                    }
                }
                _uiState.update { it.copy(overlayPreviewBitmap = bitmap) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Text overlay render failed: ${t.localizedMessage}") }
            }
        }
    }

    // --- 4-Mode Sound Track Strip + Eager Opus Mastering ---

    fun selectSoundMode(mode: AnimatedSoundMode) {
        cancelVoiceCountdown()
        stopSyncedPreview()
        if (mode == AnimatedSoundMode.ORIGINAL && !_uiState.value.sourceHasAudio) {
            _uiState.update { it.copy(statusMessage = "This clip has no original audio track.") }
            return
        }
        val modeChanged = _uiState.value.soundMode != mode
        _uiState.update {
            it.copy(
                soundMode = mode,
                audioModified = true,
                hasUnsavedChanges = if (modeChanged) true else it.hasUnsavedChanges
            )
        }
        when (mode) {
            AnimatedSoundMode.ORIGINAL -> scheduleAudioMaster(debounceMs = 0L)
            AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                if (_uiState.value.customAudioFile != null) {
                    scheduleAudioMaster(debounceMs = 0L)
                } else {
                    masterAudioJob?.cancel()
                    _uiState.update { it.copy(isMasteringAudio = false) }
                }
            }
            AnimatedSoundMode.MUTE -> {
                masterAudioJob?.cancel()
                audioPlayer.stop()
                _uiState.update {
                    it.copy(
                        isMasteringAudio = false,
                        masteredOpusFile = null,
                        masteredOpusSizeBytes = 0L,
                        masteredOpusDurationMs = 0L
                    )
                }
            }
        }
    }

    fun importCustomAudio(uri: Uri) {
        cancelVoiceCountdown()
        viewModelScope.launch {
            stopSyncedPreview()
            try {
                val label = resolveAudioDisplayName(uri)
                val localFile = MediaEncoder.copyUriToTempFile(getApplication(), uri, "anim_aud", "m4a")
                val info = MediaEncoder.probeMediaInfo(localFile)
                if (!info.hasAudio || info.durationMs <= 0L) {
                    localFile.delete()
                    _uiState.update { it.copy(statusMessage = "Selected file has no valid audio track.") }
                    return@launch
                }
                val peaks = MediaEncoder.extractWaveformPeaks(getApplication(), localFile)
                val dur = info.durationMs.coerceAtLeast(300L)
                val maxWin = _uiState.value.audioMaxWindowMs
                val (startMs, endMs) = WhatsAppConstraints.clampAudioTrimWindow(
                    startMs = 0L,
                    endMs = dur,
                    totalDurationMs = dur,
                    maxWindowMs = maxWin
                )
                _uiState.update {
                    it.copy(
                        soundMode = AnimatedSoundMode.IMPORT,
                        customAudioFile = localFile,
                        customAudioLabel = label,
                        customAudioDurationMs = dur,
                        customAudioTrimStartMs = startMs,
                        customAudioTrimEndMs = endMs,
                        customAudioPeaks = peaks,
                        audioModified = true,
                        hasUnsavedChanges = true,
                        statusMessage = null
                    )
                }
                scheduleAudioMaster(debounceMs = 0L)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(statusMessage = "Failed to import sound: ${t.localizedMessage ?: t.javaClass.simpleName}")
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
            "Imported Sound"
        } catch (_: Throwable) {
            "Imported Sound"
        }
    }

    fun startVoiceRecording() {
        startVoiceRecordingWithCountdown()
    }

    fun startVoiceRecordingWithCountdown(tickMs: Long = countdownTickMs) {
        if (_uiState.value.isRecording) return
        if (!voiceRecorderGateway.hasMicPermission()) {
            cancelVoiceCountdown()
            _uiState.update {
                it.copy(statusMessage = "Microphone permission is required to record voice.")
            }
            return
        }
        cancelVoiceCountdown()
        audioPlayer.stop()
        _uiState.update {
            it.copy(
                soundMode = AnimatedSoundMode.RECORD,
                isSyncedPreviewPlaying = false,
                recordingSyncedWithPreview = false,
                statusMessage = null
            )
        }
        val safeTickMs = tickMs.coerceAtLeast(1L)
        countdownJob = viewModelScope.launch {
            try {
                for (beat in 3 downTo 1) {
                    _uiState.update { it.copy(voiceCountdownRemaining = beat) }
                    delay(safeTickMs)
                }
                _uiState.update { it.copy(voiceCountdownRemaining = null) }
                countdownJob = null
                beginSyncedVoiceRecordingInternal()
            } catch (t: Throwable) {
                if (t is CancellationException) {
                    _uiState.update { it.copy(voiceCountdownRemaining = null) }
                    throw t
                }
                _uiState.update {
                    it.copy(
                        voiceCountdownRemaining = null,
                        statusMessage = "Countdown interrupted: ${t.localizedMessage ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun cancelVoiceCountdown() {
        val activeJob = countdownJob
        countdownJob = null
        activeJob?.cancel()
        if (_uiState.value.voiceCountdownRemaining != null) {
            _uiState.update { it.copy(voiceCountdownRemaining = null) }
        }
    }

    fun setMicLatencyTrimMs(trimMs: Long) {
        val clamped = trimMs.coerceIn(0L, MAX_MIC_LATENCY_TRIM_MS)
        _uiState.update { it.copy(micLatencyTrimMs = clamped) }
    }

    private fun beginSyncedVoiceRecordingInternal() {
        audioPlayer.stop()
        val maxCap = _uiState.value.voiceoverMaxDurationMs
        when (
            val result = voiceRecorderGateway.startRecording(maxDurationMs = maxCap) { clip ->
                onVoiceRecordingFinished(clip)
            }
        ) {
            StartRecordingResult.Started -> {
                _uiState.update {
                    it.copy(
                        soundMode = AnimatedSoundMode.RECORD,
                        isRecording = true,
                        isSyncedPreviewPlaying = true,
                        recordingSyncedWithPreview = true,
                        previewRestartToken = it.previewRestartToken + 1,
                        voiceCountdownRemaining = null,
                        statusMessage = null
                    )
                }
            }
            is StartRecordingResult.Failed -> {
                _uiState.update {
                    it.copy(
                        isRecording = false,
                        voiceCountdownRemaining = null,
                        recordingSyncedWithPreview = false,
                        isSyncedPreviewPlaying = if (it.recordingSyncedWithPreview) false else it.isSyncedPreviewPlaying,
                        statusMessage = result.reason
                    )
                }
            }
        }
    }

    fun stopVoiceRecording() {
        cancelVoiceCountdown()
        val clip = voiceRecorderGateway.stopRecording()
        val wasActive = _uiState.value.isRecording || _uiState.value.recordingSyncedWithPreview
        if (wasActive) {
            _uiState.update { state ->
                val shouldStopPreview = state.recordingSyncedWithPreview
                state.copy(
                    isRecording = false,
                    recordingSyncedWithPreview = false,
                    isSyncedPreviewPlaying = if (shouldStopPreview) false else state.isSyncedPreviewPlaying
                )
            }
        }
        if (clip != null) {
            applyVoiceClip(clip.file, clip.durationMs, clip.waveformPeaks)
        }
    }

    private fun onVoiceRecordingFinished(clip: RecordedAudioClip?) {
        _uiState.update { state ->
            val shouldStopPreview = state.recordingSyncedWithPreview
            state.copy(
                isRecording = false,
                recordingSyncedWithPreview = false,
                isSyncedPreviewPlaying = if (shouldStopPreview) false else state.isSyncedPreviewPlaying
            )
        }
        if (clip != null) {
            applyVoiceClip(clip.file, clip.durationMs, clip.waveformPeaks)
        }
    }

    private fun applyVoiceClip(file: File, durationMs: Long, peaks: List<Float>) {
        val state = _uiState.value
        val maxWin = state.audioMaxWindowMs
        val safeDur = durationMs.coerceAtLeast(1L)
        val (trimStart, trimEnd) = WhatsAppConstraints.computeVoiceoverLatencyTrimWindow(
            recordedDurationMs = safeDur,
            maxWindowMs = maxWin,
            latencyTrimMs = state.micLatencyTrimMs,
            minDurationMs = WhatsAppConstraints.MIN_VOICEOVER_DURATION_MS
        )
        _uiState.update {
            it.copy(
                soundMode = AnimatedSoundMode.RECORD,
                customAudioFile = file,
                customAudioLabel = "Voice Clip",
                customAudioDurationMs = safeDur,
                customAudioTrimStartMs = trimStart,
                customAudioTrimEndMs = trimEnd,
                customAudioPeaks = peaks,
                audioModified = true,
                hasUnsavedChanges = true,
                statusMessage = null
            )
        }
        scheduleAudioMaster(debounceMs = 0L)
    }

    fun updateCustomAudioTrim(startMs: Long, endMs: Long) {
        val state = _uiState.value
        val maxDur = state.customAudioDurationMs.coerceAtLeast(100L)
        val (safeStart, safeEnd) = WhatsAppConstraints.clampAudioTrimWindow(
            startMs = startMs,
            endMs = endMs,
            totalDurationMs = maxDur,
            maxWindowMs = state.audioMaxWindowMs
        )
        if (safeStart == state.customAudioTrimStartMs && safeEnd == state.customAudioTrimEndMs) return
        _uiState.update {
            it.copy(
                customAudioTrimStartMs = safeStart,
                customAudioTrimEndMs = safeEnd,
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
        if (current.hasAttachedSound) {
            scheduleAudioMaster(debounceMs = 0L)
        }
    }

    private fun scheduleAudioMaster(debounceMs: Long) {
        masterAudioJob?.cancel()
        val snap = _uiState.value
        if (!snap.hasAttachedSound) return

        audioPlayer.stop()
        masterAudioJob = viewModelScope.launch {
            _uiState.update { it.copy(isMasteringAudio = true) }
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                val s = _uiState.value
                val workDir = MediaEncoder.workDir(getApplication())
                val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
                val outOpus = File(workDir, "anim_master_${System.currentTimeMillis()}_$nonce.opus")

                val result = when (s.soundMode) {
                    AnimatedSoundMode.ORIGINAL -> {
                        val src = s.sourceFile?.takeIf { it.exists() } ?: return@launch
                        MediaEncoder.encodeSoundToOpus(
                            inputFile = src,
                            outputFile = outOpus,
                            startMs = s.trimStartMs,
                            durationMs = s.trimmedDurationMs.coerceAtLeast(250L),
                            fxPreset = s.audioFx,
                            speed = s.playbackSpeed,
                            loopMode = s.loopMode
                        )
                    }
                    AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                        val src = s.customAudioFile?.takeIf { it.exists() } ?: return@launch
                        val clipDur = (s.customAudioTrimEndMs - s.customAudioTrimStartMs)
                            .coerceIn(250L, s.audioMaxWindowMs)
                        MediaEncoder.encodeSoundToOpus(
                            inputFile = src,
                            outputFile = outOpus,
                            startMs = s.customAudioTrimStartMs,
                            durationMs = clipDur,
                            fxPreset = s.audioFx
                        )
                    }
                    AnimatedSoundMode.MUTE -> return@launch
                }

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

    fun clearCustomAudio() {
        val hadCustom = _uiState.value.customAudioFile != null || _uiState.value.masteredOpusFile != null
        cancelVoiceCountdown()
        masterAudioJob?.cancel()
        masterAudioJob = null
        audioPlayer.stop()
        deleteTempMasterIfNotPersisted(_uiState.value.masteredOpusFile)
        val fallbackMode = if (_uiState.value.sourceHasAudio) AnimatedSoundMode.ORIGINAL else AnimatedSoundMode.MUTE
        _uiState.update {
            it.copy(
                customAudioFile = null,
                customAudioLabel = null,
                customAudioDurationMs = 0L,
                customAudioTrimStartMs = 0L,
                customAudioTrimEndMs = 0L,
                customAudioPeaks = emptyList(),
                masteredOpusFile = null,
                masteredOpusSizeBytes = 0L,
                masteredOpusDurationMs = 0L,
                isMasteringAudio = false,
                audioModified = true,
                hasUnsavedChanges = if (hadCustom) true else it.hasUnsavedChanges,
                soundMode = fallbackMode
            )
        }
        if (fallbackMode == AnimatedSoundMode.ORIGINAL) {
            scheduleAudioMaster(debounceMs = 0L)
        }
    }

    fun toggleAudioPreview() {
        val s = _uiState.value
        val mastered = s.masteredOpusFile
        if (mastered != null && mastered.exists() && !s.isMasteringAudio) {
            audioPlayer.togglePlayPause(
                key = "anim_sound_preview_${mastered.name}",
                file = mastered,
                startMs = 0L,
                endMs = null
            )
            return
        }
        when (s.soundMode) {
            AnimatedSoundMode.ORIGINAL -> {
                val src = s.sourceFile ?: return
                audioPlayer.togglePlayPause(
                    key = "anim_orig_raw",
                    file = src,
                    startMs = s.trimStartMs,
                    endMs = s.trimEndMs.takeIf { it > s.trimStartMs }
                )
            }
            AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                val file = s.customAudioFile ?: return
                audioPlayer.togglePlayPause(
                    key = "anim_custom_raw",
                    file = file,
                    startMs = s.customAudioTrimStartMs,
                    endMs = s.customAudioTrimEndMs.takeIf { it > s.customAudioTrimStartMs }
                )
            }
            AnimatedSoundMode.MUTE -> Unit
        }
    }

    fun stopAudioPreview() {
        audioPlayer.stop()
    }

    fun toggleSyncedPreview() {
        val s = _uiState.value
        if (s.sourceFile == null || s.isCountdownActive || s.isRecording) return
        val next = !s.isSyncedPreviewPlaying
        _uiState.update {
            it.copy(
                isSyncedPreviewPlaying = next,
                recordingSyncedWithPreview = false,
                previewRestartToken = if (next) it.previewRestartToken + 1 else it.previewRestartToken
            )
        }
        if (next) {
            val mastered = s.masteredOpusFile
            when (s.soundMode) {
                AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                    if (mastered != null && mastered.exists() && !s.isMasteringAudio) {
                        audioPlayer.playFile(key = "synced_overlay_master_${mastered.name}", file = mastered)
                    } else if (s.customAudioFile != null) {
                        audioPlayer.playFile(
                            key = "synced_overlay_audio",
                            file = s.customAudioFile,
                            startMs = s.customAudioTrimStartMs,
                            endMs = s.customAudioTrimEndMs.takeIf { it > s.customAudioTrimStartMs }
                        )
                    }
                }
                AnimatedSoundMode.ORIGINAL -> {
                    // When FX or reverse/boomerang is active and mastered opus is ready, play mastered opus and mute raw player
                    if ((s.audioFx != AudioFxPreset.NORMAL || s.loopMode != LoopMode.NORMAL) &&
                        mastered != null && mastered.exists() && !s.isMasteringAudio
                    ) {
                        audioPlayer.playFile(key = "synced_orig_fx_${mastered.name}", file = mastered)
                    } else {
                        audioPlayer.stop()
                    }
                }
                AnimatedSoundMode.MUTE -> audioPlayer.stop()
            }
        } else {
            audioPlayer.stop()
        }
    }

    fun stopSyncedPreview() {
        audioPlayer.stop()
        _uiState.update {
            it.copy(
                isSyncedPreviewPlaying = false,
                recordingSyncedWithPreview = false
            )
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun saveAnimatedSticker(onSaved: () -> Unit) {
        cancelVoiceCountdown()
        val initial = _uiState.value
        val source = initial.sourceFile
        if (source == null || initial.isSaving) return

        viewModelScope.launch {
            if (_uiState.value.isRecording) {
                stopVoiceRecording()
            }
            stopSyncedPreview()
            _uiState.update { it.copy(isSaving = true, encodingStatus = "Preparing...", statusMessage = null) }
            val workDir = MediaEncoder.workDir(getApplication())
            val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
            var overlayPng: File? = null
            var tempWebp: File? = null
            var tempOpus: File? = null

            try {
                if (masterAudioJob?.isActive == true) {
                    _uiState.update { it.copy(encodingStatus = "Finishing audio mastering...") }
                    masterAudioJob?.join()
                }
                val state = _uiState.value

                val finalWebpFile: File = if (state.isExistingAnimatedWebp) {
                    // Existing or shared animated WebP passthrough avoids FFmpeg animated WebP decode crash.
                    source
                } else {
                    if (state.textOverlays.isNotEmpty()) {
                        overlayPng = File(workDir, "txt_ov_${System.currentTimeMillis()}_$nonce.png")
                        withContext(Dispatchers.Default) {
                            val bmp = StickerCanvasRenderer.renderTextOverlayOnlyBitmap(state.textOverlays)
                            try {
                                FileOutputStream(overlayPng).use { fos ->
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }

                    tempWebp = File(workDir, "anim_${System.currentTimeMillis()}_$nonce.webp")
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
                        },
                        speed = state.playbackSpeed,
                        loopMode = state.loopMode,
                        isGifInput = state.isGifSource
                    )
                    webpResult.outputFile
                }

                var opusFileToSave: File? = null
                var opusDurationMs = 0L
                if (state.hasAttachedSound) {
                    val mastered = state.masteredOpusFile
                    if (mastered != null && mastered.exists() && mastered.length() > 0L) {
                        opusFileToSave = mastered
                        opusDurationMs = state.masteredOpusDurationMs.takeIf { it > 0L }
                            ?: state.effectiveOutputDurationMs.coerceIn(250L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                    } else {
                        _uiState.update { it.copy(encodingStatus = "Mastering Opus sound...") }
                        tempOpus = File(workDir, "anim_snd_${System.currentTimeMillis()}_$nonce.opus")
                        val opusResult = when (state.soundMode) {
                            AnimatedSoundMode.ORIGINAL -> MediaEncoder.encodeSoundToOpus(
                                inputFile = source,
                                outputFile = tempOpus,
                                startMs = state.trimStartMs,
                                durationMs = state.trimmedDurationMs.coerceAtLeast(250L),
                                fxPreset = state.audioFx,
                                speed = state.playbackSpeed,
                                loopMode = state.loopMode
                            )
                            AnimatedSoundMode.RECORD, AnimatedSoundMode.IMPORT -> {
                                val f = state.customAudioFile!!
                                val dur = (state.customAudioTrimEndMs - state.customAudioTrimStartMs)
                                    .coerceIn(250L, state.audioMaxWindowMs)
                                MediaEncoder.encodeSoundToOpus(
                                    inputFile = f,
                                    outputFile = tempOpus,
                                    startMs = state.customAudioTrimStartMs,
                                    durationMs = dur,
                                    fxPreset = state.audioFx
                                )
                            }
                            AnimatedSoundMode.MUTE -> null
                        }
                        if (opusResult != null) {
                            opusFileToSave = opusResult.outputFile
                            opusDurationMs = opusResult.durationMs
                        }
                    }
                }

                repository.saveSticker(
                    packId = state.packId,
                    stickerId = state.editingStickerId,
                    webpFile = finalWebpFile,
                    soundOpusFile = opusFileToSave,
                    soundDurationMs = opusDurationMs,
                    emojis = state.emojis,
                    audioFx = state.audioFx
                )

                _uiState.update { it.copy(isSaving = false, encodingStatus = null, hasUnsavedChanges = false) }
                onSaved()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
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
        cancelVoiceCountdown()
        filmstripJob?.cancel()
        frameScrubJob?.cancel()
        overlayRenderJob?.cancel()
        masterAudioJob?.cancel()
        _uiState.update {
            it.copy(
                filmstripFrames = emptyList(),
                isLoadingFilmstrip = false,
                scrubPreviewFrame = null,
                overlayPreviewBitmap = null
            )
        }
        deleteTempMasterIfNotPersisted(_uiState.value.masteredOpusFile)
        audioPlayer.release()
        audioRecorder.release()
    }

    companion object {
        const val DEFAULT_COUNTDOWN_TICK_MS = 1_000L
        const val MAX_MIC_LATENCY_TRIM_MS = 400L
    }
}
