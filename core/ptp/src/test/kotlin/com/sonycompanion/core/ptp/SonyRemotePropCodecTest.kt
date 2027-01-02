package com.sonycompanion.core.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    fun `formatFocusMode and formatFocusArea map standard and modern Sony codes`() {
        assertEquals("AF-C", SonyRemotePropCodec.formatFocusMode(0x0004L))
        assertEquals("AF-C", SonyRemotePropCodec.formatFocusMode(0x8004L))
        assertEquals("AF-A", SonyRemotePropCodec.formatFocusMode(0x0003L))
        assertEquals("AF-A", SonyRemotePropCodec.formatFocusMode(0x8005L))
        assertEquals("DMF", SonyRemotePropCodec.formatFocusMode(0x0006L))
        assertEquals("DMF", SonyRemotePropCodec.formatFocusMode(0x8006L))
        assertEquals("AF-S", SonyRemotePropCodec.formatFocusMode(0x0002L))
        assertEquals("MF", SonyRemotePropCodec.formatFocusMode(0x0001L))
        assertEquals("Wide", SonyRemotePropCodec.formatFocusArea(0x0001L))
        assertEquals("Tracking", SonyRemotePropCodec.formatFocusArea(0x0008L))
    }

    @Test
    fun `isManualFocus and focus indication helpers support both 0x500A and 0xD21B`() {
        val mfModern = mapOf(
            PtpConstants.DPC_FOCUS_MODE to SonyExtPropDesc(
                propCode = PtpConstants.DPC_FOCUS_MODE,
                dataType = SonyExtPropParser.DTC_UINT16,
                getSet = 1,
                isEnabled = 1,
                currentValue = 0x0001L,
            ),
        )
        val afsModern = mapOf(
            PtpConstants.DPC_FOCUS_MODE to mfModern.getValue(PtpConstants.DPC_FOCUS_MODE).copy(currentValue = 0x0002L),
        )
        val mfLegacy = mapOf(
            PtpConstants.DPC_SONY_FOCUS_MODE to SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_FOCUS_MODE,
                dataType = SonyExtPropParser.DTC_UINT16,
                getSet = 1,
                isEnabled = 1,
                currentValue = 0x0001L,
            ),
        )
        assertTrue(SonyRemotePropCodec.isManualFocus(mfModern))
        assertFalse(SonyRemotePropCodec.isManualFocus(afsModern))
        assertTrue(SonyRemotePropCodec.isManualFocus(mfLegacy))
        assertFalse(SonyRemotePropCodec.isManualFocus(emptyMap()))

        assertTrue(SonyRemotePropCodec.isFocusLocked(2L))
        assertTrue(SonyRemotePropCodec.isFocusLocked(5L))
        assertTrue(SonyRemotePropCodec.isFocusLocked(6L))
        assertFalse(SonyRemotePropCodec.isFocusLocked(1L))
        assertTrue(SonyRemotePropCodec.isFocusFailed(3L))
        assertTrue(SonyRemotePropCodec.isFocusFailed(7L))
        assertFalse(SonyRemotePropCodec.isFocusFailed(1L))
    }

    @Test
    fun `resolveApertureProp and resolveExposureCompProp prefer 0x5007 and 0x5010 over bogus 0xD20C and 0xD20E`() {
        val displayOnlyF = SonyExtPropDesc(
            propCode = PtpConstants.DPC_F_NUMBER,
            dataType = SonyExtPropParser.DTC_UINT16,
            getSet = 1,
            isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
            currentValue = 280L,
            enumValues = listOf(280L, 400L),
        )
        val bogusD20C = SonyExtPropDesc(
            propCode = PtpConstants.DPC_SONY_F_NUMBER,
            dataType = SonyExtPropParser.DTC_UINT16,
            getSet = 0,
            isEnabled = PtpConstants.PROP_ENABLE_TRUE,
            currentValue = 1L,
        )
        val modernEv = SonyExtPropDesc(
            propCode = PtpConstants.DPC_EXPOSURE_COMP,
            dataType = SonyExtPropParser.DTC_INT16,
            getSet = 1,
            isEnabled = PtpConstants.PROP_ENABLE_TRUE,
            currentValue = -300L,
            enumValues = listOf(-300L, 0L, 300L),
        )
        val bogusD20E = SonyExtPropDesc(
            propCode = PtpConstants.DPC_SONY_EXPOSURE_COMP,
            dataType = SonyExtPropParser.DTC_UINT8,
            getSet = 0,
            isEnabled = PtpConstants.PROP_ENABLE_TRUE,
            currentValue = 13L,
        )

        val modernMap = mapOf(
            PtpConstants.DPC_F_NUMBER to displayOnlyF,
            PtpConstants.DPC_SONY_F_NUMBER to bogusD20C,
            PtpConstants.DPC_EXPOSURE_COMP to modernEv,
            PtpConstants.DPC_SONY_EXPOSURE_COMP to bogusD20E,
        )
        assertEquals(displayOnlyF, SonyRemotePropCodec.resolveApertureProp(modernMap))
        assertEquals(modernEv, SonyRemotePropCodec.resolveExposureCompProp(modernMap))

        // Bogus 0xD20C (cur=1) and UINT8 0xD20E alone must not masquerade as F0 / EV +0.0
        assertNull(SonyRemotePropCodec.resolveApertureProp(mapOf(PtpConstants.DPC_SONY_F_NUMBER to bogusD20C)))
        assertNull(SonyRemotePropCodec.resolveExposureCompProp(mapOf(PtpConstants.DPC_SONY_EXPOSURE_COMP to bogusD20E)))

        // Legacy bodies with real 0xD20C (F2.8) and INT16 0xD20E still work when 0x5007/0x5010 are absent
        val legacyF = bogusD20C.copy(currentValue = 280L)
        val legacyEv = bogusD20E.copy(dataType = SonyExtPropParser.DTC_INT16, currentValue = 700L)
        assertEquals(legacyF, SonyRemotePropCodec.resolveApertureProp(mapOf(PtpConstants.DPC_SONY_F_NUMBER to legacyF)))
        assertEquals(legacyEv, SonyRemotePropCodec.resolveExposureCompProp(mapOf(PtpConstants.DPC_SONY_EXPOSURE_COMP to legacyEv)))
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

    @Test
    fun `displayOnly properties are not writable and block mode switching`() {
        val displayOnly = SonyExtPropDesc(
            propCode = PtpConstants.DPC_SONY_EXPOSURE_MODE,
            dataType = 0x0004,
            getSet = 1,
            isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
            currentValue = 0x0003L,
            enumValues = listOf(0x0001L, 0x0003L, 0x8053L),
        )
        assertFalse(displayOnly.isWritable)
        assertNull(SonyRemotePropCodec.findModeSwitchTarget(displayOnly, toVideo = true))
        assertTrue(displayOnly.copy(isEnabled = PtpConstants.PROP_ENABLE_TRUE).isWritable)
        assertTrue(displayOnly.copy(isEnabled = PtpConstants.PROP_ENABLE_SET_ONLY).isWritable)
        assertFalse(displayOnly.copy(isEnabled = PtpConstants.PROP_ENABLE_FALSE).isWritable)
    }

    @Test
    fun `exposure mode gating hides shutter speed in aperture priority and aperture in shutter priority`() {
        assertFalse(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_SHUTTER_SPEED, 0x0003L))
        assertTrue(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_F_NUMBER, 0x0003L))

        assertFalse(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_F_NUMBER, 0x0004L))
        assertTrue(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_SHUTTER_SPEED, 0x0004L))

        assertFalse(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_F_NUMBER, 0x0002L))
        assertFalse(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_SHUTTER_SPEED, 0x0002L))

        assertTrue(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_F_NUMBER, 0x0001L))
        assertTrue(SonyRemotePropCodec.isPropertyEditableForExposureMode(PtpConstants.DPC_SONY_SHUTTER_SPEED, 0x0001L))
    }

    @Test
    fun `packTouchCoordinates encodes 640x480 x in upper 16 bits and y in lower 16 bits little endian`() {
        val zero = SonyRemotePropCodec.packTouchCoordinates(0f, 0f)
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), zero)

        val max = SonyRemotePropCodec.packTouchCoordinates(1f, 1f)
        val packedMax = ByteBuffer.wrap(max).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals((639 shl 16) or 479, packedMax)

        val center = SonyRemotePropCodec.packTouchCoordinates(0.5f, 0.5f)
        val packedCenter = ByteBuffer.wrap(center).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals((320 shl 16) or 240, packedCenter)
    }

    @Test
    fun `isRecordingActive handles legacy 0-1 and newer 1-2 Sony 0xD21F enums`() {
        val legacyIdle = SonyExtPropDesc(
            propCode = PtpConstants.DPC_SONY_RECORDING_STATE,
            dataType = SonyExtPropParser.DTC_UINT16,
            getSet = 0,
            isEnabled = 1,
            currentValue = 0L,
            enumValues = listOf(0L, 1L),
        )
        assertFalse(SonyRemotePropCodec.isRecordingActive(legacyIdle))
        assertTrue(SonyRemotePropCodec.isRecordingActive(legacyIdle.copy(currentValue = 1L)))

        val a6700Idle = legacyIdle.copy(currentValue = 1L, enumValues = listOf(1L, 2L))
        assertFalse(SonyRemotePropCodec.isRecordingActive(a6700Idle))
        assertTrue(SonyRemotePropCodec.isRecordingActive(a6700Idle.copy(currentValue = 2L)))

        assertTrue(SonyRemotePropCodec.isRecordingActive(null, fallback = true))
        assertFalse(SonyRemotePropCodec.isRecordingActive(null, fallback = false))
    }
}
