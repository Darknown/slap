package app.slap.stickers.whatsapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.StickerPack
import java.io.File

sealed interface PackValidationResult {
    data object Valid : PackValidationResult
    data class Invalid(val reason: String) : PackValidationResult
}

object WhatsAppBridge {
    const val ACTION_ENABLE_STICKER_PACK = "com.whatsapp.intent.action.ENABLE_STICKER_PACK"
    const val EXTRA_STICKER_PACK_ID = "sticker_pack_id"
    const val EXTRA_STICKER_PACK_AUTHORITY = "sticker_pack_authority"
    const val EXTRA_STICKER_PACK_NAME = "sticker_pack_name"
    const val EXTRA_VALIDATION_ERROR = "validation_error"

    fun validatePackBeforeExport(context: Context, pack: StickerPack): PackValidationResult {
        if (pack.name.isBlank()) {
            return PackValidationResult.Invalid("Pack name cannot be blank.")
        }
        if (pack.publisher.isBlank()) {
            return PackValidationResult.Invalid("Publisher name cannot be blank.")
        }
        if (pack.stickers.size < WhatsAppConstraints.MIN_STICKERS_PER_PACK) {
            val missing = WhatsAppConstraints.MIN_STICKERS_PER_PACK - pack.stickers.size
            return PackValidationResult.Invalid("Add $missing more sticker${if (missing == 1) "" else "s"} before exporting.")
        }
        if (pack.stickers.size > WhatsAppConstraints.MAX_STICKERS_PER_PACK) {
            return PackValidationResult.Invalid("WhatsApp allows at most 30 stickers per pack.")
        }

        val packDir = File(File(context.filesDir, StickerPackRepository.PACKS_DIR_NAME), pack.id)
        val trayFile = File(packDir, pack.trayImageFile)
        if (!trayFile.exists() || !WhatsAppConstraints.isValidTrayIconSize(trayFile.length())) {
            return PackValidationResult.Invalid("Tray icon is missing or exceeds 50 KB.")
        }

        for ((index, sticker) in pack.stickers.withIndex()) {
            val imgFile = File(packDir, sticker.imageFileName)
            if (!imgFile.exists()) {
                return PackValidationResult.Invalid("Sticker #${index + 1} file is missing.")
            }
            val sizeValid = if (pack.isAnimated) {
                WhatsAppConstraints.isValidAnimatedStickerSize(imgFile.length())
            } else {
                WhatsAppConstraints.isValidStaticStickerSize(imgFile.length())
            }
            if (!sizeValid) {
                return PackValidationResult.Invalid("Sticker #${index + 1} is empty or exceeds WhatsApp size limit.")
            }
            val validEmojis = sticker.emojis.filter { it.isNotBlank() }
            if (validEmojis.size !in 1..3) {
                return PackValidationResult.Invalid("Sticker #${index + 1} must have 1 to 3 emojis.")
            }
            sticker.soundFileName?.let { soundName ->
                if (!WhatsAppConstraints.isValidSoundFileName(soundName)) {
                    return PackValidationResult.Invalid("Sticker #${index + 1} has an invalid sound filename.")
                }
                val soundFile = File(packDir, soundName)
                if (!soundFile.exists() || !WhatsAppConstraints.isValidSoundSize(soundFile.length())) {
                    return PackValidationResult.Invalid("Sticker #${index + 1} sound exceeds 256 KB or is missing.")
                }
            }
        }
        return PackValidationResult.Valid
    }

    fun createAddPackIntent(context: Context, pack: StickerPack): Intent {
        return Intent(ACTION_ENABLE_STICKER_PACK).apply {
            putExtra(EXTRA_STICKER_PACK_ID, pack.id)
            putExtra(EXTRA_STICKER_PACK_AUTHORITY, StickerContentProvider.authority(context))
            putExtra(EXTRA_STICKER_PACK_NAME, pack.name)
        }
    }

    fun parseActivityResult(resultCode: Int, data: Intent?): String? {
        if (resultCode == Activity.RESULT_OK) return null
        val validationError = data?.getStringExtra(EXTRA_VALIDATION_ERROR)
        if (!validationError.isNullOrBlank()) {
            return "WhatsApp rejected pack: $validationError"
        }
        return null
    }
}
