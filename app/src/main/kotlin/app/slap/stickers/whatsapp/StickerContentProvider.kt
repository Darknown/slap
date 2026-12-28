package app.slap.stickers.whatsapp

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import app.slap.stickers.BuildConfig
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.StickerPack
import java.io.File
import java.io.FileNotFoundException

/**
 * Official WhatsApp Sticker ContentProvider with full support for static stickers,
 * animated stickers, and official WhatsApp Sound Stickers (`sticker_sound_file_name` + `.opus`).
 *
 * Dynamically serves packs and assets stored in `context.filesDir/packs/<pack_id>/`.
 */
class StickerContentProvider : ContentProvider() {

    private lateinit var matcher: UriMatcher
    private lateinit var providerAuthority: String

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        providerAuthority = authority(ctx)
        check(providerAuthority.startsWith(ctx.packageName)) {
            "Authority ($providerAuthority) must start with package name (${ctx.packageName})"
        }

        matcher = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(providerAuthority, METADATA, METADATA_CODE)
            addURI(providerAuthority, "$METADATA/*", METADATA_CODE_FOR_SINGLE_PACK)
            addURI(providerAuthority, "$STICKERS/*", STICKERS_CODE)
            addURI(providerAuthority, "$STICKERS_ASSET/*/*", STICKERS_ASSET_CODE)
        }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        return when (matcher.match(uri)) {
            METADATA_CODE -> getStickerPackCursor(uri, loadPacks())
            METADATA_CODE_FOR_SINGLE_PACK -> {
                val identifier = uri.lastPathSegment.orEmpty()
                val single = loadPacks().filter { it.id == identifier }
                getStickerPackCursor(uri, single)
            }
            STICKERS_CODE -> getStickersCursor(uri)
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        if (matcher.match(uri) != STICKERS_ASSET_CODE) return null
        val ctx = context ?: return null

        val segments = uri.pathSegments
        if (segments.size != 3) {
            throw IllegalArgumentException("Expected 3 path segments, got: $uri")
        }
        val identifier = segments[1]
        val fileName = segments[2]

        if (!WhatsAppConstraints.isValidAssetFileName(identifier) ||
            !WhatsAppConstraints.isValidAssetFileName(fileName)
        ) {
            Log.w(TAG, "Rejected unsafe asset path: $uri")
            return null
        }

        val pack = loadPacks().firstOrNull { it.id == identifier } ?: return null
        val isKnownAsset = fileName == pack.trayImageFile ||
            pack.stickers.any { it.imageFileName == fileName || it.soundFileName == fileName }

        if (!isKnownAsset) {
            Log.w(TAG, "Asset not registered in pack $identifier: $fileName")
            return null
        }

        val assetFile = File(File(File(ctx.filesDir, StickerPackRepository.PACKS_DIR_NAME), identifier), fileName)
        if (!assetFile.exists() || !assetFile.isFile) {
            Log.e(TAG, "Missing sticker asset on disk: ${assetFile.absolutePath}")
            return null
        }

        return try {
            val pfd = ParcelFileDescriptor.open(assetFile, ParcelFileDescriptor.MODE_READ_ONLY)
            AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        } catch (e: FileNotFoundException) {
            Log.e(TAG, "Unable to open asset file: $uri", e)
            null
        }
    }

    override fun getType(uri: Uri): String {
        return when (matcher.match(uri)) {
            METADATA_CODE -> "vnd.android.cursor.dir/vnd.$providerAuthority.$METADATA"
            METADATA_CODE_FOR_SINGLE_PACK -> "vnd.android.cursor.item/vnd.$providerAuthority.$METADATA"
            STICKERS_CODE -> "vnd.android.cursor.dir/vnd.$providerAuthority.$STICKERS"
            STICKERS_ASSET_CODE -> {
                val fileName = uri.lastPathSegment.orEmpty().lowercase()
                when {
                    fileName.endsWith(".opus") -> "audio/ogg"
                    fileName.endsWith(".m4a") -> "audio/mp4"
                    fileName.endsWith(".png") -> "image/png"
                    else -> "image/webp"
                }
            }
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    private fun loadPacks(): List<StickerPack> {
        val ctx = context ?: return emptyList()
        return StickerPackRepository.readPacksSync(ctx)
    }

    private fun getStickerPackCursor(uri: Uri, packs: List<StickerPack>): Cursor {
        val cursor = MatrixCursor(
            arrayOf(
                STICKER_PACK_IDENTIFIER_IN_QUERY,
                STICKER_PACK_NAME_IN_QUERY,
                STICKER_PACK_PUBLISHER_IN_QUERY,
                STICKER_PACK_ICON_IN_QUERY,
                ANDROID_APP_DOWNLOAD_LINK_IN_QUERY,
                IOS_APP_DOWNLOAD_LINK_IN_QUERY,
                PUBLISHER_EMAIL,
                PUBLISHER_WEBSITE,
                PRIVACY_POLICY_WEBSITE,
                LICENSE_AGREEMENT_WEBSITE,
                IMAGE_DATA_VERSION,
                AVOID_CACHE,
                ANIMATED_STICKER_PACK
            )
        )
        for (pack in packs) {
            cursor.newRow().apply {
                add(pack.id)
                add(pack.name)
                add(pack.publisher)
                add(pack.trayImageFile)
                add("")
                add("")
                add("")
                add("")
                add("")
                add("")
                add(pack.imageDataVersion.toString())
                add(0)
                add(if (pack.isAnimated) 1 else 0)
            }
        }
        context?.contentResolver?.let { cursor.setNotificationUri(it, uri) }
        return cursor
    }

    private fun getStickersCursor(uri: Uri): Cursor {
        val ctx = context
        val identifier = uri.lastPathSegment.orEmpty()
        val cursor = MatrixCursor(
            arrayOf(
                STICKER_FILE_NAME_IN_QUERY,
                STICKER_FILE_EMOJI_IN_QUERY,
                STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY,
                STICKER_SOUND_FILE_NAME_IN_QUERY
            )
        )
        val pack = loadPacks().firstOrNull { it.id == identifier }
        if (pack != null) {
            val packDir = ctx?.let { File(File(it.filesDir, StickerPackRepository.PACKS_DIR_NAME), pack.id) }
            for (sticker in pack.stickers) {
                val validatedSound = validateSoundForExport(packDir, sticker.soundFileName)
                cursor.addRow(
                    arrayOf<Any?>(
                        sticker.imageFileName,
                        sticker.emojis.joinToString(","),
                        sticker.accessibilityText,
                        validatedSound
                    )
                )
            }
        }
        ctx?.contentResolver?.let { cursor.setNotificationUri(it, uri) }
        return cursor
    }

    /**
     * WhatsApp rejects the entire pack if any single sound fails validation.
     * Guard against missing, oversized, or malformed sound filenames before returning to WhatsApp.
     */
    private fun validateSoundForExport(packDir: File?, soundFileName: String?): String? {
        if (!WhatsAppConstraints.isValidSoundFileName(soundFileName)) return null
        if (packDir == null) return soundFileName
        val soundFile = File(packDir, soundFileName!!)
        if (!soundFile.exists() || !WhatsAppConstraints.isValidSoundSize(soundFile.length())) {
            Log.w(TAG, "Skipping invalid sound file during ContentProvider export: $soundFileName")
            return null
        }
        return soundFileName
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Insert not supported")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Delete not supported")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException("Update not supported")

    companion object {
        private const val TAG = "StickerContentProvider"

        const val STICKER_PACK_IDENTIFIER_IN_QUERY = "sticker_pack_identifier"
        const val STICKER_PACK_NAME_IN_QUERY = "sticker_pack_name"
        const val STICKER_PACK_PUBLISHER_IN_QUERY = "sticker_pack_publisher"
        const val STICKER_PACK_ICON_IN_QUERY = "sticker_pack_icon"
        const val ANDROID_APP_DOWNLOAD_LINK_IN_QUERY = "android_play_store_link"
        const val IOS_APP_DOWNLOAD_LINK_IN_QUERY = "ios_app_download_link"
        const val PUBLISHER_EMAIL = "sticker_pack_publisher_email"
        const val PUBLISHER_WEBSITE = "sticker_pack_publisher_website"
        const val PRIVACY_POLICY_WEBSITE = "sticker_pack_privacy_policy_website"
        const val LICENSE_AGREEMENT_WEBSITE = "sticker_pack_license_agreement_website"
        const val IMAGE_DATA_VERSION = "image_data_version"
        const val AVOID_CACHE = "whatsapp_will_not_cache_stickers"
        const val ANIMATED_STICKER_PACK = "animated_sticker_pack"

        const val STICKER_FILE_NAME_IN_QUERY = "sticker_file_name"
        const val STICKER_FILE_EMOJI_IN_QUERY = "sticker_emoji"
        const val STICKER_FILE_ACCESSIBILITY_TEXT_IN_QUERY = "sticker_accessibility_text"
        const val STICKER_SOUND_FILE_NAME_IN_QUERY = "sticker_sound_file_name"

        const val METADATA = "metadata"
        const val STICKERS = "stickers"
        const val STICKERS_ASSET = "stickers_asset"

        private const val METADATA_CODE = 1
        private const val METADATA_CODE_FOR_SINGLE_PACK = 2
        private const val STICKERS_CODE = 3
        private const val STICKERS_ASSET_CODE = 4

        fun authority(context: Context): String = BuildConfig.CONTENT_PROVIDER_AUTHORITY

        fun metadataUri(context: Context): Uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority(context))
            .appendPath(METADATA)
            .build()
    }
}
