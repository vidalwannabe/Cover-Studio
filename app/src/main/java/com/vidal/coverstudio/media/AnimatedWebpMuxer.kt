package com.vidal.coverstudio.media

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Pure-Kotlin Animated WebP RIFF muxer.
 * Takes individual single-frame WebP byte arrays (from Android Bitmap.compress) and
 * packs their bitstream chunks (ALPH + VP8/VP8L) into VP8X + ANIM + ANMF frames.
 */
object AnimatedWebpMuxer {

    data class Frame(val webpBytes: ByteArray, val durationMs: Int)

    data class Bitstream(val payload: ByteArray, val hasAlpha: Boolean)

    fun write(width: Int, height: Int, loopCount: Int = 0, frames: List<Frame>, out: OutputStream) {
        require(width in 1..16777215 && height in 1..16777215) { "Invalid WebP dimensions: ${width}x$height" }
        require(frames.isNotEmpty()) { "At least one frame is required" }

        val extracted = frames.map { frame ->
            extractBitstream(frame.webpBytes) to frame.durationMs.coerceIn(10, 0xFFFFFF)
        }
        val anyAlpha = extracted.any { it.first.hasAlpha }

        val body = ByteArrayOutputStream(64 * 1024)
        // WEBP signature
        body.write("WEBP".toByteArray(Charsets.US_ASCII))

        // VP8X chunk (10 bytes payload)
        body.write("VP8X".toByteArray(Charsets.US_ASCII))
        writeLe32(body, 10)
        val flags = 0x02 or (if (anyAlpha) 0x10 else 0x00)
        body.write(flags)
        body.write(0)
        body.write(0)
        body.write(0)
        writeLe24(body, width - 1)
        writeLe24(body, height - 1)

        // ANIM chunk (6 bytes payload: BGRA background + loopCount)
        body.write("ANIM".toByteArray(Charsets.US_ASCII))
        writeLe32(body, 6)
        body.write(0x00)
        body.write(0x00)
        body.write(0x00)
        body.write(0xFF)
        writeLe16(body, loopCount.coerceIn(0, 65535))

        // ANMF chunks
        for ((bitstream, durationMs) in extracted) {
            val payloadSize = 16 + bitstream.payload.size
            body.write("ANMF".toByteArray(Charsets.US_ASCII))
            writeLe32(body, payloadSize)
            writeLe24(body, 0) // frame X / 2
            writeLe24(body, 0) // frame Y / 2
            writeLe24(body, width - 1)
            writeLe24(body, height - 1)
            writeLe24(body, durationMs)
            body.write(0x02) // do not blend (1 << 1), do not dispose (0)
            body.write(bitstream.payload)
            if ((payloadSize and 1) == 1) body.write(0)
        }

        val bodyBytes = body.toByteArray()
        val riffHeader = ByteArrayOutputStream(8)
        riffHeader.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeLe32(riffHeader, bodyBytes.size)
        out.write(riffHeader.toByteArray())
        out.write(bodyBytes)
    }

    /** Extracts ALPH + VP8/VP8L chunks (with 8-byte chunk headers & padding) from a single-frame WebP. */
    fun extractBitstream(webp: ByteArray): Bitstream {
        require(webp.size >= 12) { "Truncated WebP" }
        require(
            webp[0] == 'R'.code.toByte() && webp[1] == 'I'.code.toByte() &&
                webp[2] == 'F'.code.toByte() && webp[3] == 'F'.code.toByte() &&
                webp[8] == 'W'.code.toByte() && webp[9] == 'E'.code.toByte() &&
                webp[10] == 'B'.code.toByte() && webp[11] == 'P'.code.toByte(),
        ) { "Not a RIFF/WEBP file" }

        val out = ByteArrayOutputStream(webp.size)
        var hasAlpha = false
        var pos = 12
        while (pos + 8 <= webp.size) {
            val tag = String(webp, pos, 4, Charsets.US_ASCII)
            val size = readLe32(webp, pos + 4)
            if (size < 0 || pos + 8 + size > webp.size) break
            val padded = size + (size and 1)
            if (tag == "ALPH" || tag == "VP8 " || tag == "VP8L") {
                if (tag == "ALPH") hasAlpha = true
                val copyLen = minOf(8 + padded, webp.size - pos)
                out.write(webp, pos, copyLen)
                if (copyLen < 8 + padded) out.write(0)
            }
            pos += 8 + padded
        }
        val bytes = out.toByteArray()
        require(bytes.isNotEmpty()) { "No VP8/VP8L chunk found in WebP frame" }
        return Bitstream(bytes, hasAlpha)
    }

    private fun readLe32(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or
            ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or
            ((b[p + 3].toInt() and 0xFF) shl 24)

    private fun writeLe16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeLe24(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
    }

    private fun writeLe32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
}
