package app.slap.stickers.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StaticEditDraft
import app.slap.stickers.ui.detail.BulkImportMode
import app.slap.stickers.ui.detail.PackDetailViewModel
import app.slap.stickers.ui.vault.PackVaultViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PackVaultAndDetailQoLTest {

    private lateinit var app: SlapApplication
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        MediaEncoder.workDir(app).deleteRecursively()
        app.userPreferences.clear()
        runBlocking { app.packRepository.refresh() }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createStaticWebp(name: String, color: Int): File = runBlocking {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file = File(app.cacheDir, name)
        MediaEncoder.encodeStaticStickerWebp(bmp, file)
        bmp.recycle()
        file
    }

    private fun createPng(name: String, color: Int): File {
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file = File(app.cacheDir, name)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    private fun waitUntil(timeoutMs: Long = 4_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.runCurrent()
            if (predicate()) return
            Thread.sleep(15L)
        }
        testDispatcher.scheduler.runCurrent()
    }

    @Test
    fun `PackVaultViewModel duplicates pack deeply with sounds and drafts and remembers author on create and rename`() = runBlocking {
        val repo = app.packRepository
        val vaultVm = PackVaultViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vaultVm.items.collect {} }
        scope.runCurrent()

        assertEquals("SLAP Studio", vaultVm.defaultAuthor)

        var createdPackId: String? = null
        vaultVm.createPack("Late Night Beats", "Rasya", PackType.STATIC) { created ->
            createdPackId = created.id
        }
        waitUntil { createdPackId != null }
        val origId = createdPackId!!

        // Author persisted for next pack creation
        assertEquals("Rasya", app.userPreferences.getLastPackAuthor())
        assertEquals("Rasya", vaultVm.defaultAuthor)

        val w1 = createStaticWebp("dup_1.webp", Color.RED)
        val opus1 = File(app.cacheDir, "dup_1.opus").apply { writeBytes(ByteArray(4096) { 0x5A }) }
        val draft1 = createPng("dup_src_1.png", Color.RED)
        val saved1 = repo.saveSticker(
            packId = origId,
            stickerId = null,
            webpFile = w1,
            soundOpusFile = opus1,
            soundDurationMs = 2_400L,
            emojis = listOf("🎧"),
            staticDraft = StaticEditDraft(),
            draftSourcePng = draft1
        )
        repo.markPackSynced(origId)

        // Rename original via Vault action sheet
        vaultVm.updatePackInfo(origId, "Midnight Beats", "Studio Two")
        waitUntil { repo.getPackById(origId)?.name == "Midnight Beats" }
        assertEquals("Studio Two", app.userPreferences.getLastPackAuthor())

        // Duplicate pack
        vaultVm.duplicatePack(origId)
        waitUntil { repo.packs.value.size == 2 }

        val original = repo.getPackById(origId)!!
        val copy = repo.packs.value.first { it.id != origId }
        assertNotEquals(original.id, copy.id)
        assertEquals("Midnight Beats Copy", copy.name)
        assertEquals("Studio Two", copy.publisher)
        assertEquals(PackType.STATIC, copy.type)
        assertEquals(1, copy.imageDataVersion)
        assertNull("Duplicated pack should not inherit WhatsApp synced state", copy.syncedImageDataVersion)
        assertEquals(1, copy.stickers.size)

        val copySticker = copy.stickers.first()
        assertNotEquals(saved1.id, copySticker.id)
        assertTrue(repo.assetFile(copy.id, copy.trayImageFile).exists())
        assertArrayEquals(
            repo.assetFile(origId, saved1.imageFileName).readBytes(),
            repo.assetFile(copy.id, copySticker.imageFileName).readBytes()
        )
        assertNotNull(copySticker.soundFileName)
        assertArrayEquals(
            repo.assetFile(origId, saved1.soundFileName!!).readBytes(),
            repo.assetFile(copy.id, copySticker.soundFileName!!).readBytes()
        )
        assertNotNull(copySticker.staticDraft?.sourceImageFileName)
        assertTrue(repo.draftFile(copy.id, copySticker.staticDraft!!.sourceImageFileName!!).exists())

        collectJob.cancel()
    }

    @Test
    fun `PackDetailViewModel deleteSticker stages Undo backup and restores exact index and opus sound cleanly`() = runBlocking {
        val repo = app.packRepository
        val pack = repo.createPack("Undo Pack", "SLAP", PackType.STATIC)
        val w0 = createStaticWebp("u0.webp", Color.RED)
        val w1 = createStaticWebp("u1.webp", Color.GREEN)
        val w2 = createStaticWebp("u2.webp", Color.BLUE)
        val opus1 = File(app.cacheDir, "u1.opus").apply { writeBytes(ByteArray(3072) { 0x33 }) }
        val expectedOpusBytes = opus1.readBytes()

        val s0 = repo.saveSticker(pack.id, null, w0, null, 0L)
        val s1 = repo.saveSticker(pack.id, null, w1, opus1, 1_800L, emojis = listOf("🔥"))
        val s2 = repo.saveSticker(pack.id, null, w2, null, 0L)
        val expectedWebp1Bytes = repo.assetFile(pack.id, s1.imageFileName).readBytes()

        val detailVm = PackDetailViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { detailVm.uiState.collect {} }
        detailVm.bindPack(pack.id)
        waitUntil { detailVm.uiState.value.pack?.stickers?.size == 3 }

        // Bulk add preference persistence
        assertEquals(BulkImportMode.SMART_CUTOUT_STROKE, detailVm.uiState.value.preferredBulkMode)
        detailVm.setPreferredBulkMode(BulkImportMode.KEEP_SQUARE)
        waitUntil { detailVm.uiState.value.preferredBulkMode == BulkImportMode.KEEP_SQUARE }
        assertFalse(app.userPreferences.getPreferSmartCutout())

        // Delete middle sticker (index 1) -> should stage Undo prompt
        detailVm.deleteSticker(pack.id, s1.id)
        waitUntil {
            repo.getPackById(pack.id)?.stickers?.size == 2 &&
                detailVm.uiState.value.undoDeletePrompt != null
        }

        assertEquals(listOf(s0.id, s2.id), repo.getPackById(pack.id)!!.stickers.map { it.id })
        assertFalse(repo.assetFile(pack.id, s1.imageFileName).exists())
        assertFalse(repo.assetFile(pack.id, s1.soundFileName!!).exists())

        // Undo restore -> exact original index 1 + .webp + .opus bytes restored + temp dir cleaned
        detailVm.undoLastDelete()
        waitUntil {
            repo.getPackById(pack.id)?.stickers?.size == 3 &&
                detailVm.uiState.value.undoDeletePrompt == null
        }

        val restoredPack = repo.getPackById(pack.id)!!
        assertEquals(listOf(s0.id, s1.id, s2.id), restoredPack.stickers.map { it.id })
        val restoredS1 = restoredPack.stickers[1]
        assertArrayEquals(expectedWebp1Bytes, repo.assetFile(pack.id, restoredS1.imageFileName).readBytes())
        assertNotNull(restoredS1.soundFileName)
        assertArrayEquals(expectedOpusBytes, repo.assetFile(pack.id, restoredS1.soundFileName!!).readBytes())

        // Delete again and dismiss undo -> temp backup folder must be cleaned up with no leak
        detailVm.deleteSticker(pack.id, s2.id)
        waitUntil { detailVm.uiState.value.undoDeletePrompt != null }
        val undoToken = detailVm.uiState.value.undoDeletePrompt!!.token
        detailVm.dismissPendingUndoDelete(undoToken)
        waitUntil {
            detailVm.uiState.value.undoDeletePrompt == null &&
                MediaEncoder.workDir(app).listFiles { f -> f.name.startsWith("undo_delete_") }.isNullOrEmpty()
        }

        assertNull(detailVm.uiState.value.undoDeletePrompt)
        assertEquals(2, repo.getPackById(pack.id)!!.stickers.size)
        val remainingBackupDirs = MediaEncoder.workDir(app)
            .listFiles { f -> f.name.startsWith("undo_delete_") }
            ?.toList()
            .orEmpty()
        assertTrue("Expected zero leaked undo backup dirs, found $remainingBackupDirs", remainingBackupDirs.isEmpty())

        collectJob.cancel()
    }
}
