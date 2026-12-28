package app.slap.stickers.whatsapp

import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PacksIndex
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerContentProviderContractTest {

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
    fun `whatsapp intent constants match official ENABLE_STICKER_PACK protocol`() {
        assertEquals("com.whatsapp.intent.action.ENABLE_STICKER_PACK", WhatsAppBridge.ACTION_ENABLE_STICKER_PACK)
        assertEquals("sticker_pack_id", WhatsAppBridge.EXTRA_STICKER_PACK_ID)
        assertEquals("sticker_pack_authority", WhatsAppBridge.EXTRA_STICKER_PACK_AUTHORITY)
        assertEquals("sticker_pack_name", WhatsAppBridge.EXTRA_STICKER_PACK_NAME)
        assertEquals("validation_error", WhatsAppBridge.EXTRA_VALIDATION_ERROR)
    }

    @Test
    fun `pack rules enforce 3 to 30 stickers and allow mixed silent and sound stickers`() {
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

        val twoPack = StickerPack(
            id = "pack_a",
            name = "Two Pack",
            type = PackType.STATIC,
            stickers = listOf(soundSticker, silentSticker)
        )
        assertFalse(twoPack.canAddToWhatsApp)
        assertEquals(1, twoPack.missingStickerCount)

        val threePack = twoPack.copy(
            stickers = twoPack.stickers + silentSticker.copy(id = "s3", imageFileName = "s3.webp")
        )
        assertTrue(threePack.canAddToWhatsApp)
        assertEquals(0, threePack.missingStickerCount)
        assertTrue(threePack.stickers.first().hasSound)
        assertFalse(threePack.stickers[1].hasSound)
    }

    @Test
    fun `packs index round-trips through kotlinx serialization cleanly`() {
        val pack = StickerPack(
            id = "pack_anim_1",
            name = "Reaction Loops",
            publisher = "SLAP Studio",
            type = PackType.ANIMATED,
            imageDataVersion = 4,
            syncedImageDataVersion = 3,
            stickers = listOf(
                StickerItem(
                    id = "stk_1",
                    imageFileName = "stk_1.webp",
                    soundFileName = "stk_1.opus",
                    soundDurationMs = 4_200L,
                    fileSizeBytes = 310_000L,
                    soundSizeBytes = 22_000L
                )
            )
        )
        val encoded = StickerPackRepository.json.encodeToString(PacksIndex.serializer(), PacksIndex(packs = listOf(pack)))
        val decoded = StickerPackRepository.json.decodeFromString(PacksIndex.serializer(), encoded)

        assertEquals(1, decoded.packs.size)
        val restored = decoded.packs.first()
        assertEquals(pack.id, restored.id)
        assertEquals(PackType.ANIMATED, restored.type)
        assertTrue(restored.isAnimated)
        assertEquals("stk_1.opus", restored.stickers.first().soundFileName)
        assertEquals(4, restored.imageDataVersion)
        assertEquals(3, restored.syncedImageDataVersion)
    }
}
