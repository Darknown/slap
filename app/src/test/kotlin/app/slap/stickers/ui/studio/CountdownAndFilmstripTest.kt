package app.slap.stickers.ui.studio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.media.MediaEncoder
import app.slap.stickers.media.RecordedAudioClip
import app.slap.stickers.media.StartRecordingResult
import app.slap.stickers.media.WhatsAppConstraints
import app.slap.stickers.model.AnimatedSoundMode
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PackType
import app.slap.stickers.model.PlaybackSpeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CountdownAndFilmstripTest {

    private lateinit var app: SlapApplication
    private val testDispatcher = StandardTestDispatcher()

    private class FakeVoiceRecorderGateway(
        var micPermissionGranted: Boolean = true,
        var startResult: StartRecordingResult = StartRecordingResult.Started
    ) : VoiceRecorderGateway {
        var startCalls: Int = 0
        var lastMaxDurationMs: Long? = null
        var stopCalls: Int = 0
        var stopReturnClip: RecordedAudioClip? = null
        var autoStopCallback: ((RecordedAudioClip?) -> Unit)? = null

        override fun hasMicPermission(): Boolean = micPermissionGranted

        override fun startRecording(
            maxDurationMs: Long,
            onAutoStopped: (RecordedAudioClip?) -> Unit
        ): StartRecordingResult {
            startCalls++
            lastMaxDurationMs = maxDurationMs
            autoStopCallback = onAutoStopped
            return startResult
        }

        override fun stopRecording(): RecordedAudioClip? {
            stopCalls++
            return stopReturnClip
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, StickerPackRepository.PACKS_DIR_NAME).deleteRecursively()
        MediaEncoder.workDir(app).deleteRecursively()
        runBlocking { app.packRepository.refresh() }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createAnimatedStickerAndBind(vm: AnimatedStudioViewModel): Unit = runBlocking {
        val pack = app.packRepository.createPack("Countdown Pack", "SLAP", PackType.ANIMATED)
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val webp = File(app.cacheDir, "cd_${System.nanoTime()}.webp")
        MediaEncoder.encodeStaticStickerWebp(bmp, webp)
        bmp.recycle()
        val saved = app.packRepository.saveSticker(pack.id, null, webp, null, 0L)
        vm.initialize(pack.id, saved.id)
        waitUntil { vm.uiState.value.sourceFile != null }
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
    fun `3-2-1 countdown progresses cleanly starts Frame-1 synced preview and enforces voiceoverMaxDurationMs across speed x loop`() {
        val vm = AnimatedStudioViewModel(app)
        val fakeGateway = FakeVoiceRecorderGateway()
        vm.voiceRecorderGateway = fakeGateway
        vm.countdownTickMs = 1_000L
        createAnimatedStickerAndBind(vm)

        // Verify countdown progression 3 -> 2 -> 1 -> null and simultaneous synced recording
        val tokenBefore = vm.uiState.value.previewRestartToken
        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.runCurrent()

        assertEquals(3, vm.uiState.value.voiceCountdownRemaining)
        assertTrue(vm.uiState.value.isCountdownActive)
        assertFalse(vm.uiState.value.isRecording)
        assertFalse(vm.uiState.value.isSyncedPreviewPlaying)
        assertEquals(0, fakeGateway.startCalls)

        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        assertEquals(2, vm.uiState.value.voiceCountdownRemaining)
        assertEquals(0, fakeGateway.startCalls)

        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, vm.uiState.value.voiceCountdownRemaining)
        assertEquals(0, fakeGateway.startCalls)

        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()

        val active = vm.uiState.value
        assertNull(active.voiceCountdownRemaining)
        assertFalse(active.isCountdownActive)
        assertTrue(active.isRecording)
        assertTrue(active.isSyncedPreviewPlaying)
        assertTrue(active.recordingSyncedWithPreview)
        assertEquals(tokenBefore + 1, active.previewRestartToken)
        assertEquals(1, fakeGateway.startCalls)
        assertEquals(active.voiceoverMaxDurationMs, fakeGateway.lastMaxDurationMs)
        assertNull(active.statusMessage)

        vm.stopVoiceRecording()

        // Verify voiceoverMaxDurationMs matches maxDurationMs across speed x loop matrix
        for (speed in PlaybackSpeed.entries) {
            for (loop in LoopMode.entries) {
                vm.setPlaybackSpeed(speed)
                vm.setLoopMode(loop)
                val expectedCap = vm.uiState.value.voiceoverMaxDurationMs
                assertTrue(
                    "voiceoverMaxDurationMs must be in 300..10000 for $speed/$loop",
                    expectedCap in WhatsAppConstraints.MIN_VOICEOVER_DURATION_MS..WhatsAppConstraints.MAX_SOUND_DURATION_MS
                )
                vm.startVoiceRecordingWithCountdown(tickMs = 10L)
                testDispatcher.scheduler.advanceTimeBy(35L)
                testDispatcher.scheduler.runCurrent()
                assertEquals(
                    "Recorder cap mismatch for $speed/$loop",
                    expectedCap,
                    fakeGateway.lastMaxDurationMs
                )
                vm.stopVoiceRecording()
            }
        }
    }

    @Test
    fun `mid-countdown cancellation via cancel button tab switch sound mode switch or stop never starts recording or leaks CancellationException`() {
        val vm = AnimatedStudioViewModel(app)
        val fakeGateway = FakeVoiceRecorderGateway()
        vm.voiceRecorderGateway = fakeGateway
        vm.countdownTickMs = 1_000L
        createAnimatedStickerAndBind(vm)

        // 1. Explicit cancelVoiceCountdown at beat 2
        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.runCurrent()
        assertEquals(3, vm.uiState.value.voiceCountdownRemaining)
        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        assertEquals(2, vm.uiState.value.voiceCountdownRemaining)

        vm.cancelVoiceCountdown()
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        testDispatcher.scheduler.runCurrent()
        assertNull(vm.uiState.value.voiceCountdownRemaining)
        assertNull(vm.uiState.value.statusMessage)
        assertFalse(vm.uiState.value.isRecording)
        assertFalse(vm.uiState.value.isSyncedPreviewPlaying)
        assertEquals(0, fakeGateway.startCalls)

        // 2. Tab switch from SOUND -> TRIM cancels countdown cleanly
        vm.selectTab(AnimatedStudioTab.SOUND)
        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.runCurrent()
        assertEquals(3, vm.uiState.value.voiceCountdownRemaining)
        vm.selectTab(AnimatedStudioTab.TRIM)
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        testDispatcher.scheduler.runCurrent()
        assertNull(vm.uiState.value.voiceCountdownRemaining)
        assertNull(vm.uiState.value.statusMessage)
        assertEquals(0, fakeGateway.startCalls)

        // 3. Sound mode switch cancels countdown cleanly
        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.runCurrent()
        assertEquals(3, vm.uiState.value.voiceCountdownRemaining)
        vm.selectSoundMode(AnimatedSoundMode.MUTE)
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        testDispatcher.scheduler.runCurrent()
        assertNull(vm.uiState.value.voiceCountdownRemaining)
        assertNull(vm.uiState.value.statusMessage)
        assertEquals(0, fakeGateway.startCalls)

        // 4. stopVoiceRecording during countdown cancels cleanly
        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.runCurrent()
        assertEquals(3, vm.uiState.value.voiceCountdownRemaining)
        vm.stopVoiceRecording()
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        testDispatcher.scheduler.runCurrent()
        assertNull(vm.uiState.value.voiceCountdownRemaining)
        assertNull(vm.uiState.value.statusMessage)
        assertEquals(0, fakeGateway.startCalls)
    }

    @Test
    fun `missing mic permission aborts immediately before countdown starts`() {
        val vm = AnimatedStudioViewModel(app)
        val fakeGateway = FakeVoiceRecorderGateway(micPermissionGranted = false)
        vm.voiceRecorderGateway = fakeGateway
        vm.countdownTickMs = 1_000L

        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        testDispatcher.scheduler.runCurrent()

        assertNull(vm.uiState.value.voiceCountdownRemaining)
        assertFalse(vm.uiState.value.isRecording)
        assertFalse(vm.uiState.value.isSyncedPreviewPlaying)
        assertEquals(0, fakeGateway.startCalls)
        assertEquals(
            "Microphone permission is required to record voice.",
            vm.uiState.value.statusMessage
        )
    }

    @Test
    fun `manual stop and auto-stop reset synced preview and apply latency trim window plus FFmpeg -ss offset`() {
        // Pure unit verification of computeVoiceoverLatencyTrimWindow edge cases
        assertEquals(
            120L to 3_000L,
            WhatsAppConstraints.computeVoiceoverLatencyTrimWindow(
                recordedDurationMs = 3_000L,
                maxWindowMs = 5_000L,
                latencyTrimMs = 120L
            )
        )
        assertEquals(
            50L to 350L,
            WhatsAppConstraints.computeVoiceoverLatencyTrimWindow(
                recordedDurationMs = 350L,
                maxWindowMs = 5_000L,
                latencyTrimMs = 120L
            )
        )
        assertEquals(
            0L to 280L,
            WhatsAppConstraints.computeVoiceoverLatencyTrimWindow(
                recordedDurationMs = 280L,
                maxWindowMs = 5_000L,
                latencyTrimMs = 120L
            )
        )
        assertEquals(
            0L to 3_000L,
            WhatsAppConstraints.computeVoiceoverLatencyTrimWindow(
                recordedDurationMs = 3_000L,
                maxWindowMs = 5_000L,
                latencyTrimMs = 0L
            )
        )

        // Verify FFmpeg Opus command emits -ss 0.120 for 120ms latency offset
        val opusCmd = WhatsAppConstraints.buildOpusSoundCommand(
            inputPath = "/tmp/voice.m4a",
            outputPath = "/tmp/out.opus",
            startSec = 0.120,
            durationSec = 2.880
        )
        assertTrue("Expected -ss 0.120 in command: $opusCmd", opusCmd.contains("-ss 0.120 "))

        // ViewModel manual stop & auto-stop transitions
        val vm = AnimatedStudioViewModel(app)
        val fakeGateway = FakeVoiceRecorderGateway()
        vm.voiceRecorderGateway = fakeGateway
        vm.countdownTickMs = 10L
        createAnimatedStickerAndBind(vm)

        val clipFile1 = File(app.cacheDir, "voice_manual.m4a").apply { writeBytes(ByteArray(2048) { 0x11 }) }
        fakeGateway.stopReturnClip = RecordedAudioClip(clipFile1, 3_000L, listOf(0.4f, 0.7f))

        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.advanceTimeBy(40L)
        testDispatcher.scheduler.runCurrent()
        assertTrue(vm.uiState.value.isSyncedPreviewPlaying)
        assertTrue(vm.uiState.value.recordingSyncedWithPreview)

        vm.stopVoiceRecording()
        testDispatcher.scheduler.runCurrent()
        assertFalse(vm.uiState.value.isRecording)
        assertFalse(vm.uiState.value.isSyncedPreviewPlaying)
        assertFalse(vm.uiState.value.recordingSyncedWithPreview)
        assertEquals(120L, vm.uiState.value.customAudioTrimStartMs)
        assertEquals(3_000L, vm.uiState.value.customAudioTrimEndMs)

        // Auto-stop path with custom 0ms latency trim
        vm.setMicLatencyTrimMs(0L)
        vm.startVoiceRecordingWithCountdown()
        testDispatcher.scheduler.advanceTimeBy(40L)
        testDispatcher.scheduler.runCurrent()
        assertTrue(vm.uiState.value.isSyncedPreviewPlaying)

        val clipFile2 = File(app.cacheDir, "voice_auto.m4a").apply { writeBytes(ByteArray(2048) { 0x22 }) }
        fakeGateway.autoStopCallback!!.invoke(RecordedAudioClip(clipFile2, 2_500L, listOf(0.5f)))
        testDispatcher.scheduler.runCurrent()

        assertFalse(vm.uiState.value.isRecording)
        assertFalse(vm.uiState.value.isSyncedPreviewPlaying)
        assertFalse(vm.uiState.value.recordingSyncedWithPreview)
        assertEquals(0L, vm.uiState.value.customAudioTrimStartMs)
        assertEquals(2_500L, vm.uiState.value.customAudioTrimEndMs)
    }

    @Test
    fun `filmstrip sample times downsampling graceful fallback and CancellationException rethrow`() = runBlocking {
        // 1. Midpoint non-EOF monotonic timestamps
        assertTrue(MediaEncoder.computeFilmstripSampleTimesUs(5_000L, 0).isEmpty())
        val times = MediaEncoder.computeFilmstripSampleTimesUs(5_000L, 8)
        assertEquals(8, times.size)
        for (i in 1 until times.size) {
            assertTrue("Expected strictly monotonic times: $times", times[i] > times[i - 1])
        }
        assertTrue("First sample must be > 0 (midpoint)", times.first() > 0L)
        assertTrue("Last sample must be strictly before EOF", times.last() <= (5_000L - 16L) * 1000L)

        // Short 300ms clip stays bounded and monotonic
        val shortTimes = MediaEncoder.computeFilmstripSampleTimesUs(300L, 6)
        assertEquals(6, shortTimes.size)
        assertTrue(shortTimes.last() <= (300L - 16L) * 1000L)

        // 2. API 26 oversized bitmap downsampling & recycling
        val hugeBmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val scaled = MediaEncoder.downsampleFilmstripFrame(hugeBmp, maxDimPx = 144)
        assertNotSame(hugeBmp, scaled)
        assertTrue("Original oversized bitmap must be recycled", hugeBmp.isRecycled)
        assertFalse(scaled.isRecycled)
        assertEquals(144, scaled.width)
        assertEquals(81, scaled.height)
        scaled.recycle()

        // Already-small bitmap returned as-is without recycling
        val smallBmp = Bitmap.createBitmap(100, 80, Bitmap.Config.ARGB_8888)
        val same = MediaEncoder.downsampleFilmstripFrame(smallBmp, maxDimPx = 144)
        assertSame(smallBmp, same)
        assertFalse(smallBmp.isRecycled)
        smallBmp.recycle()

        // 3. Missing & corrupt file degrade gracefully to emptyList()
        val missing = File(app.cacheDir, "missing_filmstrip.mp4")
        assertTrue(MediaEncoder.extractFilmstripThumbnails(missing, 5_000L, 8).isEmpty())

        val corrupt = File(app.cacheDir, "corrupt_filmstrip.mp4").apply {
            writeBytes("not a valid mp4".toByteArray())
        }
        assertTrue(MediaEncoder.extractFilmstripThumbnails(corrupt, 5_000L, 8).isEmpty())

        // 4. Pre-cancelled coroutine rethrows CancellationException
        val parentJob = Job()
        parentJob.cancel()
        var caughtCancellation = false
        val child = launch(parentJob) {
            try {
                MediaEncoder.extractFilmstripThumbnails(corrupt, 5_000L, 8)
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
                caughtCancellation = true
                throw CancellationException("rethrow")
            }
        }
        child.join()
        // Also verify direct invocation inside cancelled context throws CancellationException
        try {
            kotlinx.coroutines.withContext(Job().apply { cancel() }) {
                MediaEncoder.extractFilmstripThumbnails(corrupt, 5_000L, 8)
            }
            fail("Expected CancellationException on cancelled context")
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)
    }
}
