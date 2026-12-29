package app.slap.stickers.ui.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WebpHeaderParser
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.PackType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

enum class SharedMediaKind {
    STATIC_IMAGE,
    GIF,
    VIDEO,
    ANIMATED_WEBP
}

data class SharedMediaItem(
    val cachedFile: File,
    val kind: SharedMediaKind,
    val displayName: String? = null
)

data class SharedMediaSession(
    val items: List<SharedMediaItem>,
    val targetPackType: PackType,
    val truncatedFromCount: Int = 0,
    val skippedCount: Int = 0
)

/**
 * Parses and ingests incoming Android share intents (`ACTION_SEND` and `ACTION_SEND_MULTIPLE`).
 *
 * Immediately copies incoming `content://` URIs into `cacheDir/slap_work` on `Dispatchers.IO`
 * while temporary read grants are active, never calls `takePersistableUriPermission()`, and
 * rejects private `file://` exfiltration paths.
 */
object ShareIntentParser {

    private const val MAX_SHARED_ITEMS = WhatsAppConstraints.MAX_STICKERS_PER_PACK
    private const val MAX_SHARED_FILE_BYTES = 100L * 1024 * 1024 // 100 MB single shared clip safety cap
    private const val BUFFER_SIZE = 8192

    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "mov", "3gp", "m4v", "avi")

    fun isSupportedShareIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            return false
        }
        val mime = intent.type?.lowercase(Locale.US)
        if (mime != null &&
            !mime.startsWith("image/") &&
            !mime.startsWith("video/") &&
            mime != "*/*"
        ) {
            return false
        }
        return extractAllUris(intent).isNotEmpty()
    }

    fun extractUris(intent: Intent): List<Uri> {
        return extractAllUris(intent).take(MAX_SHARED_ITEMS)
    }

    fun resolveTargetPackType(items: List<SharedMediaItem>): PackType {
        if (items.size == 1) {
            return when (items.first().kind) {
                SharedMediaKind.VIDEO,
                SharedMediaKind.GIF,
                SharedMediaKind.ANIMATED_WEBP -> PackType.ANIMATED
                SharedMediaKind.STATIC_IMAGE -> PackType.STATIC
            }
        }
        return PackType.STATIC
    }

    suspend fun ingestIntentToCache(
        context: Context,
        intent: Intent
    ): SharedMediaSession? = withContext(Dispatchers.IO) {
        if (!isSupportedShareIntent(intent)) return@withContext null

        val allUris = extractAllUris(intent)
        if (allUris.isEmpty()) return@withContext null

        val cappedUris = allUris.take(MAX_SHARED_ITEMS)
        val truncatedFromCount = if (allUris.size > MAX_SHARED_ITEMS) allUris.size else 0
        val isMultiShare = cappedUris.size > 1
        val workDir = MediaEncoder.workDir(context)
        val intentMime = intent.type?.lowercase(Locale.US)

        val ingested = mutableListOf<SharedMediaItem>()
        var skippedCount = 0

        for (uri in cappedUris) {
            coroutineContext.ensureActive()
            if (!isSafeSharedUri(context, uri)) {
                skippedCount++
                continue
            }

            val displayName = resolveDisplayName(context, uri)
            val uriMime = resolveMimeType(context, uri) ?: intentMime
            val ext = resolveExtension(uriMime, displayName, uri)
            val nonce = UUID.randomUUID().toString().replace("-", "").take(6)
            val cachedFile = File(workDir, "share_${System.currentTimeMillis()}_$nonce.$ext")

            val copied = copyUriSafely(context, uri, cachedFile)
            if (!copied || !cachedFile.exists() || cachedFile.length() <= 0L) {
                cachedFile.delete()
                skippedCount++
                continue
            }

            val kind = classifyMedia(cachedFile, uriMime, ext)
            // Multi-item shares target static packs; skip raw video items gracefully
            if (isMultiShare && kind == SharedMediaKind.VIDEO) {
                cachedFile.delete()
                skippedCount++
                continue
            }

            ingested.add(
                SharedMediaItem(
                    cachedFile = cachedFile,
                    kind = kind,
                    displayName = displayName
                )
            )
        }

        if (ingested.isEmpty()) {
            return@withContext null
        }

        val targetPackType = resolveTargetPackType(ingested)
        SharedMediaSession(
            items = ingested,
            targetPackType = targetPackType,
            truncatedFromCount = truncatedFromCount,
            skippedCount = skippedCount
        )
    }

    private fun extractAllUris(intent: Intent): List<Uri> {
        val unique = LinkedHashSet<Uri>()

        when (intent.action) {
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let { unique.add(it) }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { uri -> unique.add(uri) }
                if (unique.isEmpty()) {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?.let { unique.add(it) }
                }
            }
        }

        val clipData = intent.clipData
        if (clipData != null) {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i)?.uri?.let { unique.add(it) }
            }
        }

        return unique.toList()
    }

    private fun isSafeSharedUri(context: Context, uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        return when (scheme) {
            "content" -> {
                val selfAuthority = "${context.packageName}.stickercontentprovider"
                !uri.authority.equals(selfAuthority, ignoreCase = true)
            }

            "file" -> {
                val path = uri.path ?: return false
                try {
                    val canonical = File(path).canonicalPath
                    val blockedRoots = buildList {
                        context.applicationInfo?.dataDir?.let { add(File(it).canonicalPath) }
                        context.filesDir?.let { add(it.canonicalPath) }
                        context.noBackupFilesDir?.let { add(it.canonicalPath) }
                        context.codeCacheDir?.let { add(it.canonicalPath) }
                    }
                    blockedRoots.none { root ->
                        canonical == root || canonical.startsWith(root + File.separator)
                    }
                } catch (_: Throwable) {
                    false
                }
            }

            else -> false
        }
    }

    private fun copyUriSafely(context: Context, uri: Uri, destFile: File): Boolean {
        return try {
            val stream = when (uri.scheme?.lowercase(Locale.US)) {
                "file" -> {
                    val f = uri.path?.let { File(it) }
                    if (f != null && f.exists() && f.isFile) FileInputStream(f) else null
                }

                else -> context.contentResolver.openInputStream(uri)
            } ?: return false

            var totalBytes = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            stream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_SHARED_FILE_BYTES) {
                            destFile.delete()
                            return false
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            totalBytes > 0L
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            destFile.delete()
            false
        }
    }

    private fun classifyMedia(file: File, mimeType: String?, ext: String): SharedMediaKind {
        val lowerMime = mimeType?.lowercase(Locale.US).orEmpty()
        val lowerExt = ext.lowercase(Locale.US)

        if (lowerMime.startsWith("video/") || lowerExt in VIDEO_EXTENSIONS) {
            return SharedMediaKind.VIDEO
        }
        if (lowerMime == "image/gif" || lowerExt == "gif" || WebpHeaderParser.isGifHeader(file)) {
            return SharedMediaKind.GIF
        }
        val webp = WebpHeaderParser.inspect(file)
        if (webp.isValidWebp && webp.isAnimated) {
            return SharedMediaKind.ANIMATED_WEBP
        }
        return SharedMediaKind.STATIC_IMAGE
    }

    private fun resolveMimeType(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.getType(uri)?.lowercase(Locale.US)
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            return uri.lastPathSegment?.takeIf { it.isNotBlank() }
        }
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveExtension(mimeType: String?, displayName: String?, uri: Uri): String {
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        when {
            mime.contains("gif") -> return "gif"
            mime.contains("webp") -> return "webp"
            mime.contains("mp4") -> return "mp4"
            mime.contains("webm") -> return "webm"
            mime.contains("quicktime") || mime.contains("mov") -> return "mov"
            mime.contains("3gpp") -> return "3gp"
            mime.contains("png") -> return "png"
            mime.contains("jpeg") || mime.contains("jpg") -> return "jpg"
            mime.startsWith("video/") -> return "mp4"
        }
        val candidateName = displayName ?: uri.lastPathSegment
        if (!candidateName.isNullOrBlank()) {
            val dot = candidateName.lastIndexOf('.')
            if (dot in 1 until candidateName.lastIndex) {
                val parsed = candidateName.substring(dot + 1)
                    .lowercase(Locale.US)
                    .filter { it.isLetterOrDigit() }
                    .take(6)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        return "jpg"
    }
}
