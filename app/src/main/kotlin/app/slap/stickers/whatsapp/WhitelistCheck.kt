package app.slap.stickers.whatsapp

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState

/**
 * Checks whether a sticker pack is currently added (whitelisted) in WhatsApp Consumer
 * or WhatsApp Business via WhatsApp's official whitelist check ContentProvider.
 */
object WhitelistCheck {
    const val CONSUMER_WHATSAPP_PACKAGE = "com.whatsapp"
    const val BUSINESS_WHATSAPP_PACKAGE = "com.whatsapp.w4b"

    private const val CONTENT_PROVIDER_SUFFIX = ".provider.sticker_whitelist_check"
    private const val QUERY_PATH = "is_whitelisted"
    private const val AUTHORITY_QUERY_PARAM = "authority"
    private const val IDENTIFIER_QUERY_PARAM = "identifier"
    private const val RESULT_COLUMN = "result"

    fun isWhatsAppInstalled(context: Context): Boolean {
        val pm = context.packageManager
        return isPackageInstalled(CONSUMER_WHATSAPP_PACKAGE, pm) ||
            isPackageInstalled(BUSINESS_WHATSAPP_PACKAGE, pm)
    }

    fun isWhitelisted(context: Context, packId: String): Boolean {
        return try {
            val pm = context.packageManager
            val consumerInstalled = isPackageInstalled(CONSUMER_WHATSAPP_PACKAGE, pm)
            val businessInstalled = isPackageInstalled(BUSINESS_WHATSAPP_PACKAGE, pm)
            if (!consumerInstalled && !businessInstalled) return false

            val consumerOk = !consumerInstalled ||
                isWhitelistedInPackage(context, packId, CONSUMER_WHATSAPP_PACKAGE)
            val businessOk = !businessInstalled ||
                isWhitelistedInPackage(context, packId, BUSINESS_WHATSAPP_PACKAGE)

            // Consider whitelisted if added to at least one installed WhatsApp client
            (consumerInstalled && consumerOk) || (businessInstalled && businessOk)
        } catch (_: Exception) {
            false
        }
    }

    fun resolveSyncState(context: Context, pack: StickerPack): WhatsAppSyncState {
        val whitelisted = isWhitelisted(context, pack.id)
        if (!whitelisted) return WhatsAppSyncState.NOT_ADDED
        return if (pack.syncedImageDataVersion != null && pack.syncedImageDataVersion == pack.imageDataVersion) {
            WhatsAppSyncState.SYNCED
        } else {
            WhatsAppSyncState.NEEDS_UPDATE
        }
    }

    private fun isWhitelistedInPackage(
        context: Context,
        packId: String,
        whatsappPackage: String
    ): Boolean {
        val authority = whatsappPackage + CONTENT_PROVIDER_SUFFIX
        val providerInfo = context.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
            ?: return false

        val queryUri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(providerInfo.authority)
            .appendPath(QUERY_PATH)
            .appendQueryParameter(AUTHORITY_QUERY_PARAM, StickerContentProvider.authority(context))
            .appendQueryParameter(IDENTIFIER_QUERY_PARAM, packId)
            .build()

        context.contentResolver.query(queryUri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(RESULT_COLUMN)
                if (index >= 0) {
                    return cursor.getInt(index) == 1
                }
            }
        }
        return false
    }

    fun isPackageInstalled(packageName: String, pm: PackageManager): Boolean {
        return try {
            pm.getApplicationInfo(packageName, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
