package app.slap.stickers.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    fun workDir(context: Context): File = File(context.cacheDir, "slap_work").apply { mkdirs() }

    suspend fun copyUriToTempFile(
        context: Context,
        uri: Uri,
        prefix: String,
        fallbackExtension: String
    ): File = withContext(Dispatchers.IO) {
        val ext = resolveExtension(context, uri, fallbackExtension)
        val outFile = File(workDir(context), "${prefix}_${System.currentTimeMillis()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Unable to read selected media file.")
        outFile
    }

    private fun resolveExtension(context: Context, uri: Uri, fallback: String): String {
        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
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
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0).orEmpty()
                val dot = name.lastIndexOf('.')
                if (dot in 1 until name.lastIndex) {
                    return name.substring(dot + 1).lowercase().take(6)
                }
            }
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
    ): Long = withContext(Dispatchers.Default) {
        val target = WhatsAppConstraints.STICKER_DIMENSION_PX
        val normalized = if (source.width == target && source.height == target && source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            val out = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888)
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

        if (normalized !== source) {
            normalized.recycle()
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
     * until strictly <= 500 KB.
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
        onTierAttempt: ((AnimatedEncodingTier) -> Unit)? = null
    ): AnimatedEncodeResult = withContext(Dispatchers.IO) {
        val durationMs = (endMs - startMs).coerceIn(250L, WhatsAppConstraints.MAX_ANIMATED_DURATION_MS)
        val firstOffsetMs = (firstFrameMs - startMs).coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L))

        val startSec = startMs / 1000.0
        val durationSec = durationMs / 1000.0
        val firstOffsetSec = firstOffsetMs / 1000.0

        var lastError = "Encoding failed"
        for (tier in WhatsAppConstraints.ANIMATED_COMPRESSION_TIERS) {
            onTierAttempt?.invoke(tier)
            if (outputFile.exists()) outputFile.delete()

            val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
                inputPath = inputFile.absolutePath,
                outputPath = outputFile.absolutePath,
                startSec = startSec,
                durationSec = durationSec,
                firstFrameOffsetSec = firstOffsetSec,
                tier = tier,
                squareCrop = squareCrop,
                cornerRadiusPx = cornerRadiusPx,
                overlayPngPath = overlayPngFile?.takeIf { it.exists() }?.absolutePath
            )

            val session = FFmpegKit.execute(cmd)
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
                lastError = session.failStackTrace ?: session.output?.takeLast(240) ?: "FFmpeg failed"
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
        durationMs: Long = WhatsAppConstraints.MAX_SOUND_DURATION_MS
    ): OpusEncodeResult = withContext(Dispatchers.IO) {
        val clampedDurationMs = durationMs.coerceIn(200L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        val startSec = startMs.coerceAtLeast(0L) / 1000.0
        val durationSec = clampedDurationMs / 1000.0

        var lastError = "Audio encoding failed"
        for (bitrate in WhatsAppConstraints.SOUND_BITRATE_TIERS_KBPS) {
            if (outputFile.exists()) outputFile.delete()
            val cmd = WhatsAppConstraints.buildOpusSoundCommand(
                inputPath = inputFile.absolutePath,
                outputPath = outputFile.absolutePath,
                startSec = startSec,
                durationSec = durationSec,
                bitrateKbps = bitrate
            )
            val session = FFmpegKit.execute(cmd)
            if (ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 0) {
                val size = outputFile.length()
                if (WhatsAppConstraints.isValidSoundSize(size)) {
                    val probedDuration = probeDurationMs(outputFile).takeIf { it > 0L } ?: clampedDurationMs
                    return@withContext OpusEncodeResult(
                        outputFile = outputFile,
                        sizeBytes = size,
                        durationMs = probedDuration.coerceAtMost(WhatsAppConstraints.MAX_SOUND_DURATION_MS),
                        bitrateKbps = bitrate
                    )
                }
                lastError = "Opus file ${size / 1024} KB exceeded 256 KB at ${bitrate}k"
            } else {
                lastError = session.failStackTrace ?: session.output?.takeLast(240) ?: "FFmpeg Opus encode failed"
            }
        }
        throw IllegalStateException("Unable to encode valid WhatsApp Opus sound: $lastError")
    }

    suspend fun probeMediaInfo(file: File): MediaProbeInfo = withContext(Dispatchers.IO) {
        val isGif = file.extension.equals("gif", ignoreCase = true)
        var durationMs = 0L
        var width = 512
        var height = 512
        var hasAudio = false

        try {
            val infoSession = FFprobeKit.getMediaInformation(file.absolutePath)
            val mediaInfo = infoSession.mediaInformation
            if (mediaInfo != null) {
                mediaInfo.duration?.toDoubleOrNull()?.let { sec ->
                    durationMs = (sec * 1000.0).toLong()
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
        } catch (_: Exception) {
            // Fall back to MediaMetadataRetriever below
        }

        if (durationMs <= 0L) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 3_000L
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: width
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: height
                if (!hasAudio) {
                    hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                }
            } catch (_: Exception) {
                durationMs = 3_000L
            } finally {
                retriever.release()
            }
        }

        MediaProbeInfo(
            durationMs = durationMs.coerceAtLeast(500L),
            width = width,
            height = height,
            hasAudio = hasAudio && !isGif,
            isGif = isGif
        )
    }

    private fun probeDurationMs(file: File): Long {
        return try {
            val info = FFprobeKit.getMediaInformation(file.absolutePath).mediaInformation
            info?.duration?.toDoubleOrNull()?.let { (it * 1000.0).toLong() } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    suspend fun extractFilmstripThumbnails(
        file: File,
        durationMs: Long,
        count: Int = 8
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Bitmap>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val safeDuration = durationMs.coerceAtLeast(500L)
            for (i in 0 until count) {
                val fraction = if (count <= 1) 0f else i.toFloat() / (count - 1).toFloat()
                val timeUs = (safeDuration * fraction * 1000f).toLong()
                val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 144, 144)
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (frame != null) {
                    results.add(frame)
                }
            }
        } catch (_: Exception) {
            // GIFs or unsupported containers may not support MediaMetadataRetriever; degrade gracefully.
        } finally {
            retriever.release()
        }
        results
    }

    suspend fun extractSingleFrame(file: File, timeMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST, 512, 512)
            } else {
                retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    /**
     * Decodes mono 2 kHz PCM via FFmpegKit to produce crisp, normalized waveform bars [0.08f..1f]
     * for the compact waveform trimmer.
     */
    suspend fun extractWaveformPeaks(
        context: Context,
        audioFile: File,
        bucketCount: Int = 48
    ): List<Float> = withContext(Dispatchers.IO) {
        val pcmFile = File(workDir(context), "wf_${System.currentTimeMillis()}.pcm")
        try {
            val cmd = "-y -i ${WhatsAppConstraints.quotePath(audioFile.absolutePath)} -vn -ac 1 -ar 2000 -f s16le ${WhatsAppConstraints.quotePath(pcmFile.absolutePath)}"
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
        } catch (_: Exception) {
            defaultWaveform(bucketCount)
        } finally {
            pcmFile.delete()
        }
    }

    private fun defaultWaveform(count: Int): List<Float> =
        List(count) { idx ->
            val phase = (idx % 8) / 8f
            (0.25f + 0.55f * abs(kotlin.math.sin(phase * Math.PI).toFloat())).coerceIn(0.12f, 0.95f)
        }
}
