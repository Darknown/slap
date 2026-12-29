package app.slap.stickers.whatsapp

import android.content.ContentResolver
import android.content.Context
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.BuildConfig
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PacksIndex
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
class StickerContentProviderTest {

    private lateinit var context: Context
    private lateinit var repository: StickerPackRepository
    private lateinit var provider: StickerContentProvider
    private lateinit var authority: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        repository = StickerPackRepository(context)
        authority = BuildConfig.CONTENT_PROVIDER_AUTHORITY

        val info = ProviderInfo().apply {
            this.authority = this@StickerContentProviderTest.authority
        }
        provider = Robolectric.buildContentProvider(StickerContentProvider::class.java)
            .create(info)
            .get()
    }

    private fun createTempAsset(name: String, sizeBytes: Int, header: ByteArray = ByteArray(0)): File {
        val file = File(context.cacheDir, name)
        file.parentFile?.mkdirs()
        val payload = ByteArray(sizeBytes) { 0x42 }
        header.copyInto(payload, destinationOffset = 0, startIndex = 0, endIndex = minOf(header.size, sizeBytes))
        file.writeBytes(payload)
        return file
    }

    private fun assetUri(packId: String, fileName: String): Uri = Uri.Builder()
        .scheme(ContentResolver.SCHEME_CONTENT)
        .authority(authority)
        .appendPath(StickerContentProvider.STICKERS_ASSET)
        .appendPath(packId)
        .appendPath(fileName)
        .build()

    private fun singleMetadataUri(packId: String): Uri = Uri.Builder()
        .scheme(ContentResolver.SCHEME_CONTENT)
        .authority(authority)
        .appendPath(StickerContentProvider.METADATA)
        .appendPath(packId)
        .build()

    private fun queryImageDataVersion(packId: String): Int {
        provider.query(singleMetadataUri(packId), null, null, null, null).use { cursor ->
            assertTrue("Expected metadata row for $packId", cursor.moveToFirst())
            val col = cursor.getColumnIndexOrThrow(StickerContentProvider.IMAGE_DATA_VERSION)
            return cursor.getString(col).toInt()
        }
    }

    @Test
    fun `content provider exposes official WhatsApp sound sticker column names`() {
        assertEquals("sticker_pack_identifier", StickerContentProvider.STICKER_PACK_IDENTIFIER_IN_QUERY)
        assertEquals("sticker_pack_name", StickerContentProvider.STICKER_PACK_NAME_IN_QUERY)
        assertEquals("sticker_pack_publisher", StickerContentProvider.STICKER_PACK_PUBLISHER_IN_QUERY)
        assertEquals("sticker_pack_icon", StickerContentProvider.STICKER_PACK_ICON_IN_QUERY)
        assertEquals("image_data_version", StickerContentProvider.IMAGE_DATA_VERSION)
        assertEquals("animated_sticker_pack", StickerContentProvider.ANIMATED_STICKER_PACK)
        assertEquals("sticker_file_name", StickerContentProvider.STICKER_FILE_NAME_IN_QUERY)
        assertEquals("sticker_emoji", StickerContentProvider.STICKER_FILE_EMOJI_IN_QUERY)
        assertEquals("sticker_accessibility_text", StickerContentProvider.STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY)
        assertEquals("sticker_sound_file_name", StickerContentProvider.STICKER_SOUND_FILE_NAME_IN_QUERY)
    }

    @Test
    fun `metadata and stickers queries serve BOTH static and animated packs with sound and emojis`() = runBlocking {
        val staticPack = repository.createPack("Static Vibes", "SLAP", PackType.STATIC)
        val animatedPack = repository.createPack("Motion Loops", "SLAP", PackType.ANIMATED)

        val staticWebp = createTempAsset("s1.webp", 24_000, "RIFF".toByteArray())
        val staticOpus = createTempAsset("s1.opus", 18_000, "OggS".toByteArray())
        val animWebp = createTempAsset("a1.webp", 180_000, "RIFF".toByteArray())
        val animOpus = createTempAsset("a1.opus", 22_000, "OggS".toByteArray())

        val sItem = repository.saveSticker(
            packId = staticPack.id,
            stickerId = null,
            webpFile = staticWebp,
            soundOpusFile = staticOpus,
            soundDurationMs = 2_400L,
            emojis = listOf("🔥", "😂", "💀", "🚀") // 4th should be clamped to 3
        )
        val aItem = repository.saveSticker(
            packId = animatedPack.id,
            stickerId = null,
            webpFile = animWebp,
            soundOpusFile = animOpus,
            soundDurationMs = 4_200L,
            emojis = listOf("⚡", "🎶")
        )

        // Query /metadata (all packs)
        provider.query(StickerContentProvider.metadataUri(context), null, null, null, null).use { cursor ->
            assertEquals(2, cursor.count)
            assertEquals(13, cursor.columnCount)
        }

        // Query /metadata/<staticPackId>
        provider.query(singleMetadataUri(staticPack.id), null, null, null, null).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(staticPack.id, cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_PACK_IDENTIFIER_IN_QUERY)))
            assertEquals("Static Vibes", cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_PACK_NAME_IN_QUERY)))
            assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow(StickerContentProvider.ANIMATED_STICKER_PACK)))
        }

        // Query /metadata/<animatedPackId>
        provider.query(singleMetadataUri(animatedPack.id), null, null, null, null).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow(StickerContentProvider.ANIMATED_STICKER_PACK)))
        }

        // Query /stickers/<staticPackId> — sound MUST be populated for static packs!
        provider.query(StickerContentProvider.stickersUri(context, staticPack.id), null, null, null, null).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(sItem.imageFileName, cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_FILE_NAME_IN_QUERY)))
            assertEquals("🔥,😂,💀", cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_FILE_EMOJI_IN_QUERY)))
            assertEquals(sItem.soundFileName, cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_SOUND_FILE_NAME_IN_QUERY)))
        }

        // Query /stickers/<animatedPackId> — sound MUST be populated for animated packs!
        provider.query(StickerContentProvider.stickersUri(context, animatedPack.id), null, null, null, null).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(aItem.imageFileName, cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_FILE_NAME_IN_QUERY)))
            assertEquals("⚡,🎶", cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_FILE_EMOJI_IN_QUERY)))
            assertEquals(aItem.soundFileName, cursor.getString(cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_SOUND_FILE_NAME_IN_QUERY)))
        }
    }

    @Test
    fun `stickers query returns empty string for missing or oversized sound files`() = runBlocking {
        val pack = repository.createPack("Edge Sounds", "SLAP", PackType.STATIC)
        val webp = createTempAsset("edge.webp", 12_000, "RIFF".toByteArray())
        val opus1 = createTempAsset("edge1.opus", 8_000, "OggS".toByteArray())
        val opus2 = createTempAsset("edge2.opus", 8_000, "OggS".toByteArray())

        val missingSoundItem = repository.saveSticker(pack.id, null, webp, opus1, 1_500L, listOf("🔥"))
        val oversizedSoundItem = repository.saveSticker(pack.id, null, webp, opus2, 1_500L, listOf("😂"))

        // Delete first sound file on disk & bloat second sound file > 256 KB
        repository.assetFile(pack.id, missingSoundItem.soundFileName!!).delete()
        repository.assetFile(pack.id, oversizedSoundItem.soundFileName!!)
            .writeBytes(ByteArray((WhatsAppConstraints.MAX_SOUND_BYTES + 1024).toInt()) { 0x11 })

        provider.query(StickerContentProvider.stickersUri(context, pack.id), null, null, null, null).use { cursor ->
            assertEquals(2, cursor.count)
            val soundCol = cursor.getColumnIndexOrThrow(StickerContentProvider.STICKER_SOUND_FILE_NAME_IN_QUERY)
            assertTrue(cursor.moveToFirst())
            assertEquals("", cursor.getString(soundCol))
            assertTrue(cursor.moveToNext())
            assertEquals("", cursor.getString(soundCol))
        }
    }

    @Test
    fun `openAssetFile serves webp opus and tray read-only and blocks writes traversal drafts and unregistered files`() = runBlocking {
        val pack = repository.createPack("Security Pack", "SLAP", PackType.STATIC)
        val webp = createTempAsset("sec.webp", 14_000, "RIFF".toByteArray())
        val opus = createTempAsset("sec.opus", 9_000, "OggS".toByteArray())
        val draftSrc = createTempAsset("draft_src.png", 4_000, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))

        val saved = repository.saveSticker(
            packId = pack.id,
            stickerId = null,
            webpFile = webp,
            soundOpusFile = opus,
            soundDurationMs = 1_800L,
            staticDraft = StaticEditDraft(cutoutMode = CutoutMode.CIRCLE),
            draftSourcePng = draftSrc
        )

        // Valid reads: .webp, .opus, tray.png
        provider.openAssetFile(assetUri(pack.id, saved.imageFileName), "r").use { afd ->
            assertNotNull(afd)
            assertEquals(14_000L, afd.parcelFileDescriptor.statSize)
        }
        provider.openAssetFile(assetUri(pack.id, saved.soundFileName!!), "r").use { afd ->
            assertNotNull(afd)
            assertEquals(9_000L, afd.parcelFileDescriptor.statSize)
        }
        provider.openAssetFile(assetUri(pack.id, pack.trayImageFile), "r").use { afd ->
            assertNotNull(afd)
            assertTrue(afd.parcelFileDescriptor.statSize > 0L)
        }

        // Reject write modes with SecurityException
        for (badMode in listOf("w", "rw", "rwt", "wt")) {
            try {
                provider.openAssetFile(assetUri(pack.id, saved.imageFileName), badMode)
                fail("Expected SecurityException for mode '$badMode'")
            } catch (_: SecurityException) {
                // expected
            }
        }

        // Reject path traversal (../) with FileNotFoundException
        val traversalUris = listOf(
            Uri.parse("content://$authority/${StickerContentProvider.STICKERS_ASSET}/${pack.id}/../packs_index.json"),
            assetUri(pack.id, "../packs_index.json"),
            assetUri("..", "packs_index.json")
        )
        for (uri in traversalUris) {
            try {
                provider.openAssetFile(uri, "r")
                fail("Expected FileNotFoundException for traversal URI: $uri")
            } catch (_: FileNotFoundException) {
                // expected
            }
        }

        // Reject drafts/ files with FileNotFoundException
        val draftName = saved.staticDraft!!.sourceImageFileName!!
        val draftUris = listOf(
            Uri.parse("content://$authority/${StickerContentProvider.STICKERS_ASSET}/${pack.id}/drafts/$draftName"),
            assetUri(pack.id, "drafts/$draftName"),
            assetUri(pack.id, draftName)
        )
        for (uri in draftUris) {
            try {
                provider.openAssetFile(uri, "r")
                fail("Expected FileNotFoundException for draft URI: $uri")
            } catch (_: FileNotFoundException) {
                // expected
            }
        }

        // Reject unregistered file sitting on disk in pack directory
        File(repository.packDir(pack.id), "unregistered.webp").writeBytes(ByteArray(2048) { 0x05 })
        try {
            provider.openAssetFile(assetUri(pack.id, "unregistered.webp"), "r")
            fail("Expected FileNotFoundException for unregistered asset")
        } catch (_: FileNotFoundException) {
            // expected
        }

        // Reject missing file on disk even if registered
        val savedSoundName = checkNotNull(saved.soundFileName)
        repository.assetFile(pack.id, savedSoundName).delete()
        try {
            provider.openAssetFile(assetUri(pack.id, savedSoundName), "r")
            fail("Expected FileNotFoundException for deleted asset")
        } catch (_: FileNotFoundException) {
            // expected
        }
    }

    @Test
    fun `getType returns exact MIME types for assets and vendor cursor directories`() {
        assertEquals("vnd.android.cursor.dir/vnd.$authority.metadata", provider.getType(StickerContentProvider.metadataUri(context)))
        assertEquals("vnd.android.cursor.item/vnd.$authority.metadata", provider.getType(singleMetadataUri("pack_1")))
        assertEquals("vnd.android.cursor.dir/vnd.$authority.stickers", provider.getType(StickerContentProvider.stickersUri(context, "pack_1")))
        assertEquals("image/webp", provider.getType(assetUri("pack_1", "stk_1.webp")))
        assertEquals("audio/ogg", provider.getType(assetUri("pack_1", "stk_1.opus")))
        assertEquals("image/png", provider.getType(assetUri("pack_1", "tray.png")))
    }

    @Test
    fun `image_data_version increments strictly on every single repository mutation and backup import`() = runBlocking {
        val pack = repository.createPack("Versioned Pack", "SLAP", PackType.STATIC)
        var v = queryImageDataVersion(pack.id)
        assertEquals(1, v)

        val webp1 = createTempAsset("v1.webp", 10_000, "RIFF".toByteArray())
        val webp2 = createTempAsset("v2.webp", 11_000, "RIFF".toByteArray())
        val opus1 = createTempAsset("v1.opus", 6_000, "OggS".toByteArray())

        // 1. saveSticker (new)
        val stk1 = repository.saveSticker(pack.id, null, webp1, opus1, 1_200L, listOf("🔥"), audioFx = AudioFxPreset.DEEP)
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 2. saveSticker (edit existing)
        repository.saveSticker(pack.id, stk1.id, webp2, opus1, 1_200L, listOf("🔥", "😎"))
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 3. updatePackMetadata
        repository.updatePackMetadata(pack.id, "Renamed Pack", "SLAP QA")
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 4. updateTrayIconFromBitmap
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        repository.updateTrayIconFromBitmap(pack.id, bmp)
        bmp.recycle()
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 5. duplicateSticker
        repository.duplicateSticker(pack.id, stk1.id)
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 6. moveSticker
        val afterDup = repository.getPackById(pack.id)!!
        assertEquals(2, afterDup.stickers.size)
        repository.moveSticker(pack.id, afterDup.stickers[1].id, -1)
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 7. deleteSticker
        repository.deleteSticker(pack.id, afterDup.stickers[1].id)
        assertEquals(++v, queryImageDataVersion(pack.id))

        // 8. .zip backup export -> import creates fresh pack visible in provider with image_data_version = 1,
        // and mutating the imported pack increments its version cleanly to 2
        val zipOut = ByteArrayOutputStream()
        repository.exportPackBackup(pack.id, zipOut)
        val imported = repository.importPackBackup(ByteArrayInputStream(zipOut.toByteArray()))
        assertEquals(1, queryImageDataVersion(imported.id))
        repository.updatePackMetadata(imported.id, "Imported Mutated", "SLAP QA")
        assertEquals(2, queryImageDataVersion(imported.id))
    }

    @Test
    fun `pack rules enforce 3 to 30 stickers and PacksIndex round-trips cleanly`() {
        val soundSticker = StickerItem(
            id = "s1",
            imageFileName = "s1.webp",
            soundFileName = "s1.opus",
            soundDurationMs = 2_400L,
            fileSizeBytes = 42_000L,
            soundSizeBytes = 14_000L
        )
        val silentSticker = StickerItem(
            id = "s2",
            imageFileName = "s2.webp",
            soundFileName = null,
            fileSizeBytes = 38_000L
        )
        val twoPack = StickerPack(id = "pack_a", name = "Two Pack", type = PackType.STATIC, stickers = listOf(soundSticker, silentSticker))
        assertFalse(twoPack.canAddToWhatsApp)
        assertEquals(1, twoPack.missingStickerCount)

        val threePack = twoPack.copy(stickers = twoPack.stickers + silentSticker.copy(id = "s3", imageFileName = "s3.webp"))
        assertTrue(threePack.canAddToWhatsApp)
        assertEquals(0, threePack.missingStickerCount)

        val encoded = StickerPackRepository.json.encodeToString(PacksIndex.serializer(), PacksIndex(packs = listOf(threePack)))
        val decoded = StickerPackRepository.json.decodeFromString(PacksIndex.serializer(), encoded)
        assertEquals(1, decoded.packs.size)
        assertEquals("s1.opus", decoded.packs.first().stickers.first().soundFileName)
    }
}
