package app.slap.stickers.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PacksIndex
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import app.slap.stickers.whatsapp.StickerContentProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class StickerPackRepository(private val appContext: Context) {

    private val mutex = Mutex()
    private val _packs = MutableStateFlow<List<StickerPack>>(emptyList())
    val packs: StateFlow<List<StickerPack>> = _packs.asStateFlow()

    val packsRootDir: File
        get() = File(appContext.filesDir, PACKS_DIR_NAME).apply { mkdirs() }

    private val indexFile: File
        get() = File(packsRootDir, INDEX_FILE_NAME)

    init {
        _packs.value = readPacksSync(appContext)
    }

    fun packDir(packId: String): File = File(packsRootDir, packId).apply { mkdirs() }

    fun assetFile(packId: String, fileName: String): File = File(packDir(packId), fileName)

    fun draftDir(packId: String): File = File(packDir(packId), DRAFTS_DIR_NAME).apply { mkdirs() }

    fun draftFile(packId: String, fileName: String): File = File(draftDir(packId), fileName)

    fun getPackById(packId: String): StickerPack? = _packs.value.firstOrNull { it.id == packId }

    suspend fun refresh() {
        val loaded = withContext(Dispatchers.IO) { readPacksSync(appContext) }
        _packs.value = loaded
    }

    suspend fun createPack(
        name: String,
        publisher: String,
        type: PackType
    ): StickerPack = mutex.withLock {
        val cleanName = name.trim().ifEmpty { if (type == PackType.ANIMATED) "Motion Pack" else "Static Pack" }
        val cleanPublisher = publisher.trim().ifEmpty { "SLAP Studio" }
        val packId = "pack_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val dir = packDir(packId)
        val trayFile = File(dir, DEFAULT_TRAY_FILE)

        withContext(Dispatchers.IO) {
            writeDefaultTrayIcon(trayFile, cleanName, type)
        }

        val newPack = StickerPack(
            id = packId,
            name = cleanName,
            publisher = cleanPublisher,
            type = type,
            trayImageFile = DEFAULT_TRAY_FILE,
            imageDataVersion = 1,
            syncedImageDataVersion = null,
            stickers = emptyList()
        )
        val updated = listOf(newPack) + _packs.value
        persistLocked(updated)
        notifyProviderChanged(packId)
        newPack
    }

    suspend fun updatePackMetadata(
        packId: String,
        name: String,
        publisher: String
    ): Unit = mutex.withLock {
        val cleanName = name.trim().ifEmpty { return }
        val cleanPublisher = publisher.trim().ifEmpty { "SLAP Studio" }
        val now = System.currentTimeMillis()
        val updated = _packs.value.map { pack ->
            if (pack.id == packId) {
                pack.copy(
                    name = cleanName,
                    publisher = cleanPublisher,
                    imageDataVersion = pack.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else {
                pack
            }
        }
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    suspend fun updateTrayIconFromBitmap(packId: String, bitmap: Bitmap): Unit = mutex.withLock {
        val trayFile = assetFile(packId, DEFAULT_TRAY_FILE)
        withContext(Dispatchers.IO) {
            writeTrayIconBitmap(trayFile, bitmap)
        }
        val now = System.currentTimeMillis()
        val updated = _packs.value.map { pack ->
            if (pack.id == packId) {
                pack.copy(
                    trayImageFile = DEFAULT_TRAY_FILE,
                    imageDataVersion = pack.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else {
                pack
            }
        }
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    suspend fun updateTrayIconFromSticker(packId: String, stickerId: String): Unit = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == packId } ?: return
        val sticker = pack.stickers.firstOrNull { it.id == stickerId } ?: return
        val stickerFile = assetFile(packId, sticker.imageFileName)
        if (!stickerFile.exists()) return
        val trayFile = assetFile(packId, DEFAULT_TRAY_FILE)
        withContext(Dispatchers.IO) {
            val decoded = BitmapFactory.decodeFile(stickerFile.absolutePath)
            if (decoded != null) {
                writeTrayIconBitmap(trayFile, decoded)
                decoded.recycle()
            }
        }
        val now = System.currentTimeMillis()
        val updated = _packs.value.map { p ->
            if (p.id == packId) {
                p.copy(
                    trayImageFile = DEFAULT_TRAY_FILE,
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    suspend fun saveSticker(
        packId: String,
        stickerId: String?,
        webpFile: File,
        soundOpusFile: File?,
        soundDurationMs: Long,
        emojis: List<String> = listOf("\uD83D\uDD25"),
        accessibilityText: String = "SLAP sticker",
        staticDraft: StaticEditDraft? = null,
        draftSourcePng: File? = null,
        draftMaskPng: File? = null,
        audioFx: AudioFxPreset = AudioFxPreset.NORMAL,
        bumpVersion: Boolean = true
    ): StickerItem = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == packId }
            ?: throw IllegalArgumentException("Pack not found: $packId")
        val existing = stickerId?.let { id -> pack.stickers.firstOrNull { it.id == id } }

        if (existing == null && pack.stickers.size >= WhatsAppConstraints.MAX_STICKERS_PER_PACK) {
            throw IllegalStateException("Pack already has the maximum of 30 stickers.")
        }

        val maxStickerSize = if (pack.isAnimated) {
            WhatsAppConstraints.MAX_ANIMATED_STICKER_BYTES
        } else {
            WhatsAppConstraints.MAX_STATIC_STICKER_BYTES
        }
        require(webpFile.exists() && webpFile.length() in 1..maxStickerSize) {
            "Sticker WebP size ${webpFile.length()} exceeds WhatsApp limit ($maxStickerSize bytes)."
        }

        if (soundOpusFile != null) {
            require(soundOpusFile.exists() && WhatsAppConstraints.isValidSoundSize(soundOpusFile.length())) {
                "Sticker sound exceeds WhatsApp 256 KB limit."
            }
        }

        val resolvedId = existing?.id ?: "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val suffix = uniqueFileSuffix()
        val imageFileName = "${resolvedId}_${suffix}.webp"
        val soundFileName = soundOpusFile?.let { "${resolvedId}_${suffix}.opus" }

        val destImage = assetFile(packId, imageFileName)
        val destSound = soundFileName?.let { assetFile(packId, it) }

        val resolvedDraft: StaticEditDraft? = withContext(Dispatchers.IO) {
            safeCopyFile(webpFile, destImage)
            if (soundOpusFile != null && destSound != null) {
                safeCopyFile(soundOpusFile, destSound)
            }

            // Persist optional non-destructive static edit draft files in drafts/ (never exposed to WhatsApp)
            val updatedDraft = if (staticDraft != null) {
                val srcName = when {
                    draftSourcePng != null && draftSourcePng.exists() -> {
                        val name = "draft_${resolvedId}_${suffix}_src.png"
                        safeCopyFile(draftSourcePng, draftFile(packId, name))
                        name
                    }
                    !staticDraft.sourceImageFileName.isNullOrBlank() &&
                        draftFile(packId, staticDraft.sourceImageFileName).exists() -> {
                        staticDraft.sourceImageFileName
                    }
                    else -> null
                }
                val maskName = when {
                    draftMaskPng != null && draftMaskPng.exists() -> {
                        val name = "draft_${resolvedId}_${suffix}_mask.png"
                        safeCopyFile(draftMaskPng, draftFile(packId, name))
                        name
                    }
                    !staticDraft.cutoutMaskFileName.isNullOrBlank() &&
                        draftFile(packId, staticDraft.cutoutMaskFileName).exists() -> {
                        staticDraft.cutoutMaskFileName
                    }
                    else -> null
                }
                staticDraft.copy(
                    sourceImageFileName = srcName,
                    cutoutMaskFileName = maskName
                )
            } else {
                null
            }

            // Clean up previous asset and draft files on overwrite/edit
            if (existing != null) {
                safeDeleteIfDistinct(assetFile(packId, existing.imageFileName), destImage)
                existing.soundFileName?.let { oldSound ->
                    safeDeleteIfDistinct(assetFile(packId, oldSound), destSound)
                }
                existing.staticDraft?.sourceImageFileName?.let { oldDraftSrc ->
                    val newDraftSrc = updatedDraft?.sourceImageFileName?.let { draftFile(packId, it) }
                    safeDeleteIfDistinct(draftFile(packId, oldDraftSrc), newDraftSrc)
                }
                existing.staticDraft?.cutoutMaskFileName?.let { oldDraftMask ->
                    val newDraftMask = updatedDraft?.cutoutMaskFileName?.let { draftFile(packId, it) }
                    safeDeleteIfDistinct(draftFile(packId, oldDraftMask), newDraftMask)
                }
            }

            // Auto-generate tray icon from the first sticker in the pack
            if (pack.stickers.isEmpty() || pack.stickers.firstOrNull()?.id == resolvedId) {
                val decoded = BitmapFactory.decodeFile(destImage.absolutePath)
                if (decoded != null) {
                    writeTrayIconBitmap(assetFile(packId, pack.trayImageFile), decoded)
                    decoded.recycle()
                }
            }

            updatedDraft
        }

        val sanitizedEmojis = emojis
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(3)
            .ifEmpty { listOf("\uD83D\uDD25") }

        val item = StickerItem(
            id = resolvedId,
            imageFileName = imageFileName,
            emojis = sanitizedEmojis,
            accessibilityText = accessibilityText.ifBlank { "SLAP sticker" },
            soundFileName = soundFileName,
            soundDurationMs = if (soundFileName != null) soundDurationMs else 0L,
            fileSizeBytes = destImage.length(),
            soundSizeBytes = destSound?.length() ?: 0L,
            createdAtEpochMs = existing?.createdAtEpochMs ?: System.currentTimeMillis(),
            staticDraft = resolvedDraft,
            audioFx = if (soundFileName != null) audioFx else AudioFxPreset.NORMAL
        )

        val now = System.currentTimeMillis()
        val updated = _packs.value.map { p ->
            if (p.id != packId) {
                p
            } else {
                val newStickers = if (existing != null) {
                    p.stickers.map { if (it.id == resolvedId) item else it }
                } else {
                    p.stickers + item
                }
                p.copy(
                    stickers = newStickers,
                    imageDataVersion = if (bumpVersion) p.imageDataVersion + 1 else p.imageDataVersion,
                    updatedAtEpochMs = now
                )
            }
        }
        persistLocked(updated)
        if (bumpVersion) {
            notifyProviderChanged(packId)
        }
        item
    }

    /**
     * Increments `imageDataVersion` once and notifies WhatsApp's ContentProvider after a batch
     * of `saveSticker(..., bumpVersion = false)` mutations completes.
     */
    suspend fun bumpPackVersion(packId: String): Unit = mutex.withLock {
        val now = System.currentTimeMillis()
        var found = false
        val updated = _packs.value.map { p ->
            if (p.id == packId) {
                found = true
                p.copy(
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        if (!found) return
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    data class DeletedStickerBackup(
        val packId: String,
        val sticker: StickerItem,
        val originalIndex: Int,
        val backupDir: File,
        val webpFile: File,
        val soundOpusFile: File?,
        val draftSourcePng: File?,
        val draftMaskPng: File?
    ) {
        fun cleanup() {
            try {
                backupDir.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun deleteSticker(packId: String, stickerId: String): Unit = mutex.withLock {
        deleteStickerLocked(packId = packId, stickerId = stickerId, backupDir = null)
    }

    /**
     * Deletes [stickerId] from [packId] after staging its `.webp`, optional `.opus`, and draft PNGs
     * into [backupDir] so a subsequent [restoreSticker] call can undo the deletion losslessly.
     */
    suspend fun deleteStickerWithBackup(
        packId: String,
        stickerId: String,
        backupDir: File
    ): DeletedStickerBackup? = mutex.withLock {
        deleteStickerLocked(packId = packId, stickerId = stickerId, backupDir = backupDir)
    }

    private suspend fun deleteStickerLocked(
        packId: String,
        stickerId: String,
        backupDir: File?
    ): DeletedStickerBackup? {
        val pack = _packs.value.firstOrNull { it.id == packId } ?: return null
        val originalIndex = pack.stickers.indexOfFirst { it.id == stickerId }
        if (originalIndex < 0) return null
        val target = pack.stickers[originalIndex]

        val backup: DeletedStickerBackup? = withContext(Dispatchers.IO) {
            val imgFile = assetFile(packId, target.imageFileName)
            val sndFile = target.soundFileName?.let { assetFile(packId, it) }
            val draftSrcFile = target.staticDraft?.sourceImageFileName?.let { draftFile(packId, it) }
            val draftMaskFile = target.staticDraft?.cutoutMaskFileName?.let { draftFile(packId, it) }

            val createdBackup = if (backupDir != null && imgFile.exists()) {
                backupDir.mkdirs()
                val stagedWebp = File(backupDir, target.imageFileName)
                safeCopyFile(imgFile, stagedWebp)

                val stagedSound = if (sndFile != null && sndFile.exists()) {
                    val dst = File(backupDir, sndFile.name)
                    safeCopyFile(sndFile, dst)
                    dst
                } else null

                val stagedDraftSrc = if (draftSrcFile != null && draftSrcFile.exists()) {
                    val dst = File(backupDir, draftSrcFile.name)
                    safeCopyFile(draftSrcFile, dst)
                    dst
                } else null

                val stagedDraftMask = if (draftMaskFile != null && draftMaskFile.exists()) {
                    val dst = File(backupDir, draftMaskFile.name)
                    safeCopyFile(draftMaskFile, dst)
                    dst
                } else null

                DeletedStickerBackup(
                    packId = packId,
                    sticker = target,
                    originalIndex = originalIndex,
                    backupDir = backupDir,
                    webpFile = stagedWebp,
                    soundOpusFile = stagedSound,
                    draftSourcePng = stagedDraftSrc,
                    draftMaskPng = stagedDraftMask
                )
            } else {
                null
            }

            imgFile.delete()
            sndFile?.delete()
            draftSrcFile?.delete()
            draftMaskFile?.delete()
            createdBackup
        }

        val remaining = pack.stickers.filterNot { it.id == stickerId }
        if (remaining.isNotEmpty() && originalIndex == 0) {
            withContext(Dispatchers.IO) {
                val nextFirst = assetFile(packId, remaining.first().imageFileName)
                val decoded = BitmapFactory.decodeFile(nextFirst.absolutePath)
                if (decoded != null) {
                    writeTrayIconBitmap(assetFile(packId, pack.trayImageFile), decoded)
                    decoded.recycle()
                }
            }
        }
        val now = System.currentTimeMillis()
        val updated = _packs.value.map { p ->
            if (p.id == packId) {
                p.copy(
                    stickers = remaining,
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        persistLocked(updated)
        notifyProviderChanged(packId)
        return backup
    }

    /**
     * Restores a previously deleted sticker from [backup] back to its original index in the pack.
     */
    suspend fun restoreSticker(backup: DeletedStickerBackup): Boolean = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == backup.packId } ?: return false
        if (pack.stickers.size >= WhatsAppConstraints.MAX_STICKERS_PER_PACK) return false
        if (pack.stickers.any { it.id == backup.sticker.id }) return false
        if (!backup.webpFile.exists()) return false

        val insertIndex = backup.originalIndex.coerceIn(0, pack.stickers.size)
        val restored = withContext(Dispatchers.IO) {
            val destImage = assetFile(backup.packId, backup.sticker.imageFileName)
            safeCopyFile(backup.webpFile, destImage)

            val soundFileName = backup.sticker.soundFileName
            val stagedSound = backup.soundOpusFile
            var hasRestoredSound = false
            if (soundFileName != null && stagedSound != null && stagedSound.exists()) {
                safeCopyFile(stagedSound, assetFile(backup.packId, soundFileName))
                hasRestoredSound = true
            }

            val draft = backup.sticker.staticDraft
            if (draft != null) {
                val srcName = draft.sourceImageFileName
                val stagedSrc = backup.draftSourcePng
                if (srcName != null && stagedSrc != null && stagedSrc.exists()) {
                    safeCopyFile(stagedSrc, draftFile(backup.packId, srcName))
                }
                val maskName = draft.cutoutMaskFileName
                val stagedMask = backup.draftMaskPng
                if (maskName != null && stagedMask != null && stagedMask.exists()) {
                    safeCopyFile(stagedMask, draftFile(backup.packId, maskName))
                }
            }

            if (insertIndex == 0) {
                val decoded = BitmapFactory.decodeFile(destImage.absolutePath)
                if (decoded != null) {
                    writeTrayIconBitmap(assetFile(backup.packId, pack.trayImageFile), decoded)
                    decoded.recycle()
                }
            }

            if (hasRestoredSound) {
                backup.sticker
            } else {
                backup.sticker.copy(
                    soundFileName = null,
                    soundDurationMs = 0L,
                    soundSizeBytes = 0L,
                    audioFx = AudioFxPreset.NORMAL
                )
            }
        }

        val now = System.currentTimeMillis()
        val updated = _packs.value.map { p ->
            if (p.id == backup.packId) {
                val mutable = p.stickers.toMutableList()
                mutable.add(insertIndex.coerceIn(0, mutable.size), restored)
                p.copy(
                    stickers = mutable,
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        persistLocked(updated)
        notifyProviderChanged(backup.packId)
        true
    }

    suspend fun duplicateSticker(packId: String, stickerId: String): Unit = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == packId } ?: return
        if (pack.stickers.size >= WhatsAppConstraints.MAX_STICKERS_PER_PACK) return
        val source = pack.stickers.firstOrNull { it.id == stickerId } ?: return

        val srcImg = assetFile(packId, source.imageFileName)
        val newId = "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val suffix = uniqueFileSuffix()
        val newImageName = "${newId}_${suffix}.webp"

        val duplicatedFiles = withContext(Dispatchers.IO) {
            if (!srcImg.exists()) return@withContext null

            safeCopyFile(srcImg, assetFile(packId, newImageName))

            var copiedSoundName: String? = null
            var copiedSoundSize = 0L
            source.soundFileName?.let { oldSound ->
                val srcSnd = assetFile(packId, oldSound)
                if (srcSnd.exists() && WhatsAppConstraints.isValidSoundSize(srcSnd.length())) {
                    val dstSoundName = "${newId}_${suffix}.opus"
                    val dstSnd = assetFile(packId, dstSoundName)
                    safeCopyFile(srcSnd, dstSnd)
                    copiedSoundName = dstSoundName
                    copiedSoundSize = dstSnd.length()
                }
            }

            val copiedDraft = source.staticDraft?.let { draft ->
                val newDraftSrc = draft.sourceImageFileName?.let { oldSrc ->
                    val f = draftFile(packId, oldSrc)
                    if (f.exists()) {
                        val name = "draft_${newId}_${suffix}_src.png"
                        safeCopyFile(f, draftFile(packId, name))
                        name
                    } else null
                }
                val newDraftMask = draft.cutoutMaskFileName?.let { oldMask ->
                    val f = draftFile(packId, oldMask)
                    if (f.exists()) {
                        val name = "draft_${newId}_${suffix}_mask.png"
                        safeCopyFile(f, draftFile(packId, name))
                        name
                    } else null
                }
                draft.copy(
                    sourceImageFileName = newDraftSrc,
                    cutoutMaskFileName = newDraftMask
                )
            }

            Triple(copiedSoundName, copiedSoundSize, copiedDraft)
        } ?: return

        val (copiedSoundName, copiedSoundSize, copiedDraft) = duplicatedFiles
        val copyItem = source.copy(
            id = newId,
            imageFileName = newImageName,
            soundFileName = copiedSoundName,
            soundDurationMs = if (copiedSoundName != null) source.soundDurationMs else 0L,
            soundSizeBytes = copiedSoundSize,
            createdAtEpochMs = System.currentTimeMillis(),
            staticDraft = copiedDraft,
            audioFx = if (copiedSoundName != null) source.audioFx else AudioFxPreset.NORMAL
        )
        val now = System.currentTimeMillis()
        val updated = _packs.value.map { p ->
            if (p.id == packId) {
                val idx = p.stickers.indexOfFirst { it.id == stickerId }
                val mutable = p.stickers.toMutableList()
                mutable.add((idx + 1).coerceAtMost(mutable.size), copyItem)
                p.copy(
                    stickers = mutable,
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    suspend fun moveSticker(packId: String, stickerId: String, delta: Int): Unit = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == packId } ?: return
        val idx = pack.stickers.indexOfFirst { it.id == stickerId }
        if (idx < 0) return
        val targetIdx = (idx + delta).coerceIn(0, pack.stickers.lastIndex)
        if (targetIdx == idx) return

        val reordered = pack.stickers.toMutableList().apply {
            val item = removeAt(idx)
            add(targetIdx, item)
        }
        val now = System.currentTimeMillis()
        val updated = _packs.value.map { p ->
            if (p.id == packId) {
                p.copy(
                    stickers = reordered,
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    /**
     * Deep-copies [packId] (tray icon, stickers, `.opus` sounds, and edit drafts) under a new
     * unique `pack_id` named `"<Name> Copy"`.
     */
    suspend fun duplicatePack(packId: String): StickerPack? = mutex.withLock {
        val source = _packs.value.firstOrNull { it.id == packId } ?: return null
        val newPackId = "pack_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val now = System.currentTimeMillis()
        val copyName = buildCopyPackName(source.name)

        val copiedStickers = withContext(Dispatchers.IO) {
            val destDir = packDir(newPackId)
            val srcTray = assetFile(packId, source.trayImageFile)
            val dstTray = File(destDir, DEFAULT_TRAY_FILE)
            if (srcTray.exists() && srcTray.isFile) {
                safeCopyFile(srcTray, dstTray)
            } else {
                writeDefaultTrayIcon(dstTray, copyName, source.type)
            }

            val resultStickers = mutableListOf<StickerItem>()
            for (sticker in source.stickers) {
                val srcImg = assetFile(packId, sticker.imageFileName)
                if (!srcImg.exists()) continue

                val newStickerId = "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
                val suffix = uniqueFileSuffix()
                val newImageName = "${newStickerId}_${suffix}.webp"
                val dstImg = File(destDir, newImageName)
                safeCopyFile(srcImg, dstImg)

                var copiedSoundName: String? = null
                var copiedSoundSize = 0L
                sticker.soundFileName?.let { oldSound ->
                    val srcSnd = assetFile(packId, oldSound)
                    if (srcSnd.exists() && WhatsAppConstraints.isValidSoundSize(srcSnd.length())) {
                        val dstSoundName = "${newStickerId}_${suffix}.opus"
                        val dstSnd = File(destDir, dstSoundName)
                        safeCopyFile(srcSnd, dstSnd)
                        copiedSoundName = dstSoundName
                        copiedSoundSize = dstSnd.length()
                    }
                }

                val copiedDraft = sticker.staticDraft?.let { draft ->
                    val newSrcName = draft.sourceImageFileName?.let { oldSrc ->
                        val f = draftFile(packId, oldSrc)
                        if (f.exists()) {
                            val name = "draft_${newStickerId}_${suffix}_src.png"
                            safeCopyFile(f, draftFile(newPackId, name))
                            name
                        } else null
                    }
                    val newMaskName = draft.cutoutMaskFileName?.let { oldMask ->
                        val f = draftFile(packId, oldMask)
                        if (f.exists()) {
                            val name = "draft_${newStickerId}_${suffix}_mask.png"
                            safeCopyFile(f, draftFile(newPackId, name))
                            name
                        } else null
                    }
                    draft.copy(
                        sourceImageFileName = newSrcName,
                        cutoutMaskFileName = newMaskName
                    )
                }

                resultStickers.add(
                    sticker.copy(
                        id = newStickerId,
                        imageFileName = newImageName,
                        soundFileName = copiedSoundName,
                        soundDurationMs = if (copiedSoundName != null) sticker.soundDurationMs else 0L,
                        fileSizeBytes = dstImg.length(),
                        soundSizeBytes = copiedSoundSize,
                        createdAtEpochMs = now,
                        staticDraft = copiedDraft,
                        audioFx = if (copiedSoundName != null) sticker.audioFx else AudioFxPreset.NORMAL
                    )
                )
            }
            resultStickers
        }

        val duplicatedPack = StickerPack(
            id = newPackId,
            name = copyName,
            publisher = source.publisher,
            type = source.type,
            trayImageFile = DEFAULT_TRAY_FILE,
            imageDataVersion = 1,
            syncedImageDataVersion = null,
            stickers = copiedStickers,
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )
        val updated = listOf(duplicatedPack) + _packs.value
        persistLocked(updated)
        notifyProviderChanged(newPackId)
        duplicatedPack
    }

    private fun buildCopyPackName(originalName: String): String {
        val trimmed = originalName.trim().ifEmpty { "Pack" }
        val suffix = " Copy"
        val maxBase = (40 - suffix.length).coerceAtLeast(1)
        return trimmed.take(maxBase).trimEnd() + suffix
    }

    suspend fun deletePack(packId: String): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            File(packsRootDir, packId).deleteRecursively()
        }
        val updated = _packs.value.filterNot { it.id == packId }
        persistLocked(updated)
        notifyProviderChanged(packId)
    }

    suspend fun markPackSynced(packId: String): Unit = mutex.withLock {
        val updated = _packs.value.map { pack ->
            if (pack.id == packId) {
                pack.copy(syncedImageDataVersion = pack.imageDataVersion)
            } else pack
        }
        persistLocked(updated)
    }

    /**
     * Exports a portable `.zip` backup of [packId] to [outputStream].
     */
    suspend fun exportPackBackup(packId: String, outputStream: OutputStream) {
        val pack = getPackById(packId) ?: throw IllegalArgumentException("Pack not found: $packId")
        val dir = packDir(packId)
        withContext(Dispatchers.IO) {
            PackBackupManager.exportPackToStream(pack, dir, outputStream)
        }
    }

    /**
     * Imports a `.zip` pack backup from [inputStream], validating all assets and minting a fresh pack ID.
     */
    suspend fun importPackBackup(inputStream: InputStream): StickerPack {
        return PackBackupManager.importPackFromStream(appContext, this, inputStream)
    }

    /**
     * Imports a SLAP `.zip`, `.wastickers`, or `.stickify` pack archive from [inputStream].
     */
    suspend fun importExternalPack(
        inputStream: InputStream,
        fallbackPackName: String? = null,
        onProgress: (ExternalImportProgress) -> Unit = {}
    ): ExternalImportResult {
        return ExternalPackImporter.importFromStream(
            context = appContext,
            repository = this,
            inputStream = inputStream,
            fallbackPackName = fallbackPackName,
            onProgress = onProgress
        )
    }

    /**
     * Persists a pre-validated pack from [stagingDir] under a freshly minted `packId` with
     * `imageDataVersion = 1` and `syncedImageDataVersion = null`.
     */
    internal suspend fun importValidatedPack(
        validatedPack: StickerPack,
        stagingDir: File
    ): StickerPack = mutex.withLock {
        val newPackId = "pack_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val destDir = packDir(newPackId)
        val now = System.currentTimeMillis()

        val finalTrayFileName = withContext(Dispatchers.IO) {
            for (sticker in validatedPack.stickers) {
                val srcImg = File(stagingDir, sticker.imageFileName)
                safeCopyFile(srcImg, File(destDir, sticker.imageFileName))
                sticker.soundFileName?.let { sndName ->
                    val srcSnd = File(stagingDir, sndName)
                    if (srcSnd.exists()) {
                        safeCopyFile(srcSnd, File(destDir, sndName))
                    }
                }
            }

            val stagedTray = File(stagingDir, validatedPack.trayImageFile)
            val destTray = File(destDir, DEFAULT_TRAY_FILE)
            if (stagedTray.exists() && stagedTray.isFile && WhatsAppConstraints.isValidTrayIconSize(stagedTray.length())) {
                val decoded = BitmapFactory.decodeFile(stagedTray.absolutePath)
                if (decoded != null) {
                    writeTrayIconBitmap(destTray, decoded)
                    decoded.recycle()
                } else {
                    safeCopyFile(stagedTray, destTray)
                }
            } else {
                val firstStickerFile = validatedPack.stickers.firstOrNull()?.let { File(destDir, it.imageFileName) }
                val decodedFirst = firstStickerFile?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
                if (decodedFirst != null) {
                    writeTrayIconBitmap(destTray, decodedFirst)
                    decodedFirst.recycle()
                } else {
                    writeDefaultTrayIcon(destTray, validatedPack.name, validatedPack.type)
                }
            }
            DEFAULT_TRAY_FILE
        }

        val importedPack = validatedPack.copy(
            id = newPackId,
            trayImageFile = finalTrayFileName,
            imageDataVersion = 1,
            syncedImageDataVersion = null,
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )

        val updated = listOf(importedPack) + _packs.value
        persistLocked(updated)
        notifyProviderChanged(newPackId)
        importedPack
    }

    private suspend fun persistLocked(packsList: List<StickerPack>) {
        withContext(Dispatchers.IO) {
            val payload = json.encodeToString(PacksIndex.serializer(), PacksIndex(packs = packsList))
            val tempFile = File(packsRootDir, "$INDEX_FILE_NAME.tmp")
            tempFile.writeText(payload)
            if (!tempFile.renameTo(indexFile)) {
                indexFile.writeText(payload)
                tempFile.delete()
            }
        }
        _packs.value = packsList
    }

    private fun notifyProviderChanged(packId: String? = null) {
        try {
            val resolver = appContext.contentResolver
            resolver.notifyChange(StickerContentProvider.metadataUri(appContext), null)
            if (!packId.isNullOrBlank()) {
                resolver.notifyChange(StickerContentProvider.stickersUri(appContext, packId), null)
            }
        } catch (_: Exception) {
            // Safe no-op in tests or headless contexts
        }
    }

    private fun uniqueFileSuffix(): String {
        val randomTail = UUID.randomUUID().toString().replace("-", "").take(4)
        return "${System.currentTimeMillis().toString(36)}_$randomTail"
    }

    private fun safeCopyFile(source: File, destination: File) {
        if (source.canonicalPath == destination.canonicalPath) return
        destination.parentFile?.mkdirs()
        source.copyTo(destination, overwrite = true)
    }

    private fun safeDeleteIfDistinct(candidate: File, keep: File?) {
        if (!candidate.exists()) return
        if (keep != null && candidate.canonicalPath == keep.canonicalPath) return
        candidate.delete()
    }

    companion object {
        private const val TAG = "StickerPackRepository"
        const val PACKS_DIR_NAME = "packs"
        const val DRAFTS_DIR_NAME = "drafts"
        const val INDEX_FILE_NAME = "packs_index.json"
        const val DEFAULT_TRAY_FILE = "tray.png"

        val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }

        fun readPacksSync(context: Context): List<StickerPack> {
            val root = File(context.filesDir, PACKS_DIR_NAME)
            val file = File(root, INDEX_FILE_NAME)
            if (!file.exists()) return emptyList()
            return try {
                json.decodeFromString(PacksIndex.serializer(), file.readText()).packs
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read packs_index.json", e)
                emptyList()
            }
        }

        /**
         * Renders and writes a strict 96x96 PNG tray icon <= 50 KB.
         * Never writes WebP bytes into `tray.png`.
         */
        fun writeTrayIconBitmap(destFile: File, source: Bitmap) {
            val size = WhatsAppConstraints.TRAY_ICON_DIMENSION_PX
            val out = createBitmap(size, size)
            val canvas = Canvas(out)
            canvas.drawColor(Color.TRANSPARENT)

            val scale = minOf(size.toFloat() / source.width.coerceAtLeast(1), size.toFloat() / source.height.coerceAtLeast(1))
            val scaledW = source.width * scale
            val scaledH = source.height * scale
            val left = (size - scaledW) / 2f
            val top = (size - scaledH) / 2f

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, null, RectF(left, top, left + scaledW, top + scaledH), paint)

            try {
                var pngBytes = compressPng(out)
                if (pngBytes.size > WhatsAppConstraints.MAX_TRAY_ICON_BYTES) {
                    // Quantize RGBA channels (4-bit then 3-bit) to keep valid transparent 96x96 PNG <= 50 KB
                    val masks = intArrayOf(0xF0, 0xE0)
                    for (mask in masks) {
                        val quantized = quantizeBitmapChannels(out, mask)
                        try {
                            pngBytes = compressPng(quantized)
                        } finally {
                            quantized.recycle()
                        }
                        if (pngBytes.size <= WhatsAppConstraints.MAX_TRAY_ICON_BYTES) break
                    }
                }
                if (pngBytes.size > WhatsAppConstraints.MAX_TRAY_ICON_BYTES) {
                    val rgb565 = createBitmap(size, size, Bitmap.Config.RGB_565)
                    try {
                        val c = Canvas(rgb565)
                        c.drawColor("#141418".toColorInt())
                        c.drawBitmap(out, 0f, 0f, paint)
                        pngBytes = compressPng(rgb565)
                    } finally {
                        rgb565.recycle()
                    }
                }
                destFile.parentFile?.mkdirs()
                FileOutputStream(destFile).use { it.write(pngBytes) }
            } finally {
                out.recycle()
            }
        }

        private fun compressPng(bitmap: Bitmap): ByteArray =
            ByteArrayOutputStream().use { baos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                baos.toByteArray()
            }

        private fun quantizeBitmapChannels(source: Bitmap, mask: Int): Bitmap {
            val w = source.width
            val h = source.height
            val pixels = IntArray(w * h)
            source.getPixels(pixels, 0, w, 0, 0, w, h)
            for (i in pixels.indices) {
                val p = pixels[i]
                val a = (p ushr 24) and 0xFF
                val r = (p ushr 16) and mask
                val g = (p ushr 8) and mask
                val b = p and mask
                pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            return createBitmap(w, h).apply {
                setPixels(pixels, 0, w, 0, 0, w, h)
            }
        }

        fun writeDefaultTrayIcon(destFile: File, packName: String, type: PackType) {
            val size = WhatsAppConstraints.TRAY_ICON_DIMENSION_PX
            val bitmap = createBitmap(size, size)
            val canvas = Canvas(bitmap)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = "#141418".toColorInt()
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (type == PackType.ANIMATED) "#CCFF00".toColorInt() else "#F5F5F7".toColorInt()
                style = Paint.Style.STROKE
                strokeWidth = 5f
            }
            val rect = RectF(6f, 6f, size - 6f, size - 6f)
            canvas.drawRoundRect(rect, 20f, 20f, bgPaint)
            canvas.drawRoundRect(rect, 20f, 20f, borderPaint)

            val initial = packName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "S"
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = "#CCFF00".toColorInt()
                textSize = 44f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            val yPos = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(initial, size / 2f, yPos, textPaint)

            destFile.parentFile?.mkdirs()
            FileOutputStream(destFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            bitmap.recycle()
        }
    }
}
