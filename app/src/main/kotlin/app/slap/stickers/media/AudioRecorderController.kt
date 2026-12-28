package app.slap.stickers.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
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

sealed interface StartRecordingResult {
    data object Started : StartRecordingResult
    data class Failed(val reason: String) : StartRecordingResult
}

/**
 * Tactile hold-to-record voice sampler capped at WhatsApp's 10-second sticker sound limit.
 * Guards RECORD_AUDIO permission, uses modern MediaRecorder(context) on API 31+, writes to cacheDir,
 * synchronizes lifecycle transitions, and wraps every native call in try/catch(Throwable).
 */
class AudioRecorderController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val lock = Any()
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

    fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startRecording(
        maxDurationMs: Long = WhatsAppConstraints.MAX_SOUND_DURATION_MS,
        onAutoStopped: (RecordedAudioClip?) -> Unit
    ): StartRecordingResult {
        if (!hasMicPermission()) {
            return StartRecordingResult.Failed("Microphone permission is required to record voice.")
        }

        val clampedMaxMs = maxDurationMs.coerceIn(500L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        val outFile = File(MediaEncoder.workDir(context), "voice_${System.currentTimeMillis()}.m4a")

        synchronized(lock) {
            if (_isRecording.value) {
                return StartRecordingResult.Started
            }
            val startedRecorder = tryCreateAndStartRecorder(outFile, clampedMaxMs, useExplicitParams = true)
                ?: tryCreateAndStartRecorder(outFile, clampedMaxMs, useExplicitParams = false)

            if (startedRecorder == null) {
                try {
                    outFile.delete()
                } catch (_: Throwable) {
                }
                return StartRecordingResult.Failed("Could not start microphone recorder on this device.")
            }

            recorder = startedRecorder
            currentFile = outFile
            startTimeMs = System.currentTimeMillis()
            _elapsedMs.value = 0L
            _liveAmplitudes.value = emptyList()
            _isRecording.value = true

            meteringJob?.cancel()
            meteringJob = scope.launch {
                while (isActive && _isRecording.value) {
                    val elapsed = (System.currentTimeMillis() - startTimeMs).coerceAtMost(clampedMaxMs)
                    _elapsedMs.value = elapsed
                    val amp = synchronized(lock) {
                        try {
                            (recorder?.maxAmplitude ?: 0) / 32767f
                        } catch (_: Throwable) {
                            0f
                        }
                    }
                    val normalized = (amp * 1.4f).coerceIn(0.08f, 1f)
                    _liveAmplitudes.value = (_liveAmplitudes.value + normalized).takeLast(64)

                    if (elapsed >= clampedMaxMs) {
                        val clip = stopRecording()
                        onAutoStopped(clip)
                        break
                    }
                    delay(50L)
                }
            }
            return StartRecordingResult.Started
        }
    }

    private fun tryCreateAndStartRecorder(
        outFile: File,
        maxDurationMs: Long,
        useExplicitParams: Boolean
    ): MediaRecorder? {
        var mr: MediaRecorder? = null
        return try {
            if (outFile.exists()) outFile.delete()
            mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            if (useExplicitParams) {
                mr.setAudioChannels(1)
                mr.setAudioSamplingRate(44_100)
                mr.setAudioEncodingBitRate(64_000)
            }
            mr.setMaxDuration(maxDurationMs.toInt())
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()
            mr
        } catch (t: Throwable) {
            Log.e(TAG, "MediaRecorder start failed (explicitParams=$useExplicitParams)", t)
            safeRelease(mr)
            null
        }
    }

    fun stopRecording(): RecordedAudioClip? {
        synchronized(lock) {
            if (!_isRecording.value) return null
            _isRecording.value = false
            meteringJob?.cancel()
            meteringJob = null

            val duration = (System.currentTimeMillis() - startTimeMs)
                .coerceIn(0L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
            val file = currentFile
            currentFile = null
            val peaks = _liveAmplitudes.value
            val activeRecorder = recorder
            recorder = null

            var stopSucceeded = false
            try {
                activeRecorder?.stop()
                stopSucceeded = true
            } catch (t: Throwable) {
                // Short press (<300ms) or interrupted capture throws RuntimeException on MediaRecorder.stop()
                Log.w(TAG, "MediaRecorder.stop() discarded short/interrupted recording", t)
            } finally {
                safeRelease(activeRecorder)
            }

            if (!stopSucceeded || file == null || !file.exists() || file.length() == 0L || duration < 250L) {
                try {
                    file?.delete()
                } catch (_: Throwable) {
                }
                return null
            }

            return RecordedAudioClip(
                file = file,
                durationMs = duration,
                waveformPeaks = resamplePeaks(peaks, 48)
            )
        }
    }

    fun release() {
        synchronized(lock) {
            meteringJob?.cancel()
            meteringJob = null
            _isRecording.value = false
            val activeRecorder = recorder
            recorder = null
            currentFile = null
            safeRelease(activeRecorder)
        }
    }

    private fun safeRelease(mr: MediaRecorder?) {
        if (mr == null) return
        try {
            mr.reset()
        } catch (_: Throwable) {
        }
        try {
            mr.release()
        } catch (_: Throwable) {
        }
    }

    private fun resamplePeaks(source: List<Float>, targetCount: Int): List<Float> {
        if (source.isEmpty()) return List(targetCount) { 0.15f }
        if (source.size == targetCount) return source
        return List(targetCount) { i ->
            val srcIdx = ((i.toFloat() / targetCount) * source.size).toInt().coerceIn(0, source.lastIndex)
            source[srcIdx]
        }
    }

    companion object {
        private const val TAG = "AudioRecorderController"
    }
}
