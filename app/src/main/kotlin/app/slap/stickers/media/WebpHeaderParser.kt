package app.slap.stickers.media

import java.io.File
import java.io.FileInputStream

data class WebpInfo(
    val isValidWebp: Boolean,
    val isAnimated: Boolean,
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val totalDurationMs: Long
) {
    companion object {
        val INVALID = WebpInfo(
            isValidWebp = false,
            isAnimated = false,
            width = 0,
            height = 0,
            frameCount = 0,
            totalDurationMs = 0L
        )
    }
}

/**
 * Pure-Kotlin RIFF/WEBP container parser with strict bounds checks.
 * Detects static vs animated WebP, canvas dimensions, frame count, and total duration
 * without relying on native decoders (FFmpegKit 8.x lacks `WebPAnimDecoder`).
 */
object WebpHeaderParser {

    private const val MAX_INSPECT_BYTES = 16L * 1024 * 1024 // 16 MB safety ceiling

    fun inspect(file: File): WebpInfo {
        if (!file.exists() || !file.isFile) return WebpInfo.INVALID
        val length = file.length()
        if (length < 12L || length > MAX_INSPECT_BYTES) return WebpInfo.INVALID
        return try {
            inspect(file.readBytes())
        } catch (_: Throwable) {
            WebpInfo.INVALID
        }
    }

    fun inspect(bytes: ByteArray): WebpInfo {
        if (bytes.size < 12) return WebpInfo.INVALID
        if (!matchesFourCc(bytes, 0, 'R', 'I', 'F', 'F')) return WebpInfo.INVALID
        if (!matchesFourCc(bytes, 8, 'W', 'E', 'B', 'P')) return WebpInfo.INVALID

        val riffPayloadSize = u32LE(bytes, 4)
        val riffLimit = (8L + riffPayloadSize).coerceAtMost(bytes.size.toLong()).toInt()
        val scanLimit = if (riffLimit >= 12) riffLimit else bytes.size

        var isAnimated = false
        var width = 0
        var height = 0
        var frameCount = 0
        var totalDurationMs = 0L
        var sawKnownWebpChunk = false

        var offset = 12
        while (offset + 8 <= scanLimit) {
            val chunkSize = u32LE(bytes, offset + 4)
            val dataStart = offset + 8
            if (chunkSize < 0L || dataStart.toLong() + chunkSize > bytes.size.toLong()) {
                break
            }
            val sizeInt = chunkSize.toInt()

            when {
                matchesFourCc(bytes, offset, 'V', 'P', '8', 'X') -> {
                    sawKnownWebpChunk = true
                    if (sizeInt >= 10) {
                        val flags = bytes[dataStart].toInt() and 0xFF
                        if ((flags and 0x02) != 0) {
                            isAnimated = true
                        }
                        width = 1 + u24LE(bytes, dataStart + 4)
                        height = 1 + u24LE(bytes, dataStart + 7)
                    }
                }

                matchesFourCc(bytes, offset, 'V', 'P', '8', ' ') -> {
                    sawKnownWebpChunk = true
                    if (sizeInt >= 10 && width == 0 && height == 0) {
                        val b3 = bytes[dataStart + 3].toInt() and 0xFF
                        val b4 = bytes[dataStart + 4].toInt() and 0xFF
                        val b5 = bytes[dataStart + 5].toInt() and 0xFF
                        if (b3 == 0x9D && b4 == 0x01 && b5 == 0x2A) {
                            width = u16LE(bytes, dataStart + 6) and 0x3FFF
                            height = u16LE(bytes, dataStart + 8) and 0x3FFF
                        }
                    }
                }

                matchesFourCc(bytes, offset, 'V', 'P', '8', 'L') -> {
                    sawKnownWebpChunk = true
                    if (sizeInt >= 5 && width == 0 && height == 0) {
                        val signature = bytes[dataStart].toInt() and 0xFF
                        if (signature == 0x2F) {
                            val bits = u32LE(bytes, dataStart + 1)
                            width = 1 + (bits and 0x3FFFL).toInt()
                            height = 1 + ((bits ushr 14) and 0x3FFFL).toInt()
                        }
                    }
                }

                matchesFourCc(bytes, offset, 'A', 'N', 'I', 'M') -> {
                    sawKnownWebpChunk = true
                    isAnimated = true
                }

                matchesFourCc(bytes, offset, 'A', 'N', 'M', 'F') -> {
                    sawKnownWebpChunk = true
                    isAnimated = true
                    frameCount++
                    if (sizeInt >= 16) {
                        totalDurationMs += u24LE(bytes, dataStart + 12).toLong()
                    }
                }
            }

            // RIFF chunks are padded to even byte boundaries.
            val paddedSize = chunkSize + (chunkSize and 1L)
            val nextOffset = dataStart.toLong() + paddedSize
            if (nextOffset <= offset.toLong() || nextOffset > scanLimit.toLong()) {
                break
            }
            offset = nextOffset.toInt()
        }

        if (!sawKnownWebpChunk) {
            return WebpInfo.INVALID
        }

        val resolvedFrames = if (!isAnimated && frameCount == 0 && width > 0 && height > 0) 1 else frameCount
        return WebpInfo(
            isValidWebp = true,
            isAnimated = isAnimated,
            width = width,
            height = height,
            frameCount = resolvedFrames,
            totalDurationMs = totalDurationMs
        )
    }

    fun isGifHeader(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 6L) return false
        return try {
            val header = ByteArray(6)
            val read = FileInputStream(file).use { it.read(header) }
            read == 6 && isGifHeader(header)
        } catch (_: Throwable) {
            false
        }
    }

    fun isGifHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 6) return false
        return bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte() &&
            (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
            bytes[5] == 'a'.code.toByte()
    }

    private fun matchesFourCc(
        bytes: ByteArray,
        offset: Int,
        c0: Char,
        c1: Char,
        c2: Char,
        c3: Char
    ): Boolean {
        if (offset < 0 || offset + 4 > bytes.size) return false
        return bytes[offset] == c0.code.toByte() &&
            bytes[offset + 1] == c1.code.toByte() &&
            bytes[offset + 2] == c2.code.toByte() &&
            bytes[offset + 3] == c3.code.toByte()
    }

    private fun u16LE(bytes: ByteArray, offset: Int): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        return b0 or (b1 shl 8)
    }

    private fun u24LE(bytes: ByteArray, offset: Int): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16)
    }

    private fun u32LE(bytes: ByteArray, offset: Int): Long {
        val b0 = (bytes[offset].toLong() and 0xFFL)
        val b1 = (bytes[offset + 1].toLong() and 0xFFL) shl 8
        val b2 = (bytes[offset + 2].toLong() and 0xFFL) shl 16
        val b3 = (bytes[offset + 3].toLong() and 0xFFL) shl 24
        return b0 or b1 or b2 or b3
    }
}
