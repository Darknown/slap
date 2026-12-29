package app.slap.stickers.data

import android.content.Context
import android.graphics.Bitmap
import app.slap.stickers.media.BitmapDecodeUtils
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WebpHeaderParser
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.PackBackupManifest
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

enum class ExternalPackFormat {
    SLAP_BACKUP,
    WASTICKERS,
    STICKIFY_JSON
}

data class ExternalImportProgress(
    val stage: String,
    val completed: Int,
    val total: Int
)

data class ExternalImportResult(
    val pack: StickerPack,
    val format: ExternalPackFormat,
    val truncatedCount: Int = 0,
    val skippedCount: Int = 0
)

/**
 * Resilient multi-format ZIP pack importer supporting:
 * 1. SLAP native `.zip` backups (`pack_manifest.json` with `.opus` sounds & `audioFx`)
 * 2. `.stickify` / WhatsApp JSON-manifest ZIP packs (`contents.json`, `manifest.json`, `pack.json`, `metadata.json`, `info.json`)
 * 3. Standard `.wastickers` archives (`title.txt`, `author.txt`, tray icon, `.webp`/`.png`/`.jpg`/`.gif`)
 *
 * Enforces ZIP magic checks, strict `canonicalPath` Zip-Slip rejection, streamed Zip-Bomb limits,
 * WhatsApp sticker homogeneity & size limits, 30-sticker cap, and 96x96 PNG tray normalization.
 */
object ExternalPackImporter {
    const val MAX_ENTRIES = 200
    const val MAX_ENTRY_BYTES = 10L * 1024 * 1024 // 10 MB
    const val MAX_TOTAL_BYTES = 50L * 1024 * 1024 // 50 MB

    private const val BUFFER_SIZE = 8192
    private val JSON_MANIFEST_NAMES = listOf(
        "contents.json",
        "manifest.json",
        "pack.json",
        "metadata.json",
        "info.json"
    )
    private val IMAGE_EXTENSIONS = setOf("webp", "png", "jpg", "jpeg", "gif")
    private val TRAY_EXTENSIONS = setOf("png", "webp", "jpg", "jpeg")

    private data class CandidateSticker(
        val file: File,
        val emojis: List<String> = emptyList(),
        val accessibilityText: String? = null
    )

    private data class ParsedArchivePlan(
        val format: ExternalPackFormat,
        val name: String,
        val publisher: String,
        val explicitAnimated: Boolean?,
        val trayFile: File?,
        val candidates: List<CandidateSticker>
    )

