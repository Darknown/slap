package app.slap.stickers.whatsapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.BuildConfig
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
class WhatsAppBridgeTest {

    private lateinit var context: Context
    private lateinit var repository: StickerPackRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        repository = StickerPackRepository(context)
    }

    private fun createTempAsset(name: String, sizeBytes: Int): File {
        val file = File(context.cacheDir, name)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(sizeBytes) { 0x55 })
        return file
    }

    private suspend fun buildValidPack(type: PackType, withSound: Boolean): StickerPack {
        val pack = repository.createPack("Valid ${type.name}", "SLAP Studio", type)
        val imgSize = if (type == PackType.ANIMATED) 180_000 else 32_000
        val webp = createTempAsset("${type.name}_ok.webp", imgSize)
        val opus = if (withSound) createTempAsset("${type.name}_ok.opus", 18_000) else null
        repeat(3) {
            repository.saveSticker(
                packId = pack.id,
                stickerId = null,
                webpFile = webp,
                soundOpusFile = opus,
                soundDurationMs = if (withSound) 2_500L else 0L,
                emojis = listOf("🔥", "😂")
            )
        }
        return repository.getPackById(pack.id)!!
    }

    @Test
    fun `validatePackBeforeExport accepts valid static+sound and animated+sound packs`() = runBlocking {
        val staticPack = buildValidPack(PackType.STATIC, withSound = true)
        val animPack = buildValidPack(PackType.ANIMATED, withSound = true)

        assertEquals(PackValidationResult.Valid, WhatsAppBridge.validatePackBeforeExport(context, staticPack))
        assertEquals(PackValidationResult.Valid, WhatsAppBridge.validatePackBeforeExport(context, animPack))
    }

    @Test
    fun `validatePackBeforeExport rejects blank name publisher fewer than 3 and more than 30 stickers`() = runBlocking {
        val valid = buildValidPack(PackType.STATIC, withSound = false)

        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, valid.copy(name = "   ")) is PackValidationResult.Invalid)
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, valid.copy(publisher = "")) is PackValidationResult.Invalid)
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, valid.copy(stickers = valid.stickers.take(2))) is PackValidationResult.Invalid)

        val tooMany = List(31) { idx -> valid.stickers.first().copy(id = "extra_$idx") }
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, valid.copy(stickers = tooMany)) is PackValidationResult.Invalid)
    }

    @Test
    fun `validatePackBeforeExport rejects missing and oversized tray icons`() = runBlocking {
        val valid = buildValidPack(PackType.STATIC, withSound = false)
        val trayFile = repository.assetFile(valid.id, valid.trayImageFile)

        // Oversized tray (> 50 KB)
        trayFile.writeBytes(ByteArray((WhatsAppConstraints.MAX_TRAY_ICON_BYTES + 1).toInt()) { 0x11 })
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, valid) is PackValidationResult.Invalid)

        // Missing tray
        trayFile.delete()
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, valid) is PackValidationResult.Invalid)
    }

    @Test
    fun `validatePackBeforeExport rejects 0-byte and oversized static and animated webp stickers`() = runBlocking {
        val staticPack = buildValidPack(PackType.STATIC, withSound = false)
        val staticImg = repository.assetFile(staticPack.id, staticPack.stickers.first().imageFileName)

        // 0-byte static
        staticImg.writeBytes(ByteArray(0))
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, staticPack) is PackValidationResult.Invalid)

        // Oversized static (> 100 KB)
        staticImg.writeBytes(ByteArray((WhatsAppConstraints.MAX_STATIC_STICKER_BYTES + 1).toInt()) { 0x22 })
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, staticPack) is PackValidationResult.Invalid)

        val animPack = buildValidPack(PackType.ANIMATED, withSound = false)
        val animImg = repository.assetFile(animPack.id, animPack.stickers.first().imageFileName)

        // 0-byte animated
        animImg.writeBytes(ByteArray(0))
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, animPack) is PackValidationResult.Invalid)

        // Oversized animated (> 500 KB)
        animImg.writeBytes(ByteArray((WhatsAppConstraints.MAX_ANIMATED_STICKER_BYTES + 1).toInt()) { 0x22 })
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, animPack) is PackValidationResult.Invalid)
    }

    @Test
    fun `validatePackBeforeExport rejects missing oversized non-opus sounds and invalid emoji counts`() = runBlocking {
        val pack = buildValidPack(PackType.STATIC, withSound = true)
        val first = pack.stickers.first()
        val soundFile = repository.assetFile(pack.id, first.soundFileName!!)

        // Oversized sound (> 256 KB)
        soundFile.writeBytes(ByteArray((WhatsAppConstraints.MAX_SOUND_BYTES + 1).toInt()) { 0x33 })
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, pack) is PackValidationResult.Invalid)

        // Missing sound
        soundFile.delete()
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, pack) is PackValidationResult.Invalid)

        // Non-.opus sound extension
        val m4aPack = pack.copy(
            stickers = listOf(first.copy(soundFileName = "bad_sound.m4a")) + pack.stickers.drop(1)
        )
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, m4aPack) is PackValidationResult.Invalid)

        // Invalid emoji count (0 emojis and 4 emojis)
        val validSilent = buildValidPack(PackType.STATIC, withSound = false)
        val noEmojiPack = validSilent.copy(
            stickers = listOf(validSilent.stickers.first().copy(emojis = emptyList())) + validSilent.stickers.drop(1)
        )
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, noEmojiPack) is PackValidationResult.Invalid)

        val fourEmojiPack = validSilent.copy(
            stickers = listOf(validSilent.stickers.first().copy(emojis = listOf("🔥", "😂", "💀", "🚀"))) + validSilent.stickers.drop(1)
        )
        assertTrue(WhatsAppBridge.validatePackBeforeExport(context, fourEmojiPack) is PackValidationResult.Invalid)
    }

    @Test
    fun `createAddPackIntent and parseActivityResult follow official WhatsApp protocol`() {
        val pack = StickerPack(
            id = "pack_proto_1",
            name = "Protocol Pack",
            publisher = "SLAP",
            type = PackType.STATIC,
            stickers = listOf(
                StickerItem("s1", "s1.webp"),
                StickerItem("s2", "s2.webp"),
                StickerItem("s3", "s3.webp")
            )
        )

        val intent = WhatsAppBridge.createAddPackIntent(context, pack)
        assertEquals(WhatsAppBridge.ACTION_ENABLE_STICKER_PACK, intent.action)
        assertEquals("pack_proto_1", intent.getStringExtra(WhatsAppBridge.EXTRA_STICKER_PACK_ID))
        assertEquals(BuildConfig.CONTENT_PROVIDER_AUTHORITY, intent.getStringExtra(WhatsAppBridge.EXTRA_STICKER_PACK_AUTHORITY))
        assertEquals("Protocol Pack", intent.getStringExtra(WhatsAppBridge.EXTRA_STICKER_PACK_NAME))

        assertNull(WhatsAppBridge.parseActivityResult(Activity.RESULT_OK, null))
        assertNull(WhatsAppBridge.parseActivityResult(Activity.RESULT_CANCELED, null))

        val errorIntent = Intent().putExtra(WhatsAppBridge.EXTRA_VALIDATION_ERROR, "invalid_tray_icon")
        val parsed = WhatsAppBridge.parseActivityResult(Activity.RESULT_CANCELED, errorIntent)
        assertEquals("WhatsApp rejected pack: invalid_tray_icon", parsed)
    }
}
