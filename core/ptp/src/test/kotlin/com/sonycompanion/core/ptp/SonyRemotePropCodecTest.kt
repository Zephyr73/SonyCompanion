package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SonyRemotePropCodecTest {

    @Test
    fun `formatAperture formats whole and fractional stops`() {
        assertEquals("F2.8", SonyRemotePropCodec.formatAperture(280L))
        assertEquals("F4", SonyRemotePropCodec.formatAperture(400L))
        assertEquals("F1.4", SonyRemotePropCodec.formatAperture(140L))
        assertEquals("--", SonyRemotePropCodec.formatAperture(0L))
    }

    @Test
    fun `formatShutterSpeed handles fractional, whole seconds, bulb, and auto`() {
        assertEquals("1/250", SonyRemotePropCodec.formatShutterSpeed(0x0001_00FAL))
        assertEquals("0.5\"", SonyRemotePropCodec.formatShutterSpeed(0x0005_000AL))
        assertEquals("2\"", SonyRemotePropCodec.formatShutterSpeed(0x0014_000AL))
        assertEquals("BULB", SonyRemotePropCodec.formatShutterSpeed(0L))
        assertEquals("AUTO", SonyRemotePropCodec.formatShutterSpeed(0xFFFF_FFFFL))
    }

    @Test
    fun `formatIso handles auto and numeric ISO`() {
        assertEquals("AUTO", SonyRemotePropCodec.formatIso(0x00FF_FFFFL))
        assertEquals("AUTO", SonyRemotePropCodec.formatIso(0L))
        assertEquals("800", SonyRemotePropCodec.formatIso(800L))
        assertEquals("6400", SonyRemotePropCodec.formatIso(0x0100_0000L or 6400L))
    }

    @Test
    fun `formatFocusMode and formatFocusArea map standard Sony codes`() {
        assertEquals("AF-C", SonyRemotePropCodec.formatFocusMode(0x0004L))
        assertEquals("AF-S", SonyRemotePropCodec.formatFocusMode(0x0002L))
        assertEquals("MF", SonyRemotePropCodec.formatFocusMode(0x0001L))
        assertEquals("Wide", SonyRemotePropCodec.formatFocusArea(0x0001L))
        assertEquals("Tracking", SonyRemotePropCodec.formatFocusArea(0x0008L))
    }

    @Test
    fun `mode detection and switching selects still vs movie targets`() {
        assertFalse(SonyRemotePropCodec.isMovieMode(0x0001L))
        assertTrue(SonyRemotePropCodec.isMovieMode(0x8053L))
        val desc = SonyExtPropDesc(
            propCode = PtpConstants.DPC_SONY_EXPOSURE_MODE,
            dataType = 0x0004,
            getSet = 1,
            isEnabled = 1,
            currentValue = 0x0001L,
            enumValues = listOf(0x0001L, 0x0002L, 0x8050L, 0x8053L),
        )
        assertEquals(0x8053L, SonyRemotePropCodec.findModeSwitchTarget(desc, toVideo = true))
        assertEquals(0x0001L, SonyRemotePropCodec.findModeSwitchTarget(desc, toVideo = false))
    }
}
