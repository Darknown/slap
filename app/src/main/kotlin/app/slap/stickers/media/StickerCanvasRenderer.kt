package app.slap.stickers.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import app.slap.stickers.model.TextOverlayState
import app.slap.stickers.model.TextOverlayStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class BrushStroke(
    val points: List<Pair<Float, Float>>, // Normalized [0f..1f] canvas coordinates
    val radiusNormalized: Float,
    val isErase: Boolean
)

/**
 * Pure Canvas/Bitmap renderer producing exact 512x512 transparent WhatsApp sticker artwork:
 * - Source image fit with margin for outer stroke
 * - Optional ML Kit subject mask + manual Erase/Restore brush strokes
 * - Smooth outer sticker stroke (default 8px #FFFFFF per WhatsApp guidelines)
 * - Draggable / pinch-scalable / rotatable bold outlined text & meme overlays
 */
object StickerCanvasRenderer {

    fun renderStaticSticker(
        source: Bitmap,
        cutoutMask: Bitmap?,
        brushStrokes: List<BrushStroke>,
        outlineWidthPx: Float,
        outlineColorArgb: Int,
        textOverlays: List<TextOverlayState>,
        outputSize: Int = WhatsAppConstraints.STICKER_DIMENSION_PX
    ): Bitmap {
        val result = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.TRANSPARENT)

        val margin = (outlineWidthPx.coerceIn(0f, 24f) + 12f)
        val avail = (outputSize - margin * 2f).coerceAtLeast(64f)
        val scale = min(avail / source.width.coerceAtLeast(1), avail / source.height.coerceAtLeast(1))
        val drawW = source.width * scale
        val drawH = source.height * scale
        val left = (outputSize - drawW) / 2f
        val top = (outputSize - drawH) / 2f
        val destRect = RectF(left, top, left + drawW, top + drawH)

        // 1. Build masked foreground layer
        val fgBitmap = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val fgCanvas = Canvas(fgBitmap)
        val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fgCanvas.drawBitmap(source, null, destRect, imagePaint)

        // Compose alpha mask (ML Kit mask + manual strokes)
        if (cutoutMask != null || brushStrokes.isNotEmpty()) {
            val maskLayer = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
            val maskCanvas = Canvas(maskLayer)

            if (cutoutMask != null) {
                maskCanvas.drawBitmap(cutoutMask, null, destRect, imagePaint)
            } else {
                // Start fully opaque over the image bounds if only manual strokes are used
                val opaquePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                maskCanvas.drawRect(destRect, opaquePaint)
            }

            for (stroke in brushStrokes) {
                if (stroke.points.isEmpty()) continue
                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = (stroke.radiusNormalized * outputSize * 2f).coerceAtLeast(4f)
                    if (stroke.isErase) {
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    } else {
                        color = Color.WHITE
                    }
                }
                if (stroke.points.size == 1) {
                    val (nx, ny) = stroke.points.first()
                    strokePaint.style = Paint.Style.FILL
                    maskCanvas.drawCircle(nx * outputSize, ny * outputSize, stroke.radiusNormalized * outputSize, strokePaint)
                } else {
                    val path = Path()
                    stroke.points.forEachIndexed { idx, (nx, ny) ->
                        val px = nx * outputSize
                        val py = ny * outputSize
                        if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    maskCanvas.drawPath(path, strokePaint)
                }
            }

            val maskApplyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            fgCanvas.drawBitmap(maskLayer, 0f, 0f, maskApplyPaint)
            maskLayer.recycle()
        }

        // 2. Draw crisp outer stroke silhouette by stamping tinted foreground around circle
        val strokePx = outlineWidthPx.coerceIn(0f, 24f) * (outputSize / 512f)
        if (strokePx >= 0.5f) {
            val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(outlineColorArgb, PorterDuff.Mode.SRC_IN)
            }
            val steps = 24
            val rings = if (strokePx > 8f) 2 else 1
            for (r in 1..rings) {
                val radius = strokePx * (r.toFloat() / rings.toFloat())
                for (i in 0 until steps) {
                    val angle = (2.0 * PI * i) / steps
                    val dx = (cos(angle) * radius).toFloat()
                    val dy = (sin(angle) * radius).toFloat()
                    canvas.drawBitmap(fgBitmap, dx, dy, outlinePaint)
                }
            }
        }

        // 3. Draw foreground on top of outline
        canvas.drawBitmap(fgBitmap, 0f, 0f, imagePaint)
        fgBitmap.recycle()

        // 4. Draw text/meme overlays
        drawTextOverlays(canvas, textOverlays, outputSize)

        return result
    }

    /**
     * Renders ONLY text overlays onto a transparent 512x512 bitmap for FFmpeg animated WebP compositing.
     */
    fun renderTextOverlayOnlyBitmap(
        textOverlays: List<TextOverlayState>,
        outputSize: Int = WhatsAppConstraints.STICKER_DIMENSION_PX
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)
        drawTextOverlays(canvas, textOverlays, outputSize)
        return bitmap
    }

    private fun drawTextOverlays(
        canvas: Canvas,
        overlays: List<TextOverlayState>,
        canvasSize: Int
    ) {
        val scaleFactor = canvasSize / 512f
        for (overlay in overlays) {
            val rawText = overlay.text.trim()
            if (rawText.isEmpty()) continue
            val displayText = if (overlay.style == TextOverlayStyle.IMPACT) rawText.uppercase() else rawText

            val cx = canvasSize * (0.5f + overlay.offsetXFraction)
            val cy = canvasSize * (0.5f + overlay.offsetYFraction)

            val typeface = when (overlay.style) {
                TextOverlayStyle.IMPACT -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
                TextOverlayStyle.CLEAN -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            val baseSize = (if (overlay.style == TextOverlayStyle.IMPACT) 58f else 48f) * scaleFactor

            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = baseSize
                color = overlay.textColorArgb
                textAlign = Paint.Align.CENTER
                isFakeBoldText = overlay.style == TextOverlayStyle.IMPACT
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                textSize = baseSize
                color = overlay.strokeColorArgb
                textAlign = Paint.Align.CENTER
                style = Paint.Style.STROKE
                strokeWidth = (if (overlay.style == TextOverlayStyle.IMPACT) 11f else 7f) * scaleFactor
                strokeJoin = Paint.Join.ROUND
                isFakeBoldText = overlay.style == TextOverlayStyle.IMPACT
            }

            val lines = displayText.split("\n")
            val lineHeight = baseSize * 1.15f
            val totalHeight = lineHeight * lines.size

            canvas.save()
            val matrix = Matrix().apply {
                postScale(overlay.scale, overlay.scale)
                postRotate(overlay.rotationDegrees)
                postTranslate(cx, cy)
            }
            canvas.concat(matrix)

            lines.forEachIndexed { index, line ->
                val y = -totalHeight / 2f + lineHeight * (index + 0.8f)
                canvas.drawText(line, 0f, y, strokePaint)
                canvas.drawText(line, 0f, y, fillPaint)
            }

            canvas.restore()
        }
    }
}
