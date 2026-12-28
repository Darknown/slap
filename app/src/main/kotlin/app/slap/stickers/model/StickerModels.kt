package app.slap.stickers.model

import kotlinx.serialization.Serializable

@Serializable
enum class PackType {
    STATIC,
    ANIMATED
}

@Serializable
data class StickerItem(
    val id: String,
    val imageFileName: String,
    val emojis: List<String> = listOf("\uD83D\uDD25"),
    val accessibilityText: String = "SLAP sticker",
    val soundFileName: String? = null,
    val soundDurationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val soundSizeBytes: Long = 0L,
    val createdAtEpochMs: Long = System.currentTimeMillis()
) {
    val hasSound: Boolean
        get() = !soundFileName.isNullOrBlank()
}

@Serializable
data class StickerPack(
    val id: String,
    val name: String,
    val publisher: String = "SLAP Studio",
    val type: PackType,
    val trayImageFile: String = "tray.png",
    val imageDataVersion: Int = 1,
    val syncedImageDataVersion: Int? = null,
    val stickers: List<StickerItem> = emptyList(),
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    val isAnimated: Boolean
        get() = type == PackType.ANIMATED

    val canAddToWhatsApp: Boolean
        get() = stickers.size in 3..30

    val missingStickerCount: Int
        get() = (3 - stickers.size).coerceAtLeast(0)
}

enum class WhatsAppSyncState {
    NOT_ADDED,
    NEEDS_UPDATE,
    SYNCED
}

enum class CanvasBackgroundMode {
    WHATSAPP_DARK,
    WHATSAPP_LIGHT,
    CHECKERBOARD;

    fun next(): CanvasBackgroundMode = when (this) {
        WHATSAPP_DARK -> WHATSAPP_LIGHT
        WHATSAPP_LIGHT -> CHECKERBOARD
        CHECKERBOARD -> WHATSAPP_DARK
    }

    val label: String
        get() = when (this) {
            WHATSAPP_DARK -> "WA Dark"
            WHATSAPP_LIGHT -> "WA Light"
            CHECKERBOARD -> "Alpha"
        }
}

enum class TextOverlayStyle(val label: String) {
    IMPACT("MEME"),
    CLEAN("CLEAN")
}

data class TextOverlayState(
    val id: String,
    val text: String,
    val style: TextOverlayStyle = TextOverlayStyle.IMPACT,
    val textColorArgb: Int = 0xFFFFFFFF.toInt(),
    val strokeColorArgb: Int = 0xFF0A0A0C.toInt(),
    val offsetXFraction: Float = 0f,
    val offsetYFraction: Float = 0.34f,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f
)

enum class AnimatedSoundMode(val label: String) {
    ORIGINAL("Original"),
    RECORD("Voice"),
    IMPORT("Import"),
    MUTE("Mute")
}

enum class FrameFitMode(val label: String) {
    SQUARE_CROP("Crop"),
    FIT_TRANSPARENT("Fit")
}

@Serializable
data class PacksIndex(
    val schemaVersion: Int = 1,
    val packs: List<StickerPack> = emptyList()
)
