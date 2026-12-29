package app.slap.stickers.media

import java.util.Locale

data class AnimatedEncodingTier(
    val fps: Int,
    val quality: Int
)

object WhatsAppConstraints {
    const val STICKER_DIMENSION_PX = 512
    const val TRAY_ICON_DIMENSION_PX = 96

    const val MAX_STATIC_STICKER_BYTES = 100 * 1024L // 100 KB
    const val MAX_ANIMATED_STICKER_BYTES = 500 * 1024L // 500 KB
    const val MAX_TRAY_ICON_BYTES = 50 * 1024L // 50 KB
    const val MAX_SOUND_BYTES = 256 * 1024L // 256 KB hard WhatsApp limit
    const val TARGET_SOUND_BYTES = 100 * 1024L // 100 KB recommended target

    const val MIN_STICKERS_PER_PACK = 3
    const val MAX_STICKERS_PER_PACK = 30

    const val MIN_FRAME_DURATION_MS = 8L
    const val MAX_ANIMATED_DURATION_MS = 10_000L
    const val DEFAULT_ANIMATED_WINDOW_MS = 5_000L
    const val MAX_SOUND_DURATION_MS = 10_000L
    const val MAX_FILENAME_LENGTH = 128

    /**
     * Automatic compression loop tiers for animated WebP stickers:
     * 15fps/q75 -> 12fps/q60 -> 10fps/q45 -> 8fps/q30 (plus emergency 6fps/q20 fallback).
     */
    val ANIMATED_COMPRESSION_TIERS: List<AnimatedEncodingTier> = listOf(
        AnimatedEncodingTier(fps = 15, quality = 75),
        AnimatedEncodingTier(fps = 12, quality = 60),
        AnimatedEncodingTier(fps = 10, quality = 45),
        AnimatedEncodingTier(fps = 8, quality = 30),
        AnimatedEncodingTier(fps = 6, quality = 20)
    )

    val SOUND_BITRATE_TIERS_KBPS: List<Int> = listOf(32, 24, 16)

    fun isValidAssetFileName(fileName: String?): Boolean {
        if (fileName.isNullOrBlank()) return false
        if (fileName.length > MAX_FILENAME_LENGTH) return false
        if (fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) return false
        return true
    }

    fun isValidSoundFileName(fileName: String?): Boolean {
        if (!isValidAssetFileName(fileName)) return false
        return fileName!!.endsWith(".opus", ignoreCase = true)
    }

    fun isValidSoundSize(sizeBytes: Long): Boolean = sizeBytes in 1..MAX_SOUND_BYTES

    fun isValidStaticStickerSize(sizeBytes: Long): Boolean = sizeBytes in 1..MAX_STATIC_STICKER_BYTES

    fun isValidAnimatedStickerSize(sizeBytes: Long): Boolean = sizeBytes in 1..MAX_ANIMATED_STICKER_BYTES

    fun isValidTrayIconSize(sizeBytes: Long): Boolean = sizeBytes in 1..MAX_TRAY_ICON_BYTES

    /**
     * Builds the mandatory WhatsApp Ogg Opus sound command chaining `aresample` after `loudnorm`
     * to prevent Ogg granule timestamp gaps.
     */
    fun buildOpusSoundCommand(
        inputPath: String,
        outputPath: String,
        startSec: Double = 0.0,
        durationSec: Double = 10.0,
        bitrateKbps: Int = 32
    ): String {
        val clampedDuration = durationSec.coerceIn(0.1, 10.0)
        val startArg = if (startSec > 0.01) {
            "-ss ${formatSeconds(startSec)} "
        } else {
            ""
        }
        val durationFormatted = if (clampedDuration >= 9.995) "10" else formatSeconds(clampedDuration)
        return buildString {
            append("-y ")
            append(startArg)
            append("-i ").append(quotePath(inputPath)).append(' ')
            append("-t ").append(durationFormatted).append(' ')
            append("-ac 1 ")
            append("-af \"loudnorm,aresample=48000:async=1:first_pts=0\" ")
            append("-c:a libopus ")
            append("-b:a ").append(bitrateKbps).append("k ")
            append("-map_metadata -1 ")
            append(quotePath(outputPath))
        }
    }

