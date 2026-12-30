package app.slap.stickers.ui.share

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.MainActivity
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.CutoutResult
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WebpHeaderParser
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.PackType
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
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareIntentHandlerTest {

    private lateinit var app: SlapApplication
    private val testDispatcher = StandardTestDispatcher()
    private val testProviderAuthority = "com.example.sharetest.provider"

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        MediaEncoder.workDir(app).deleteRecursively()
        ShareTestContentProvider.clear()
        val info = ProviderInfo().apply { authority = testProviderAuthority }
        Robolectric.buildContentProvider(ShareTestContentProvider::class.java).create(info)
        runBlocking { app.packRepository.refresh() }
    }

    @After
    fun tearDown() {
        ShareTestContentProvider.clear()
        Dispatchers.resetMain()
    }

    private fun registerContent(name: String, mime: String, bytes: ByteArray): Uri {
        val file = File(app.cacheDir, "provider_src_${System.nanoTime()}_$name")
        file.writeBytes(bytes)
        val uri = Uri.parse("content://$testProviderAuthority/$name")
        ShareTestContentProvider.register(uri, file, mime, name)
        return uri
    }

    private fun createPngBytes(width: Int = 256, height: Int = 256, color: Int = Color.CYAN): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    private fun createStaticWebpBytes(color: Int = Color.BLUE): ByteArray = runBlocking {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val tmp = File(app.cacheDir, "share_static_${System.nanoTime()}.webp")
        MediaEncoder.encodeStaticStickerWebp(bmp, tmp)
        bmp.recycle()
        val bytes = tmp.readBytes()
        tmp.delete()
        bytes
    }

    private fun createAnimatedWebpBytes(): ByteArray {
        val vp8x = ByteArray(10).apply {
            this[0] = 0x02.toByte()
            this[4] = (511 and 0xFF).toByte()
            this[5] = ((511 ushr 8) and 0xFF).toByte()
            this[7] = (511 and 0xFF).toByte()
            this[8] = ((511 ushr 8) and 0xFF).toByte()
        }
        val anim = ByteArray(6)
        val anmf = ByteArray(16).apply { this[12] = 100.toByte() }
        val body = ByteArrayOutputStream().apply {
            write("WEBP".toByteArray())
            for ((cc, payload) in listOf("VP8X" to vp8x, "ANIM" to anim, "ANMF" to anmf)) {
                write(cc.toByteArray())
                write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(payload.size).array())
                write(payload)
            }
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            write("RIFF".toByteArray())
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array())
            write(body)
        }.toByteArray()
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
    fun `ACTION_SEND ingests static image GIF static WebP animated WebP and video into cacheDir without persistable permissions`() = runBlocking {
        // 1. Static PNG
        val pngUri = registerContent("photo.png", "image/png", createPngBytes())
        val pngIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, pngUri)
        }
        val pngSession = ShareIntentParser.ingestIntentToCache(app, pngIntent)
        assertNotNull(pngSession)
        assertEquals(1, pngSession!!.items.size)
        assertEquals(SharedMediaKind.STATIC_IMAGE, pngSession.items.first().kind)
        assertEquals(PackType.STATIC, pngSession.targetPackType)
        assertTrue(pngSession.items.first().cachedFile.exists())
        assertTrue(pngSession.items.first().cachedFile.canonicalPath.startsWith(app.cacheDir.canonicalPath))

        // 2. Animated GIF
        val gifUri = registerContent("dance.gif", "image/gif", "GIF89a\u0010\u0000\u0010\u0000\u0000\u0000\u0000".toByteArray())
        val gifIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/gif"
            putExtra(Intent.EXTRA_STREAM, gifUri)
        }
        val gifSession = ShareIntentParser.ingestIntentToCache(app, gifIntent)
        assertNotNull(gifSession)
        assertEquals(SharedMediaKind.GIF, gifSession!!.items.first().kind)
        assertEquals(PackType.ANIMATED, gifSession.targetPackType)

        // 3. Static WebP vs Animated WebP
        val staticWebpUri = registerContent("still.webp", "image/webp", createStaticWebpBytes())
        val staticWebpSession = ShareIntentParser.ingestIntentToCache(
            app,
            Intent(Intent.ACTION_SEND).apply {
                type = "image/webp"
                putExtra(Intent.EXTRA_STREAM, staticWebpUri)
            }
        )
        assertEquals(SharedMediaKind.STATIC_IMAGE, staticWebpSession!!.items.first().kind)
        assertEquals(PackType.STATIC, staticWebpSession.targetPackType)

        val animWebpUri = registerContent("loop.webp", "image/webp", createAnimatedWebpBytes())
        val animWebpSession = ShareIntentParser.ingestIntentToCache(
            app,
            Intent(Intent.ACTION_SEND).apply {
                type = "image/webp"
                putExtra(Intent.EXTRA_STREAM, animWebpUri)
            }
        )
        assertEquals(SharedMediaKind.ANIMATED_WEBP, animWebpSession!!.items.first().kind)
        assertEquals(PackType.ANIMATED, animWebpSession.targetPackType)

        // 4. Video
        val videoUri = registerContent("clip.mp4", "video/mp4", ByteArray(4096) { 0x22 })
        val videoSession = ShareIntentParser.ingestIntentToCache(
            app,
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, videoUri)
            }
        )
        assertEquals(SharedMediaKind.VIDEO, videoSession!!.items.first().kind)
        assertEquals(PackType.ANIMATED, videoSession.targetPackType)

        // Never calls takePersistableUriPermission
        assertTrue(
            "ShareIntentParser must never acquire persistable URI permissions",
            app.contentResolver.persistedUriPermissions.isEmpty()
        )
    }

    @Test
    fun `ACTION_SEND_MULTIPLE supports EXTRA_STREAM ClipData fallback 30 cap unreadable resilience and rejects private file URIs`() = runBlocking {
        // 1. ClipData fallback when EXTRA_STREAM is absent
        val clipUri1 = registerContent("c1.png", "image/png", createPngBytes(color = Color.RED))
        val clipUri2 = registerContent("c2.png", "image/png", createPngBytes(color = Color.GREEN))
        val clipIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            clipData = ClipData.newRawUri("img", clipUri1).apply {
                addItem(ClipData.Item(clipUri2))
            }
        }
        val clipSession = ShareIntentParser.ingestIntentToCache(app, clipIntent)
        assertNotNull(clipSession)
        assertEquals(2, clipSession!!.items.size)
        assertEquals(PackType.STATIC, clipSession.targetPackType)

        // 2. >30 cap (34 URIs -> 30 items, truncatedFromCount = 34)
        val manyUris = ArrayList<Uri>()
        val pngBytes = createPngBytes(64, 64, Color.YELLOW)
        for (i in 1..34) {
            manyUris.add(registerContent("m_$i.png", "image/png", pngBytes))
        }
        val capIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, manyUris)
        }
        val capSession = ShareIntentParser.ingestIntentToCache(app, capIntent)
        assertNotNull(capSession)
        assertEquals(30, capSession!!.items.size)
        assertEquals(34, capSession.truncatedFromCount)

        // 3. Mixed valid + unreadable + private file:// + self ContentProvider URIs
        val privateSecretFile = File(app.filesDir, "private_secret.png").apply { writeBytes(pngBytes) }
        val privateFileUri = Uri.fromFile(privateSecretFile)
        val selfProviderUri = Uri.parse("content://${app.packageName}.stickercontentprovider/stickers_asset/p1/s1.webp")
        val unreadableUri = Uri.parse("content://$testProviderAuthority/does_not_exist.png")
        val validUri = registerContent("valid_mix.png", "image/png", pngBytes)

        val mixedIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(privateFileUri, selfProviderUri, unreadableUri, validUri)
            )
        }
        val mixedSession = ShareIntentParser.ingestIntentToCache(app, mixedIntent)
        assertNotNull(mixedSession)
        assertEquals(1, mixedSession!!.items.size)
        assertEquals(3, mixedSession.skippedCount)

        // Pure private file:// share must return null session
        val evilOnly = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, privateFileUri)
        }
        assertNull(ShareIntentParser.ingestIntentToCache(app, evilOnly))
    }

    @Test
    fun `ShareImportViewModel filters compatible packs handles full packs inline New Pack Quick Add and openInStudioTarget cleanup`() = runBlocking {
        val repo = app.packRepository
        val fullStaticPack = repo.createPack("Full Static", "SLAP", PackType.STATIC)
        val helperWebp = File(app.cacheDir, "fill_static.webp").apply { writeBytes(createStaticWebpBytes()) }
        repeat(30) {
            repo.saveSticker(fullStaticPack.id, null, helperWebp, null, 0L, bumpVersion = false)
        }
        val openStaticPack = repo.createPack("Open Static", "SLAP", PackType.STATIC)
        val animPack = repo.createPack("Anim Only", "SLAP", PackType.ANIMATED)
        val initialVersion = repo.getPackById(openStaticPack.id)!!.imageDataVersion

        val vm = ShareImportViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vm.uiState.collect {} }
        scope.runCurrent()

        // 1. Ingest single static image -> filters out ANIMATED pack, auto-selects non-full static pack
        val img1 = registerContent("quick1.png", "image/png", createPngBytes(300, 300, Color.RED))
        vm.ingestIntent(Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, img1)
        })
        waitUntil { vm.uiState.value.session != null && !vm.uiState.value.isIngesting }

        val state1 = vm.uiState.value
        assertEquals(setOf(fullStaticPack.id, openStaticPack.id), state1.compatiblePacks.map { it.id }.toSet())
        assertFalse(state1.compatiblePacks.any { it.id == animPack.id })
        assertEquals(openStaticPack.id, state1.selectedPackId)
        assertTrue(state1.canActOnSelectedPack)

        // Selecting full 30/30 pack disables actions cleanly
        vm.selectPack(fullStaticPack.id)
        waitUntil { vm.uiState.value.selectedPackId == fullStaticPack.id }
        assertEquals(0, vm.uiState.value.selectedPackRemainingSlots)
        assertFalse(vm.uiState.value.canActOnSelectedPack)

        // Inline "+ New Pack" creates a compatible STATIC pack and selects it
        vm.createInlinePack("Shared Inline", "Creator")
        waitUntil { vm.uiState.value.selectedPack?.name == "Shared Inline" }
        val inlinePackId = vm.uiState.value.selectedPackId!!
        assertEquals(PackType.STATIC, vm.uiState.value.selectedPack!!.type)

        // Switch back to openStaticPack and run Quick Add
        vm.selectPack(openStaticPack.id)
        waitUntil { vm.uiState.value.selectedPackId == openStaticPack.id }
        var completedPackId: String? = null
        vm.quickAddToSelectedPack { completedPackId = it }
        waitUntil { completedPackId != null }

        assertEquals(openStaticPack.id, completedPackId)
        val updatedOpenPack = repo.getPackById(openStaticPack.id)!!
        assertEquals(1, updatedOpenPack.stickers.size)
        assertEquals(initialVersion + 1, updatedOpenPack.imageDataVersion)
        val addedSticker = updatedOpenPack.stickers.first()
        assertNotNull("Quick Add must persist StaticEditDraft", addedSticker.staticDraft)
        val webpAsset = repo.assetFile(openStaticPack.id, addedSticker.imageFileName)
        val webpInfo = WebpHeaderParser.inspect(webpAsset)
        assertTrue(webpInfo.isValidWebp && !webpInfo.isAnimated)
        assertEquals(512, webpInfo.width)
        assertEquals(512, webpInfo.height)
        assertTrue(WhatsAppConstraints.isValidStaticStickerSize(webpAsset.length()))
        assertNull("Session cleared after Quick Add", vm.uiState.value.session)

        // 2. Multi-share openInStudioTarget retains 1st cached file and deletes unused extra files
        val multi1 = registerContent("studio1.png", "image/png", createPngBytes(200, 200, Color.MAGENTA))
        val multi2 = registerContent("studio2.png", "image/png", createPngBytes(200, 200, Color.CYAN))
        vm.ingestIntent(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(multi1, multi2))
        })
        waitUntil { vm.uiState.value.session?.items?.size == 2 }
        val firstFile = vm.uiState.value.session!!.items[0].cachedFile
        val secondFile = vm.uiState.value.session!!.items[1].cachedFile
        assertTrue(firstFile.exists())
        assertTrue(secondFile.exists())

        val studioTarget = vm.openInStudioTarget()
        testDispatcher.scheduler.runCurrent()
        assertNotNull(studioTarget)
        assertEquals(firstFile.absolutePath, studioTarget!!.second.cachedFile.absolutePath)
        assertTrue("First shared file must remain for Studio", firstFile.exists())
        assertFalse("Extra shared file must be cleaned up", secondFile.exists())
        assertNull(vm.uiState.value.session)
        assertNotNull(repo.getPackById(inlinePackId))

        firstFile.delete()
        collectJob.cancel()
    }

    @Test
    fun `MainActivity manifest registers ACTION_SEND image and video ACTION_SEND_MULTIPLE image CATEGORY_DEFAULT and singleTop`() {
        val pm = app.packageManager

        val sendImage = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val imageResolves = pm.queryIntentActivities(sendImage, PackageManager.MATCH_DEFAULT_ONLY)
        val mainImage = imageResolves.firstOrNull { it.activityInfo.name == MainActivity::class.java.name }
        assertNotNull("MainActivity must resolve ACTION_SEND image/*", mainImage)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, mainImage!!.activityInfo.launchMode)

        val sendVideo = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val videoResolves = pm.queryIntentActivities(sendVideo, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(
            "MainActivity must resolve ACTION_SEND video/*",
            videoResolves.any { it.activityInfo.name == MainActivity::class.java.name }
        )

        val sendMultiple = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val multiResolves = pm.queryIntentActivities(sendMultiple, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(
            "MainActivity must resolve ACTION_SEND_MULTIPLE image/*",
            multiResolves.any { it.activityInfo.name == MainActivity::class.java.name }
        )
    }

    @Test
    fun `ShareImportViewModel Quick Add respects Smart Cutout vs Keep Square toggle and persists preference`() = runBlocking {
        app.userPreferences.clear()
        val repo = app.packRepository
        val pack = repo.createPack("Share Cutout Pack", "SLAP", PackType.STATIC)
        val vm = ShareImportViewModel(app)
        val scope = TestScope(testDispatcher)
        val collectJob = scope.launch { vm.uiState.collect {} }
        scope.runCurrent()

        // Default is Smart Cutout enabled
        assertTrue(vm.uiState.value.useSmartCutout)

        // 1. Quick Add with Smart Cutout enabled + stubbed ML Kit cutout mask
        var cutoutCalls = 0
        vm.cutoutProvider = { src ->
            cutoutCalls++
            val mask = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }
            CutoutResult.Success(mask)
        }

        val uri1 = registerContent("smart_share.png", "image/png", createPngBytes(256, 256, Color.RED))
        vm.ingestIntent(Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri1)
        })
        waitUntil { vm.uiState.value.session != null && !vm.uiState.value.isIngesting }

        var done1: String? = null
        vm.quickAddToSelectedPack { done1 = it }
        waitUntil { done1 != null }

        assertEquals(1, cutoutCalls)
        val smartSticker = repo.getPackById(pack.id)!!.stickers.last()
        val smartDraft = smartSticker.staticDraft
        assertNotNull(smartDraft)
        assertEquals(CutoutMode.SMART_AI, smartDraft!!.cutoutMode)
        assertEquals(8f, smartDraft.outlineWidthPx, 0.01f)
        assertNotNull("Smart Cutout Quick Add should persist mask draft", smartDraft.cutoutMaskFileName)

        // 2. Toggle to Keep Square -> persists preference and skips cutoutProvider
        vm.setUseSmartCutout(false)
        assertFalse(app.userPreferences.getPreferSmartCutout())
        val uri2 = registerContent("square_share.png", "image/png", createPngBytes(256, 256, Color.BLUE))
        vm.ingestIntent(Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri2)
        })
        waitUntil { vm.uiState.value.session != null && !vm.uiState.value.isIngesting }

        var done2: String? = null
        vm.quickAddToSelectedPack { done2 = it }
        waitUntil { done2 != null }

        assertEquals("Keep Square must not invoke cutoutProvider", 1, cutoutCalls)
        val squareSticker = repo.getPackById(pack.id)!!.stickers.last()
        assertEquals(CutoutMode.ORIGINAL, squareSticker.staticDraft?.cutoutMode)
        assertEquals(0f, squareSticker.staticDraft!!.outlineWidthPx, 0.01f)

        collectJob.cancel()
    }
}

class ShareTestContentProvider : ContentProvider() {
    data class Entry(val file: File, val mime: String, val displayName: String)

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val entry = entries[uri] ?: return null
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        cursor.addRow(arrayOf<Any>(entry.displayName, entry.file.length()))
        return cursor
    }

    override fun getType(uri: Uri): String? = entries[uri]?.mime

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val entry = entries[uri] ?: throw FileNotFoundException("Not found: $uri")
        return ParcelFileDescriptor.open(entry.file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private val entries = mutableMapOf<Uri, Entry>()
        fun register(uri: Uri, file: File, mime: String, displayName: String) {
            entries[uri] = Entry(file, mime, displayName)
        }
        fun clear() = entries.clear()
    }
}
