package app.slap.stickers.media

import app.slap.stickers.model.AudioFxPreset
import app.slap.stickers.model.LoopMode
import app.slap.stickers.model.PlaybackSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppConstraintsTest {

    @Test
    fun `constants match official WhatsApp sticker and sound limits`() {
        assertEquals(512, WhatsAppConstraints.STICKER_DIMENSION_PX)
        assertEquals(96, WhatsAppConstraints.TRAY_ICON_DIMENSION_PX)
        assertEquals(100 * 1024L, WhatsAppConstraints.MAX_STATIC_STICKER_BYTES)
        assertEquals(500 * 1024L, WhatsAppConstraints.MAX_ANIMATED_STICKER_BYTES)
        assertEquals(50 * 1024L, WhatsAppConstraints.MAX_TRAY_ICON_BYTES)
        assertEquals(256 * 1024L, WhatsAppConstraints.MAX_SOUND_BYTES)
        assertEquals(10_000L, WhatsAppConstraints.MAX_ANIMATED_DURATION_MS)
        assertEquals(10_000L, WhatsAppConstraints.MAX_SOUND_DURATION_MS)
        assertEquals(3, WhatsAppConstraints.MIN_STICKERS_PER_PACK)
        assertEquals(30, WhatsAppConstraints.MAX_STICKERS_PER_PACK)
    }

    @Test
    fun `size validators enforce exact WhatsApp limits and reject zero or negative bytes`() {
        assertFalse(WhatsAppConstraints.isValidStaticStickerSize(0L))
        assertFalse(WhatsAppConstraints.isValidStaticStickerSize(-1L))
        assertTrue(WhatsAppConstraints.isValidStaticStickerSize(1L))
        assertTrue(WhatsAppConstraints.isValidStaticStickerSize(100 * 1024L))
        assertFalse(WhatsAppConstraints.isValidStaticStickerSize(100 * 1024L + 1))

        assertFalse(WhatsAppConstraints.isValidAnimatedStickerSize(0L))
        assertTrue(WhatsAppConstraints.isValidAnimatedStickerSize(500 * 1024L))
        assertFalse(WhatsAppConstraints.isValidAnimatedStickerSize(500 * 1024L + 1))

        assertFalse(WhatsAppConstraints.isValidTrayIconSize(0L))
        assertTrue(WhatsAppConstraints.isValidTrayIconSize(50 * 1024L))
        assertFalse(WhatsAppConstraints.isValidTrayIconSize(50 * 1024L + 1))

        assertFalse(WhatsAppConstraints.isValidSoundSize(0L))
        assertTrue(WhatsAppConstraints.isValidSoundSize(256 * 1024L))
        assertFalse(WhatsAppConstraints.isValidSoundSize(256 * 1024L + 1))
    }

    @Test
    fun `sound filename validation rejects path traversal and non-opus extensions`() {
        assertTrue(WhatsAppConstraints.isValidSoundFileName("stk_123.opus"))
        assertTrue(WhatsAppConstraints.isValidSoundFileName("STK_123.OPUS"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("stk_123.m4a"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("../evil.opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("dir/evil.opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("dir\\evil.opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("a".repeat(129) + ".opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName(""))
        assertFalse(WhatsAppConstraints.isValidSoundFileName(null))
    }

    @Test
    fun `opus sound command chains aresample after loudnorm strips non-audio streams and avoids deprecated flags`() {
        val cmd = WhatsAppConstraints.buildOpusSoundCommand(
            inputPath = "/cache/input.m4a",
            outputPath = "/cache/out.opus",
            startSec = 0.0,
            durationSec = 10.0,
            bitrateKbps = 32
        )

        assertTrue(cmd.contains("-y"))
        assertTrue(cmd.contains("-vn -sn -dn"))
        assertTrue(cmd.contains("-t 10"))
        assertTrue(cmd.contains("-ac 1"))
        assertTrue(cmd.contains("-af \"loudnorm,aresample=48000:async=1:first_pts=0\""))
        assertTrue(cmd.contains("-c:a libopus"))
        assertTrue(cmd.contains("-b:a 32k"))
        assertTrue(cmd.contains("-map_metadata -1"))
        assertFalse(cmd.contains("-preset"))
        assertFalse(cmd.contains("-vsync"))
        assertTrue(cmd.endsWith("\"/cache/out.opus\""))
    }

    @Test
    fun `opus sound command covers all AudioFxPreset PlaybackSpeed and LoopMode combinations safely`() {
        for (fx in AudioFxPreset.entries) {
            for (speed in PlaybackSpeed.entries) {
                for (loop in LoopMode.entries) {
                    val cmd = WhatsAppConstraints.buildOpusSoundCommand(
                        inputPath = "/cache/song.mp3",
                        outputPath = "/cache/out.opus",
                        startSec = 15.5,
                        durationSec = 25.0, // intentionally oversized to test <= 10s clamping
                        bitrateKbps = 32,
                        fxPreset = fx,
                        speed = speed,
                        loopMode = loop
                    )

                    assertTrue("Missing -vn -sn -dn for $fx/$speed/$loop: $cmd", cmd.contains("-vn -sn -dn"))
                    assertTrue("Missing mono -ac 1 for $fx/$speed/$loop: $cmd", cmd.contains("-ac 1"))
                    assertTrue("Missing libopus for $fx/$speed/$loop: $cmd", cmd.contains("-c:a libopus"))
                    assertTrue("Missing 32k bitrate for $fx/$speed/$loop: $cmd", cmd.contains("-b:a 32k"))
                    assertTrue("Missing -map_metadata -1 for $fx/$speed/$loop: $cmd", cmd.contains("-map_metadata -1"))
                    assertTrue("Missing -ss for $fx/$speed/$loop: $cmd", cmd.contains("-ss 15.500 "))
                    assertTrue(
                        "Must end FX chain with loudnorm,aresample=48000:async=1:first_pts=0 for $fx/$speed/$loop: $cmd",
                        cmd.contains("loudnorm,aresample=48000:async=1:first_pts=0")
                    )
                    assertFalse("Must not contain deprecated -preset: $cmd", cmd.contains("-preset"))
                    assertFalse("Must not contain deprecated -vsync: $cmd", cmd.contains("-vsync"))
                    assertFalse("Must not use uncompiled rubberband filter: $cmd", cmd.contains("rubberband"))

                    // Verify -t <= 10.000
                    val tMatch = Regex("""-t ([0-9]+(?:\.[0-9]+)?)""").find(cmd)
                    assertTrue("Missing -t flag in $cmd", tMatch != null)
                    val tVal = tMatch!!.groupValues[1].toDouble()
                    assertTrue("Output duration $tVal must be in (0, 10.0] for $fx/$speed/$loop", tVal in 0.1..10.0)

                    when (fx) {
                        AudioFxPreset.CHIPMUNK -> {
                            val preResampleIdx = cmd.indexOf("aresample=48000,asetrate=67200")
                            assertTrue("CHIPMUNK must prepend aresample=48000 before asetrate: $cmd", preResampleIdx >= 0)
                            assertTrue("CHIPMUNK must compensate tempo: $cmd", cmd.contains("atempo=0.7143"))
                        }
                        AudioFxPreset.DEEP -> {
                            val preResampleIdx = cmd.indexOf("aresample=48000,asetrate=34560")
                            assertTrue("DEEP must prepend aresample=48000 before asetrate: $cmd", preResampleIdx >= 0)
                            assertTrue("DEEP must compensate tempo: $cmd", cmd.contains("atempo=1.3889"))
                        }
                        AudioFxPreset.BASS_BOOST -> {
                            assertTrue("BASS_BOOST must use bass+alimiter: $cmd", cmd.contains("bass=g=11:f=100:w=0.6,alimiter="))
                        }
                        AudioFxPreset.NORMAL -> {
                            assertFalse("NORMAL must not contain asetrate: $cmd", cmd.contains("asetrate="))
                        }
                    }

                    when (loop) {
                        LoopMode.BOOMERANG -> {
                            assertTrue("BOOMERANG must use -filter_complex: $cmd", cmd.contains("-filter_complex"))
                            assertTrue("BOOMERANG must use asplit=2 + areverse + concat: $cmd", cmd.contains("asplit=2") && cmd.contains("areverse") && cmd.contains("concat=n=2:v=0:a=1"))
                            assertTrue("BOOMERANG must map [aout]: $cmd", cmd.contains("-map \"[aout]\""))
                        }
                        LoopMode.REVERSE -> {
                            assertTrue("REVERSE must include areverse: $cmd", cmd.contains("areverse,"))
                        }
                        LoopMode.NORMAL -> {
                            assertFalse("NORMAL loop must not include areverse: $cmd", cmd.contains("areverse"))
                        }
                    }

                    if (speed != PlaybackSpeed.NORMAL) {
                        assertTrue("Speed $speed must emit atempo: $cmd", cmd.contains("atempo=${WhatsAppConstraints.formatSeconds(speed.factor)}"))
                    }
                }
            }
        }
    }

    @Test
    fun `animated compression tiers step down monotonically from 15fps q75 to 8fps q30`() {
        val tiers = WhatsAppConstraints.ANIMATED_COMPRESSION_TIERS
        assertEquals(AnimatedEncodingTier(15, 75), tiers[0])
        assertEquals(AnimatedEncodingTier(12, 60), tiers[1])
        assertEquals(AnimatedEncodingTier(10, 45), tiers[2])
        assertEquals(AnimatedEncodingTier(8, 30), tiers[3])
        assertEquals(AnimatedEncodingTier(6, 20), tiers[4])
    }

    @Test
    fun `animated webp command validates all speed and loop combinations for FFmpeg 8 invariants`() {
        val tier = AnimatedEncodingTier(fps = 12, quality = 60)
        for (speed in PlaybackSpeed.entries) {
            for (loop in LoopMode.entries) {
                val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
                    inputPath = "/cache/clip.mp4",
                    outputPath = "/cache/out.webp",
                    startSec = 4.25,
                    durationSec = 18.0, // oversized to assert clamping <= 10.0s
                    firstFrameOffsetSec = 1.0,
                    tier = tier,
                    squareCrop = true,
                    cornerRadiusPx = 28,
                    overlayPngPath = "/cache/overlay.png",
                    speed = speed,
                    loopMode = loop,
                    isGifInput = false
                )

                // Zero deprecated FFmpeg 8 flags
                assertFalse("No -preset allowed: $cmd", cmd.contains("-preset"))
                assertFalse("No -vsync allowed: $cmd", cmd.contains("-vsync"))
                assertTrue("Must use -fps_mode passthrough: $cmd", cmd.contains("-fps_mode passthrough"))
                assertTrue("Must output webp: $cmd", cmd.contains("-f webp"))

                // Fast pre-input -ss for non-GIF inputs
                val ssIdx = cmd.indexOf("-ss 4.250")
                val inputIdx = cmd.indexOf("-i \"/cache/clip.mp4\"")
                assertTrue("Non-GIF must place -ss before -i: $cmd", ssIdx in 0 until inputIdx)

                // No duplicate [0:v] reuse
                val inputRefCount = Regex("""\[0:v]""").findAll(cmd).count()
                assertEquals("Must reference [0:v] exactly once for $speed/$loop: $cmd", 1, inputRefCount)

                // Monotonic setpts=N/(fps*TB)
                assertTrue(
                    "Must emit monotonic setpts=N/(12*TB) for $speed/$loop: $cmd",
                    cmd.contains("setpts=N/(12*TB)[timed]")
                )

                // scale=512:512 and fps= MUST appear BEFORE reverse
                val fpsIdx = cmd.indexOf("fps=12")
                val scaleIdx = cmd.indexOf("scale=512:512")
                assertTrue("Missing fps=12: $cmd", fpsIdx >= 0)
                assertTrue("Missing scale=512:512: $cmd", scaleIdx >= 0)
                if (loop == LoopMode.REVERSE || loop == LoopMode.BOOMERANG) {
                    val revIdx = cmd.indexOf("reverse")
                    assertTrue("Missing reverse for $loop: $cmd", revIdx > 0)
                    assertTrue("fps= must precede reverse for $speed/$loop: $cmd", fpsIdx < revIdx)
                    assertTrue("scale=512:512 must precede reverse for $speed/$loop: $cmd", scaleIdx < revIdx)
                }

                // Overlay uses eof_action=repeat
                assertTrue(
                    "Overlay must specify overlay=0:0:format=auto:eof_action=repeat: $cmd",
                    cmd.contains("overlay=0:0:format=auto:eof_action=repeat[out]")
                )
                assertTrue("Final map must point to [out]: $cmd", cmd.contains("-map \"[out]\""))

                // -t strictly <= 10.000
                val tMatch = Regex("""-t ([0-9]+\.[0-9]+)""").find(cmd)
                assertTrue("Missing -t flag: $cmd", tMatch != null)
                val outSec = tMatch!!.groupValues[1].toDouble()
                assertTrue("Output duration $outSec must be <= 10.0 for $speed/$loop", outSec in 0.25..10.0)
            }
        }
    }

    @Test
    fun `animated webp command does NOT place pre-input -ss for GIF sources`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/cache/loop.gif",
            outputPath = "/cache/out.webp",
            startSec = 2.0,
            durationSec = 3.0,
            firstFrameOffsetSec = 0.0,
            tier = AnimatedEncodingTier(15, 75),
            squareCrop = true,
            cornerRadiusPx = 0,
            isGifInput = true
        )
        assertFalse("GIF input must not use fast pre-input -ss: $cmd", cmd.contains("-ss "))
        assertTrue("GIF input must trim inside filtergraph: $cmd", cmd.contains("trim=start=2.000:duration=3.000"))
    }

    @Test
    fun `animated webp command rotates loop when first frame offset is set`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/cache/clip.mp4",
            outputPath = "/cache/out.webp",
            startSec = 1.0,
            durationSec = 5.0,
            firstFrameOffsetSec = 2.0,
            tier = AnimatedEncodingTier(15, 75),
            squareCrop = true,
            cornerRadiusPx = 0
        )

        assertTrue(cmd.contains("concat=n=2:v=1:a=0[base]"))
        assertTrue(cmd.contains("[base]setpts=N/(15*TB)[timed]"))
        assertTrue(cmd.contains("-c:v libwebp_anim"))
        assertTrue(cmd.contains("-q:v 75"))
        assertTrue(cmd.contains("fps=15"))
        assertTrue(cmd.contains("crop=512:512"))
    }

    @Test
    fun `animated webp fit mode pads transparent alpha instead of cropping`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/cache/clip.mp4",
            outputPath = "/cache/out.webp",
            startSec = 0.0,
            durationSec = 4.0,
            firstFrameOffsetSec = 0.0,
            tier = AnimatedEncodingTier(12, 60),
            squareCrop = false,
            cornerRadiusPx = 32
        )

        assertTrue(cmd.contains("pad=512:512:(ow-iw)/2:(oh-ih)/2:color=0x00000000"))
        assertTrue(cmd.contains("geq="))
        assertTrue(cmd.contains("-q:v 60"))
    }

    @Test
    fun `short 2-second video animated webp command clamps cleanly and uses FFmpeg 8 flags`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/cache/short_2s.mp4",
            outputPath = "/cache/short_2s.webp",
            startSec = 0.0,
            durationSec = 2.0,
            firstFrameOffsetSec = 0.0,
            tier = AnimatedEncodingTier(15, 75),
            squareCrop = true,
            cornerRadiusPx = 0
        )
        assertFalse(cmd.contains("-preset"))
        assertFalse(cmd.contains("-vsync"))
        assertTrue(cmd.contains("-c:v libwebp_anim -lossless 0 -compression_level 4 -q:v 75 -loop 0 -an -fps_mode passthrough"))
        assertTrue(cmd.contains("-f webp"))
        assertTrue(cmd.contains("duration=2.000"))
        assertTrue(cmd.contains("-t 2.000"))
    }

    @Test
    fun `animated webp command supports libwebp fallback codec`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/cache/clip.mp4",
            outputPath = "/cache/clip.webp",
            startSec = 0.0,
            durationSec = 3.0,
            firstFrameOffsetSec = 0.0,
            tier = AnimatedEncodingTier(12, 60),
            squareCrop = true,
            cornerRadiusPx = 0,
            videoCodec = "libwebp"
        )
        assertFalse(cmd.contains("-preset"))
        assertTrue(cmd.contains("-c:v libwebp -lossless 0 -compression_level 4 -q:v 60 -loop 0 -an -fps_mode passthrough"))
        assertTrue(cmd.contains("-f webp"))
    }

    @Test
    fun `maxAnimatedSourceSpanMs and effectiveAnimatedOutputDurationSec never exceed 10 seconds across all speed x loop pairs`() {
        for (speed in PlaybackSpeed.entries) {
            for (loop in LoopMode.entries) {
                val maxSpanMs = WhatsAppConstraints.maxAnimatedSourceSpanMs(speed, loop)
                assertTrue("maxSpanMs must be in [300, 20000] for $speed/$loop", maxSpanMs in 300L..20_000L)

                val outAtMax = WhatsAppConstraints.effectiveAnimatedOutputDurationSec(
                    sourceSpanSec = maxSpanMs / 1000.0,
                    speed = speed,
                    loopMode = loop
                )
                assertTrue("Effective output at maxSpan ($outAtMax) must be <= 10.0s for $speed/$loop", outAtMax <= 10.0 + 1e-6)
                assertEquals(10.0, outAtMax, 0.01)

                val outAtHuge = WhatsAppConstraints.effectiveAnimatedOutputDurationSec(
                    sourceSpanSec = 120.0,
                    speed = speed,
                    loopMode = loop
                )
                assertEquals("Huge source must clamp to 10.0s", 10.0, outAtHuge, 1e-6)

                val outAtTiny = WhatsAppConstraints.effectiveAnimatedOutputDurationSec(
                    sourceSpanSec = 0.0,
                    speed = speed,
                    loopMode = loop
                )
                assertEquals("Zero source must clamp to 0.25s", 0.25, outAtTiny, 1e-6)
            }
        }

        assertEquals(5_000L, WhatsAppConstraints.maxAnimatedSourceSpanMs(PlaybackSpeed.HALF, LoopMode.NORMAL))
        assertEquals(2_500L, WhatsAppConstraints.maxAnimatedSourceSpanMs(PlaybackSpeed.HALF, LoopMode.BOOMERANG))
        assertEquals(10_000L, WhatsAppConstraints.maxAnimatedSourceSpanMs(PlaybackSpeed.NORMAL, LoopMode.NORMAL))
        assertEquals(5_000L, WhatsAppConstraints.maxAnimatedSourceSpanMs(PlaybackSpeed.NORMAL, LoopMode.BOOMERANG))
        assertEquals(20_000L, WhatsAppConstraints.maxAnimatedSourceSpanMs(PlaybackSpeed.DOUBLE, LoopMode.NORMAL))
        assertEquals(10_000L, WhatsAppConstraints.maxAnimatedSourceSpanMs(PlaybackSpeed.DOUBLE, LoopMode.BOOMERANG))
    }

    @Test
    fun `clampAudioTrimWindow and translateAudioTrimWindow handle 180s track and edge bounds`() {
        val threeMinMs = 180_000L

        // Oversized window [0, 180s] clamps to [0, 10s]
        assertEquals(0L to 10_000L, WhatsAppConstraints.clampAudioTrimWindow(0L, threeMinMs, threeMinMs))

        // Mid-track oversized [60s, 95s] clamps to [60s, 70s]
        assertEquals(60_000L to 70_000L, WhatsAppConstraints.clampAudioTrimWindow(60_000L, 95_000L, threeMinMs))

        // Negative bounds clamp to [0, 300ms]
        assertEquals(0L to 300L, WhatsAppConstraints.clampAudioTrimWindow(-5_000L, -100L, threeMinMs))

        // Span shorter than 300ms expands to 300ms
        assertEquals(45_000L to 45_300L, WhatsAppConstraints.clampAudioTrimWindow(45_000L, 45_100L, threeMinMs))

        // Start near end clamps start so minimum 300ms fits
        assertEquals(179_700L to 180_000L, WhatsAppConstraints.clampAudioTrimWindow(185_000L, 190_000L, threeMinMs))

        // Zero total duration degrades safely without throwing
        assertEquals(0L to 1L, WhatsAppConstraints.clampAudioTrimWindow(0L, 5_000L, 0L))

        // Translate window forward across 180s track preserves exact 7.5s span
        assertEquals(
            82_500L to 90_000L,
            WhatsAppConstraints.translateAudioTrimWindow(30_000L, 37_500L, 52_500L, threeMinMs)
        )

        // Translate past end stops cleanly at [170s, 180s]
        assertEquals(
            170_000L to 180_000L,
            WhatsAppConstraints.translateAudioTrimWindow(165_000L, 175_000L, 50_000L, threeMinMs)
        )

        // Translate before start stops cleanly at [0, 6s]
        assertEquals(
            0L to 6_000L,
            WhatsAppConstraints.translateAudioTrimWindow(2_000L, 8_000L, -10_000L, threeMinMs)
        )
    }

    @Test
    fun `smart-exception-java required by FFmpegKitConfig static initializer is present`() {
        val clazz = Class.forName("com.arthenica.smartexception.java.Exceptions")
        assertTrue(clazz.methods.any { it.name == "registerRootPackage" })
    }
}
