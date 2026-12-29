package app.slap.stickers.data

import android.content.Context
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.PackBackupManifest
import app.slap.stickers.model.StickerPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable `.zip` backup export/import manager for SLAP sticker packs.
 *
 * Archive format (flat):
 * - `pack_manifest.json` (`PackBackupManifest` v1, portable without drafts or sync version)
 * - `tray.png` (96x96 PNG <= 50 KB)
 * - `<sticker>.webp` (512x512 static/animated WebP)
 * - `<sticker>.opus` (optional mono Ogg Opus <= 256 KB)
 *
 * Enforces strict Zip-Slip path containment and Zip-Bomb streamed byte/entry limits.
 */
object PackBackupManager {
    const val MANIFEST_FILE_NAME = "pack_manifest.json"
    const val CURRENT_FORMAT_VERSION = 1
    const val MAX_ENTRIES = 100
    const val MAX_ENTRY_BYTES = 2L * 1024 * 1024 // 2 MB
    const val MAX_TOTAL_BYTES = 25L * 1024 * 1024 // 25 MB
    private const val BUFFER_SIZE = 8192

    fun suggestedBackupFileName(packName: String): String {
        val sanitized = packName.trim()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .ifEmpty { "slap_pack" }
            .take(32)
        return "$sanitized.zip"
    }

