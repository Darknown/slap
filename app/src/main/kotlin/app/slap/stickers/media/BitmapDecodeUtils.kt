package app.slap.stickers.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Memory-safe sampled bitmap decoder with consistent EXIF orientation handling across API 26–36.
 * Uses `ImageDecoder` (software allocator) on API 28+ and falls back to `BitmapFactory` +
 * `android.media.ExifInterface` (with a fresh stream) on API 26–27 or when `ImageDecoder` fails.
 */
object BitmapDecodeUtils {

    fun decodeSampledOrientedBitmap(
        context: Context,
        uri: Uri,
        maxDim: Int = 1024
    ): Bitmap? {
        val safeMaxDim = maxDim.coerceAtLeast(32)
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(resolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val longest = max(w, h)
                    if (longest > safeMaxDim) {
                        val scale = safeMaxDim.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
                return ensureArgb8888AndBound(decoded, safeMaxDim)
            } catch (_: Throwable) {
                // Fall back to BitmapFactory + ExifInterface for formats/streams ImageDecoder rejects
            }
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, safeMaxDim)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val orientation = try {
            resolver.openInputStream(uri)?.use { exifStream ->
                ExifInterface(exifStream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val oriented = applyExifOrientation(raw, orientation)
        return ensureArgb8888AndBound(oriented, safeMaxDim)
    }

    fun decodeSampledOrientedBitmap(
        file: File,
        maxDim: Int = 1024
    ): Bitmap? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        val safeMaxDim = maxDim.coerceAtLeast(32)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(file)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val longest = max(w, h)
                    if (longest > safeMaxDim) {
                        val scale = safeMaxDim.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
                return ensureArgb8888AndBound(decoded, safeMaxDim)
            } catch (_: Throwable) {
                // Fall back to BitmapFactory + ExifInterface
            }
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, safeMaxDim)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null

        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val oriented = applyExifOrientation(raw, orientation)
        return ensureArgb8888AndBound(oriented, safeMaxDim)
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        val longest = max(width, height).coerceAtLeast(1)
        var sampleSize = 1
        while (longest / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return source
        }
        return try {
            val transformed = Bitmap.createBitmap(
                source,
                0,
                0,
                source.width,
                source.height,
                matrix,
                true
            )
            if (transformed !== source) {
                source.recycle()
            }
            transformed
        } catch (_: Throwable) {
            source
        }
    }

    private fun ensureArgb8888AndBound(source: Bitmap, maxDim: Int): Bitmap {
        var current = source
        val longest = max(current.width, current.height)
        if (longest > maxDim) {
            val scale = maxDim.toFloat() / longest.toFloat()
            val targetW = (current.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (current.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
            if (scaled !== current) {
                current.recycle()
                current = scaled
            }
        }
        if (current.config != Bitmap.Config.ARGB_8888) {
            val copy = current.copy(Bitmap.Config.ARGB_8888, false)
            if (copy != null && copy !== current) {
                current.recycle()
                current = copy
            }
        }
        return current
    }
}
