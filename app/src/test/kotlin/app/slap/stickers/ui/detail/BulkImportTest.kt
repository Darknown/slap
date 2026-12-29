package app.slap.stickers.ui.detail

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.CutoutResult
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WebpHeaderParser
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.PackType
import app.slap.stickers.whatsapp.StickerContentProvider
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BulkImportTest {

    private lateinit var app: SlapApplication
    private lateinit var provider: StickerContentProvider
    private lateinit var providerAuthority: String
    private val mediaProviderAuthority = "com.example.bulktest.provider"
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        MediaEncoder.workDir(app).deleteRecursively()
        BulkTestMediaProvider.clear()
        val mediaInfo = ProviderInfo().apply { authority = mediaProviderAuthority }
        Robolectric.buildContentProvider(BulkTestMediaProvider::class.java).create(mediaInfo)
        providerAuthority = "${app.packageName}.stickercontentprovider"
        provider = Robolectric.setupContentProvider(StickerContentProvider::class.java, providerAuthority)
        runBlocking { app.packRepository.refresh() }
    }

    @After
    fun tearDown() {
        BulkTestMediaProvider.clear()
        Dispatchers.resetMain()
    }

    private fun registerPngUri(name: String, color: Int = Color.rgb(40, 180, 220)): Uri {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        val file = File(app.cacheDir, "bulk_src_${System.nanoTime()}_$name")
        file.writeBytes(baos.toByteArray())
        val uri = Uri.parse("content://$mediaProviderAuthority/$name")
        BulkTestMediaProvider.register(uri, file)
        return uri
    }

    private fun createHelperWebpFile(): File = runBlocking {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val file = File(app.cacheDir, "bulk_fill_${System.nanoTime()}.webp")
        MediaEncoder.encodeStaticStickerWebp(bmp, file)
        bmp.recycle()
        file
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.runCurrent()
            if (predicate()) return
            Thread.sleep(15L)
        }
        testDispatcher.scheduler.runCurrent()
    }

    private fun queryProviderImageDataVersion(packId: String): Int {
        val cursor = provider.query(
            Uri.parse("content://$providerAuthority/metadata/$packId"),
            null,
            null,
            null,
            null
        )
        assertNotNull(cursor)
        cursor.use { c ->
            assertTrue(c.moveToFirst())
            return c.getString(c.getColumnIndexOrThrow("image_data_version")).toInt()
        }
    }

    @Test
    fun `remainingSlots calculation and computeBulkPickerMaxItems enforce 1-slot and 30-slot guards`() = runBlocking {
        val repo = app.packRepository
        val pack = repo.createPack("Slots Pack", "SLAP", PackType.STATIC)
        val helperWebp = createHelperWebpFile()

        val vm = PackDetailViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vm.uiState.collect {} }
        scope.runCurrent()

        vm.bindPack(pack.id)
        waitUntil { vm.uiState.value.pack?.id == pack.id }
        assertEquals(30, vm.uiState.value.remainingSlots)

        repeat(25) { repo.saveSticker(pack.id, null, helperWebp, null, 0L, bumpVersion = false) }
        waitUntil { vm.uiState.value.pack?.stickers?.size == 25 }
        assertEquals(5, vm.uiState.value.remainingSlots)

        repeat(4) { repo.saveSticker(pack.id, null, helperWebp, null, 0L, bumpVersion = false) }
        waitUntil { vm.uiState.value.pack?.stickers?.size == 29 }
        assertEquals(1, vm.uiState.value.remainingSlots)

        repo.saveSticker(pack.id, null, helperWebp, null, 0L, bumpVersion = false)
        waitUntil { vm.uiState.value.pack?.stickers?.size == 30 }
        assertEquals(0, vm.uiState.value.remainingSlots)

        // Calling bulkImportPhotos on a full 30/30 pack rejects cleanly without crashing
        vm.bulkImportPhotos(pack.id, listOf(registerPngUri("extra.png")), BulkImportMode.KEEP_SQUARE)
        waitUntil { vm.uiState.value.statusMessage != null }
        assertEquals("Pack is full (30/30).", vm.uiState.value.statusMessage)
        assertEquals(30, repo.getPackById(pack.id)!!.stickers.size)

        // computeBulkPickerMaxItems guards (never < 2 for PickMultipleVisualMedia, respects system limit & 30 cap)
        assertEquals(2, computeBulkPickerMaxItems(remainingSlots = 1, systemMaxLimit = 100))
        assertEquals(2, computeBulkPickerMaxItems(remainingSlots = 2, systemMaxLimit = 100))
        assertEquals(12, computeBulkPickerMaxItems(remainingSlots = 12, systemMaxLimit = 100))
        assertEquals(30, computeBulkPickerMaxItems(remainingSlots = 30, systemMaxLimit = 100))
        assertEquals(10, computeBulkPickerMaxItems(remainingSlots = 25, systemMaxLimit = 10))

        collectJob.cancel()
    }

    @Test
    fun `excess URI selection into 27-sticker pack clamps strictly to 3 imported stickers and never exceeds 30`() = runBlocking {
        val repo = app.packRepository
        val pack = repo.createPack("Clamp Pack", "SLAP", PackType.STATIC)
        val helperWebp = createHelperWebpFile()
        repeat(27) { repo.saveSticker(pack.id, null, helperWebp, null, 0L, bumpVersion = false) }
        val versionBefore = queryProviderImageDataVersion(pack.id)

        val vm = PackDetailViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vm.uiState.collect {} }
        scope.runCurrent()

        vm.bindPack(pack.id)
        waitUntil { vm.uiState.value.remainingSlots == 3 }

        val tenUris = (1..10).map { registerPngUri("clamp_$it.png") }
        vm.bulkImportPhotos(pack.id, tenUris, BulkImportMode.KEEP_SQUARE)
        waitUntil { !vm.uiState.value.isBulkImporting && vm.uiState.value.statusMessage != null }

        val updated = repo.getPackById(pack.id)!!
        assertEquals(30, updated.stickers.size)
        assertEquals(versionBefore + 1, queryProviderImageDataVersion(pack.id))
        assertTrue(
            "Expected capped status message, got: ${vm.uiState.value.statusMessage}",
            vm.uiState.value.statusMessage!!.contains("Added 3 stickers") &&
                vm.uiState.value.statusMessage!!.contains("capped at 30")
        )

        collectJob.cancel()
    }

    @Test
    fun `sequential bulk import supports KEEP_SQUARE and SMART_CUTOUT_STROKE success and fallback persists drafts and bumps version once`() = runBlocking {
        val repo = app.packRepository
        val pack = repo.createPack("Modes Pack", "SLAP", PackType.STATIC)
        val version0 = queryProviderImageDataVersion(pack.id)

        val vm = PackDetailViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vm.uiState.collect {} }
        scope.runCurrent()

        vm.bindPack(pack.id)
        waitUntil { vm.uiState.value.pack?.id == pack.id }

        // 1. KEEP_SQUARE with 2 photos -> exact single version bump
        val keepUris = listOf(registerPngUri("k1.png", Color.RED), registerPngUri("k2.png", Color.BLUE))
        vm.bulkImportPhotos(pack.id, keepUris, BulkImportMode.KEEP_SQUARE)
        waitUntil { !vm.uiState.value.isBulkImporting && repo.getPackById(pack.id)!!.stickers.size == 2 }
        assertEquals(version0 + 1, queryProviderImageDataVersion(pack.id))

        val afterKeep = repo.getPackById(pack.id)!!
        for (stk in afterKeep.stickers) {
            val webp = repo.assetFile(pack.id, stk.imageFileName)
            val info = WebpHeaderParser.inspect(webp)
            assertTrue(info.isValidWebp && !info.isAnimated)
            assertEquals(512, info.width)
            assertEquals(512, info.height)
            assertTrue(WhatsAppConstraints.isValidStaticStickerSize(webp.length()))
            val draft = stk.staticDraft!!
            assertEquals(CutoutMode.ORIGINAL, draft.cutoutMode)
            assertEquals(0f, draft.outlineWidthPx, 0.01f)
            assertNotNull(draft.sourceImageFileName)
            assertTrue(repo.draftFile(pack.id, draft.sourceImageFileName!!).exists())
        }

        // 2. SMART_CUTOUT_STROKE: 1st succeeds with mask, 2nd fails ML Kit and falls back to ORIGINAL + 8px white stroke
        var callCount = 0
        vm.cutoutProvider = { src ->
            callCount++
            if (callCount == 1) {
                val mask = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                }
                CutoutResult.Success(mask)
            } else {
                CutoutResult.Failure("Simulated offline ML Kit failure")
            }
        }

        val cutoutUris = listOf(registerPngUri("c1.png", Color.MAGENTA), registerPngUri("c2.png", Color.YELLOW))
        vm.bulkImportPhotos(pack.id, cutoutUris, BulkImportMode.SMART_CUTOUT_STROKE)
        waitUntil { !vm.uiState.value.isBulkImporting && repo.getPackById(pack.id)!!.stickers.size == 4 }

        // Exactly ONE additional version bump for the 2-sticker SMART_CUTOUT_STROKE batch
        assertEquals(version0 + 2, queryProviderImageDataVersion(pack.id))

        val afterCutout = repo.getPackById(pack.id)!!
        val smartSuccessDraft = afterCutout.stickers[2].staticDraft!!
        assertEquals(CutoutMode.SMART_AI, smartSuccessDraft.cutoutMode)
        assertEquals(8f, smartSuccessDraft.outlineWidthPx, 0.01f)
        assertNotNull(smartSuccessDraft.cutoutMaskFileName)
        assertTrue(repo.draftFile(pack.id, smartSuccessDraft.cutoutMaskFileName!!).exists())

        val smartFallbackDraft = afterCutout.stickers[3].staticDraft!!
        assertEquals(CutoutMode.ORIGINAL, smartFallbackDraft.cutoutMode)
        assertEquals(8f, smartFallbackDraft.outlineWidthPx, 0.01f)
        assertNull(smartFallbackDraft.cutoutMaskFileName)
        assertTrue(repo.draftFile(pack.id, smartFallbackDraft.sourceImageFileName!!).exists())

        collectJob.cancel()
    }

    @Test
    fun `partial corrupt URI resilience and mid-batch cancellation safety with zero CancellationException leak`() = runBlocking {
        val repo = app.packRepository
        val pack = repo.createPack("Resilience Pack", "SLAP", PackType.STATIC)
        val versionStart = queryProviderImageDataVersion(pack.id)

        val vm = PackDetailViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vm.uiState.collect {} }
        scope.runCurrent()

        vm.bindPack(pack.id)
        waitUntil { vm.uiState.value.pack?.id == pack.id }

        // 1. Partial corrupt URI in batch of 4 -> 3 succeed, 1 fails, no crash
        val corruptFile = File(app.cacheDir, "corrupt_img.png").apply { writeBytes("not an image".toByteArray()) }
        val corruptUri = Uri.parse("content://$mediaProviderAuthority/corrupt_img.png")
        BulkTestMediaProvider.register(corruptUri, corruptFile)

        val mixedUris = listOf(
            registerPngUri("ok1.png"),
            corruptUri,
            registerPngUri("ok2.png"),
            registerPngUri("ok3.png")
        )
        vm.bulkImportPhotos(pack.id, mixedUris, BulkImportMode.KEEP_SQUARE)
        waitUntil { !vm.uiState.value.isBulkImporting && vm.uiState.value.statusMessage != null }

        assertEquals(3, repo.getPackById(pack.id)!!.stickers.size)
        assertEquals(versionStart + 1, queryProviderImageDataVersion(pack.id))
        assertTrue(vm.uiState.value.statusMessage!!.contains("Added 3 stickers"))
        assertTrue(vm.uiState.value.statusMessage!!.contains("1 failed"))

        // 2. Mid-batch cancellation safety
        vm.clearStatusMessage()
        val firstStickerStarted = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var idx = 0
        vm.cutoutProvider = {
            idx++
            if (idx == 2) {
                firstStickerStarted.complete(Unit)
                gate.await()
            }
            CutoutResult.Failure("fast fallback")
        }

        val cancelBatch = listOf(registerPngUri("b1.png"), registerPngUri("b2.png"), registerPngUri("b3.png"))
        vm.bulkImportPhotos(pack.id, cancelBatch, BulkImportMode.SMART_CUTOUT_STROKE)
        waitUntil { firstStickerStarted.isCompleted }

        vm.cancelBulkImport()
        waitUntil { !vm.uiState.value.isBulkImporting }

        // Status message must NEVER leak "CancellationException" or "StandaloneCoroutine"
        val msg = vm.uiState.value.statusMessage
        if (msg != null) {
            assertFalse("Must never leak CancellationException: $msg", msg.contains("CancellationException", ignoreCase = true))
            assertFalse("Must never leak StandaloneCoroutine: $msg", msg.contains("StandaloneCoroutine", ignoreCase = true))
        }
        assertFalse(vm.uiState.value.isBulkImporting)
        // First sticker was persisted before cancellation -> pack bumped version once cleanly
        assertEquals(4, repo.getPackById(pack.id)!!.stickers.size)
        assertEquals(versionStart + 2, queryProviderImageDataVersion(pack.id))

        collectJob.cancel()
    }
}

class BulkTestMediaProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? = null
    override fun getType(uri: Uri): String = "image/png"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = files[uri] ?: throw FileNotFoundException("Not found: $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private val files = mutableMapOf<Uri, File>()
        fun register(uri: Uri, file: File) { files[uri] = file }
        fun clear() = files.clear()
    }
}
