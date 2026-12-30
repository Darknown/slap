package app.slap.stickers.ui.studio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.model.AnimatedSoundMode
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CanvasBackgroundMode
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.FrameFitMode
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PlaybackSpeed
import app.slap.stickers.model.TextOverlayStyle
import app.slap.stickers.ui.components.CenterSnapState
import app.slap.stickers.ui.components.TextSnapHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class StudioDirtyStateAndSnapTest {

    private lateinit var app: SlapApplication
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        app.userPreferences.clear()
        runBlocking { app.packRepository.refresh() }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createStaticWebp(name: String): File = runBlocking {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val file = File(app.cacheDir, name)
        MediaEncoder.encodeStaticStickerWebp(bmp, file)
        bmp.recycle()
        file
    }

    private fun createPng(name: String): File {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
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
    fun `TextSnapHelper snaps softly to center fires haptic only on entry and releases cleanly past threshold`() {
        val threshold = TextSnapHelper.snapThresholdFraction(canvasSizePx = 1000f, thresholdPx = 36f)
        assertEquals(0.036f, threshold, 0.0001f)

        // Outside zone -> no snap
        val s1 = TextSnapHelper.evaluateCenterSnap(0.15f, -0.20f, threshold, CenterSnapState())
        assertEquals(0.15f, s1.offsetXFraction, 0.0001f)
        assertEquals(-0.20f, s1.offsetYFraction, 0.0001f)
        assertFalse(s1.snapState.snappedX)
        assertFalse(s1.snapState.snappedY)
        assertFalse(s1.enteredSnap)

        // Enter X center snap -> snaps X to 0f and signals enteredSnap = true
        val s2 = TextSnapHelper.evaluateCenterSnap(0.02f, -0.20f, threshold, s1.snapState)
        assertEquals(0f, s2.offsetXFraction, 0.0001f)
        assertEquals(-0.20f, s2.offsetYFraction, 0.0001f)
        assertTrue(s2.snapState.snappedX)
        assertFalse(s2.snapState.snappedY)
        assertTrue(s2.enteredSnap)

        // Staying inside X center snap -> stays snapped, does NOT re-trigger haptic
        val s3 = TextSnapHelper.evaluateCenterSnap(-0.01f, -0.18f, threshold, s2.snapState)
        assertEquals(0f, s3.offsetXFraction, 0.0001f)
        assertTrue(s3.snapState.snappedX)
        assertFalse(s3.enteredSnap)

        // Enter Y center snap while X already snapped -> triggers haptic once for Y entry
        val s4 = TextSnapHelper.evaluateCenterSnap(-0.01f, 0.01f, threshold, s3.snapState)
        assertEquals(0f, s4.offsetXFraction, 0.0001f)
        assertEquals(0f, s4.offsetYFraction, 0.0001f)
        assertTrue(s4.snapState.snappedX && s4.snapState.snappedY)
        assertTrue(s4.enteredSnap)

        // Drag past threshold -> releases cleanly to raw coordinates
        val s5 = TextSnapHelper.evaluateCenterSnap(0.06f, -0.07f, threshold, s4.snapState)
        assertEquals(0.06f, s5.offsetXFraction, 0.0001f)
        assertEquals(-0.07f, s5.offsetYFraction, 0.0001f)
        assertFalse(s5.snapState.snappedX)
        assertFalse(s5.snapState.snappedY)
        assertFalse(s5.enteredSnap)
    }

    @Test
    fun `StaticStudioViewModel persists defaults tracks hasUnsavedChanges across edits and clears on save`() = runBlocking {
        app.userPreferences.setCanvasBackgroundMode(CanvasBackgroundMode.WHATSAPP_LIGHT)
        app.userPreferences.setStaticOutlineWidthPx(14f)
        app.userPreferences.setStaticOutlineColorArgb(0xFFCCFF00.toInt())

        val pack = app.packRepository.createPack("Dirty Static", "SLAP", PackType.STATIC)
        val srcFile = createPng("dirty_static_src.png")

        val vm = StaticStudioViewModel(app)
        assertEquals(CanvasBackgroundMode.WHATSAPP_LIGHT, vm.uiState.value.canvasBackground)
        assertEquals(14f, vm.uiState.value.outlineWidthPx, 0.001f)
        assertEquals(0xFFCCFF00.toInt(), vm.uiState.value.outlineColorArgb)
        assertFalse(vm.uiState.value.hasUnsavedChanges)

        // Initialize with shared initialMediaPath keeps hasUnsavedChanges = false
        vm.initialize(pack.id, null, initialMediaPath = srcFile.absolutePath)
        waitUntil { vm.uiState.value.sourceBitmap != null }
        assertFalse("Initial load must not mark dirty", vm.uiState.value.hasUnsavedChanges)

        // Cycling canvas background persists preference but does NOT mark dirty
        vm.cycleCanvasBackground()
        assertEquals(CanvasBackgroundMode.CHECKERBOARD, app.userPreferences.getCanvasBackgroundMode())
        assertFalse(vm.uiState.value.hasUnsavedChanges)

        // Outline change marks dirty and persists default
        vm.setOutlineWidth(10f)
        assertTrue(vm.uiState.value.hasUnsavedChanges)
        assertEquals(10f, app.userPreferences.getStaticOutlineWidthPx(), 0.001f)

        // Save resets hasUnsavedChanges to false
        var saved = false
        vm.saveSticker { saved = true }
        waitUntil { saved }
        assertFalse("Successful save must clear dirty flag", vm.uiState.value.hasUnsavedChanges)

        // Subsequent edits (cutout, text, emoji, sound fx) mark dirty again
        vm.selectCutoutMode(CutoutMode.CIRCLE)
        assertTrue(vm.uiState.value.hasUnsavedChanges)

        val vm2 = StaticStudioViewModel(app)
        val savedStickerId = app.packRepository.getPackById(pack.id)!!.stickers.first().id
        vm2.initialize(pack.id, savedStickerId)
        waitUntil { vm2.uiState.value.sourceBitmap != null }
        assertFalse("Opening existing sticker starts clean", vm2.uiState.value.hasUnsavedChanges)

        vm2.addOrUpdateTextOverlay("SLAP", TextOverlayStyle.IMPACT, 0xFFFFFFFF.toInt(), 0xFF0A0A0C.toInt())
        assertTrue(vm2.uiState.value.hasUnsavedChanges)
        vm2.setSelectedTextTransform(0f, 0f, 1.1f, 5f)
        assertEquals(0f, vm2.uiState.value.textOverlays.first().offsetXFraction, 0.001f)
    }

    @Test
    fun `AnimatedStudioViewModel persists canvas background and tracks hasUnsavedChanges cleanly`() = runBlocking {
        app.userPreferences.setCanvasBackgroundMode(CanvasBackgroundMode.CHECKERBOARD)
        val pack = app.packRepository.createPack("Dirty Anim", "SLAP", PackType.ANIMATED)
        val webp = createStaticWebp("dirty_anim.webp")
        val saved = app.packRepository.saveSticker(pack.id, null, webp, null, 0L)

        val vm = AnimatedStudioViewModel(app)
        assertEquals(CanvasBackgroundMode.CHECKERBOARD, vm.uiState.value.canvasBackground)
        assertFalse(vm.uiState.value.hasUnsavedChanges)

        vm.initialize(pack.id, saved.id)
        waitUntil { vm.uiState.value.sourceFile != null }
        assertFalse("Opening existing animated sticker must start clean", vm.uiState.value.hasUnsavedChanges)

        // Viewport background toggle persists without marking dirty
        vm.cycleCanvasBackground()
        assertEquals(CanvasBackgroundMode.WHATSAPP_DARK, app.userPreferences.getCanvasBackgroundMode())
        assertFalse(vm.uiState.value.hasUnsavedChanges)

        // Speed/loop/frame/text/sound edits mark dirty
        vm.setPlaybackSpeed(PlaybackSpeed.FAST)
        assertTrue(vm.uiState.value.hasUnsavedChanges)

        val vm2 = AnimatedStudioViewModel(app)
        vm2.initialize(pack.id, saved.id)
        waitUntil { vm2.uiState.value.sourceFile != null }
        assertFalse(vm2.uiState.value.hasUnsavedChanges)

        vm2.setFrameFitMode(FrameFitMode.FIT_TRANSPARENT)
        assertTrue(vm2.uiState.value.hasUnsavedChanges)

        val vm3 = AnimatedStudioViewModel(app)
        vm3.initialize(pack.id, saved.id)
        waitUntil { vm3.uiState.value.sourceFile != null }
        assertFalse(vm3.uiState.value.hasUnsavedChanges)

        vm3.setCornerRadiusPx(32)
        assertTrue(vm3.uiState.value.hasUnsavedChanges)

        val vm4 = AnimatedStudioViewModel(app)
        vm4.initialize(pack.id, saved.id)
        waitUntil { vm4.uiState.value.sourceFile != null }
        assertFalse(vm4.uiState.value.hasUnsavedChanges)

        vm4.setLoopMode(LoopMode.BOOMERANG)
        assertTrue(vm4.uiState.value.hasUnsavedChanges)

        val vm5 = AnimatedStudioViewModel(app)
        vm5.initialize(pack.id, saved.id)
        waitUntil { vm5.uiState.value.sourceFile != null }
        assertFalse(vm5.uiState.value.hasUnsavedChanges)

        vm5.selectSoundMode(AnimatedSoundMode.RECORD)
        assertTrue(vm5.uiState.value.hasUnsavedChanges)
        vm5.selectAudioFx(AudioFxPreset.DEEP)
        assertEquals(AudioFxPreset.DEEP, vm5.uiState.value.audioFx)
    }
}
