package app.slap.stickers.media

import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PlaybackSpeed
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
    const val DEFAULT_MIC_LATENCY_TRIM_MS = 120L
    const val MIN_VOICEOVER_DURATION_MS = 300L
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
     * Maximum allowed source clip span in milliseconds so the transformed output
     * (after speed scaling and optional boomerang doubling) never exceeds WhatsApp's 10s limit.
     */
    fun maxAnimatedSourceSpanMs(
        speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
        loopMode: LoopMode = LoopMode.NORMAL
    ): Long {
        val loopFactor = if (loopMode == LoopMode.BOOMERANG) 2.0 else 1.0
        return ((MAX_ANIMATED_DURATION_MS * speed.factor) / loopFactor)
            .toLong()
            .coerceIn(300L, 20_000L)
    }

    /**
     * Effective output duration in seconds after applying [speed] and [loopMode],
     * strictly clamped within WhatsApp's animated sticker budget `[0.25, 10.0]`.
     */
    fun effectiveAnimatedOutputDurationSec(
        sourceSpanSec: Double,
        speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
        loopMode: LoopMode = LoopMode.NORMAL
    ): Double {
        val loopFactor = if (loopMode == LoopMode.BOOMERANG) 2.0 else 1.0
        return ((sourceSpanSec.coerceAtLeast(0.0) / speed.factor) * loopFactor).coerceIn(0.25, 10.0)
    }

    /**
     * Clamps an audio trim window `[startMs, endMs]` within `[0, totalDurationMs]`,
     * guaranteeing a span in `[minSpanMs, min(maxWindowMs, totalDurationMs)]`.
     */
    fun clampAudioTrimWindow(
        startMs: Long,
        endMs: Long,
        totalDurationMs: Long,
        maxWindowMs: Long = MAX_SOUND_DURATION_MS,
        minSpanMs: Long = 300L
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(1L)
        val safeMaxWindow = maxWindowMs.coerceIn(1L, MAX_SOUND_DURATION_MS).coerceAtMost(safeTotal)
        val safeMinSpan = minSpanMs.coerceIn(1L, safeMaxWindow)
        val clampedStart = startMs.coerceIn(0L, (safeTotal - safeMinSpan).coerceAtLeast(0L))
        val minEnd = (clampedStart + safeMinSpan).coerceAtMost(safeTotal)
        val maxEnd = (clampedStart + safeMaxWindow).coerceAtMost(safeTotal)
        val clampedEnd = endMs.coerceIn(minEnd, maxEnd)
        return clampedStart to clampedEnd
    }

    /**
     * Translates an existing audio trim window by [deltaMs] while keeping its span constant
     * and clamped within `[0, totalDurationMs]`.
     */
    fun translateAudioTrimWindow(
        currentStartMs: Long,
        currentEndMs: Long,
        deltaMs: Long,
        totalDurationMs: Long,
        maxWindowMs: Long = MAX_SOUND_DURATION_MS
    ): Pair<Long, Long> {
        val (normStart, normEnd) = clampAudioTrimWindow(
            startMs = currentStartMs,
            endMs = currentEndMs,
            totalDurationMs = totalDurationMs,
            maxWindowMs = maxWindowMs
        )
        val safeTotal = totalDurationMs.coerceAtLeast(1L)
        val span = (normEnd - normStart).coerceAtLeast(0L)
        val maxStart = (safeTotal - span).coerceAtLeast(0L)
        val newStart = (normStart + deltaMs).coerceIn(0L, maxStart)
        val newEnd = (newStart + span).coerceAtMost(safeTotal)
        return newStart to newEnd
    }

    /**
     * Computes a latency-compensated `[startMs, endMs]` trim window for a recorded voiceover clip.
     * Trims up to [latencyTrimMs] from the front to align recorded audio tightly with the animation
     * loop while guaranteeing short clips never produce `<= 0ms` or out-of-bounds trim windows.
     */
    fun computeVoiceoverLatencyTrimWindow(
        recordedDurationMs: Long,
        maxWindowMs: Long = MAX_SOUND_DURATION_MS,
        latencyTrimMs: Long = DEFAULT_MIC_LATENCY_TRIM_MS,
        minDurationMs: Long = MIN_VOICEOVER_DURATION_MS
    ): Pair<Long, Long> {
        val safeTotal = recordedDurationMs.coerceAtLeast(1L)
        val safeMaxWindow = maxWindowMs.coerceIn(1L, MAX_SOUND_DURATION_MS).coerceAtMost(safeTotal)
        val safeMinDur = minDurationMs.coerceIn(1L, safeMaxWindow)
        val safeLatency = latencyTrimMs.coerceAtLeast(0L)
        val maxAllowedTrim = (safeTotal - safeMinDur).coerceAtLeast(0L)
        val appliedTrim = safeLatency.coerceAtMost(maxAllowedTrim)
        val endMs = (appliedTrim + safeMaxWindow).coerceAtMost(safeTotal)
        val finalEnd = endMs.coerceAtLeast((appliedTrim + 1L).coerceAtMost(safeTotal))
        return appliedTrim to finalEnd
    }

    /**
     * Builds the mandatory WhatsApp Ogg Opus sound command chaining `aresample` after `loudnorm`
     * to prevent Ogg granule timestamp gaps. Always strips video/subtitle/data streams (`-vn -sn -dn`)
     * so MP4 clips and MP3s with embedded album art encode reliably, and supports pure-FFmpeg 8.1.3
     * audio FX presets, playback speed, and reverse/boomerang loop modes.
     */
    fun buildOpusSoundCommand(
        inputPath: String,
        outputPath: String,
        startSec: Double = 0.0,
        durationSec: Double = 10.0,
        bitrateKbps: Int = 32,
        fxPreset: AudioFxPreset = AudioFxPreset.NORMAL,
        speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
        loopMode: LoopMode = LoopMode.NORMAL
    ): String {
        val hasTransform = speed != PlaybackSpeed.NORMAL || loopMode != LoopMode.NORMAL
        val clampedSrcSec = if (hasTransform) {
            val maxSrcSec = maxAnimatedSourceSpanMs(speed, loopMode) / 1000.0
            durationSec.coerceIn(0.1, maxSrcSec)
        } else {
            durationSec.coerceIn(0.1, 10.0)
        }
        val outDurationSec = if (hasTransform) {
            effectiveAnimatedOutputDurationSec(clampedSrcSec, speed, loopMode).coerceAtMost(10.0)
        } else {
            clampedSrcSec
        }
        val startArg = if (startSec > 0.01) {
            "-ss ${formatSeconds(startSec)} "
        } else {
            ""
        }
        val durationFormatted = if (outDurationSec >= 9.995) "10" else formatSeconds(outDurationSec)
        val fxChain = audioFxFilterChain(fxPreset)

        if (loopMode == LoopMode.BOOMERANG) {
            val speedPart = if (speed != PlaybackSpeed.NORMAL) {
                ",atempo=${formatSeconds(speed.factor)}"
            } else {
                ""
            }
            val filterGraph = buildString {
                append("[0:a]asetpts=PTS-STARTPTS,atrim=duration=${formatSeconds(clampedSrcSec)},asetpts=PTS-STARTPTS$speedPart,asplit=2[afwd][arev_in];")
                append("[arev_in]areverse,asetpts=PTS-STARTPTS[arev];")
                append("[afwd][arev]concat=n=2:v=0:a=1,$fxChain[aout]")
            }
            return buildString {
                append("-y ")
                append(startArg)
                append("-i ").append(quotePath(inputPath)).append(' ')
                append("-vn -sn -dn ")
                append("-filter_complex \"").append(filterGraph).append("\" ")
                append("-map \"[aout]\" ")
                append("-t ").append(durationFormatted).append(' ')
                append("-ac 1 ")
                append("-c:a libopus ")
                append("-b:a ").append(bitrateKbps).append("k ")
                append("-map_metadata -1 ")
                append(quotePath(outputPath))
            }
        }

        val fullFilterChain = buildString {
            if (hasTransform) {
                append("asetpts=PTS-STARTPTS,atrim=duration=${formatSeconds(clampedSrcSec)},asetpts=PTS-STARTPTS,")
                if (speed != PlaybackSpeed.NORMAL) {
                    append("atempo=${formatSeconds(speed.factor)},")
                }
                if (loopMode == LoopMode.REVERSE) {
                    append("areverse,")
                }
            }
            append(fxChain)
        }

        return buildString {
            append("-y ")
            append(startArg)
            append("-i ").append(quotePath(inputPath)).append(' ')
            append("-vn -sn -dn ")
            append("-t ").append(durationFormatted).append(' ')
            append("-ac 1 ")
            append("-af \"").append(fullFilterChain).append("\" ")
            append("-c:a libopus ")
            append("-b:a ").append(bitrateKbps).append("k ")
            append("-map_metadata -1 ")
            append(quotePath(outputPath))
        }
    }

    private fun audioFxFilterChain(fxPreset: AudioFxPreset): String = when (fxPreset) {
        AudioFxPreset.NORMAL ->
            "loudnorm,aresample=48000:async=1:first_pts=0"
        AudioFxPreset.CHIPMUNK ->
            "aresample=48000,asetrate=67200,aresample=48000,atempo=0.7143,loudnorm,aresample=48000:async=1:first_pts=0"
        AudioFxPreset.DEEP ->
            "aresample=48000,asetrate=34560,aresample=48000,atempo=1.3889,loudnorm,aresample=48000:async=1:first_pts=0"
        AudioFxPreset.BASS_BOOST ->
            "bass=g=11:f=100:w=0.6,alimiter=limit=0.9:attack=5:release=50,loudnorm,aresample=48000:async=1:first_pts=0"
    }

    /**
     * Builds the FFmpeg 8-compatible command to convert a video/GIF segment into a 512x512 animated WebP
     * with optional speed scaling, reverse/boomerang loop modes, square-crop or fit-with-transparency,
     * single-pass corner rounding, first-frame rotation, and optional PNG text overlay.
     * Supports `libwebp_anim` (default) and `libwebp` fallback.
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
        videoCodec: String = "libwebp_anim",
        speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
        loopMode: LoopMode = LoopMode.NORMAL,
        isGifInput: Boolean = false
    ): String {
        val safeStartSec = startSec.coerceAtLeast(0.0)
        val useFastInputSeek = safeStartSec > 0.01 && !isGifInput
        val localStart = if (useFastInputSeek) 0.0 else safeStartSec

        val maxSrcSec = maxAnimatedSourceSpanMs(speed, loopMode) / 1000.0
        val clampedSrcSec = durationSec.coerceIn(0.25, maxSrcSec)
        val outDurationSec = effectiveAnimatedOutputDurationSec(clampedSrcSec, speed, loopMode)

        val scaleFilter = if (squareCrop) {
            "scale=512:512:force_original_aspect_ratio=increase,crop=512:512"
        } else {
            "scale=512:512:force_original_aspect_ratio=decrease,pad=512:512:(ow-iw)/2:(oh-ih)/2:color=0x00000000"
        }

        val ptsExpr = if (speed == PlaybackSpeed.NORMAL) {
            "PTS-STARTPTS"
        } else {
            "${formatSeconds(1.0 / speed.factor)}*(PTS-STARTPTS)"
        }

        val scaledOffset = (firstFrameOffsetSec.coerceAtLeast(0.0) / speed.factor)
            .coerceIn(0.0, (outDurationSec - 0.1).coerceAtLeast(0.0))
        val hasLoopRotation = loopMode == LoopMode.NORMAL &&
            scaledOffset >= 0.08 &&
            scaledOffset < (outDurationSec - 0.08)

        var currentLabel = "[timed]"
        val filterGraph = buildString {
            // Stage 1: Trim -> Speed -> FPS -> RGBA -> 512x512 BEFORE any reverse/split to bound RAM
            append("[0:v]trim=start=${formatSeconds(localStart)}:duration=${formatSeconds(clampedSrcSec)},")
            append("setpts=$ptsExpr,fps=${tier.fps},format=rgba,$scaleFilter[norm]")

            // Stage 2: Loop mode / first-frame rotation -> monotonic PTS
            when (loopMode) {
                LoopMode.BOOMERANG -> {
                    append(";[norm]split=2[fwd][rev_in];")
                    append("[rev_in]reverse,setpts=PTS-STARTPTS[rev];")
                    append("[fwd][rev]concat=n=2:v=1:a=0[base];")
                    append("[base]setpts=N/(${tier.fps}*TB)[timed]")
                }
                LoopMode.REVERSE -> {
                    append(";[norm]reverse,setpts=N/(${tier.fps}*TB)[timed]")
                }
                LoopMode.NORMAL -> {
                    if (hasLoopRotation) {
                        val tailDuration = outDurationSec - scaledOffset
                        append(";[norm]split=2[rot1][rot2];")
                        append("[rot1]trim=start=${formatSeconds(scaledOffset)}:duration=${formatSeconds(tailDuration)},setpts=PTS-STARTPTS[part1];")
                        append("[rot2]trim=start=0.000:duration=${formatSeconds(scaledOffset)},setpts=PTS-STARTPTS[part2];")
                        append("[part1][part2]concat=n=2:v=1:a=0[base];")
                        append("[base]setpts=N/(${tier.fps}*TB)[timed]")
                    } else {
                        append(";[norm]setpts=N/(${tier.fps}*TB)[timed]")
                    }
                }
            }

            // Stage 3: Single-pass optional rounded corners + optional text overlay PNG
            if (cornerRadiusPx > 0) {
                val r = cornerRadiusPx.coerceIn(1, 256)
                append(";${currentLabel}geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(gt(abs(W/2-X),W/2-$r)*gt(abs(H/2-Y),H/2-$r),if(lte(hypot($r-(W/2-abs(W/2-X)),$r-(H/2-abs(H/2-Y))),$r),alpha(X,Y),0),alpha(X,Y))'[rounded]")
                currentLabel = "[rounded]"
            }

            if (!overlayPngPath.isNullOrBlank()) {
                append(";${currentLabel}[1:v]overlay=0:0:format=auto:eof_action=repeat[out]")
                currentLabel = "[out]"
            }
        }

        return buildString {
            append("-y ")
            if (useFastInputSeek) {
                append("-ss ").append(formatSeconds(safeStartSec)).append(' ')
            }
            append("-i ").append(quotePath(inputPath)).append(' ')
            if (!overlayPngPath.isNullOrBlank()) {
                append("-i ").append(quotePath(overlayPngPath)).append(' ')
            }
            append("-filter_complex \"").append(filterGraph).append("\" ")
            append("-map \"").append(currentLabel).append("\" ")
            append("-c:v ").append(videoCodec).append(' ')
            append("-lossless 0 ")
            append("-compression_level 4 ")
            append("-q:v ").append(tier.quality).append(' ')
            append("-loop 0 ")
            append("-an ")
            append("-fps_mode passthrough ")
            append("-t ").append(formatSeconds(outDurationSec)).append(' ')
            append("-map_metadata -1 ")
            append("-f webp ")
            append(quotePath(outputPath))
        }
    }

    fun formatSeconds(seconds: Double): String =
        String.format(Locale.US, "%.3f", seconds.coerceAtLeast(0.0))

    fun quotePath(path: String): String = "\"${path.replace("\"", "\\\"")}\""
}
