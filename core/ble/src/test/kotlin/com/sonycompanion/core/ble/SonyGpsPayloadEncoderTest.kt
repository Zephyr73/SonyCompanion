package com.sonycompanion.core.ble

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.SimpleTimeZone

class SonyGpsPayloadEncoderTest {

    @Test
    fun `encodes 89-byte payload without timezone or DST`() {
        // 2026-12-02T15:30:45Z
        val epochMs = 1796225445000L
        val bytes = SonyGpsPayloadEncoder.encode(
            latitude = 35.6762,
            longitude = 139.6503,
            epochMs = epochMs,
            includeTimezoneAndDst = false,
        )

        assertEquals(89, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        assertEquals(87.toShort(), buf.getShort(0))
        assertEquals(0x08.toByte(), buf.get(2))
        assertEquals(0x02.toByte(), buf.get(3))
        assertEquals(0xFC.toByte(), buf.get(4))
        assertEquals(0x00.toByte(), buf.get(5))
        assertEquals(356762000, buf.getInt(11))
        assertEquals(1396503000, buf.getInt(15))
        assertEquals(2026.toShort(), buf.getShort(19))
        assertEquals(12.toByte(), buf.get(21))
        assertEquals(2.toByte(), buf.get(22))
        assertEquals(15.toByte(), buf.get(23))
        assertEquals(30.toByte(), buf.get(24))
        assertEquals(45.toByte(), buf.get(25))
    }

    @Test
    fun `encodes 95-byte payload with negative coordinates timezone offset and DST`() {
        // July timestamp when DST is active in EDT (-5h raw, +60m DST)
        val julyEpochMs = 1783000000000L
        val tz = SimpleTimeZone(
            -5 * 3600 * 1000,
            "America/New_York",
            java.util.Calendar.MARCH, 8, 0, 2 * 3600 * 1000,
            java.util.Calendar.NOVEMBER, 1, 0, 2 * 3600 * 1000,
            60 * 60 * 1000,
        )
        val bytes = SonyGpsPayloadEncoder.encode(
            latitude = -33.8688,
            longitude = -151.2093,
            epochMs = julyEpochMs,
            includeTimezoneAndDst = true,
            timeZone = tz,
        )

        assertEquals(95, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        assertEquals(93.toShort(), buf.getShort(0))
        assertEquals(0x03.toByte(), buf.get(5))
        assertEquals(-338688000, buf.getInt(11))
        assertEquals(-1512093000, buf.getInt(15))
        assertEquals((-300).toShort(), buf.getShort(91))
        assertEquals(60.toShort(), buf.getShort(93))
    }
}