    /**
     * Builds the FFmpeg 8-compatible command to convert a video/GIF segment into a 512x512 animated WebP
     * with optional square-crop or fit-with-transparency, corner rounding, first-frame rotation,
     * and optional PNG text overlay. Supports `libwebp_anim` (default) and `libwebp` fallback.
     */
    fun buildAnimatedWebpCommand(
        inputPath: String,
        outputPath: String,
        startSec: Double,
        durationSec: Double,
        firstFrameOffsetSec: Double,
        tier: AnimatedEncodingTier,
        squareCrop: Boolean,
        cornerRadiusPx: Int,
        overlayPngPath: String? = null,
        videoCodec: String = "libwebp_anim"
    ): String {
        val clampedDuration = durationSec.coerceIn(0.25, 10.0)
        val clampedOffset = firstFrameOffsetSec.coerceIn(0.0, (clampedDuration - 0.1).coerceAtLeast(0.0))

        val scaleFilter = if (squareCrop) {
            "scale=512:512:force_original_aspect_ratio=increase,crop=512:512"
        } else {
            "scale=512:512:force_original_aspect_ratio=decrease,pad=512:512:(ow-iw)/2:(oh-ih)/2:color=0x00000000"
        }

        val radiusFilter = if (cornerRadiusPx > 0) {
            val r = cornerRadiusPx.coerceIn(1, 256)
            ",geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(gt(abs(W/2-X),W/2-$r)*gt(abs(H/2-Y),H/2-$r),if(lte(hypot($r-(W/2-abs(W/2-X)),$r-(H/2-abs(H/2-Y))),$r),alpha(X,Y),0),alpha(X,Y))'"
        } else {
            ""
        }

        val baseChain = "fps=${tier.fps},format=rgba,$scaleFilter$radiusFilter"
        val hasLoopRotation = clampedOffset >= 0.08 && clampedOffset < (clampedDuration - 0.08)

        val filterGraph = buildString {
            if (hasLoopRotation) {
                // Rotate loop so the user-selected "First Frame" is frame 0 (WhatsApp rests on frame 0).
                val tailDuration = clampedDuration - clampedOffset
                append("[0:v]")
                append("trim=start=${formatSeconds(startSec + clampedOffset)}:duration=${formatSeconds(tailDuration)},setpts=PTS-STARTPTS,$baseChain[part1];")
                append("[0:v]")
                append("trim=start=${formatSeconds(startSec)}:duration=${formatSeconds(clampedOffset)},setpts=PTS-STARTPTS,$baseChain[part2];")
                append("[part1][part2]concat=n=2:v=1:a=0[base]")
            } else {
                append("[0:v]")
                append("trim=start=${formatSeconds(startSec)}:duration=${formatSeconds(clampedDuration)},setpts=PTS-STARTPTS,$baseChain[base]")
            }

            if (!overlayPngPath.isNullOrBlank()) {
                append(";[base][1:v]overlay=0:0:format=auto[out]")
            }
        }

        val mapTarget = if (!overlayPngPath.isNullOrBlank()) "[out]" else "[base]"

        return buildString {
            append("-y ")
            append("-i ").append(quotePath(inputPath)).append(' ')
            if (!overlayPngPath.isNullOrBlank()) {
                append("-i ").append(quotePath(overlayPngPath)).append(' ')
            }
            append("-filter_complex \"").append(filterGraph).append("\" ")
            append("-map \"").append(mapTarget).append("\" ")
            append("-c:v ").append(videoCodec).append(' ')
            append("-lossless 0 ")
            append("-compression_level 4 ")
            append("-q:v ").append(tier.quality).append(' ')
            append("-loop 0 ")
            append("-an ")
            append("-fps_mode passthrough ")
            append("-t ").append(formatSeconds(clampedDuration)).append(' ')
            append("-map_metadata -1 ")
            append("-f webp ")
            append(quotePath(outputPath))
        }
    }

    fun formatSeconds(seconds: Double): String =
        String.format(Locale.US, "%.3f", seconds.coerceAtLeast(0.0))

    fun quotePath(path: String): String = "\"${path.replace("\"", "\\\"")}\""
}