    suspend fun importFromStream(
        context: Context,
        repository: StickerPackRepository,
        inputStream: InputStream,
        fallbackPackName: String? = null,
        onProgress: (ExternalImportProgress) -> Unit = {},
        staticEncoder: suspend (Bitmap, File) -> Long = MediaEncoder::encodeStaticStickerWebp,
        animatedGifEncoder: suspend (File, File) -> File = { src, dst ->
            MediaEncoder.encodeAnimatedStickerWebp(
                inputFile = src,
                outputFile = dst,
                startMs = 0L,
                endMs = WhatsAppConstraints.DEFAULT_ANIMATED_WINDOW_MS,
                firstFrameMs = 0L,
                squareCrop = true,
                cornerRadiusPx = 0,
                isGifInput = true
            ).outputFile
        }
    ): ExternalImportResult {
        val stagingRoot = File(MediaEncoder.workDir(context), "ext_import_${UUID.randomUUID()}")
        val rawDir = File(stagingRoot, "raw")
        val normalizedDir = File(stagingRoot, "normalized")

        return try {
            onProgress(ExternalImportProgress("Extracting archive...", 0, 1))
            val extractedCount = withContext(Dispatchers.IO) {
                extractArchiveSafely(inputStream, rawDir)
            }
            if (extractedCount == 0) {
                throw IllegalArgumentException("Archive is empty or contains no files.")
            }

            coroutineContext.ensureActive()
            val contentRoot = unwrapSingleTopDirectory(rawDir)
            val cleanFallbackName = sanitizeFallbackPackName(fallbackPackName)

            // Priority 1: Native SLAP backup (`pack_manifest.json`)
            val slapManifestFile = findChildCaseInsensitive(contentRoot, PackBackupManager.MANIFEST_FILE_NAME)
            if (slapManifestFile != null && slapManifestFile.isFile) {
                onProgress(ExternalImportProgress("Importing SLAP backup...", 1, 1))
                val (validatedPack, truncated) = withContext(Dispatchers.IO) {
                    parseSlapBackup(contentRoot, slapManifestFile)
                }
                val imported = repository.importValidatedPack(validatedPack, contentRoot)
                return ExternalImportResult(
                    pack = imported,
                    format = ExternalPackFormat.SLAP_BACKUP,
                    truncatedCount = truncated,
                    skippedCount = 0
                )
            }

            // Priority 2: `.stickify` / JSON-manifest ZIP; Priority 3: Standard `.wastickers`
            val plan = withContext(Dispatchers.IO) {
                val jsonManifest = JSON_MANIFEST_NAMES.firstNotNullOfOrNull { name ->
                    findChildCaseInsensitive(contentRoot, name)?.takeIf { it.isFile }
                }
                if (jsonManifest != null) {
                    parseJsonManifestArchive(contentRoot, jsonManifest, cleanFallbackName)
                } else {
                    parseWastickersArchive(contentRoot, cleanFallbackName)
                }
            }

            if (plan.candidates.isEmpty()) {
                throw IllegalArgumentException("No sticker images found in this archive.")
            }

            val resolvedType = resolvePackType(plan)
            val cappedCandidates = plan.candidates.take(WhatsAppConstraints.MAX_STICKERS_PER_PACK)
            val truncatedCount = (plan.candidates.size - cappedCandidates.size).coerceAtLeast(0)

            normalizedDir.mkdirs()
            val validatedStickers = mutableListOf<StickerItem>()
            var skippedCount = 0

            for ((index, candidate) in cappedCandidates.withIndex()) {
                coroutineContext.ensureActive()
                onProgress(
                    ExternalImportProgress(
                        stage = "Importing stickers...",
                        completed = index + 1,
                        total = cappedCandidates.size
                    )
                )

                val stickerId = "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
                val outFileName = "${stickerId}.webp"
                val outFile = File(normalizedDir, outFileName)

                val produced = processCandidateSticker(
                    candidateFile = candidate.file,
                    outFile = outFile,
                    packType = resolvedType,
                    staticEncoder = staticEncoder,
                    animatedGifEncoder = animatedGifEncoder
                )

                if (!produced || !outFile.exists() || outFile.length() <= 0L) {
                    outFile.delete()
                    skippedCount++
                    continue
                }

                val emojis = candidate.emojis
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(3)
                    .ifEmpty { listOf("\uD83D\uDD25") }

                validatedStickers.add(
                    StickerItem(
                        id = stickerId,
                        imageFileName = outFileName,
                        emojis = emojis,
                        accessibilityText = candidate.accessibilityText?.trim()?.ifBlank { null } ?: "SLAP sticker",
                        soundFileName = null,
                        soundDurationMs = 0L,
                        fileSizeBytes = outFile.length(),
                        soundSizeBytes = 0L,
                        staticDraft = null,
                        audioFx = AudioFxPreset.NORMAL
                    )
                )
            }

            if (validatedStickers.isEmpty()) {
                throw IllegalArgumentException(
                    if (resolvedType == PackType.ANIMATED) {
                        "No valid WhatsApp animated stickers could be imported from this archive."
                    } else {
                        "No valid sticker images could be imported from this archive."
                    }
                )
            }

            // Prepare optional tray icon normalized to strict 96x96 <= 50 KB PNG
            withContext(Dispatchers.IO) {
                prepareNormalizedTrayIcon(plan.trayFile, File(normalizedDir, StickerPackRepository.DEFAULT_TRAY_FILE))
            }

            val validatedPack = StickerPack(
                id = "staged",
                name = plan.name.trim().ifEmpty { cleanFallbackName ?: "Imported Pack" }.take(40),
                publisher = plan.publisher.trim().ifEmpty { "SLAP Studio" }.take(40),
                type = resolvedType,
                trayImageFile = StickerPackRepository.DEFAULT_TRAY_FILE,
                imageDataVersion = 1,
                syncedImageDataVersion = null,
                stickers = validatedStickers
            )

            onProgress(ExternalImportProgress("Saving pack...", cappedCandidates.size, cappedCandidates.size))
            val importedPack = repository.importValidatedPack(validatedPack, normalizedDir)
            ExternalImportResult(
                pack = importedPack,
                format = plan.format,
                truncatedCount = truncatedCount,
                skippedCount = skippedCount
            )
        } finally {
            try {
                stagingRoot.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun extractArchiveSafely(
        inputStream: InputStream,
        destDir: File
    ): Int {
        destDir.mkdirs()
        val destCanonical = destDir.canonicalPath

        val buffered = BufferedInputStream(inputStream, BUFFER_SIZE)
        buffered.mark(4)
        val magic = ByteArray(4)
        val magicRead = readFully(buffered, magic)
        if (magicRead < 4 || !isZipMagic(magic)) {
            throw IllegalArgumentException("File is not a valid ZIP, .wastickers, or .stickify archive.")
        }
        buffered.reset()

        var entryCount = 0
        var extractedFiles = 0
        var totalBytes = 0L
        val buffer = ByteArray(BUFFER_SIZE)

        try {
            ZipInputStream(buffered).use { zis ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zis.nextEntry ?: break
                    val rawName = entry.name

                    if (rawName.isBlank() ||
                        rawName.contains("..") ||
                        rawName.startsWith("/") ||
                        rawName.startsWith("\\") ||
                        rawName.contains("\\")
                    ) {
                        throw SecurityException("Unsafe zip entry path: $rawName")
                    }

                    if (isIgnoredArchiveEntry(rawName)) {
                        zis.closeEntry()
                        continue
                    }

                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        throw IllegalArgumentException("Archive has too many entries (max $MAX_ENTRIES).")
                    }

                    val outFile = File(destDir, rawName)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith(destCanonical + File.separator)) {
                        throw SecurityException("Zip entry escapes staging directory: $rawName")
                    }

                    if (entry.isDirectory) {
                        outFile.mkdirs()
                        zis.closeEntry()
                        continue
                    }

                    outFile.parentFile?.mkdirs()
                    var entryBytes = 0L
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            entryBytes += read
                            totalBytes += read
                            if (entryBytes > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                throw IllegalArgumentException("Archive exceeds safe size limit.")
                            }
                            fos.write(buffer, 0, read)
                        }
                    }
                    extractedFiles++
                    zis.closeEntry()
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (t is SecurityException || t is IllegalArgumentException) throw t
            if (t is ZipException || t is EOFException) {
                throw IllegalArgumentException("Corrupted or truncated sticker pack archive.", t)
            }
            throw IllegalArgumentException(t.localizedMessage ?: "Failed to read sticker pack archive.", t)
        }

        return extractedFiles
    }

