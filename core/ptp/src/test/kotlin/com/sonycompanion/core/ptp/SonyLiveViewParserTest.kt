package com.sonycompanion.core.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SonyLiveViewParserTest {

    @Test
    fun `extractJpeg parses standard Sony Live View header with metadata`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())
        val headerSize = 24 // 8-byte offset+size + 16 bytes of focus/metadata
        val payload = ByteArray(headerSize + jpeg.size)
        ByteBuffer.wrap(payload, 0, 8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(headerSize)
            putInt(jpeg.size)
        }
        System.arraycopy(jpeg, 0, payload, headerSize, jpeg.size)

        val result = SonyLiveViewParser.extractJpeg(payload)
        assertNotNull(result)
        assertEquals(headerSize, result!!.second)
        assertArrayEquals(jpeg, result.first)
    }

    @Test
    fun `extractJpeg parses raw JPEG starting at offset zero`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 0x33, 0xFF.toByte(), 0xD9.toByte())
        val result = SonyLiveViewParser.extractJpeg(jpeg)
        assertNotNull(result)
        assertEquals(0, result!!.second)
        assertArrayEquals(jpeg, result.first)
    }

    @Test
    fun `extractJpeg falls back to SOI and EOI scan for unfamiliar header`() {
        val prefix = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x44, 0xFF.toByte(), 0xD9.toByte())
        val suffix = byteArrayOf(0x00, 0x00)
        val payload = prefix + jpeg + suffix

        val result = SonyLiveViewParser.extractJpeg(payload)
        assertNotNull(result)
        assertEquals(prefix.size, result!!.second)
        assertArrayEquals(jpeg, result.first)
    }

    @Test
    fun `extractJpeg returns null for empty or non-JPEG buffer`() {
        assertNull(SonyLiveViewParser.extractJpeg(ByteArray(0)))
        assertNull(SonyLiveViewParser.extractJpeg(byteArrayOf(0x01, 0x02, 0x03, 0x04)))
    }
}
