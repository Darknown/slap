package app.slap.stickers.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface CutoutResult {
    data class Success(val alphaMask: Bitmap) : CutoutResult
    data class Failure(val message: String) : CutoutResult
}

/**
 * On-device, offline-ready Smart Cutout powered by Google ML Kit Subject Segmentation.
 * Returns a mutable ARGB_8888 alpha mask (opaque white = foreground, transparent = background)
 * so manual Erase/Restore brushes compose seamlessly on top of the ML cutout.
 */
object SubjectCutoutEngine {

    private val segmenter by lazy {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        SubjectSegmentation.getClient(options)
    }

    fun warmUpModel(context: Context) {
        try {
            val moduleInstall = ModuleInstall.getClient(context)
            val request = ModuleInstallRequest.newBuilder()
                .addApi(segmenter)
                .build()
            moduleInstall.installModules(request)
        } catch (_: Throwable) {
            // Best-effort prefetch; offline devices with already-cached model skip cleanly.
        }
    }

    suspend fun extractForegroundMask(source: Bitmap): CutoutResult = withContext(Dispatchers.Default) {
        try {
            val inputImage = InputImage.fromBitmap(source, 0)
            val result = segmenter.process(inputImage).await()
            val confidenceMask = result.foregroundConfidenceMask
                ?: return@withContext CutoutResult.Failure("No subject detected in photo.")

            val width = source.width
            val height = source.height
            val pixels = IntArray(width * height)
            confidenceMask.rewind()

            for (i in pixels.indices) {
                val confidence = if (confidenceMask.hasRemaining()) confidenceMask.get() else 0f
                // Smooth edge ramp around 0.45..0.65 for clean anti-aliased sticker silhouettes
                val alpha = when {
                    confidence <= 0.35f -> 0
                    confidence >= 0.65f -> 255
                    else -> (((confidence - 0.35f) / 0.30f) * 255f).toInt().coerceIn(0, 255)
                }
                pixels[i] = Color.argb(alpha, 255, 255, 255)
            }

            val maskBitmap = createBitmap(width, height)
            maskBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            CutoutResult.Success(maskBitmap)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val hint = t.localizedMessage.orEmpty()
            val readable = if (hint.contains("Waiting for", ignoreCase = true) || hint.contains("download", ignoreCase = true)) {
                "ML Kit model is preparing on-device. Retry in a moment or use the manual brush."
            } else {
                "Smart Cutout unavailable on this device ($hint). You can still use the manual Erase/Restore brush."
            }
            CutoutResult.Failure(readable)
        }
    }
}
