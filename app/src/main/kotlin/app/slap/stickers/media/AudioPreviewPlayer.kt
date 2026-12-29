package app.slap.stickers.media

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class AudioPlaybackState(
    val activeKey: String? = null,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Media3 ExoPlayer-backed instant audio previewer for inline sticker sounds (.opus)
 * and editor audio trim clips. Always executes player operations safely on Main with Throwable guards.
 */
class AudioPreviewPlayer(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var exoPlayer: ExoPlayer? = null
    private var progressJob: Job? = null

    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private fun ensurePlayer(): ExoPlayer? {
        return try {
            exoPlayer ?: ExoPlayer.Builder(context).build().also { player ->
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                            stopProgressTracking()
                            _state.value = AudioPlaybackState()
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        val current = _state.value
                        if (current.activeKey != null) {
                            _state.value = current.copy(
                                isPlaying = isPlaying,
                                isPaused = !isPlaying && current.isPaused
                            )
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.e(TAG, "ExoPlayer playback error", error)
                        stopProgressTracking()
                        _state.value = AudioPlaybackState(
                            errorMessage = "Audio preview unavailable: ${error.errorCodeName}"
                        )
                    }
                })
                exoPlayer = player
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize ExoPlayer", t)
            _state.value = AudioPlaybackState(errorMessage = "Audio preview unavailable on this device.")
            null
        }
    }

    fun playFile(
        key: String,
        file: File,
        startMs: Long = 0L,
        endMs: Long? = null
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            try {
                if (!file.exists() || file.length() == 0L) {
                    _state.value = AudioPlaybackState(errorMessage = "Audio file is missing.")
                    return@launch
                }
                val player = ensurePlayer() ?: return@launch

                if (_state.value.activeKey == key && _state.value.isPlaying) {
                    stopInternal()
                    return@launch
                }

                startPlaybackInternal(player, key, file, startMs, endMs)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "ExoPlayer playFile failed", t)
                stopInternal()
                _state.value = AudioPlaybackState(
                    errorMessage = "Unable to play audio: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    /**
     * Toggles play/pause for [key]: pauses if currently playing [key], resumes if paused on [key],
     * or starts fresh playback of [file] otherwise.
     */
    fun togglePlayPause(
        key: String,
        file: File,
        startMs: Long = 0L,
        endMs: Long? = null
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            try {
                val current = _state.value
                if (current.activeKey == key && current.isPlaying) {
                    pauseInternal()
                    return@launch
                }
                if (current.activeKey == key && current.isPaused) {
                    val player = exoPlayer
                    if (player != null && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE) {
                        player.playWhenReady = true
                        player.play()
                        _state.value = current.copy(isPlaying = true, isPaused = false, errorMessage = null)
                        startProgressTracking(player, current.durationMs)
                        return@launch
                    }
                }
                if (!file.exists() || file.length() == 0L) {
                    _state.value = AudioPlaybackState(errorMessage = "Audio file is missing.")
                    return@launch
                }
                val player = ensurePlayer() ?: return@launch
                startPlaybackInternal(player, key, file, startMs, endMs)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "ExoPlayer togglePlayPause failed", t)
                stopInternal()
                _state.value = AudioPlaybackState(
                    errorMessage = "Unable to play audio: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    fun pause() {
        scope.launch(Dispatchers.Main.immediate) {
            pauseInternal()
        }
    }

    private fun startPlaybackInternal(
        player: ExoPlayer,
        key: String,
        file: File,
        startMs: Long,
        endMs: Long?
    ) {
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs?.takeIf { it > safeStart + 50L }

        val itemBuilder = MediaItem.Builder().setUri(Uri.fromFile(file))
        if (safeStart > 0L || safeEnd != null) {
            val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(safeStart)
            if (safeEnd != null) {
                clipBuilder.setEndPositionMs(safeEnd)
            }
            itemBuilder.setClippingConfiguration(clipBuilder.build())
        }

        player.stop()
        player.setMediaItem(itemBuilder.build())
        player.prepare()
        player.playWhenReady = true

        val expectedDuration = if (safeEnd != null) (safeEnd - safeStart) else 0L
        _state.value = AudioPlaybackState(
            activeKey = key,
            isPlaying = true,
            isPaused = false,
            positionMs = 0L,
            durationMs = expectedDuration
        )
        startProgressTracking(player, expectedDuration)
    }

    private fun pauseInternal() {
        stopProgressTracking()
        val player = exoPlayer ?: return
        try {
            player.pause()
        } catch (_: Throwable) {
        }
        val current = _state.value
        if (current.activeKey != null) {
            _state.value = current.copy(isPlaying = false, isPaused = true)
        }
    }

    fun stop() {
        scope.launch(Dispatchers.Main.immediate) {
            stopInternal()
        }
    }

    private fun stopInternal() {
        stopProgressTracking()
        try {
            exoPlayer?.stop()
        } catch (_: Throwable) {
        }
        _state.value = AudioPlaybackState()
    }

    fun release() {
        stopProgressTracking()
        try {
            exoPlayer?.release()
        } catch (_: Throwable) {
        }
        exoPlayer = null
        _state.value = AudioPlaybackState()
    }

    private fun startProgressTracking(player: ExoPlayer, fallbackDurationMs: Long) {
        stopProgressTracking()
        progressJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                try {
                    val dur = player.duration.takeIf { it > 0L } ?: fallbackDurationMs
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val playing = player.isPlaying
                    _state.value = _state.value.copy(
                        positionMs = pos,
                        durationMs = dur,
                        isPlaying = playing,
                        isPaused = !playing && _state.value.isPaused
                    )
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    break
                }
                delay(40L)
            }
        }
    }

    private fun stopProgressTracking() {
        progressJob?.cancel()
        progressJob = null
    }

    companion object {
        private const val TAG = "AudioPreviewPlayer"
    }
}
