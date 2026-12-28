package app.slap.stickers.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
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
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Media3 ExoPlayer-backed instant audio previewer for inline sticker sounds (.opus)
 * and editor audio trim clips.
 */
class AudioPreviewPlayer(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var exoPlayer: ExoPlayer? = null
    private var progressJob: Job? = null

    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private fun ensurePlayer(): ExoPlayer {
        return exoPlayer ?: ExoPlayer.Builder(context).build().also { player ->
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                        stopProgressTracking()
                        _state.value = AudioPlaybackState()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.value = _state.value.copy(isPlaying = isPlaying)
                }
            })
            exoPlayer = player
        }
    }

    fun playFile(
        key: String,
        file: File,
        startMs: Long = 0L,
        endMs: Long? = null
    ) {
        if (!file.exists()) return
        val player = ensurePlayer()

        // Tapping the same playing sticker stops it
        if (_state.value.activeKey == key && _state.value.isPlaying) {
            stop()
            return
        }

        val itemBuilder = MediaItem.Builder().setUri(Uri.fromFile(file))
        if (startMs > 0L || (endMs != null && endMs > startMs)) {
            val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs.coerceAtLeast(0L))
            if (endMs != null && endMs > startMs) {
                clipBuilder.setEndPositionMs(endMs)
            }
            itemBuilder.setClippingConfiguration(clipBuilder.build())
        }

        player.stop()
        player.setMediaItem(itemBuilder.build())
        player.prepare()
        player.playWhenReady = true

        val expectedDuration = if (endMs != null && endMs > startMs) (endMs - startMs) else 0L
        _state.value = AudioPlaybackState(
            activeKey = key,
            isPlaying = true,
            positionMs = 0L,
            durationMs = expectedDuration
        )
        startProgressTracking(player, expectedDuration)
    }

    fun stop() {
        stopProgressTracking()
        exoPlayer?.stop()
        _state.value = AudioPlaybackState()
    }

    fun release() {
        stopProgressTracking()
        exoPlayer?.release()
        exoPlayer = null
        _state.value = AudioPlaybackState()
    }

    private fun startProgressTracking(player: ExoPlayer, fallbackDurationMs: Long) {
        stopProgressTracking()
        progressJob = scope.launch {
            while (isActive) {
                val dur = player.duration.takeIf { it > 0L } ?: fallbackDurationMs
                val pos = player.currentPosition.coerceAtLeast(0L)
                _state.value = _state.value.copy(
                    positionMs = pos,
                    durationMs = dur,
                    isPlaying = player.isPlaying
                )
                delay(40L)
            }
        }
    }

    private fun stopProgressTracking() {
        progressJob?.cancel()
        progressJob = null
    }
}
