package app.slap.stickers.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PacksIndex
import app.slap.stickers.model.TextOverlayState
import app.slap.stickers.model.TextOverlayStyle
import app.slap.stickers.ui.components.extractFirstGraphemeCluster
import app.slap.stickers.ui.components.formatTimecode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerCanvasRendererAndEncoderTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun solidSourceBitmap(width: Int = 400, height: Int = 400, color: Int = Color.rgb(40, 200, 120)): Bitmap {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
    }

    @Test
    fun `renderStaticSticker produces 512x512 ARGB_8888 across ORIGINAL CIRCLE ROUNDED_SQUARE and SMART_AI modes`() {
        val source = solidSourceBitmap()

        // ORIGINAL
        val original = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            outlineWidthPx = 0f,
            cutoutMode = CutoutMode.ORIGINAL
        )
        assertEquals(512, original.width)
        assertEquals(512, original.height)
        assertEquals(Bitmap.Config.ARGB_8888, original.config)
        assertEquals(255, Color.alpha(original.getPixel(256, 256)))
        assertEquals(0, Color.alpha(original.getPixel(0, 0))) // outer margin transparent
        original.recycle()

        // CIRCLE: center opaque, inner bounding-box corners (20, 20) transparent
        val circle = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            outlineWidthPx = 0f,
            cutoutMode = CutoutMode.CIRCLE
        )
        assertEquals(512, circle.width)
        assertEquals(512, circle.height)
        assertEquals(255, Color.alpha(circle.getPixel(256, 256)))
        assertEquals("Circle top-left corner must be transparent", 0, Color.alpha(circle.getPixel(30, 30)))
        assertEquals("Circle bottom-right corner must be transparent", 0, Color.alpha(circle.getPixel(482, 482)))
        circle.recycle()

        // ROUNDED_SQUARE: center opaque, outer corner of destRect (14, 14) transparent, midpoint of edge opaque
        val rounded = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            outlineWidthPx = 0f,
            cutoutMode = CutoutMode.ROUNDED_SQUARE
        )
        assertEquals(512, rounded.width)
        assertEquals(512, rounded.height)
        assertEquals(255, Color.alpha(rounded.getPixel(256, 256)))
        assertEquals("Rounded square corner must be transparent", 0, Color.alpha(rounded.getPixel(18, 18)))
        assertEquals("Rounded square top-center inside rect must be opaque", 255, Color.alpha(rounded.getPixel(256, 24)))
        rounded.recycle()

        // SMART_AI: left half opaque, right half transparent in mask
        val mask = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            val c = Canvas(this)
            c.drawRect(0f, 0f, 200f, 400f, Paint().apply { color = Color.WHITE })
        }
        val smart = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            cutoutMask = mask,
            outlineWidthPx = 0f,
            cutoutMode = CutoutMode.SMART_AI
        )
        assertEquals("Unmasked left region must be opaque", 255, Color.alpha(smart.getPixel(128, 256)))
        assertEquals("Masked right region must be transparent", 0, Color.alpha(smart.getPixel(384, 256)))
        smart.recycle()
        mask.recycle()
        source.recycle()
    }

    @Test
    fun `renderStaticSticker applies ERASE and RESTORE brush strokes outline and multi-line text overlays`() {
        val source = solidSourceBitmap(color = Color.BLUE)

        // Erase center with large brush stroke -> center becomes transparent
        val eraseStroke = BrushStroke(
            points = listOf(0.5f to 0.5f),
            radiusNormalized = 0.10f,
            isErase = true
        )
        val erased = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            brushStrokes = listOf(eraseStroke),
            outlineWidthPx = 0f,
            cutoutMode = CutoutMode.ORIGINAL
        )
        assertEquals("Center must be transparent after ERASE stroke", 0, Color.alpha(erased.getPixel(256, 256)))
        erased.recycle()

        // Erase then Restore center -> center becomes opaque again
        val restoreStroke = BrushStroke(
            points = listOf(0.5f to 0.5f),
            radiusNormalized = 0.08f,
            isErase = false
        )
        val restored = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            brushStrokes = listOf(eraseStroke, restoreStroke),
            outlineWidthPx = 0f,
            cutoutMode = CutoutMode.ORIGINAL
        )
        assertEquals("Center must be opaque again after RESTORE stroke", 255, Color.alpha(restored.getPixel(256, 256)))
        restored.recycle()

        // Outline + multi-line text overlay renders cleanly into 512x512 without error
        val withOutlineAndText = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            outlineWidthPx = 12f,
            outlineColorArgb = Color.YELLOW,
            textOverlays = listOf(
                TextOverlayState(
                    id = "ov1",
                    text = "SLAP\nSTICKERS",
                    style = TextOverlayStyle.IMPACT,
                    textColorArgb = Color.WHITE,
                    strokeColorArgb = Color.BLACK,
                    offsetXFraction = 0f,
                    offsetYFraction = 0.3f
                )
            ),
            cutoutMode = CutoutMode.CIRCLE
        )
        assertEquals(512, withOutlineAndText.width)
        assertEquals(512, withOutlineAndText.height)
        // Check yellow outline pixel right outside the circle radius (~232px from center along +X -> x ~ 490)
        val outlineSample = withOutlineAndText.getPixel(256, 18)
        assertTrue("Expected visible outline alpha near top edge", Color.alpha(outlineSample) > 0)
        withOutlineAndText.recycle()
        source.recycle()
    }

    @Test
    fun `MediaEncoder encodeStaticStickerWebp produces real RIFF WEBP file under 100 KB`(): Unit = runBlocking {
        val source = solidSourceBitmap(512, 512, Color.rgb(204, 255, 0))
        val rendered = StickerCanvasRenderer.renderStaticSticker(
            source = source,
            outlineWidthPx = 8f,
            cutoutMode = CutoutMode.CIRCLE
        )
        val outFile = File(context.cacheDir, "encoded_static_test.webp")
        outFile.delete()

        val sizeBytes = MediaEncoder.encodeStaticStickerWebp(rendered, outFile)
        rendered.recycle()
        source.recycle()

        assertTrue("Encoded WebP file must exist", outFile.exists())
        assertTrue("Encoded WebP size $sizeBytes must be in 1..100KB", WhatsAppConstraints.isValidStaticStickerSize(sizeBytes))
        assertEquals(outFile.length(), sizeBytes)

        val bytes = outFile.readBytes()
        assertTrue("WebP file must be at least 12 bytes", bytes.size >= 12)
        // Verify RIFF....WEBP magic bytes
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WEBP", String(bytes, 8, 4, Charsets.US_ASCII))
        outFile.delete()
    }

    @Test
    fun `StickerModels deserializes legacy PacksIndex JSON missing staticDraft and audioFx cleanly`() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "packs": [
                {
                  "id": "pack_legacy_1",
                  "name": "Legacy Pack",
                  "publisher": "SLAP Studio",
                  "type": "STATIC",
                  "trayImageFile": "tray.png",
                  "imageDataVersion": 3,
                  "stickers": [
                    {
                      "id": "stk_old",
                      "imageFileName": "stk_old.webp",
                      "emojis": ["🔥"],
                      "accessibilityText": "Old sticker",
                      "soundFileName": "stk_old.opus",
                      "soundDurationMs": 2100,
                      "fileSizeBytes": 44000,
                      "soundSizeBytes": 12000,
                      "createdAtEpochMs": 1700000000000
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val decoded = StickerPackRepository.json.decodeFromString(PacksIndex.serializer(), legacyJson)
        assertEquals(1, decoded.packs.size)
        val pack = decoded.packs.first()
        assertEquals("pack_legacy_1", pack.id)
        assertEquals(PackType.STATIC, pack.type)
        assertEquals(1, pack.stickers.size)
        val sticker = pack.stickers.first()
        assertNull(sticker.staticDraft)
        assertEquals(AudioFxPreset.NORMAL, sticker.audioFx)
        assertEquals("stk_old.opus", sticker.soundFileName)
    }

    @Test
    fun `pure UI helpers extractFirstGraphemeCluster and formatTimecode handle edge cases accurately`() {
        // extractFirstGraphemeCluster
        assertNull(extractFirstGraphemeCluster(""))
        assertNull(extractFirstGraphemeCluster("   \t\n "))
        assertEquals("🔥", extractFirstGraphemeCluster("🔥😂💀"))
        assertEquals("😎", extractFirstGraphemeCluster("  😎 extra"))
        assertEquals("A", extractFirstGraphemeCluster("ABC"))

        // formatTimecode
        assertEquals("0.0s", formatTimecode(-500L))
        assertEquals("0.0s", formatTimecode(0L))
        assertEquals("4.5s", formatTimecode(4_500L))
        assertEquals("59.9s", formatTimecode(59_900L))
        assertEquals("1:00.0", formatTimecode(60_000L))
        assertEquals("3:00.0", formatTimecode(180_000L))
        assertEquals("2:05.7", formatTimecode(125_700L))
    }
}
