package app.slap.stickers.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PlaybackSpeed
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class MediaProbeInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val isGif: Boolean
)

data class AnimatedEncodeResult(
    val outputFile: File,
    val sizeBytes: Long,
    val tierUsed: AnimatedEncodingTier
)

data class OpusEncodeResult(
    val outputFile: File,
    val sizeBytes: Long,
    val durationMs: Long,
    val bitrateKbps: Int
)

object MediaEncoder {
    private const val TAG = "MediaEncoder"
    const val FILMSTRIP_THUMB_MAX_PX = 144

    fun workDir(context: Context): File = File(context.cacheDir, "slap_work").apply { mkdirs() }

    /**
     * Best-effort cleanup of stale temporary files/directories in `cacheDir/slap_work`.
     */
    fun cleanupStaleWorkFiles(
        context: Context,
        maxAgeMs: Long = 24 * 60 * 60 * 1000L
    ) {
        try {
            val dir = File(context.cacheDir, "slap_work")
            if (!dir.exists() || !dir.isDirectory) return
            val cutoff = System.currentTimeMillis() - maxAgeMs.coerceAtLeast(0L)
            dir.listFiles()?.forEach { entry ->
                try {
                    if (entry.lastModified() < cutoff) {
                        if (entry.isDirectory) entry.deleteRecursively() else entry.delete()
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Saves a Bitmap losslessly as PNG to [outFile] on Dispatchers.IO (used for non-destructive static edit drafts).
     */
    suspend fun saveBitmapAsPng(bitmap: Bitmap, outFile: File): File = withContext(Dispatchers.IO) {
        try {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    throw IllegalStateException("Failed to compress bitmap to PNG.")
                }
            }
            outFile
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "saveBitmapAsPng failed for ${outFile.name}", t)
            throw IllegalStateException(t.localizedMessage ?: "Failed to save PNG draft.", t)
        }
    }

    /**
     * Copies any content:// URI from Photo Picker or OpenDocument/GetContent directly into context.cacheDir
     * on Dispatchers.IO without calling takePersistableUriPermission().
     */
    suspend fun copyUriToTempFile(
        context: Context,
        uri: Uri,
        prefix: String,
        fallbackExtension: String
    ): File = withContext(Dispatchers.IO) {
        try {
            val ext = resolveExtension(context, uri, fallbackExtension)
            val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
            val outFile = File(workDir(context), "${prefix}_${System.currentTimeMillis()}_$nonce.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Unable to open selected file stream.")

            if (!outFile.exists() || outFile.length() == 0L) {
                outFile.delete()
                throw IllegalStateException("Selected file is empty or unreadable.")
            }
            outFile
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "copyUriToTempFile failed for $uri", t)
            throw IllegalStateException(t.localizedMessage ?: "Failed to import selected file.", t)
        }
    }

    private fun resolveExtension(context: Context, uri: Uri, fallback: String): String {
        val mime = try {
            context.contentResolver.getType(uri)?.lowercase().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        when {
            mime.contains("gif") -> return "gif"
            mime.contains("webp") -> return "webp"
            mime.contains("mp4") -> return "mp4"
            mime.contains("webm") -> return "webm"
            mime.contains("ogg") || mime.contains("opus") -> return "opus"
            mime.contains("mpeg") || mime.contains("mp3") -> return "mp3"
            mime.contains("wav") -> return "wav"
            mime.contains("aac") || mime.contains("m4a") || mime.contains("mp4a") -> return "m4a"
            mime.contains("png") -> return "png"
            mime.contains("jpeg") || mime.contains("jpg") -> return "jpg"
        }
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0).orEmpty()
                    val dot = name.lastIndexOf('.')
                    if (dot in 1 until name.lastIndex) {
                        val parsed = name.substring(dot + 1).lowercase().filter { it.isLetterOrDigit() }.take(6)
                        if (parsed.isNotEmpty()) return parsed
                    }
                }
            }
        } catch (_: Throwable) {
            // Fall back cleanly if provider doesn't support DISPLAY_NAME query
        }
        return fallback
    }

    /**
     * Encodes any Bitmap into an exact 512x512 transparent WebP strictly <= 100 KB,
     * stepping quality down automatically if needed.
     */
    suspend fun encodeStaticStickerWebp(
        source: Bitmap,
        outputFile: File
    ): Long = withContext(Dispatchers.IO) {
        val target = WhatsAppConstraints.STICKER_DIMENSION_PX
        val normalized = if (source.width == target && source.height == target && source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            val out = createBitmap(target, target)
            val canvas = Canvas(out)
            canvas.drawColor(Color.TRANSPARENT)
            val scale = min(target.toFloat() / source.width.coerceAtLeast(1), target.toFloat() / source.height.coerceAtLeast(1))
            val w = source.width * scale
            val h = source.height * scale
            val left = (target - w) / 2f
            val top = (target - h) / 2f
            canvas.drawBitmap(source, null, RectF(left, top, left + w, top + h), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            out
        }

        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

        val qualities = intArrayOf(95, 88, 80, 72, 64, 54, 44, 34, 24, 15, 8)
        var bestBytes: ByteArray? = null
        try {
            for (q in qualities) {
                val bytes = ByteArrayOutputStream().use { baos ->
                    normalized.compress(format, q, baos)
                    baos.toByteArray()
                }
                bestBytes = bytes
                if (WhatsAppConstraints.isValidStaticStickerSize(bytes.size.toLong())) {
                    break
                }
            }
        } finally {
            if (normalized !== source) {
                normalized.recycle()
            }
        }

        val finalBytes = bestBytes ?: throw IllegalStateException("Failed to encode static WebP.")
        if (!WhatsAppConstraints.isValidStaticStickerSize(finalBytes.size.toLong())) {
            throw IllegalStateException("Sticker could not be compressed under 100 KB.")
        }
        FileOutputStream(outputFile).use { it.write(finalBytes) }
        finalBytes.size.toLong()
    }

    /**
     * Runs the mandatory automatic compression loop for animated WebP stickers:
     * 15fps/q75 -> 12fps/q60 -> 10fps/q45 -> 8fps/q30 (and emergency 6fps/q20)
     * until strictly <= 500 KB. Falls back from `libwebp_anim` to `libwebp` if needed.
     */
    suspend fun encodeAnimatedStickerWebp(
        inputFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        firstFrameMs: Long,
        squareCrop: Boolean,
        cornerRadiusPx: Int,
        overlayPngFile: File? = null,
        onTierAttempt: ((AnimatedEncodingTier) -> Unit)? = null,
        speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
        loopMode: LoopMode = LoopMode.NORMAL,
        isGifInput: Boolean = inputFile.extension.equals("gif", ignoreCase = true)
    ): AnimatedEncodeResult = withContext(Dispatchers.IO) {
        val maxSpanMs = WhatsAppConstraints.maxAnimatedSourceSpanMs(speed, loopMode)
        val durationMs = (endMs - startMs).coerceIn(250L, maxSpanMs)
        val firstOffsetMs = (firstFrameMs - startMs).coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L))

        val startSec = startMs.coerceAtLeast(0L) / 1000.0
        val durationSec = durationMs / 1000.0
        val firstOffsetSec = firstOffsetMs / 1000.0

        var activeCodec = "libwebp_anim"
        var lastError = "Encoding failed"

        for (tier in WhatsAppConstraints.ANIMATED_COMPRESSION_TIERS) {
            onTierAttempt?.invoke(tier)
            if (outputFile.exists()) outputFile.delete()

            var cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
                inputPath = inputFile.absolutePath,
                outputPath = outputFile.absolutePath,
                startSec = startSec,
                durationSec = durationSec,
                firstFrameOffsetSec = firstOffsetSec,
                tier = tier,
                squareCrop = squareCrop,
                cornerRadiusPx = cornerRadiusPx,
                overlayPngPath = overlayPngFile?.takeIf { it.exists() }?.absolutePath,
                videoCodec = activeCodec,
                speed = speed,
                loopMode = loopMode,
                isGifInput = isGifInput
            )

            try {
                var session = FFmpegKit.execute(cmd)

                // If libwebp_anim is unavailable on a build, retry immediately with libwebp
                if (!ReturnCode.isSuccess(session.returnCode) && activeCodec == "libwebp_anim") {
                    val tail = extractLastErrorLines(session.output, session.failStackTrace)
                    if (tail.contains("Unknown encoder", ignoreCase = true) ||
                        tail.contains("libwebp_anim", ignoreCase = true)
                    ) {
                        Log.w(TAG, "libwebp_anim unavailable, falling back to libwebp. cmd=$cmd | $tail")
                        activeCodec = "libwebp"
                        if (outputFile.exists()) outputFile.delete()
                        cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
                            inputPath = inputFile.absolutePath,
                            outputPath = outputFile.absolutePath,
                            startSec = startSec,
                            durationSec = durationSec,
                            firstFrameOffsetSec = firstOffsetSec,
                            tier = tier,
                            squareCrop = squareCrop,
                            cornerRadiusPx = cornerRadiusPx,
                            overlayPngPath = overlayPngFile?.takeIf { it.exists() }?.absolutePath,
                            videoCodec = activeCodec,
                            speed = speed,
                            loopMode = loopMode,
                            isGifInput = isGifInput
                        )
                        session = FFmpegKit.execute(cmd)
                    }
                }

                if (ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 0) {
                    val size = outputFile.length()
                    if (WhatsAppConstraints.isValidAnimatedStickerSize(size)) {
                        return@withContext AnimatedEncodeResult(
                            outputFile = outputFile,
                            sizeBytes = size,
                            tierUsed = tier
                        )
                    }
                    lastError = "Output ${size / 1024} KB exceeded 500 KB at ${tier.fps}fps/q${tier.quality}"
                } else {
                    val stderrTail = extractLastErrorLines(session.output, session.failStackTrace)
                    Log.e(TAG, "Animated WebP FFmpeg failed. cmd=$cmd\nstderr=$stderrTail")
                    lastError = stderrTail
                    // Do not keep retrying lower FPS tiers on a hard FFmpeg argument/codec error
                    if (stderrTail.contains("Unrecognized option", ignoreCase = true) ||
                        stderrTail.contains("Unknown encoder", ignoreCase = true) ||
                        stderrTail.contains("Option not found", ignoreCase = true)
                    ) {
                        throw IllegalStateException("FFmpeg error: $stderrTail")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "FFmpegKit.execute threw during animated WebP encode. cmd=$cmd", t)
                throw IllegalStateException("FFmpeg native encoder error: ${t.localizedMessage ?: t.javaClass.simpleName}", t)
            }
        }
        throw IllegalStateException("Could not fit animated sticker under 500 KB: $lastError")
    }

    /**
     * Encodes any audio/video source to WhatsApp-compliant mono Ogg Opus (.opus) using the exact
     * mandatory loudnorm + aresample filter chain to avoid Ogg granule timestamp gaps.
     */
    suspend fun encodeSoundToOpus(
        inputFile: File,
        outputFile: File,
        startMs: Long = 0L,
        durationMs: Long = WhatsAppConstraints.MAX_SOUND_DURATION_MS,
        fxPreset: AudioFxPreset = AudioFxPreset.NORMAL,
        speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
        loopMode: LoopMode = LoopMode.NORMAL
    ): OpusEncodeResult = withContext(Dispatchers.IO) {
        val hasTransform = speed != PlaybackSpeed.NORMAL || loopMode != LoopMode.NORMAL
        val maxSpanMs = if (hasTransform) {
            WhatsAppConstraints.maxAnimatedSourceSpanMs(speed, loopMode)
        } else {
            WhatsAppConstraints.MAX_SOUND_DURATION_MS
        }
        val clampedDurationMs = durationMs.coerceIn(200L, maxSpanMs)
        val startSec = startMs.coerceAtLeast(0L) / 1000.0
        val durationSec = clampedDurationMs / 1000.0
        val expectedOutMs = if (hasTransform) {
            (WhatsAppConstraints.effectiveAnimatedOutputDurationSec(durationSec, speed, loopMode) * 1000.0)
                .toLong()
                .coerceIn(200L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        } else {
            clampedDurationMs.coerceAtMost(WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        }

        var lastError = "Audio encoding failed"
        for (bitrate in WhatsAppConstraints.SOUND_BITRATE_TIERS_KBPS) {
            if (outputFile.exists()) outputFile.delete()
            val cmd = WhatsAppConstraints.buildOpusSoundCommand(
                inputPath = inputFile.absolutePath,
                outputPath = outputFile.absolutePath,
                startSec = startSec,
                durationSec = durationSec,
                bitrateKbps = bitrate,
                fxPreset = fxPreset,
                speed = speed,
                loopMode = loopMode
            )
            try {
                val session = FFmpegKit.execute(cmd)
                if (ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 0) {
                    val size = outputFile.length()
                    if (WhatsAppConstraints.isValidSoundSize(size)) {
                        val probedDuration = probeDurationMs(outputFile).takeIf { it > 0L } ?: expectedOutMs
                        return@withContext OpusEncodeResult(
                            outputFile = outputFile,
                            sizeBytes = size,
                            durationMs = probedDuration.coerceAtMost(WhatsAppConstraints.MAX_SOUND_DURATION_MS),
                            bitrateKbps = bitrate
                        )
                    }
                    lastError = "Opus file ${size / 1024} KB exceeded 256 KB at ${bitrate}k"
                } else {
                    val stderrTail = extractLastErrorLines(session.output, session.failStackTrace)
                    Log.e(TAG, "Opus FFmpeg failed. cmd=$cmd\nstderr=$stderrTail")
                    lastError = stderrTail
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "FFmpegKit.execute threw during Opus encode. cmd=$cmd", t)
                throw IllegalStateException("FFmpeg native audio encoder error: ${t.localizedMessage ?: t.javaClass.simpleName}", t)
            }
        }
        throw IllegalStateException("Unable to encode valid WhatsApp Opus sound: $lastError")
    }

    private fun extractLastErrorLines(output: String?, failStackTrace: String?, maxLines: Int = 3): String {
        val raw = output?.takeIf { it.isNotBlank() } ?: failStackTrace.orEmpty()
        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return "FFmpeg exited with error"
        return lines.takeLast(maxLines).joinToString(" | ")
    }

    suspend fun probeMediaInfo(file: File): MediaProbeInfo = withContext(Dispatchers.IO) {
        val isGif = file.extension.equals("gif", ignoreCase = true)
        var durationMs = 0L
        var width = 512
        var height = 512
        var hasAudio = false

        // First try Android MediaMetadataRetriever (fast, zero native risk)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: width
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: height
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "MediaMetadataRetriever probe fallback for ${file.name}", t)
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }

        // Supplement with FFprobeKit whenever MMR reports missing audio, zero duration, or GIF input
        if (durationMs <= 0L || !hasAudio || isGif) {
            try {
                val infoSession = FFprobeKit.getMediaInformation(file.absolutePath)
                val mediaInfo = infoSession.mediaInformation
                if (mediaInfo != null) {
                    mediaInfo.duration?.toDoubleOrNull()?.let { sec ->
                        val probed = (sec * 1000.0).toLong()
                        if (probed > 0L) durationMs = probed
                    }
                    mediaInfo.streams?.forEach { stream ->
                        when (stream.type) {
                            "video" -> {
                                stream.width?.toInt()?.takeIf { it > 0 }?.let { width = it }
                                stream.height?.toInt()?.takeIf { it > 0 }?.let { height = it }
                            }
                            "audio" -> hasAudio = true
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.e(TAG, "FFprobeKit probe failed for ${file.name}", t)
            }
        }

        MediaProbeInfo(
            durationMs = if (durationMs > 0L) durationMs.coerceAtLeast(300L) else if (isGif) 3_000L else 0L,
            width = width.coerceAtLeast(1),
            height = height.coerceAtLeast(1),
            hasAudio = hasAudio && !isGif,
            isGif = isGif
        )
    }

    private fun probeDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val mmrDur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (mmrDur > 0L) return mmrDur
        } catch (_: Throwable) {
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
        return try {
            val info = FFprobeKit.getMediaInformation(file.absolutePath).mediaInformation
            info?.duration?.toDoubleOrNull()?.let { (it * 1000.0).toLong() } ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    /**
     * Lightweight pure-Kotlin RIFF/VP8X/ANIM header check to identify animated WebP files
     * without invoking native decoders.
     */
    fun isAnimatedWebpFile(file: File): Boolean {
        if (!file.exists() || !file.isFile) return false
        val fileLen = file.length()
        if (fileLen < 20L) return false
        return try {
            val maxRead = min(fileLen, 4096L).toInt()
            val header = ByteArray(maxRead)
            val bytesRead = file.inputStream().use { input ->
                var total = 0
                while (total < maxRead) {
                    val n = input.read(header, total, maxRead - total)
                    if (n <= 0) break
                    total += n
                }
                total
            }
            if (bytesRead < 20) return false
            if (header[0] != 'R'.code.toByte() || header[1] != 'I'.code.toByte() ||
                header[2] != 'F'.code.toByte() || header[3] != 'F'.code.toByte()
            ) return false
            if (header[8] != 'W'.code.toByte() || header[9] != 'E'.code.toByte() ||
                header[10] != 'B'.code.toByte() || header[11] != 'P'.code.toByte()
            ) return false

            var offset = 12
            while (offset + 8 <= bytesRead) {
                val c0 = header[offset].toInt().toChar()
                val c1 = header[offset + 1].toInt().toChar()
                val c2 = header[offset + 2].toInt().toChar()
                val c3 = header[offset + 3].toInt().toChar()
                val chunkSize = (header[offset + 4].toInt() and 0xFF) or
                    ((header[offset + 5].toInt() and 0xFF) shl 8) or
                    ((header[offset + 6].toInt() and 0xFF) shl 16) or
                    ((header[offset + 7].toInt() and 0xFF) shl 24)
                if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == 'X') {
                    if (chunkSize >= 10 && offset + 8 < bytesRead) {
                        val flags = header[offset + 8].toInt() and 0xFF
                        if ((flags and 0x02) != 0) return true
                    }
                } else if (c0 == 'A' && c1 == 'N' && c2 == 'I' && c3 == 'M') {
                    return true
                }
                if (chunkSize < 0) break
                val paddedSize = chunkSize.toLong() + (chunkSize.toLong() and 1L)
                val nextOffset = offset.toLong() + 8L + paddedSize
                if (nextOffset <= offset.toLong() || nextOffset > bytesRead.toLong()) break
                offset = nextOffset.toInt()
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Computes monotonic midpoint sample timestamps in microseconds strictly before EOF
     * so every filmstrip slot aligns with its visual cell and never drops the final frame.
     */
    fun computeFilmstripSampleTimesUs(durationMs: Long, count: Int = 8): List<Long> {
        if (count <= 0) return emptyList()
        val safeCount = count.coerceIn(1, 12)
        val safeDurMs = durationMs.coerceAtLeast(300L)
        val maxSampleMs = (safeDurMs - 16L).coerceAtLeast(0L)
        return List(safeCount) { i ->
            val sampleMs = ((safeDurMs * (i + 0.5)) / safeCount)
                .toLong()
                .coerceIn(0L, maxSampleMs)
            sampleMs * 1000L
        }
    }

    /**
     * Downsamples an oversized filmstrip frame proportionally to at most [maxDimPx] on both axes
     * (preventing API 26 full-resolution OOMs) and recycles [source] iff a scaled copy is allocated.
     */
    fun downsampleFilmstripFrame(
        source: Bitmap,
        maxDimPx: Int = FILMSTRIP_THUMB_MAX_PX
    ): Bitmap {
        val safeMax = maxDimPx.coerceAtLeast(16)
        val srcW = source.width
        val srcH = source.height
        if (srcW <= 0 || srcH <= 0 || (srcW <= safeMax && srcH <= safeMax)) {
            return source
        }
        val scale = min(safeMax.toFloat() / srcW.toFloat(), safeMax.toFloat() / srcH.toFloat())
        val targetW = (srcW * scale).toInt().coerceIn(1, safeMax)
        val targetH = (srcH * scale).toInt().coerceIn(1, safeMax)
        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        if (scaled !== source && !source.isRecycled) {
            source.recycle()
        }
        return scaled
    }

    suspend fun extractFilmstripThumbnails(
        file: File,
        durationMs: Long,
        count: Int = 8
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        if (count <= 0 || !file.exists() || !file.isFile) {
            return@withContext emptyList()
        }
        val sampleTimesUs = computeFilmstripSampleTimesUs(durationMs, count)
        if (sampleTimesUs.isEmpty()) return@withContext emptyList()

        val safeDuration = durationMs.coerceAtLeast(300L)
        val primaryOption = if (safeDuration <= 6_000L) {
            MediaMetadataRetriever.OPTION_CLOSEST
        } else {
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        }
        val results = mutableListOf<Bitmap>()
        val retriever = MediaMetadataRetriever()
        try {
            coroutineContext.ensureActive()
            retriever.setDataSource(file.absolutePath)
            for (timeUs in sampleTimesUs) {
                coroutineContext.ensureActive()
                var rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        primaryOption,
                        FILMSTRIP_THUMB_MAX_PX,
                        FILMSTRIP_THUMB_MAX_PX
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, primaryOption)
                }
                if (rawFrame == null && primaryOption != MediaMetadataRetriever.OPTION_CLOSEST) {
                    coroutineContext.ensureActive()
                    rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST,
                            FILMSTRIP_THUMB_MAX_PX,
                            FILMSTRIP_THUMB_MAX_PX
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    }
                }
                if (rawFrame != null) {
                    results.add(downsampleFilmstripFrame(rawFrame, FILMSTRIP_THUMB_MAX_PX))
                }
            }
            results
        } catch (t: Throwable) {
            if (t is CancellationException) {
                results.forEach { bmp ->
                    if (!bmp.isRecycled) bmp.recycle()
                }
                results.clear()
                throw t
            }
            Log.w(TAG, "Filmstrip extraction skipped for ${file.name}", t)
            results.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            results.clear()
            emptyList()
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun extractSingleFrame(file: File, timeMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val timeUs = timeMs.coerceAtLeast(0L) * 1000L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, 512, 512)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "Single frame extraction failed at ${timeMs}ms", t)
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Decodes mono 2 kHz PCM via FFmpegKit (capped at 10 minutes via `-t 600` to prevent OOM)
     * to produce crisp, normalized waveform bars [0.08f..1f] for the compact waveform trimmer.
     * Always degrades gracefully to a placeholder waveform on non-cancellation Throwable.
     */
    suspend fun extractWaveformPeaks(
        context: Context,
        audioFile: File,
        bucketCount: Int = 48
    ): List<Float> = withContext(Dispatchers.IO) {
        val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
        val pcmFile = File(workDir(context), "wf_${System.currentTimeMillis()}_$nonce.pcm")
        try {
            val cmd = "-y -i ${WhatsAppConstraints.quotePath(audioFile.absolutePath)} -vn -sn -dn -t 600 -ac 1 -ar 2000 -f s16le ${WhatsAppConstraints.quotePath(pcmFile.absolutePath)}"
            val session = FFmpegKit.execute(cmd)
            if (!ReturnCode.isSuccess(session.returnCode) || !pcmFile.exists() || pcmFile.length() < 4) {
                return@withContext defaultWaveform(bucketCount)
            }
            val bytes = pcmFile.readBytes()
            val sampleCount = bytes.size / 2
            if (sampleCount <= 0) return@withContext defaultWaveform(bucketCount)

            val shortBuf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val samplesPerBucket = max(1, sampleCount / bucketCount)
            val peaks = FloatArray(bucketCount)
            var globalMax = 1f
            for (b in 0 until bucketCount) {
                val start = b * samplesPerBucket
                val end = min(sampleCount, start + samplesPerBucket)
                var maxAbs = 0
                for (i in start until end) {
                    val v = abs(shortBuf.get(i).toInt())
                    if (v > maxAbs) maxAbs = v
                }
                peaks[b] = maxAbs.toFloat()
                if (peaks[b] > globalMax) globalMax = peaks[b]
            }
            peaks.map { (it / globalMax).coerceIn(0.08f, 1f) }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(TAG, "Waveform extraction fallback for ${audioFile.name}", t)
            defaultWaveform(bucketCount)
        } finally {
            try {
                pcmFile.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun defaultWaveform(count: Int): List<Float> =
        List(count) { idx ->
            val phase = (idx % 8) / 8f
            (0.25f + 0.55f * abs(kotlin.math.sin(phase * Math.PI).toFloat())).coerceIn(0.12f, 0.95f)
        }
}
