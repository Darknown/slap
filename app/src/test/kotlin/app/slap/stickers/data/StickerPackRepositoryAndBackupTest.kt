package app.slap.stickers.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.model.TextOverlayState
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerPackRepositoryAndBackupTest {

    private lateinit var context: Context
    private lateinit var repository: StickerPackRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        MediaEncoder.workDir(context).deleteRecursively()
        repository = StickerPackRepository(context)
    }

    private fun assertValidPng96x96Under50Kb(file: File) {
        assertTrue("Tray file must exist: ${file.absolutePath}", file.exists())
        assertTrue("Tray file size ${file.length()} must be in 1..50KB", WhatsAppConstraints.isValidTrayIconSize(file.length()))
        val bytes = file.readBytes()
        assertTrue("File too short for PNG header", bytes.size >= 8)
        // Strict PNG magic header: 89 50 4E 47 0D 0A 1A 0A (never RIFF/WEBP)
        assertEquals(0x89.toByte(), bytes[0])
        assertEquals(0x50.toByte(), bytes[1])
        assertEquals(0x4E.toByte(), bytes[2])
        assertEquals(0x47.toByte(), bytes[3])
        val decoded = BitmapFactory.decodeFile(file.absolutePath)
        assertNotNull("Tray PNG must decode as Bitmap", decoded)
        assertEquals(96, decoded!!.width)
        assertEquals(96, decoded.height)
        decoded.recycle()
    }

    private fun createTempFile(name: String, sizeBytes: Int, prefixBytes: ByteArray = ByteArray(0)): File {
        val file = File(context.cacheDir, name)
        file.parentFile?.mkdirs()
        val data = ByteArray(sizeBytes) { 0x33 }
        prefixBytes.copyInto(data, 0, 0, minOf(prefixBytes.size, sizeBytes))
        file.writeBytes(data)
        return file
    }

    @Test
    fun `default tray icon and noisy bitmap tray icon are always valid 96x96 PNG under 50KB`() = runBlocking {
        val pack = repository.createPack("Neon Club", "SLAP", PackType.ANIMATED)
        val defaultTray = repository.assetFile(pack.id, pack.trayImageFile)
        assertValidPng96x96Under50Kb(defaultTray)

        // Generate high-entropy random noise bitmap to stress PNG compression & quantization fallback
        val noisy = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val rng = Random(42L)
        val pixels = IntArray(256 * 256) {
            Color.argb(255, rng.nextInt(256), rng.nextInt(256), rng.nextInt(256))
        }
        noisy.setPixels(pixels, 0, 256, 0, 0, 256, 256)

        repository.updateTrayIconFromBitmap(pack.id, noisy)
        noisy.recycle()

        val updatedTray = repository.assetFile(pack.id, pack.trayImageFile)
        assertValidPng96x96Under50Kb(updatedTray)
    }

    @Test
    fun `saveSticker enforces size limits max 30 stickers and manages draft PNGs across edit duplicate and delete`() = runBlocking {
        val staticPack = repository.createPack("Static Limits", "SLAP", PackType.STATIC)
        val animPack = repository.createPack("Anim Limits", "SLAP", PackType.ANIMATED)

        // Oversized static (>100KB) rejected
        val hugeStatic = createTempFile("huge_static.webp", (WhatsAppConstraints.MAX_STATIC_STICKER_BYTES + 1).toInt())
        try {
            repository.saveSticker(staticPack.id, null, hugeStatic, null, 0L)
            fail("Expected IllegalArgumentException for oversized static sticker")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Oversized animated (>500KB) rejected
        val hugeAnim = createTempFile("huge_anim.webp", (WhatsAppConstraints.MAX_ANIMATED_STICKER_BYTES + 1).toInt())
        try {
            repository.saveSticker(animPack.id, null, hugeAnim, null, 0L)
            fail("Expected IllegalArgumentException for oversized animated sticker")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Oversized sound (>256KB) rejected
        val validStatic = createTempFile("ok_static.webp", 20_000, "RIFF".toByteArray())
        val hugeSound = createTempFile("huge_sound.opus", (WhatsAppConstraints.MAX_SOUND_BYTES + 1).toInt())
        try {
            repository.saveSticker(staticPack.id, null, validStatic, hugeSound, 3_000L)
            fail("Expected IllegalArgumentException for oversized sound")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Valid save with StaticEditDraft + source/mask PNGs under drafts/
        val validSound = createTempFile("ok_sound.opus", 16_000, "OggS".toByteArray())
        val srcPng = createTempFile("src_draft.png", 4_096, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        val maskPng = createTempFile("mask_draft.png", 2_048, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))

        val saved = repository.saveSticker(
            packId = staticPack.id,
            stickerId = null,
            webpFile = validStatic,
            soundOpusFile = validSound,
            soundDurationMs = 2_800L,
            emojis = listOf("🔥", "😎"),
            staticDraft = StaticEditDraft(
                cutoutMode = CutoutMode.SMART_AI,
                outlineWidthPx = 12f,
                textOverlays = listOf(TextOverlayState(id = "t1", text = "SLAP"))
            ),
            draftSourcePng = srcPng,
            draftMaskPng = maskPng,
            audioFx = AudioFxPreset.CHIPMUNK
        )

        val savedDraft = saved.staticDraft!!
        assertNotNull(savedDraft.sourceImageFileName)
        assertNotNull(savedDraft.cutoutMaskFileName)
        assertEquals(AudioFxPreset.CHIPMUNK, saved.audioFx)
        val savedDraftSrc = repository.draftFile(staticPack.id, savedDraft.sourceImageFileName!!)
        val savedDraftMask = repository.draftFile(staticPack.id, savedDraft.cutoutMaskFileName!!)
        assertTrue(savedDraftSrc.exists())
        assertTrue(savedDraftMask.exists())

        // duplicateSticker copies draft PNGs + sound
        repository.duplicateSticker(staticPack.id, saved.id)
        val afterDup = repository.getPackById(staticPack.id)!!
        assertEquals(2, afterDup.stickers.size)
        val dup = afterDup.stickers[1]
        assertNotEquals(saved.id, dup.id)
        val dupSound = dup.soundFileName!!
        assertTrue(repository.assetFile(staticPack.id, dupSound).exists())
        val dupDraft = dup.staticDraft!!
        val dupDraftSrcName = dupDraft.sourceImageFileName!!
        val dupDraftMaskName = dupDraft.cutoutMaskFileName!!
        assertNotEquals(savedDraft.sourceImageFileName, dupDraftSrcName)
        assertTrue(repository.draftFile(staticPack.id, dupDraftSrcName).exists())
        assertTrue(repository.draftFile(staticPack.id, dupDraftMaskName).exists())

        // deleteSticker deletes original's draft PNGs without harming duplicate's draft PNGs
        repository.deleteSticker(staticPack.id, saved.id)
        assertFalse(savedDraftSrc.exists())
        assertFalse(savedDraftMask.exists())
        assertTrue(repository.draftFile(staticPack.id, dupDraftSrcName).exists())

        // Enforce 30-sticker maximum
        val maxPack = repository.createPack("Full Pack", "SLAP", PackType.STATIC)
        repeat(30) {
            repository.saveSticker(maxPack.id, null, validStatic, null, 0L)
        }
        try {
            repository.saveSticker(maxPack.id, null, validStatic, null, 0L)
            fail("Expected IllegalStateException when exceeding 30 stickers")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun `duplicateSticker does not leave dangling soundFileName when source opus is missing`() = runBlocking {
        val pack = repository.createPack("Missing Sound Dup", "SLAP", PackType.STATIC)
        val webp = createTempFile("dup_img.webp", 8_000, "RIFF".toByteArray())
        val opus = createTempFile("dup_snd.opus", 6_000, "OggS".toByteArray())

        val orig = repository.saveSticker(pack.id, null, webp, opus, 2_000L, audioFx = AudioFxPreset.BASS_BOOST)
        // Simulate missing .opus file on disk
        repository.assetFile(pack.id, orig.soundFileName!!).delete()

        repository.duplicateSticker(pack.id, orig.id)
        val updated = repository.getPackById(pack.id)!!
        assertEquals(2, updated.stickers.size)
        val dup = updated.stickers[1]
        assertNull("Duplicate must not dangle missing soundFileName", dup.soundFileName)
        assertEquals(0L, dup.soundDurationMs)
        assertEquals(0L, dup.soundSizeBytes)
        assertEquals(AudioFxPreset.NORMAL, dup.audioFx)
    }

    @Test
    fun `PackBackupManager zip export and import round-trips cleanly strips drafts and sync version and mints fresh packId`() = runBlocking {
        val pack = repository.createPack("Backup Test Pack", "Studio QA", PackType.ANIMATED)
        val webp = createTempFile("bkp.webp", 64_000, "RIFF".toByteArray())
        val opus = createTempFile("bkp.opus", 18_000, "OggS".toByteArray())
        val draftSrc = createTempFile("bkp_draft.png", 3_000, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))

        repository.saveSticker(
            packId = pack.id,
            stickerId = null,
            webpFile = webp,
            soundOpusFile = opus,
            soundDurationMs = 3_500L,
            emojis = listOf("⚡", "🔥"),
            staticDraft = StaticEditDraft(cutoutMode = CutoutMode.ROUNDED_SQUARE),
            draftSourcePng = draftSrc,
            audioFx = AudioFxPreset.DEEP
        )
        repository.markPackSynced(pack.id)

        val zipBytes = ByteArrayOutputStream().also { out ->
            repository.exportPackBackup(pack.id, out)
        }.toByteArray()

        // Inspect archive entries: must contain pack_manifest.json, tray.png, .webp, .opus; zero drafts/
        val entryNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                entryNames.add(e.name)
                zis.closeEntry()
            }
        }
        assertTrue(entryNames.contains(PackBackupManager.MANIFEST_FILE_NAME))
        assertTrue(entryNames.contains("tray.png"))
        assertTrue(entryNames.any { it.endsWith(".webp") })
        assertTrue(entryNames.any { it.endsWith(".opus") })
        assertFalse("Archive must never include drafts/ entries: $entryNames", entryNames.any { it.contains("draft") })

        // Import back
        val imported = repository.importPackBackup(ByteArrayInputStream(zipBytes))
        assertNotEquals("Imported pack must mint a fresh packId", pack.id, imported.id)
        assertEquals("Backup Test Pack", imported.name)
        assertEquals("Studio QA", imported.publisher)
        assertEquals(PackType.ANIMATED, imported.type)
        assertEquals(1, imported.imageDataVersion)
        assertNull("Imported pack must strip syncedImageDataVersion", imported.syncedImageDataVersion)
        assertEquals(1, imported.stickers.size)

        val importedSticker = imported.stickers.first()
        assertEquals(listOf("⚡", "🔥"), importedSticker.emojis)
        assertEquals(AudioFxPreset.DEEP, importedSticker.audioFx)
        assertNull("Imported sticker must strip staticDraft", importedSticker.staticDraft)
        assertTrue(repository.assetFile(imported.id, importedSticker.imageFileName).exists())
        assertNotNull(importedSticker.soundFileName)
        assertTrue(repository.assetFile(imported.id, importedSticker.soundFileName!!).exists())
        assertValidPng96x96Under50Kb(repository.assetFile(imported.id, imported.trayImageFile))
    }

    @Test
    fun `PackBackupManager rejects Zip-Slip paths with SecurityException and cleans up staging dir`() = runBlocking {
        val maliciousNames = listOf("../evil.txt", "/abs/path.webp", "nested/file.webp", "a\\b.webp")
        for (badName in maliciousNames) {
            val zipBytes = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry(badName))
                    zos.write("pwned".toByteArray())
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

            try {
                repository.importPackBackup(ByteArrayInputStream(zipBytes))
                fail("Expected SecurityException for malicious zip entry '$badName'")
            } catch (_: SecurityException) {
                // expected
            }
        }

        // Verify no leaked import_* staging directories remain in workDir
        val leaked = MediaEncoder.workDir(context).listFiles()?.filter { it.name.startsWith("import_") }.orEmpty()
        assertTrue("Expected zero leaked staging directories, found: $leaked", leaked.isEmpty())
    }

    @Test
    fun `PackBackupManager rejects Zip-Bomb oversized entry and excessive entry count and cleans up staging dir`() = runBlocking {
        // 1. Oversized streamed entry (> 2 MB)
        val oversizedZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("bomb.webp"))
                val chunk = ByteArray(64 * 1024) { 0x00 } // compresses heavily in zip, streams > 2 MB on extract
                repeat(40) { zos.write(chunk) } // 2.5 MB uncompressed
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        try {
            repository.importPackBackup(ByteArrayInputStream(oversizedZip))
            fail("Expected IllegalArgumentException for oversized zip entry")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // 2. Too many entries (> 100)
        val manyEntriesZip = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                repeat(PackBackupManager.MAX_ENTRIES + 5) { idx ->
                    zos.putNextEntry(ZipEntry("file_$idx.webp"))
                    zos.write(byteArrayOf(1, 2, 3))
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }
        try {
            repository.importPackBackup(ByteArrayInputStream(manyEntriesZip))
            fail("Expected IllegalArgumentException for >100 zip entries")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        val leaked = MediaEncoder.workDir(context).listFiles()?.filter { it.name.startsWith("import_") }.orEmpty()
        assertTrue("Expected staging dirs deleted after Zip-Bomb rejection, found: $leaked", leaked.isEmpty())
    }
}
