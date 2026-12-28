package app.slap.stickers.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class RecordedAudioClip(
    val file: File,
    val durationMs: Long,
    val waveformPeaks: List<Float>
)

/**
 * Tactile hold-to-record voice sampler capped at WhatsApp's 10-second sticker sound limit.
 * Records clean mono 48kHz AAC into a local temp file and streams live normalized amplitudes.
 */
class AudioRecorderController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var startTimeMs: Long = 0L
    private var meteringJob: Job? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _liveAmplitudes = MutableStateFlow<List<Float>>(emptyList())
    val liveAmplitudes: StateFlow<List<Float>> = _liveAmplitudes.asStateFlow()

    fun startRecording(
        maxDurationMs: Long = WhatsAppConstraints.MAX_SOUND_DURATION_MS,
        onAutoStopped: (RecordedAudioClip?) -> Unit
    ): Boolean {
        if (_isRecording.value) return false
        val outFile = File(MediaEncoder.workDir(context), "voice_${System.currentTimeMillis()}.m4a")
        return try {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioChannels(1)
            mr.setAudioSamplingRate(48_000)
            mr.setAudioEncodingBitRate(96_000)
            mr.setMaxDuration(maxDurationMs.toInt())
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()

            recorder = mr
            currentFile = outFile
            startTimeMs = System.currentTimeMillis()
            _elapsedMs.value = 0L
            _liveAmplitudes.value = emptyList()
            _isRecording.value = true

            meteringJob?.cancel()
            meteringJob = scope.launch {
                while (isActive && _isRecording.value) {
                    val elapsed = (System.currentTimeMillis() - startTimeMs).coerceAtMost(maxDurationMs)
                    _elapsedMs.value = elapsed
                    val amp = try {
                        (recorder?.maxAmplitude ?: 0) / 32767f
                    } catch (_: Exception) {
                        0f
                    }
                    val normalized = (amp * 1.4f).coerceIn(0.08f, 1f)
                    _liveAmplitudes.value = (_liveAmplitudes.value + normalized).takeLast(64)

                    if (elapsed >= maxDurationMs) {
                        val clip = stopRecording()
                        onAutoStopped(clip)
                        break
                    }
                    delay(50L)
                }
            }
            true
        } catch (_: Exception) {
            releaseRecorder()
            outFile.delete()
            false
        }
    }

    fun stopRecording(): RecordedAudioClip? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        meteringJob?.cancel()
        meteringJob = null

        val duration = (System.currentTimeMillis() - startTimeMs).coerceIn(0L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        val file = currentFile
        val peaks = _liveAmplitudes.value

        try {
            recorder?.stop()
        } catch (_: Exception) {
            // Very short press (<200ms) can throw RuntimeException on stop
            file?.delete()
            releaseRecorder()
            return null
        } finally {
            releaseRecorder()
        }

        if (file == null || !file.exists() || file.length() == 0L || duration < 200L) {
            file?.delete()
            return null
        }

        val resampledPeaks = resamplePeaks(peaks, 48)
        return RecordedAudioClip(
            file = file,
            durationMs = duration,
            waveformPeaks = resampledPeaks
        )
    }

    fun release() {
        meteringJob?.cancel()
        meteringJob = null
        _isRecording.value = false
        releaseRecorder()
    }

    private fun releaseRecorder() {
        try {
            recorder?.reset()
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
    }

    private fun resamplePeaks(source: List<Float>, targetCount: Int): List<Float> {
        if (source.isEmpty()) return List(targetCount) { 0.15f }
        if (source.size == targetCount) return source
        return List(targetCount) { i ->
            val srcIdx = ((i.toFloat() / targetCount) * source.size).toInt().coerceIn(0, source.lastIndex)
            source[srcIdx]
        }
    }
}
