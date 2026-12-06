package com.vidal.coverstudio.media

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedWebpMuxerTest {

    private fun fakeSingleWebp(payloadBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val riffSize = 4 + 8 + payloadBytes.size + (payloadBytes.size and 1)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeLe32(out, riffSize)
        out.write("WEBP".toByteArray(Charsets.US_ASCII))
        out.write("VP8 ".toByteArray(Charsets.US_ASCII))
        writeLe32(out, payloadBytes.size)
        out.write(payloadBytes)
        if ((payloadBytes.size and 1) == 1) out.write(0)
        return out.toByteArray()
    }

    private fun writeLe32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun readLe32(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or
            ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or
            ((b[p + 3].toInt() and 0xFF) shl 24)

    @Test
    fun muxesFramesIntoValidAnimatedWebpContainer() {
        val f1 = fakeSingleWebp(byteArrayOf(1, 2, 3, 4, 5)) // odd length to exercise padding
        val f2 = fakeSingleWebp(byteArrayOf(6, 7, 8, 9))

        val out = ByteArrayOutputStream()
        AnimatedWebpMuxer.write(
            width = 768,
            height = 768,
            loopCount = 0,
            frames = listOf(
                AnimatedWebpMuxer.Frame(f1, 66),
                AnimatedWebpMuxer.Frame(f2, 67),
            ),
            out = out,
        )
        val bytes = out.toByteArray()
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(bytes.size - 8, readLe32(bytes, 4))
        assertEquals("WEBP", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals("VP8X", String(bytes, 12, 4, Charsets.US_ASCII))
        assertEquals(10, readLe32(bytes, 16))
        // VP8X animation flag bit 0x02 must be set
        assertTrue((bytes[20].toInt() and 0x02) != 0)
        // Width - 1 = 767 => 0x02FF => FF 02 00
        assertEquals(0xFF, bytes[24].toInt() and 0xFF)
        assertEquals(0x02, bytes[25].toInt() and 0xFF)
        assertEquals(0x00, bytes[26].toInt() and 0xFF)
        // ANIM chunk follows VP8X at offset 30
        assertEquals("ANIM", String(bytes, 30, 4, Charsets.US_ASCII))
        assertEquals(6, readLe32(bytes, 34))
        // First ANMF chunk follows ANIM at offset 44
        assertEquals("ANMF", String(bytes, 44, 4, Charsets.US_ASCII))
    }
}