    /**
     * Writes a portable `.zip` archive of [pack] from [packDir] into [outputStream].
     * Excludes local `drafts/` and clears `syncedImageDataVersion` for clean sharing.
     */
    fun exportPackToStream(
        pack: StickerPack,
        packDir: File,
        outputStream: OutputStream
    ) {
        val portablePack = pack.copy(
            syncedImageDataVersion = null,
            stickers = pack.stickers.map { it.copy(staticDraft = null) }
        )
        val manifest = PackBackupManifest(
            formatVersion = CURRENT_FORMAT_VERSION,
            exportedAtEpochMs = System.currentTimeMillis(),
            pack = portablePack
        )
        val manifestJson = StickerPackRepository.json.encodeToString(
            PackBackupManifest.serializer(),
            manifest
        )

        val writtenEntries = HashSet<String>()
        ZipOutputStream(outputStream).use { zos ->
            zos.putNextEntry(ZipEntry(MANIFEST_FILE_NAME))
            zos.write(manifestJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            writtenEntries.add(MANIFEST_FILE_NAME)

            writeAssetIfPresent(zos, packDir, portablePack.trayImageFile, writtenEntries)

            for (sticker in portablePack.stickers) {
                writeAssetIfPresent(zos, packDir, sticker.imageFileName, writtenEntries)
                sticker.soundFileName?.let { soundName ->
                    writeAssetIfPresent(zos, packDir, soundName, writtenEntries)
                }
            }
            zos.finish()
        }
    }

    private fun writeAssetIfPresent(
        zos: ZipOutputStream,
        packDir: File,
        fileName: String,
        writtenEntries: MutableSet<String>
    ) {
        if (!WhatsAppConstraints.isValidAssetFileName(fileName)) return
        if (!writtenEntries.add(fileName)) return
        val file = File(packDir, fileName)
        if (!file.exists() || !file.isFile) return
        val canonicalDir = packDir.canonicalPath
        val canonicalFile = file.canonicalPath
        if (!canonicalFile.startsWith(canonicalDir + File.separator)) return

        zos.putNextEntry(ZipEntry(fileName))
        val buffer = ByteArray(BUFFER_SIZE)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                zos.write(buffer, 0, read)
            }
        }
        zos.closeEntry()
    }

    /**
     * Safely extracts and validates a `.zip` backup stream into [stagingDir] without mutating
     * repository state. Enforces Zip-Slip containment, Zip-Bomb byte/entry limits, and WhatsApp
     * sticker/sound constraints. Pure IO — directly unit-testable.
     */
    fun extractAndValidateToStaging(
        inputStream: InputStream,
        stagingDir: File
    ): StickerPack {
        stagingDir.mkdirs()
        val stagingCanonical = stagingDir.canonicalPath
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(BUFFER_SIZE)

        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRIES) {
                    throw IllegalArgumentException("Backup archive has too many entries (max $MAX_ENTRIES).")
                }

                val entryName = entry.name
                if (entryName.isBlank() ||
                    entryName.contains("..") ||
                    entryName.startsWith("/") ||
                    entryName.startsWith("\\") ||
                    entryName.contains("\\")
                ) {
                    throw SecurityException("Unsafe zip entry path: $entryName")
                }

                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }

                if (entryName.contains("/")) {
                    throw SecurityException("Nested paths are not allowed in pack backup: $entryName")
                }

                val outFile = File(stagingDir, entryName)
                val outCanonical = outFile.canonicalPath
                if (!outCanonical.startsWith(stagingCanonical + File.separator)) {
                    throw SecurityException("Zip entry escapes staging directory: $entryName")
                }

                var entryBytes = 0L
                FileOutputStream(outFile).use { fos ->
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        entryBytes += read
                        totalBytes += read
                        if (entryBytes > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                            throw IllegalArgumentException("Backup archive exceeds safe size limit.")
                        }
                        fos.write(buffer, 0, read)
                    }
                }
                zis.closeEntry()
            }
        }

        val manifestFile = File(stagingDir, MANIFEST_FILE_NAME)
        if (!manifestFile.exists() || !manifestFile.isFile) {
            throw IllegalArgumentException("Invalid backup archive: missing $MANIFEST_FILE_NAME.")
        }

        val manifest = try {
            StickerPackRepository.json.decodeFromString(
                PackBackupManifest.serializer(),
                manifestFile.readText(Charsets.UTF_8)
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            throw IllegalArgumentException("Invalid backup manifest: ${t.localizedMessage ?: "malformed JSON"}", t)
        }

        if (manifest.formatVersion < 1) {
            throw IllegalArgumentException("Unsupported backup format version: ${manifest.formatVersion}")
        }

        val rawPack = manifest.pack
        if (rawPack.stickers.size > WhatsAppConstraints.MAX_STICKERS_PER_PACK) {
            throw IllegalArgumentException(
                "Pack exceeds WhatsApp maximum of ${WhatsAppConstraints.MAX_STICKERS_PER_PACK} stickers."
            )
        }

        val validatedStickers = rawPack.stickers.mapIndexed { index, sticker ->
            if (!WhatsAppConstraints.isValidAssetFileName(sticker.imageFileName)) {
                throw IllegalArgumentException("Sticker #${index + 1} has an invalid image filename.")
            }
            val imgFile = File(stagingDir, sticker.imageFileName)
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
                val sndFile = File(stagingDir, candidateSound)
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

        return rawPack.copy(
            name = rawPack.name.trim().ifEmpty { "Imported Pack" },
            publisher = rawPack.publisher.trim().ifEmpty { "SLAP Studio" },
            trayImageFile = trayName,
            imageDataVersion = 1,
            syncedImageDataVersion = null,
            stickers = validatedStickers
        )
    }

    /**
     * Imports a `.zip` pack backup stream into [repository], minting a fresh `packId` with
     * `imageDataVersion = 1` and cleaning up the isolated staging directory in `finally`.
     */
    suspend fun importPackFromStream(
        context: Context,
        repository: StickerPackRepository,
        inputStream: InputStream
    ): StickerPack {
        val stagingDir = File(MediaEncoder.workDir(context), "import_${UUID.randomUUID()}")
        return try {
            val validatedPack = withContext(Dispatchers.IO) {
                extractAndValidateToStaging(inputStream, stagingDir)
            }
            repository.importValidatedPack(validatedPack, stagingDir)
        } finally {
            try {
                stagingDir.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
    }
}
