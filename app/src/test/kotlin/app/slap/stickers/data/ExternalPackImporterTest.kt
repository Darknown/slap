package app.slap.stickers.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WebpHeaderParser
import app.slap.stickers.media.WebpInfo
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.PackType
import app.slap.stickers.whatsapp.StickerContentProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExternalPackImporterTest {

    private lateinit var context: Context
    private lateinit var repository: StickerPackRepository
    private lateinit var provider: StickerContentProvider
    private lateinit var authority: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        MediaEncoder.workDir(context).deleteRecursively()
        repository = StickerPackRepository(context)
        authority = "${context.packageName}.stickercontentprovider"
        provider = Robolectric.setupContentProvider(StickerContentProvider::class.java, authority)
    }

    // --- Synthetic binary builders ---

    private fun buildRiffWebp(vararg chunks: Pair<String, ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))
        for ((fourCc, payload) in chunks) {
            body.write(fourCc.toByteArray(Charsets.US_ASCII))
            body.write(u32LE(payload.size))
            body.write(payload)
            if ((payload.size and 1) == 1) {
                body.write(0)
            }
        }
        val bodyBytes = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(u32LE(bodyBytes.size))
        out.write(bodyBytes)
        return out.toByteArray()
    }

    private fun buildStaticVp8WebpBytes(width: Int, height: Int): ByteArray {
        val payload = ByteArray(10)
        // Frame tag (3 bytes) + VP8 keyframe start code 9D 01 2A
        payload[3] = 0x9D.toByte()
        payload[4] = 0x01.toByte()
        payload[5] = 0x2A.toByte()
        payload[6] = (width and 0xFF).toByte()
        payload[7] = ((width ushr 8) and 0x3F).toByte()
        payload[8] = (height and 0xFF).toByte()
        payload[9] = ((height ushr 8) and 0x3F).toByte()
        return buildRiffWebp("VP8 " to payload)
    }

    private fun buildStaticVp8lWebpBytes(width: Int, height: Int): ByteArray {
        val payload = ByteArray(5)
        payload[0] = 0x2F.toByte()
        val wMinus1 = (width - 1) and 0x3FFF
        val hMinus1 = (height - 1) and 0x3FFF
        val bits = wMinus1 or (hMinus1 shl 14)
        payload[1] = (bits and 0xFF).toByte()
        payload[2] = ((bits ushr 8) and 0xFF).toByte()
        payload[3] = ((bits ushr 16) and 0xFF).toByte()
        payload[4] = ((bits ushr 24) and 0xFF).toByte()
        return buildRiffWebp("VP8L" to payload)
    }

    private fun buildAnimatedWebpBytes(
        width: Int = 512,
        height: Int = 512,
        frameDurationsMs: List<Int> = listOf(100, 100, 100),
        extraPaddingBytes: Int = 0
    ): ByteArray {
        val vp8x = ByteArray(10)
        vp8x[0] = 0x02.toByte() // Animation flag
        val wM1 = width - 1
        val hM1 = height - 1
        vp8x[4] = (wM1 and 0xFF).toByte()
        vp8x[5] = ((wM1 ushr 8) and 0xFF).toByte()
        vp8x[6] = ((wM1 ushr 16) and 0xFF).toByte()
        vp8x[7] = (hM1 and 0xFF).toByte()
        vp8x[8] = ((hM1 ushr 8) and 0xFF).toByte()
        vp8x[9] = ((hM1 ushr 16) and 0xFF).toByte()

        val anim = ByteArray(6) // 4B bgcolor + 2B loop count
        val chunks = mutableListOf<Pair<String, ByteArray>>()
        chunks.add("VP8X" to vp8x)
        chunks.add("ANIM" to anim)
        for ((idx, dur) in frameDurationsMs.withIndex()) {
            val anmf = ByteArray(16 + if (idx == 0) extraPaddingBytes else 0)
            anmf[12] = (dur and 0xFF).toByte()
            anmf[13] = ((dur ushr 8) and 0xFF).toByte()
            anmf[14] = ((dur ushr 16) and 0xFF).toByte()
            chunks.add("ANMF" to anmf)
        }
        return buildRiffWebp(*chunks.toTypedArray())
    }

    private fun u32LE(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun createPngBytes(width: Int, height: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    private fun createRealStaticWebpBytes(color: Int = Color.rgb(60, 180, 240)): ByteArray = runBlocking {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
        val tmp = File(context.cacheDir, "helper_${System.nanoTime()}.webp")
        MediaEncoder.encodeStaticStickerWebp(bmp, tmp)
        bmp.recycle()
        val bytes = tmp.readBytes()
        tmp.delete()
        bytes
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        return ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                for ((name, data) in entries) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(data)
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }
    }

    private fun assertValidTrayPng(file: File) {
        assertTrue("Tray file must exist", file.exists())
        assertTrue("Tray must be <= 50 KB", WhatsAppConstraints.isValidTrayIconSize(file.length()))
        val bytes = file.readBytes()
        assertEquals(0x89.toByte(), bytes[0])
        assertEquals(0x50.toByte(), bytes[1])
        assertEquals(0x4E.toByte(), bytes[2])
        assertEquals(0x47.toByte(), bytes[3])
        val bmp = BitmapFactory.decodeFile(file.absolutePath)
        assertNotNull(bmp)
        assertEquals(96, bmp!!.width)
        assertEquals(96, bmp.height)
        bmp.recycle()
    }

    private fun assertZeroLeakedStagingDirs() {
        val leaked = MediaEncoder.workDir(context).listFiles()
            ?.filter { it.name.startsWith("ext_import_") }
            .orEmpty()
        assertTrue("Expected zero leaked ext_import_* dirs, found: $leaked", leaked.isEmpty())
    }

    // --- Tests ---

    @Test
    fun `WebpHeaderParser detects static VP8 VP8L animated VP8X+ANIM+ANMF invalid bytes and GIF headers`() {
        val vp8 = WebpHeaderParser.inspect(buildStaticVp8WebpBytes(512, 512))
        assertTrue(vp8.isValidWebp)
        assertFalse(vp8.isAnimated)
        assertEquals(512, vp8.width)
        assertEquals(512, vp8.height)
        assertEquals(1, vp8.frameCount)

        val vp8l = WebpHeaderParser.inspect(buildStaticVp8lWebpBytes(256, 384))
        assertTrue(vp8l.isValidWebp)
        assertFalse(vp8l.isAnimated)
        assertEquals(256, vp8l.width)
        assertEquals(384, vp8l.height)
        assertEquals(1, vp8l.frameCount)

        val realStatic = WebpHeaderParser.inspect(createRealStaticWebpBytes())
        assertTrue(realStatic.isValidWebp)
        assertFalse(realStatic.isAnimated)
        assertEquals(512, realStatic.width)
        assertEquals(512, realStatic.height)

        val anim = WebpHeaderParser.inspect(buildAnimatedWebpBytes(512, 512, listOf(80, 120, 100)))
        assertTrue(anim.isValidWebp)
        assertTrue(anim.isAnimated)
        assertEquals(512, anim.width)
        assertEquals(512, anim.height)
        assertEquals(3, anim.frameCount)
        assertEquals(300L, anim.totalDurationMs)

        // Truncated & invalid payloads
        assertEquals(WebpInfo.INVALID, WebpHeaderParser.inspect(ByteArray(0)))
        assertEquals(WebpInfo.INVALID, WebpHeaderParser.inspect("RIFF1234WEBP".toByteArray()))
        assertEquals(WebpInfo.INVALID, WebpHeaderParser.inspect("not a webp payload at all".toByteArray()))
        assertEquals(WebpInfo.INVALID, WebpHeaderParser.inspect(File(context.cacheDir, "does_not_exist.webp")))

        // GIF87a and GIF89a headers
        assertTrue(WebpHeaderParser.isGifHeader("GIF87a12345".toByteArray()))
        assertTrue(WebpHeaderParser.isGifHeader("GIF89a\u0001\u0000".toByteArray()))
        assertFalse(WebpHeaderParser.isGifHeader("GIF90a".toByteArray()))
        assertFalse(WebpHeaderParser.isGifHeader(ByteArray(3)))
    }

    @Test
    fun `valid wastickers static pack imports metadata 512x512 webps 96x96 tray and serves via StickerContentProvider`() = runBlocking {
        val zipBytes = buildZip(
            listOf(
                "title.txt" to "Street Memes\n".toByteArray(),
                "author.txt" to "Lumi Creator\n".toByteArray(),
                "tray.png" to createPngBytes(200, 200, Color.MAGENTA),
                "1.webp" to createRealStaticWebpBytes(Color.RED),
                "2.png" to createPngBytes(512, 512, Color.GREEN),
                "3.png" to createPngBytes(400, 400, Color.BLUE)
            )
        )

        val progressEvents = mutableListOf<ExternalImportProgress>()
        val result = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(zipBytes),
            fallbackPackName = "ignored.wastickers",
            onProgress = { progressEvents.add(it) }
        )

        assertEquals(ExternalPackFormat.WASTICKERS, result.format)
        assertEquals(0, result.truncatedCount)
        assertEquals(0, result.skippedCount)
        assertEquals("Street Memes", result.pack.name)
        assertEquals("Lumi Creator", result.pack.publisher)
        assertEquals(PackType.STATIC, result.pack.type)
        assertEquals(1, result.pack.imageDataVersion)
        assertNull(result.pack.syncedImageDataVersion)
        assertEquals(3, result.pack.stickers.size)
        assertTrue("Expected progress callbacks", progressEvents.size >= 3)

        // Verify every imported sticker is 512x512 WebP <= 100 KB
        for (sticker in result.pack.stickers) {
            val file = repository.assetFile(result.pack.id, sticker.imageFileName)
            assertTrue(file.exists())
            assertTrue(WhatsAppConstraints.isValidStaticStickerSize(file.length()))
            val info = WebpHeaderParser.inspect(file)
            assertTrue("Expected valid static WebP", info.isValidWebp && !info.isAnimated)
            assertEquals(512, info.width)
            assertEquals(512, info.height)
        }
        assertValidTrayPng(repository.assetFile(result.pack.id, result.pack.trayImageFile))

        // Verify visibility via StickerContentProvider
        val packsCursor = provider.query(Uri.parse("content://$authority/metadata/${result.pack.id}"), null, null, null, null)
        assertNotNull(packsCursor)
        packsCursor.use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("Street Memes", c.getString(c.getColumnIndexOrThrow("sticker_pack_name")))
            assertEquals("1", c.getString(c.getColumnIndexOrThrow("image_data_version")))
        }

        val stickersCursor = provider.query(Uri.parse("content://$authority/stickers/${result.pack.id}"), null, null, null, null)
        assertNotNull(stickersCursor)
        stickersCursor.use { c ->
            assertEquals(3, c.count)
        }
        assertZeroLeakedStagingDirs()
    }

    @Test
    fun `stickify contents json flat manifest json and SLAP zip backup round-trip with opus sounds`() = runBlocking {
        // 1. WhatsApp contents.json schema
        val contentsJson = """
            {
              "sticker_packs": [
                {
                  "name": "Stickify Squad",
                  "publisher": "PackMaker",
                  "tray_image_file": "pack_tray.png",
                  "stickers": [
                    { "image_file": "s1.webp", "emojis": ["😂", "🔥"], "accessibility_text": "Laughing cat" },
                    { "image_file": "s2.png", "emojis": ["💀"] }
                  ]
                }
              ]
            }
        """.trimIndent()
        val contentsZip = buildZip(
            listOf(
                "contents.json" to contentsJson.toByteArray(),
                "pack_tray.png" to createPngBytes(128, 128, Color.CYAN),
                "s1.webp" to createRealStaticWebpBytes(Color.YELLOW),
                "s2.png" to createPngBytes(300, 300, Color.DKGRAY)
            )
        )
        val contentsResult = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(contentsZip),
            fallbackPackName = "squad.stickify"
        )
        assertEquals(ExternalPackFormat.STICKIFY_JSON, contentsResult.format)
        assertEquals("Stickify Squad", contentsResult.pack.name)
        assertEquals("PackMaker", contentsResult.pack.publisher)
        assertEquals(2, contentsResult.pack.stickers.size)
        assertEquals(listOf("😂", "🔥"), contentsResult.pack.stickers[0].emojis)
        assertEquals("Laughing cat", contentsResult.pack.stickers[0].accessibilityText)
        assertEquals(listOf("💀"), contentsResult.pack.stickers[1].emojis)
        assertValidTrayPng(repository.assetFile(contentsResult.pack.id, contentsResult.pack.trayImageFile))

        // 2. Flat manifest.json with alias keys
        val flatJson = """
            {
              "packName": "Flat Alias Pack",
              "creator": "Alias Author",
              "icon": "my_icon.png",
              "items": [
                { "filename": "alpha.png", "emojis": ["⚡", "🎶"] },
                "beta.webp"
              ]
            }
        """.trimIndent()
        val flatZip = buildZip(
            listOf(
                "manifest.json" to flatJson.toByteArray(),
                "my_icon.png" to createPngBytes(96, 96, Color.LTGRAY),
                "alpha.png" to createPngBytes(256, 256, Color.RED),
                "beta.webp" to createRealStaticWebpBytes(Color.BLUE)
            )
        )
        val flatResult = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(flatZip)
        )
        assertEquals(ExternalPackFormat.STICKIFY_JSON, flatResult.format)
        assertEquals("Flat Alias Pack", flatResult.pack.name)
        assertEquals("Alias Author", flatResult.pack.publisher)
        assertEquals(2, flatResult.pack.stickers.size)
        assertEquals(listOf("⚡", "🎶"), flatResult.pack.stickers[0].emojis)

        // 3. SLAP native .zip backup round-trip preserving .opus sound and audioFx
        val origPack = repository.createPack("SLAP Native Sound", "SLAP QA", PackType.STATIC)
        val webpFile = File(context.cacheDir, "native_s.webp").apply { writeBytes(createRealStaticWebpBytes()) }
        val opusFile = File(context.cacheDir, "native_s.opus").apply { writeBytes(ByteArray(14_000) { 0x55 }) }
        repository.saveSticker(
            packId = origPack.id,
            stickerId = null,
            webpFile = webpFile,
            soundOpusFile = opusFile,
            soundDurationMs = 3_200L,
            emojis = listOf("🎧"),
            audioFx = AudioFxPreset.BASS_BOOST
        )
        val backupBytes = ByteArrayOutputStream().also { out ->
            repository.exportPackBackup(origPack.id, out)
        }.toByteArray()

        val slapResult = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(backupBytes)
        )
        assertEquals(ExternalPackFormat.SLAP_BACKUP, slapResult.format)
        assertNotEquals(origPack.id, slapResult.pack.id)
        assertEquals("SLAP Native Sound", slapResult.pack.name)
        assertEquals(1, slapResult.pack.stickers.size)
        val restoredSticker = slapResult.pack.stickers.first()
        assertNotNull(restoredSticker.soundFileName)
        assertTrue(repository.assetFile(slapResult.pack.id, restoredSticker.soundFileName!!).exists())
        assertEquals(AudioFxPreset.BASS_BOOST, restoredSticker.audioFx)
        assertZeroLeakedStagingDirs()
    }

    @Test
    fun `animated WebP auto-detection passes through verbatim and GIFs encode via animatedGifEncoder seam`() = runBlocking {
        val compliantAnimWebp = buildAnimatedWebpBytes(512, 512, listOf(100, 100), extraPaddingBytes = 1024)
        val gifPayload = "GIF89a\u0010\u0000\u0010\u0000\u0000\u0000\u0000".toByteArray()
        val nonCompliantAnimWebp = buildAnimatedWebpBytes(256, 256, listOf(100, 100))

        val zipBytes = buildZip(
            listOf(
                "title.txt" to "Animated Auto".toByteArray(),
                "01_anim.webp" to compliantAnimWebp,
                "02_loop.gif" to gifPayload,
                "03_bad_dims.webp" to nonCompliantAnimWebp
            )
        )

        var gifEncoderInvocations = 0
        val result = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(zipBytes),
            animatedGifEncoder = { _, dst ->
                gifEncoderInvocations++
                val encodedAnim = buildAnimatedWebpBytes(512, 512, listOf(120, 120), extraPaddingBytes = 2048)
                dst.writeBytes(encodedAnim)
                dst
            }
        )

        assertEquals(PackType.ANIMATED, result.pack.type)
        assertEquals(1, gifEncoderInvocations)
        assertEquals(2, result.pack.stickers.size)
        assertEquals(1, result.skippedCount)

        // First sticker must match verbatim passthrough bytes
        val firstFile = repository.assetFile(result.pack.id, result.pack.stickers[0].imageFileName)
        assertTrue(WhatsAppConstraints.isValidAnimatedStickerSize(firstFile.length()))
        assertTrue(firstFile.readBytes().contentEquals(compliantAnimWebp))

        // Second sticker must be the encoded animated WebP
        val secondFile = repository.assetFile(result.pack.id, result.pack.stickers[1].imageFileName)
        assertTrue(WebpHeaderParser.inspect(secondFile).isAnimated)
        assertValidTrayPng(repository.assetFile(result.pack.id, result.pack.trayImageFile))
        assertZeroLeakedStagingDirs()
    }

    @Test
    fun `missing title author and tray icon fall back gracefully with auto-generated 96x96 PNG tray`() = runBlocking {
        val zipBytes = buildZip(
            listOf(
                "sticker_a.png" to createPngBytes(512, 512, Color.rgb(255, 120, 0)),
                "sticker_b.png" to createPngBytes(512, 512, Color.rgb(120, 0, 255))
            )
        )

        val result = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(zipBytes),
            fallbackPackName = "My_Cool_Pack.wastickers"
        )

        assertEquals("My Cool Pack", result.pack.name)
        assertEquals("SLAP Studio", result.pack.publisher)
        assertEquals(2, result.pack.stickers.size)
        assertValidTrayPng(repository.assetFile(result.pack.id, result.pack.trayImageFile))
        assertZeroLeakedStagingDirs()
    }

    @Test
    fun `non-compliant 900x600 PNG is resized and encoded to exact 512x512 WebP under 100 KB`() = runBlocking {
        val oversizedPng = createPngBytes(900, 600, Color.rgb(30, 200, 140))
        val zipBytes = buildZip(
            listOf(
                "title.txt" to "Resize Pack".toByteArray(),
                "wide_photo.png" to oversizedPng
            )
        )

        val result = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(zipBytes)
        )

        assertEquals(1, result.pack.stickers.size)
        val outFile = repository.assetFile(result.pack.id, result.pack.stickers.first().imageFileName)
        assertTrue(WhatsAppConstraints.isValidStaticStickerSize(outFile.length()))
        val info = WebpHeaderParser.inspect(outFile)
        assertTrue(info.isValidWebp && !info.isAnimated)
        assertEquals(512, info.width)
        assertEquals(512, info.height)
        assertZeroLeakedStagingDirs()
    }

    @Test
    fun `archive with 35 stickers caps strictly at 30 and reports truncatedCount 5`() = runBlocking {
        val validWebp = createRealStaticWebpBytes(Color.rgb(90, 90, 220))
        val entries = mutableListOf<Pair<String, ByteArray>>("title.txt" to "Big Pack".toByteArray())
        for (i in 1..35) {
            entries.add("sticker_%02d.webp".format(i) to validWebp)
        }
        val zipBytes = buildZip(entries)

        val result = ExternalPackImporter.importFromStream(
            context = context,
            repository = repository,
            inputStream = ByteArrayInputStream(zipBytes)
        )

        assertEquals(WhatsAppConstraints.MAX_STICKERS_PER_PACK, result.pack.stickers.size)
        assertEquals(5, result.truncatedCount)
        assertEquals(0, result.skippedCount)
        assertZeroLeakedStagingDirs()
    }

    @Test
    fun `corrupted non-ZIP empty ZIP zero-sticker ZIP Zip-Slip and Zip-Bomb fail safely with zero leaked dirs`() = runBlocking {
        // 1. Corrupted non-ZIP bytes
        try {
            ExternalPackImporter.importFromStream(
                context = context,
                repository = repository,
                inputStream = ByteArrayInputStream("definitely not a zip archive".toByteArray())
            )
            fail("Expected IllegalArgumentException for non-ZIP bytes")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 2. Empty ZIP (0 entries)
        val emptyZip = buildZip(emptyList())
        try {
            ExternalPackImporter.importFromStream(
                context = context,
                repository = repository,
                inputStream = ByteArrayInputStream(emptyZip)
            )
            fail("Expected IllegalArgumentException for empty ZIP")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 3. Zero valid sticker ZIP (text files only)
        val noStickersZip = buildZip(listOf("title.txt" to "No Images".toByteArray(), "readme.txt" to "hi".toByteArray()))
        try {
            ExternalPackImporter.importFromStream(
                context = context,
                repository = repository,
                inputStream = ByteArrayInputStream(noStickersZip)
            )
            fail("Expected IllegalArgumentException for 0-sticker ZIP")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 4. Zip-Slip path traversal
        for (badPath in listOf("../evil.webp", "/abs/evil.webp", "sub\\evil.webp")) {
            val slipZip = buildZip(listOf(badPath to "pwn".toByteArray()))
            try {
                ExternalPackImporter.importFromStream(
                    context = context,
                    repository = repository,
                    inputStream = ByteArrayInputStream(slipZip)
                )
                fail("Expected SecurityException for Zip-Slip path: $badPath")
            } catch (_: SecurityException) {
                // expected
            }
        }

        // 5. Zip-Bomb: > MAX_ENTRIES (200)
        val tooManyEntries = (1..(ExternalPackImporter.MAX_ENTRIES + 5)).map { idx ->
            "img_$idx.webp" to byteArrayOf(1, 2, 3)
        }
        val manyZip = buildZip(tooManyEntries)
        try {
            ExternalPackImporter.importFromStream(
                context = context,
                repository = repository,
                inputStream = ByteArrayInputStream(manyZip)
            )
            fail("Expected IllegalArgumentException for > MAX_ENTRIES")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 6. Zip-Bomb: single entry > MAX_ENTRY_BYTES (10 MB)
        val bombZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("huge.webp"))
                val zeros = ByteArray(128 * 1024) { 0x00 }
                repeat(85) { zos.write(zeros) } // ~10.6 MB uncompressed, tiny compressed
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        try {
            ExternalPackImporter.importFromStream(
                context = context,
                repository = repository,
                inputStream = ByteArrayInputStream(bombZip)
            )
            fail("Expected IllegalArgumentException for > MAX_ENTRY_BYTES")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        assertTrue("No partial packs should be created on failures", repository.packs.value.isEmpty())
        assertZeroLeakedStagingDirs()
    }
}