    private fun readFully(input: InputStream, target: ByteArray): Int {
        var total = 0
        while (total < target.size) {
            val r = input.read(target, total, target.size - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    private fun isZipMagic(magic: ByteArray): Boolean {
        if (magic.size < 4) return false
        if (magic[0] != 0x50.toByte() || magic[1] != 0x4B.toByte()) return false
        val b2 = magic[2].toInt() and 0xFF
        val b3 = magic[3].toInt() and 0xFF
        return (b2 == 0x03 && b3 == 0x04) ||
            (b2 == 0x05 && b3 == 0x06) ||
            (b2 == 0x07 && b3 == 0x08)
    }

    private fun isIgnoredArchiveEntry(entryName: String): Boolean {
        val segments = entryName.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return true
        if (segments.first().equals("__MACOSX", ignoreCase = true)) return true
        return segments.any { seg ->
            seg.startsWith("._") || seg.equals(".DS_Store", ignoreCase = true) || seg.equals("Thumbs.db", ignoreCase = true)
        }
    }

    private fun unwrapSingleTopDirectory(root: File): File {
        var current = root
        repeat(3) {
            val children = current.listFiles()?.filterNot { it.name.startsWith(".") }.orEmpty()
            if (children.size == 1 && children.first().isDirectory) {
                current = children.first()
            } else {
                return current
            }
        }
        return current
    }

    private fun parseSlapBackup(
        contentRoot: File,
        manifestFile: File
    ): Pair<StickerPack, Int> {
        val manifest = try {
            StickerPackRepository.json.decodeFromString(
                PackBackupManifest.serializer(),
                manifestFile.readText(Charsets.UTF_8)
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            throw IllegalArgumentException("Invalid SLAP backup manifest: ${t.localizedMessage ?: "malformed JSON"}", t)
        }

        if (manifest.formatVersion < 1) {
            throw IllegalArgumentException("Unsupported backup format version: ${manifest.formatVersion}")
        }

        val rawPack = manifest.pack
        val cappedStickers = rawPack.stickers.take(WhatsAppConstraints.MAX_STICKERS_PER_PACK)
        val truncatedCount = (rawPack.stickers.size - cappedStickers.size).coerceAtLeast(0)

        val validatedStickers = cappedStickers.mapIndexed { index, sticker ->
            if (!WhatsAppConstraints.isValidAssetFileName(sticker.imageFileName)) {
                throw IllegalArgumentException("Sticker #${index + 1} has an invalid image filename.")
            }
            val imgFile = File(contentRoot, sticker.imageFileName)
            if (!imgFile.exists() || !imgFile.isFile) {
                throw IllegalArgumentException("Sticker #${index + 1} image file is missing from backup.")
            }
            val imgSize = imgFile.length()
            val imgValid = if (rawPack.isAnimated) {
                WhatsAppConstraints.isValidAnimatedStickerSize(imgSize)
            } else {
                WhatsAppConstraints.isValidStaticStickerSize(imgSize)
            }
            if (!imgValid) {
                throw IllegalArgumentException("Sticker #${index + 1} exceeds WhatsApp size limits or is empty.")
            }

            var resolvedSoundName: String? = null
            var resolvedSoundSize = 0L
            var resolvedSoundDur = 0L
            var resolvedAudioFx = AudioFxPreset.NORMAL

            val candidateSound = sticker.soundFileName
            if (!candidateSound.isNullOrBlank() && WhatsAppConstraints.isValidSoundFileName(candidateSound)) {
                val sndFile = File(contentRoot, candidateSound)
                if (sndFile.exists() && sndFile.isFile && WhatsAppConstraints.isValidSoundSize(sndFile.length())) {
                    resolvedSoundName = candidateSound
                    resolvedSoundSize = sndFile.length()
                    resolvedSoundDur = sticker.soundDurationMs.coerceIn(0L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
                    resolvedAudioFx = sticker.audioFx
                }
            }

            val sanitizedEmojis = sticker.emojis
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(3)
                .ifEmpty { listOf("\uD83D\uDD25") }

            sticker.copy(
                emojis = sanitizedEmojis,
                accessibilityText = sticker.accessibilityText.ifBlank { "SLAP sticker" },
                soundFileName = resolvedSoundName,
                soundDurationMs = resolvedSoundDur,
                fileSizeBytes = imgSize,
                soundSizeBytes = resolvedSoundSize,
                staticDraft = null,
                audioFx = resolvedAudioFx
            )
        }

        val trayName = rawPack.trayImageFile.takeIf { WhatsAppConstraints.isValidAssetFileName(it) }
            ?: StickerPackRepository.DEFAULT_TRAY_FILE

        val validated = rawPack.copy(
            name = rawPack.name.trim().ifEmpty { "Imported Pack" },
            publisher = rawPack.publisher.trim().ifEmpty { "SLAP Studio" },
            trayImageFile = trayName,
            imageDataVersion = 1,
            syncedImageDataVersion = null,
            stickers = validatedStickers
        )
        return validated to truncatedCount
    }

    private fun parseJsonManifestArchive(
        contentRoot: File,
        manifestFile: File,
        fallbackPackName: String?
    ): ParsedArchivePlan {
        val rootElement = try {
            StickerPackRepository.json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            throw IllegalArgumentException("Invalid JSON pack manifest: ${t.localizedMessage ?: "malformed JSON"}", t)
        }

        val rootObj = rootElement as? JsonObject
            ?: throw IllegalArgumentException("Unsupported JSON manifest structure.")

        val packsArray = rootObj.getCaseInsensitive("sticker_packs") as? JsonArray
            ?: rootObj.getCaseInsensitive("packs") as? JsonArray
        val packObj = (packsArray?.firstOrNull() as? JsonObject) ?: rootObj

        val titleFromTxt = readFirstNonEmptyLine(findChildCaseInsensitive(contentRoot, "title.txt"))
        val authorFromTxt = readFirstNonEmptyLine(findChildCaseInsensitive(contentRoot, "author.txt"))

        val name = packObj.stringAlias("name", "title", "pack_name", "packName")
            ?: titleFromTxt
            ?: fallbackPackName
            ?: "Imported Pack"
        val publisher = packObj.stringAlias("publisher", "author", "creator", "publisher_name")
            ?: authorFromTxt
            ?: "SLAP Studio"
        val explicitAnimated = packObj.booleanAlias(
            "animated_sticker_pack",
            "is_animated",
            "animated",
            "isAnimated"
        )

        val allFiles = collectAllFiles(contentRoot)
        val trayRef = packObj.stringAlias("tray_image_file", "tray_icon", "tray", "icon", "trayImageFile")
        val trayFile = trayRef?.let { resolveRelativeOrBasename(contentRoot, allFiles, it) }
            ?: detectTrayCandidate(allFiles)

        val candidates = mutableListOf<CandidateSticker>()
        val seenCanonical = HashSet<String>()
        trayFile?.let { seenCanonical.add(it.canonicalPath) }

        val stickersEl = packObj.getCaseInsensitive("stickers")
            ?: packObj.getCaseInsensitive("sticker_list")
            ?: packObj.getCaseInsensitive("items")

        if (stickersEl is JsonArray) {
            for (el in stickersEl) {
                when (el) {
                    is JsonObject -> {
                        val fileRef = el.stringAlias(
                            "image_file",
                            "image_file_name",
                            "imageFileName",
                            "file",
                            "filename",
                            "path"
                        ) ?: continue
                        val resolved = resolveRelativeOrBasename(contentRoot, allFiles, fileRef) ?: continue
                        if (!resolved.isFile || !isSupportedImageFile(resolved)) continue
                        if (!seenCanonical.add(resolved.canonicalPath)) continue
                        val emojis = extractEmojis(el.getCaseInsensitive("emojis"))
                        val accessibility = el.stringAlias("accessibility_text", "accessibilityText", "description")
                        candidates.add(CandidateSticker(resolved, emojis, accessibility))
                    }

                    is JsonPrimitive -> {
                        val fileRef = el.contentOrNull?.trim().orEmpty()
                        if (fileRef.isEmpty()) continue
                        val resolved = resolveRelativeOrBasename(contentRoot, allFiles, fileRef) ?: continue
                        if (!resolved.isFile || !isSupportedImageFile(resolved)) continue
                        if (!seenCanonical.add(resolved.canonicalPath)) continue
                        candidates.add(CandidateSticker(resolved))
                    }

                    else -> Unit
                }
            }
        }

        // Fallback: if manifest only contained metadata (no sticker list), discover image files automatically
        if (candidates.isEmpty()) {
            val discovered = allFiles
                .filter { isSupportedImageFile(it) && seenCanonical.add(it.canonicalPath) }
                .sortedWith(NATURAL_FILE_COMPARATOR)
            discovered.forEach { candidates.add(CandidateSticker(it)) }
        }

        return ParsedArchivePlan(
            format = ExternalPackFormat.STICKIFY_JSON,
            name = name,
            publisher = publisher,
            explicitAnimated = explicitAnimated,
            trayFile = trayFile,
            candidates = candidates
        )
    }

    private fun parseWastickersArchive(
        contentRoot: File,
        fallbackPackName: String?
    ): ParsedArchivePlan {
        val name = readFirstNonEmptyLine(findChildCaseInsensitive(contentRoot, "title.txt"))
            ?: fallbackPackName
            ?: "Imported Pack"
        val publisher = readFirstNonEmptyLine(findChildCaseInsensitive(contentRoot, "author.txt"))
            ?: "SLAP Studio"

        val allFiles = collectAllFiles(contentRoot)
        val trayFile = detectTrayCandidate(allFiles)
        val trayCanonical = trayFile?.canonicalPath

        val candidates = allFiles
            .filter { file ->
                isSupportedImageFile(file) && file.canonicalPath != trayCanonical
            }
            .sortedWith(NATURAL_FILE_COMPARATOR)
            .map { CandidateSticker(it) }

        return ParsedArchivePlan(
            format = ExternalPackFormat.WASTICKERS,
            name = name,
            publisher = publisher,
            explicitAnimated = null,
            trayFile = trayFile,
            candidates = candidates
        )
    }

    private fun resolvePackType(plan: ParsedArchivePlan): PackType {
        if (plan.explicitAnimated == true) return PackType.ANIMATED
        if (plan.explicitAnimated == false) return PackType.STATIC

        var animatedCount = 0
        var staticCount = 0
        for (candidate in plan.candidates.take(WhatsAppConstraints.MAX_STICKERS_PER_PACK)) {
            val f = candidate.file
            val isGif = WebpHeaderParser.isGifHeader(f) || f.extension.equals("gif", ignoreCase = true)
            val webp = WebpHeaderParser.inspect(f)
            if (isGif || (webp.isValidWebp && webp.isAnimated)) {
                animatedCount++
            } else {
                staticCount++
            }
        }
        return if (animatedCount > 0 && animatedCount >= staticCount) {
            PackType.ANIMATED
        } else {
            PackType.STATIC
        }
    }

    private suspend fun processCandidateSticker(
        candidateFile: File,
        outFile: File,
        packType: PackType,
        staticEncoder: suspend (Bitmap, File) -> Long,
        animatedGifEncoder: suspend (File, File) -> File
    ): Boolean {
        return try {
            val webpInfo = WebpHeaderParser.inspect(candidateFile)
            val isGif = WebpHeaderParser.isGifHeader(candidateFile) ||
                candidateFile.extension.equals("gif", ignoreCase = true)

            if (packType == PackType.STATIC) {
                val isCompliantStaticWebp = webpInfo.isValidWebp &&
                    !webpInfo.isAnimated &&
                    webpInfo.width == WhatsAppConstraints.STICKER_DIMENSION_PX &&
                    webpInfo.height == WhatsAppConstraints.STICKER_DIMENSION_PX &&
                    WhatsAppConstraints.isValidStaticStickerSize(candidateFile.length())

                if (isCompliantStaticWebp) {
                    withContext(Dispatchers.IO) {
                        candidateFile.copyTo(outFile, overwrite = true)
                    }
                    true
                } else {
                    val bitmap = withContext(Dispatchers.IO) {
                        BitmapDecodeUtils.decodeSampledOrientedBitmap(candidateFile, maxDim = 1024)
                    } ?: return false
                    try {
                        val size = staticEncoder(bitmap, outFile)
                        outFile.exists() && WhatsAppConstraints.isValidStaticStickerSize(size) &&
                            WhatsAppConstraints.isValidStaticStickerSize(outFile.length())
                    } finally {
                        bitmap.recycle()
                    }
                }
            } else {
                // ANIMATED pack: strict WhatsApp homogeneity (animated WebP 512x512 <= 500 KB or GIF re-encode)
                val isCompliantAnimatedWebp = webpInfo.isValidWebp &&
                    webpInfo.isAnimated &&
                    webpInfo.width == WhatsAppConstraints.STICKER_DIMENSION_PX &&
                    webpInfo.height == WhatsAppConstraints.STICKER_DIMENSION_PX &&
                    WhatsAppConstraints.isValidAnimatedStickerSize(candidateFile.length())

                when {
                    isCompliantAnimatedWebp -> {
                        withContext(Dispatchers.IO) {
                            candidateFile.copyTo(outFile, overwrite = true)
                        }
                        true
                    }

                    isGif -> {
                        val encoded = animatedGifEncoder(candidateFile, outFile)
                        if (encoded.canonicalPath != outFile.canonicalPath && encoded.exists()) {
                            withContext(Dispatchers.IO) {
                                encoded.copyTo(outFile, overwrite = true)
                            }
                        }
                        outFile.exists() && WhatsAppConstraints.isValidAnimatedStickerSize(outFile.length())
                    }

                    else -> {
                        // Non-compliant animated WebP (cannot decode without WebPAnimDecoder) or stray static file
                        false
                    }
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            false
        }
    }

    private fun prepareNormalizedTrayIcon(trayFile: File?, destTrayPng: File) {
        if (trayFile == null || !trayFile.exists() || !trayFile.isFile) return
        try {
            val bitmap = BitmapDecodeUtils.decodeSampledOrientedBitmap(trayFile, maxDim = 256)
            if (bitmap != null) {
                try {
                    StickerPackRepository.writeTrayIconBitmap(destTrayPng, bitmap)
                } finally {
                    bitmap.recycle()
                }
            } else if (trayFile.extension.equals("png", ignoreCase = true) &&
                WhatsAppConstraints.isValidTrayIconSize(trayFile.length())
            ) {
                trayFile.copyTo(destTrayPng, overwrite = true)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            // Fall through cleanly: importValidatedPack will auto-generate a 96x96 PNG tray
        }
    }

    private fun collectAllFiles(root: File): List<File> {
        val result = mutableListOf<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > 4) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.name.startsWith(".") || child.name.equals("__MACOSX", ignoreCase = true)) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile) {
                    result.add(child)
                }
            }
        }
        walk(root, 0)
        return result
    }

    private fun detectTrayCandidate(files: List<File>): File? {
        val imageFiles = files.filter { it.extension.lowercase(Locale.US) in TRAY_EXTENSIONS }
        imageFiles.firstOrNull { file ->
            val base = file.nameWithoutExtension.lowercase(Locale.US)
            base == "tray" || base == "tray_icon" || base == "icon"
        }?.let { return it }

        return imageFiles.firstOrNull { file ->
            file.nameWithoutExtension.lowercase(Locale.US).contains("tray")
        }
    }

    private fun resolveRelativeOrBasename(
        contentRoot: File,
        allFiles: List<File>,
        rawRef: String
    ): File? {
        val cleaned = rawRef.trim().replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty() || cleaned.contains("..")) return null
        val rootCanonical = contentRoot.canonicalPath
        val direct = File(contentRoot, cleaned)
        if (direct.exists() && direct.isFile && direct.canonicalPath.startsWith(rootCanonical + File.separator)) {
            return direct
        }
        val baseName = cleaned.substringAfterLast('/')
        return allFiles.firstOrNull { it.name.equals(baseName, ignoreCase = true) }
    }

    private fun findChildCaseInsensitive(dir: File, targetName: String): File? {
        return dir.listFiles()?.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
    }

    private fun readFirstNonEmptyLine(file: File?): String? {
        if (file == null || !file.exists() || !file.isFile || file.length() > 64 * 1024L) return null
        return try {
            file.readText(Charsets.UTF_8)
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isSupportedImageFile(file: File): Boolean {
        val ext = file.extension.lowercase(Locale.US)
        if (ext in IMAGE_EXTENSIONS) return true
        return WebpHeaderParser.inspect(file).isValidWebp || WebpHeaderParser.isGifHeader(file)
    }

    private fun sanitizeFallbackPackName(rawName: String?): String? {
        if (rawName.isNullOrBlank()) return null
        var cleaned = rawName.trim().substringAfterLast('/').substringAfterLast('\\')
        val suffixes = listOf(".wastickers", ".stickify", ".zip")
        for (suffix in suffixes) {
            if (cleaned.lowercase(Locale.US).endsWith(suffix)) {
                cleaned = cleaned.dropLast(suffix.length)
                break
            }
        }
        cleaned = cleaned.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        return cleaned.take(40).ifEmpty { null }
    }

    private fun JsonObject.getCaseInsensitive(key: String): JsonElement? {
        this[key]?.let { return it }
        return entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
    }

    private fun JsonObject.stringAlias(vararg keys: String): String? {
        for (key in keys) {
            val primitive = getCaseInsensitive(key) as? JsonPrimitive ?: continue
            val value = primitive.contentOrNull?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return null
    }

    private fun JsonObject.booleanAlias(vararg keys: String): Boolean? {
        for (key in keys) {
            val primitive = getCaseInsensitive(key) as? JsonPrimitive ?: continue
            primitive.booleanOrNull?.let { return it }
            primitive.intOrNull?.let { return it != 0 }
            when (primitive.contentOrNull?.trim()?.lowercase(Locale.US)) {
                "true", "1", "yes" -> return true
                "false", "0", "no" -> return false
            }
        }
        return null
    }

    private fun extractEmojis(element: JsonElement?): List<String> {
        return when (element) {
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }
                .take(3)
            is JsonPrimitive -> element.contentOrNull
                ?.split(',', ' ')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.take(3)
                .orEmpty()
            else -> emptyList()
        }
    }

    private val NATURAL_FILE_COMPARATOR = Comparator<File> { a, b ->
        compareNaturalStrings(a.name.lowercase(Locale.US), b.name.lowercase(Locale.US))
    }

    private fun compareNaturalStrings(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                var endA = ia
                while (endA < a.length && a[endA].isDigit()) endA++
                var endB = ib
                while (endB < b.length && b[endB].isDigit()) endB++
                val numA = a.substring(ia, endA).trimStart('0').ifEmpty { "0" }
                val numB = b.substring(ib, endB).trimStart('0').ifEmpty { "0" }
                val cmp = if (numA.length != numB.length) numA.length.compareTo(numB.length) else numA.compareTo(numB)
                if (cmp != 0) return cmp
                ia = endA
                ib = endB
            } else {
                if (ca != cb) return ca.compareTo(cb)
                ia++
                ib++
            }
        }
        return a.length.compareTo(b.length)
    }
}
