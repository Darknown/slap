package app.slap.stickers.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import app.slap.stickers.ui.preview.PreviewStickerArt
import app.slap.stickers.ui.theme.SlapColors
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import java.io.File

/**
 * Renders static or animated WebP stickers using Coil 3 (with AnimatedImageDecoder)
 * and optionally overlays a minimal pulsing speaker indicator when audio is attached/playing.
 */
@Composable
fun StickerArtwork(
    file: File,
    contentDescription: String?,
    hasSound: Boolean,
    isPlayingSound: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    Box(modifier = modifier) {
        if (isPreview && !file.exists()) {
            PreviewStickerArt(
                seed = file.name.hashCode(),
                modifier = Modifier.fillMaxSize()
            )
        } else {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(file)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (hasSound) {
            val infiniteTransition = rememberInfiniteTransition(label = "sound_pulse")
            val pulseScale by infiniteTransition.animateFloat(
                initialValue = 1f,
                targetValue = if (isPlayingSound) 1.24f else 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 360),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulse_scale"
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .scale(if (isPlayingSound) pulseScale else 1f)
                    .clip(CircleShape)
                    .background(
                        if (isPlayingSound) SlapColors.AcidLime else SlapColors.Void.copy(alpha = 0.85f)
                    )
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "Sound sticker",
                    tint = if (isPlayingSound) SlapColors.AcidLimeInk else SlapColors.AcidLime,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}
