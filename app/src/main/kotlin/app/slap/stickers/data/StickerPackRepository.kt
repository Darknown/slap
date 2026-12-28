package app.slap.stickers.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PacksIndex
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
        notifyProviderChanged()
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
        notifyProviderChanged()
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
        notifyProviderChanged()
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
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            } else p
        }
        persistLocked(updated)
        notifyProviderChanged()
    }

    suspend fun saveSticker(
        packId: String,
        stickerId: String?,
        webpFile: File,
        soundOpusFile: File?,
        soundDurationMs: Long,
        emojis: List<String> = listOf("\uD83D\uDD25"),
        accessibilityText: String = "SLAP sticker"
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
        val suffix = System.currentTimeMillis().toString(36)
        val imageFileName = "${resolvedId}_${suffix}.webp"
        val soundFileName = soundOpusFile?.let { "${resolvedId}_${suffix}.opus" }

        val destImage = assetFile(packId, imageFileName)
        val destSound = soundFileName?.let { assetFile(packId, it) }

        withContext(Dispatchers.IO) {
            webpFile.copyTo(destImage, overwrite = true)
            if (soundOpusFile != null && destSound != null) {
                soundOpusFile.copyTo(destSound, overwrite = true)
            }

            // Delete previous files on edit
            if (existing != null) {
                if (existing.imageFileName != imageFileName) {
                    assetFile(packId, existing.imageFileName).delete()
                }
                existing.soundFileName?.let { oldSound ->
                    if (oldSound != soundFileName) {
                        assetFile(packId, oldSound).delete()
                    }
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
        }

        val item = StickerItem(
            id = resolvedId,
            imageFileName = imageFileName,
            emojis = emojis.ifEmpty { listOf("\uD83D\uDD25") }.take(3),
            accessibilityText = accessibilityText.ifBlank { "SLAP sticker" },
            soundFileName = soundFileName,
            soundDurationMs = if (soundFileName != null) soundDurationMs else 0L,
            fileSizeBytes = destImage.length(),
            soundSizeBytes = destSound?.length() ?: 0L,
            createdAtEpochMs = existing?.createdAtEpochMs ?: System.currentTimeMillis()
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
                    imageDataVersion = p.imageDataVersion + 1,
                    updatedAtEpochMs = now
                )
            }
        }
        persistLocked(updated)
        notifyProviderChanged()
        item
    }

    suspend fun deleteSticker(packId: String, stickerId: String): Unit = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == packId } ?: return
        val target = pack.stickers.firstOrNull { it.id == stickerId } ?: return
        withContext(Dispatchers.IO) {
            assetFile(packId, target.imageFileName).delete()
            target.soundFileName?.let { assetFile(packId, it).delete() }
        }
        val remaining = pack.stickers.filterNot { it.id == stickerId }
        if (remaining.isNotEmpty() && pack.stickers.firstOrNull()?.id == stickerId) {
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
        notifyProviderChanged()
    }

    suspend fun duplicateSticker(packId: String, stickerId: String): Unit = mutex.withLock {
        val pack = _packs.value.firstOrNull { it.id == packId } ?: return
        if (pack.stickers.size >= WhatsAppConstraints.MAX_STICKERS_PER_PACK) return
        val source = pack.stickers.firstOrNull { it.id == stickerId } ?: return

        val newId = "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val suffix = System.currentTimeMillis().toString(36)
        val newImageName = "${newId}_${suffix}.webp"
        val newSoundName = source.soundFileName?.let { "${newId}_${suffix}.opus" }

        withContext(Dispatchers.IO) {
            val srcImg = assetFile(packId, source.imageFileName)
            if (srcImg.exists()) {
                srcImg.copyTo(assetFile(packId, newImageName), overwrite = true)
            }
            if (source.soundFileName != null && newSoundName != null) {
                val srcSnd = assetFile(packId, source.soundFileName)
                if (srcSnd.exists()) {
                    srcSnd.copyTo(assetFile(packId, newSoundName), overwrite = true)
                }
            }
        }

        val copyItem = source.copy(
            id = newId,
            imageFileName = newImageName,
            soundFileName = newSoundName,
            createdAtEpochMs = System.currentTimeMillis()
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
        notifyProviderChanged()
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
        notifyProviderChanged()
    }

    suspend fun deletePack(packId: String): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            File(packsRootDir, packId).deleteRecursively()
        }
        val updated = _packs.value.filterNot { it.id == packId }
        persistLocked(updated)
        notifyProviderChanged()
    }

    suspend fun markPackSynced(packId: String): Unit = mutex.withLock {
        val updated = _packs.value.map { pack ->
            if (pack.id == packId) {
                pack.copy(syncedImageDataVersion = pack.imageDataVersion)
            } else pack
        }
        persistLocked(updated)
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

    private fun notifyProviderChanged() {
        try {
            val uri = Uri.parse("content://${StickerContentProvider.authority(appContext)}/metadata")
            appContext.contentResolver.notifyChange(uri, null)
        } catch (_: Exception) {
            // Safe no-op in tests or headless contexts
        }
    }

    companion object {
        private const val TAG = "StickerPackRepository"
        const val PACKS_DIR_NAME = "packs"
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

        fun writeTrayIconBitmap(destFile: File, source: Bitmap) {
            val size = WhatsAppConstraints.TRAY_ICON_DIMENSION_PX
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.TRANSPARENT)

            val scale = minOf(size.toFloat() / source.width.coerceAtLeast(1), size.toFloat() / source.height.coerceAtLeast(1))
            val scaledW = source.width * scale
            val scaledH = source.height * scale
            val left = (size - scaledW) / 2f
            val top = (size - scaledH) / 2f

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, null, RectF(left, top, left + scaledW, top + scaledH), paint)

            val pngBytes = ByteArrayOutputStream().use { baos ->
                out.compress(Bitmap.CompressFormat.PNG, 100, baos)
                baos.toByteArray()
            }

            if (pngBytes.size <= WhatsAppConstraints.MAX_TRAY_ICON_BYTES) {
                FileOutputStream(destFile).use { it.write(pngBytes) }
            } else {
                // Step down to WebP if PNG ever exceeds 50 KB
                var quality = 90
                var compressed: ByteArray
                do {
                    compressed = ByteArrayOutputStream().use { baos ->
                        @Suppress("DEPRECATION")
                        out.compress(Bitmap.CompressFormat.WEBP, quality, baos)
                        baos.toByteArray()
                    }
                    quality -= 10
                } while (compressed.size > WhatsAppConstraints.MAX_TRAY_ICON_BYTES && quality >= 30)
                FileOutputStream(destFile).use { it.write(compressed) }
            }
            out.recycle()
        }

        fun writeDefaultTrayIcon(destFile: File, packName: String, type: PackType) {
            val size = WhatsAppConstraints.TRAY_ICON_DIMENSION_PX
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#141418")
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (type == PackType.ANIMATED) Color.parseColor("#CCFF00") else Color.parseColor("#F5F5F7")
                style = Paint.Style.STROKE
                strokeWidth = 5f
            }
            val rect = RectF(6f, 6f, size - 6f, size - 6f)
            canvas.drawRoundRect(rect, 20f, 20f, bgPaint)
            canvas.drawRoundRect(rect, 20f, 20f, borderPaint)

            val initial = packName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "S"
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#CCFF00")
                textSize = 44f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            val yPos = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(initial, size / 2f, yPos, textPaint)

            FileOutputStream(destFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            bitmap.recycle()
        }
    }
}
