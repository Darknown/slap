package app.slap.stickers.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppConstraintsTest {

    @Test
    fun `opus sound command chains aresample after loudnorm and strips metadata`() {
        val cmd = WhatsAppConstraints.buildOpusSoundCommand(
            inputPath = "/tmp/input.m4a",
            outputPath = "/tmp/out.opus",
            startSec = 0.0,
            durationSec = 10.0,
            bitrateKbps = 32
        )

        assertTrue(cmd.contains("-y"))
        assertTrue(cmd.contains("-t 10"))
        assertTrue(cmd.contains("-ac 1"))
        assertTrue(cmd.contains("-af \"loudnorm,aresample=48000:async=1:first_pts=0\""))
        assertTrue(cmd.contains("-c:a libopus"))
        assertTrue(cmd.contains("-b:a 32k"))
        assertTrue(cmd.contains("-map_metadata -1"))
        assertTrue(cmd.endsWith("\"/tmp/out.opus\""))
    }

    @Test
    fun `animated compression tiers step down monotonically from 15fps q75 to 8fps q30`() {
        val tiers = WhatsAppConstraints.ANIMATED_COMPRESSION_TIERS
        assertEquals(AnimatedEncodingTier(15, 75), tiers[0])
        assertEquals(AnimatedEncodingTier(12, 60), tiers[1])
        assertEquals(AnimatedEncodingTier(10, 45), tiers[2])
        assertEquals(AnimatedEncodingTier(8, 30), tiers[3])
    }

    @Test
    fun `animated webp command rotates loop when first frame offset is set`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/tmp/clip.mp4",
            outputPath = "/tmp/out.webp",
            startSec = 1.0,
            durationSec = 5.0,
            firstFrameOffsetSec = 2.0,
            tier = AnimatedEncodingTier(15, 75),
            squareCrop = true,
            cornerRadiusPx = 0
        )

        assertTrue(cmd.contains("concat=n=2:v=1:a=0[base]"))
        assertTrue(cmd.contains("-c:v libwebp_anim"))
        assertTrue(cmd.contains("-q:v 75"))
        assertTrue(cmd.contains("fps=15"))
        assertTrue(cmd.contains("crop=512:512"))
    }

    @Test
    fun `animated webp fit mode pads transparent alpha instead of cropping`() {
        val cmd = WhatsAppConstraints.buildAnimatedWebpCommand(
            inputPath = "/tmp/clip.mp4",
            outputPath = "/tmp/out.webp",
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
    fun `sound filename validation rejects path traversal and non-opus extensions`() {
        assertTrue(WhatsAppConstraints.isValidSoundFileName("stk_123.opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("stk_123.m4a"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("../evil.opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("dir/evil.opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName("a".repeat(129) + ".opus"))
        assertFalse(WhatsAppConstraints.isValidSoundFileName(null))
    }

    @Test
    fun `size validators enforce exact WhatsApp limits`() {
        assertTrue(WhatsAppConstraints.isValidStaticStickerSize(100 * 1024L))
        assertFalse(WhatsAppConstraints.isValidStaticStickerSize(100 * 1024L + 1))

        assertTrue(WhatsAppConstraints.isValidAnimatedStickerSize(500 * 1024L))
        assertFalse(WhatsAppConstraints.isValidAnimatedStickerSize(500 * 1024L + 1))

        assertTrue(WhatsAppConstraints.isValidTrayIconSize(50 * 1024L))
        assertFalse(WhatsAppConstraints.isValidTrayIconSize(50 * 1024L + 1))

        assertTrue(WhatsAppConstraints.isValidSoundSize(256 * 1024L))
        assertFalse(WhatsAppConstraints.isValidSoundSize(256 * 1024L + 1))
    }

    @Test
    fun `smart-exception-java required by FFmpegKitConfig static initializer is present`() {
        val clazz = Class.forName("com.arthenica.smartexception.java.Exceptions")
        assertTrue(clazz.methods.any { it.name == "registerRootPackage" })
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
}
