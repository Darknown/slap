package app.slap.stickers.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.CutoutMode
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PlaybackSpeed
import app.slap.stickers.ui.detail.PackDetailViewModel
import app.slap.stickers.ui.studio.AnimatedStudioViewModel
import app.slap.stickers.ui.studio.StaticStudioViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
class ViewModelStateAndCoroutineTest {

    private lateinit var app: SlapApplication
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        runBlocking { app.packRepository.refresh() }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createRealStaticWebp(name: String): File = runBlocking {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(80, 140, 240))
        }
        val file = File(app.cacheDir, name)
        MediaEncoder.encodeStaticStickerWebp(bmp, file)
        bmp.recycle()
        file
    }

    private fun createRealPng(name: String): File {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(220, 60, 100))
        }
        val file = File(app.cacheDir, name)
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.runCurrent()
            if (predicate()) return
            Thread.sleep(15L)
        }
        testDispatcher.scheduler.runCurrent()
    }

    @Test
    fun `StaticStudioViewModel rapid setOutlineWidth cancels prior jobs with zero CancellationException statusMessage`() = runBlocking {
        val pack = app.packRepository.createPack("VM Static", "SLAP", PackType.STATIC)
        val webp = createRealStaticWebp("vm_static.webp")
        val png = createRealPng("vm_static_src.png")
        val saved = app.packRepository.saveSticker(
            packId = pack.id,
            stickerId = null,
            webpFile = webp,
            soundOpusFile = null,
            soundDurationMs = 0L,
            draftSourcePng = png
        )

        val vm = StaticStudioViewModel(app)
        vm.initialize(pack.id, saved.id)
        waitUntil { vm.uiState.value.sourceBitmap != null }
        assertNotNull("Expected sourceBitmap loaded", vm.uiState.value.sourceBitmap)

        // Rapid slider drag: 10 calls within debounce window cancelling prior renderJobs
        for (i in 1..10) {
            vm.setOutlineWidth(i * 2f)
            testDispatcher.scheduler.advanceTimeBy(15L)
            testDispatcher.scheduler.runCurrent()
        }

        // Advance past 50ms debounce and wait for real Dispatchers.Default render to finish
        testDispatcher.scheduler.advanceTimeBy(80L)
        waitUntil { vm.uiState.value.renderedPreview != null }

        assertEquals(20f, vm.uiState.value.outlineWidthPx, 0.01f)
        assertNull("Rapid outline cancellation must NEVER set statusMessage", vm.uiState.value.statusMessage)
        assertNotNull("Debounced preview must render cleanly", vm.uiState.value.renderedPreview)

        // Test selectCutoutMode transitions without error
        vm.selectCutoutMode(CutoutMode.CIRCLE)
        testDispatcher.scheduler.runCurrent()
        assertEquals(CutoutMode.CIRCLE, vm.uiState.value.cutoutMode)
        vm.selectCutoutMode(CutoutMode.ROUNDED_SQUARE)
        testDispatcher.scheduler.runCurrent()
        assertEquals(CutoutMode.ROUNDED_SQUARE, vm.uiState.value.cutoutMode)
        vm.selectCutoutMode(CutoutMode.ORIGINAL)
        testDispatcher.scheduler.runCurrent()
        assertEquals(CutoutMode.ORIGINAL, vm.uiState.value.cutoutMode)
        assertNull(vm.uiState.value.statusMessage)
    }

    @Test
    fun `StaticStudioViewModel enforces emoji 1 to 3 clamping 180s audio trim under 10s and audioFx selection`() = runBlocking {
        val pack = app.packRepository.createPack("VM Audio", "SLAP", PackType.STATIC)
        val webp = createRealStaticWebp("vm_audio.webp")
        val opus = File(app.cacheDir, "vm_audio.opus").apply { writeBytes(ByteArray(12_000) { 0x41 }) }
        val saved = app.packRepository.saveSticker(
            packId = pack.id,
            stickerId = null,
            webpFile = webp,
            soundOpusFile = opus,
            soundDurationMs = 180_000L // 3-minute track metadata
        )

        val vm = StaticStudioViewModel(app)

        // Emoji clamping
        vm.setEmojis(listOf("🔥", "😂", "💀", "🚀", "🔥"))
        assertEquals(listOf("🔥", "😂", "💀"), vm.uiState.value.emojis)
        vm.setEmojis(listOf("   ", ""))
        assertEquals(listOf("🔥"), vm.uiState.value.emojis)

        // Audio FX selection before audio loaded
        vm.selectAudioFx(AudioFxPreset.CHIPMUNK)
        assertEquals(AudioFxPreset.CHIPMUNK, vm.uiState.value.audioFx)
        vm.selectAudioFx(AudioFxPreset.BASS_BOOST)
        assertEquals(AudioFxPreset.BASS_BOOST, vm.uiState.value.audioFx)

        // Initialize with 180s audio sticker and verify <= 10s trim enforcement
        vm.initialize(pack.id, saved.id)
        waitUntil { vm.uiState.value.audioDurationMs == 180_000L }

        vm.updateAudioTrim(startMs = 45_000L, endMs = 120_000L)
        assertEquals(45_000L, vm.uiState.value.audioTrimStartMs)
        assertEquals(55_000L, vm.uiState.value.audioTrimEndMs)
        assertTrue(vm.uiState.value.audioTrimEndMs - vm.uiState.value.audioTrimStartMs <= WhatsAppConstraints.MAX_SOUND_DURATION_MS)

        vm.updateAudioTrim(startMs = -1_000L, endMs = 50L)
        assertEquals(0L, vm.uiState.value.audioTrimStartMs)
        assertEquals(300L, vm.uiState.value.audioTrimEndMs)
        assertNull(vm.uiState.value.statusMessage)
    }

    @Test
    fun `AnimatedStudioViewModel defaults audioMaxWindowMs to 10s when no video loaded and clamps speed x loop trim`() = runBlocking {
        val vm = AnimatedStudioViewModel(app)

        // Regression guard for BUG-11: before any video is loaded, audioMaxWindowMs must be 10_000ms (not 1_000ms)
        assertEquals(WhatsAppConstraints.MAX_SOUND_DURATION_MS, vm.uiState.value.audioMaxWindowMs)

        // Emoji clamping
        vm.setEmojis(listOf("⚡", "🎶", "🔥", "😎"))
        assertEquals(listOf("⚡", "🎶", "🔥"), vm.uiState.value.emojis)
        vm.setEmojis(emptyList())
        assertEquals(listOf("🔥"), vm.uiState.value.emojis)

        // Bind existing animated sticker (sets sourceDurationMs = 5_000L, trimEndMs = 5_000L)
        val pack = app.packRepository.createPack("VM Anim", "SLAP", PackType.ANIMATED)
        val animWebp = createRealStaticWebp("vm_anim.webp")
        val saved = app.packRepository.saveSticker(pack.id, null, animWebp, null, 0L)

        vm.initialize(pack.id, saved.id)
        waitUntil { vm.uiState.value.sourceFile != null }
        assertEquals(5_000L, vm.uiState.value.sourceDurationMs)

        // Sweep every PlaybackSpeed x LoopMode pair and verify dynamic trim clamping keeps output <= 10_000ms
        for (speed in PlaybackSpeed.entries) {
            for (loop in LoopMode.entries) {
                vm.setPlaybackSpeed(speed)
                vm.setLoopMode(loop)
                vm.updateTrimRange(0L, 10_000L)

                val state = vm.uiState.value
                assertTrue(
                    "trimEndMs - trimStartMs (${state.trimmedDurationMs}) must be <= maxSourceSpanMs (${state.maxSourceSpanMs}) for $speed/$loop",
                    state.trimEndMs - state.trimStartMs <= state.maxSourceSpanMs
                )
                assertTrue(
                    "effectiveOutputDurationMs (${state.effectiveOutputDurationMs}) must be <= 10_000ms for $speed/$loop",
                    state.effectiveOutputDurationMs in 250L..WhatsAppConstraints.MAX_ANIMATED_DURATION_MS
                )
            }
        }

        // Specifically verify 0.5x + BOOMERANG clamps 5s clip down to 2.5s source -> 10s output
        vm.setPlaybackSpeed(PlaybackSpeed.HALF)
        vm.setLoopMode(LoopMode.BOOMERANG)
        assertEquals(2_500L, vm.uiState.value.maxSourceSpanMs)
        assertEquals(2_500L, vm.uiState.value.trimEndMs)
        assertEquals(10_000L, vm.uiState.value.effectiveOutputDurationMs)
    }

    @Test
    fun `PackDetailViewModel transitions isLoading from true to false cleanly when bound to a real pack`() = runBlocking {
        val pack = app.packRepository.createPack("Detail Load Pack", "SLAP", PackType.STATIC)
        val vm = PackDetailViewModel(app)

        val scope = TestScope(testDispatcher)
        val states = mutableListOf<Boolean>()
        val collectJob = scope.launch {
            vm.uiState.collect { states.add(it.isLoading) }
        }
        scope.runCurrent()

        // Initially loading before bindPack
        assertTrue("Initial PackDetailUiState must be isLoading=true", vm.uiState.value.isLoading)

        vm.bindPack(pack.id)
        waitUntil { !vm.uiState.value.isLoading && vm.uiState.value.pack?.id == pack.id }

        assertFalse("PackDetailUiState must transition to isLoading=false", vm.uiState.value.isLoading)
        assertEquals(pack.id, vm.uiState.value.pack?.id)
        assertEquals("Detail Load Pack", vm.uiState.value.pack?.name)
        assertTrue("Expected loading transition true -> false, got: $states", states.first() && !states.last())

        collectJob.cancel()
    }
}
