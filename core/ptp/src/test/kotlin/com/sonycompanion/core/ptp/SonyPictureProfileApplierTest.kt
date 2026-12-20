package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SonyPictureProfileApplierTest {

    private class FakePpTransport(
        var includePpProp: Boolean = true,
        var ppGetSet: Int = 1,
        var ppEnabled: Int = PtpConstants.PROP_ENABLE_TRUE,
        var ppCurrent: Long = 0x00L,
        var ppEnumValues: List<Long> = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L),
        var exposureMode: Long? = 0x8053L, // Movie M
        var recordingState: Long? = 0L,
        var recordingEnumValues: List<Long> = listOf(0L, 1L),
        var wbCode: Long = 0x0002L,
        var colorTemp: Long = 5500L,
        var abValue: Long = 0L,
        var gmValue: Long = 0L,
        var ppWriteResponse: Int = PtpConstants.RESP_OK,
        var silentlyIgnorePpWrite: Boolean = false,
        var includeExtraArrayProp: Boolean = false,
    ) : SonyRemoteTransport {
        val writes = mutableListOf<Pair<Int, Long>>()

        override fun openSdioSession() = Unit

        override fun fetchAllExtProps(): List<SonyExtPropDesc> = buildList {
            if (includePpProp) {
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_PICTURE_PROFILE,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = ppGetSet,
                        isEnabled = ppEnabled,
                        currentValue = ppCurrent,
                        enumCount = ppEnumValues.size,
                        enumValues = ppEnumValues,
                    ),
                )
            }
            exposureMode?.let { mode ->
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_EXPOSURE_MODE,
                        dataType = SonyExtPropParser.DTC_UINT16,
                        getSet = 1,
                        isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                        currentValue = mode,
                    ),
                )
            }
            recordingState?.let { rec ->
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_RECORDING_STATE,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = 0,
                        isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
                        currentValue = rec,
                        enumCount = recordingEnumValues.size,
                        enumValues = recordingEnumValues,
                    ),
                )
            }
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_WHITE_BALANCE,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                    currentValue = wbCode,
                    enumCount = 3,
                    enumValues = listOf(0x0002L, 0x0004L, 0x8012L),
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_COLOR_TEMP,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = if (wbCode == 0x8012L) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                    currentValue = colorTemp,
                    minValue = 2500L,
                    maxValue = 9900L,
                    stepValue = 100L,
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_WB_AB,
                    dataType = SonyExtPropParser.DTC_INT8,
                    getSet = 1,
                    isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                    currentValue = abValue,
                    minValue = -14L,
                    maxValue = 14L,
                    stepValue = 1L,
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_WB_GM,
                    dataType = SonyExtPropParser.DTC_INT8,
                    getSet = 1,
                    isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                    currentValue = gmValue,
                    minValue = -28L,
                    maxValue = 28L,
                    stepValue = 1L,
                ),
            )
            if (includeExtraArrayProp) {
                add(
                    SonyExtPropDesc(
                        propCode = 0xD1AA,
                        dataType = 0x4002,
                        getSet = 0,
                        isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
                        currentValue = 1L,
                        arrayValues = listOf(1L, 2L, 3L),
                    ),
                )
            }
        }

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            writes.add(propCode to value)
            return when (propCode) {
                PtpConstants.DPC_SONY_PICTURE_PROFILE -> {
                    if (ppWriteResponse != PtpConstants.RESP_OK) return ppWriteResponse
                    if (!silentlyIgnorePpWrite) ppCurrent = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_WHITE_BALANCE -> {
                    wbCode = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_COLOR_TEMP -> {
                    if (wbCode != 0x8012L) return PtpConstants.RESP_INVALID_DEVICE_PROP_VALUE
                    colorTemp = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_WB_AB -> {
                    abValue = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_WB_GM -> {
                    gmValue = value
                    PtpConstants.RESP_OK
                }
                else -> PtpConstants.RESP_OK
            }
        }
    }

    @Test
    fun `applyPreset blocks when recording is active on legacy 0-1 and newer 1-2 cameras`() {
        val legacyRecording = FakePpTransport(recordingState = 1L, recordingEnumValues = listOf(0L, 1L))
        assertEquals(
            PictureProfileBlockerCode.RECORDING_ACTIVE,
            SonyPictureProfileApplier.applyPreset(
                legacyRecording,
                PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
            ).blocker?.code,
        )
        assertTrue(legacyRecording.writes.isEmpty())

        val a6700Recording = FakePpTransport(recordingState = 2L, recordingEnumValues = listOf(1L, 2L))
        assertEquals(
            PictureProfileBlockerCode.RECORDING_ACTIVE,
            SonyPictureProfileApplier.applyPreset(
                a6700Recording,
                PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
            ).blocker?.code,
        )
        assertTrue(a6700Recording.writes.isEmpty())
    }

    @Test
    fun `applyPreset allows idle recording state 1 on newer 1-2 cameras and empty-enum 1`() {
        val a6700Idle = FakePpTransport(
            exposureMode = 0x0003L, // Aperture Priority
            recordingState = 1L,
            recordingEnumValues = listOf(1L, 2L),
        )
        val res = SonyPictureProfileApplier.applyPreset(
            a6700Idle,
            PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
        )
        assertNull(res.blocker)
        assertEquals(0x0BL, a6700Idle.ppCurrent)

        val emptyEnumIdle = FakePpTransport(
            exposureMode = 0x0003L,
            recordingState = 1L,
            recordingEnumValues = emptyList(),
        )
        val res2 = SonyPictureProfileApplier.applyPreset(
            emptyEnumIdle,
            PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
        )
        assertNull(res2.blocker)
        assertEquals(0x0BL, emptyEnumIdle.ppCurrent)
    }

    @Test
    fun `applyPreset blocks Auto, Auto+, Movie Auto, and SnQ Auto modes`() {
        listOf(0x8000L, 0x8001L, 0x8054L, 0x8059L).forEach { autoMode ->
            val transport = FakePpTransport(exposureMode = autoMode)
            val result = SonyPictureProfileApplier.applyPreset(
                transport,
                PictureProfilePreset(name = "PP1", slot = PictureProfileSlot.PP1),
            )
            assertEquals("Expected AUTO block for mode 0x%04X".format(autoMode), PictureProfileBlockerCode.AUTO_SHOOTING_MODE, result.blocker?.code)
            assertTrue(transport.writes.isEmpty())
        }
    }

    @Test
    fun `applyPreset blocks PPLUT in Still mode`() {
        val transport = FakePpTransport(exposureMode = 0x0001L) // Still M
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "LUT 1", slot = PictureProfileSlot.PPLUT1),
        )
        assertEquals(PictureProfileBlockerCode.PPLUT_REQUIRES_MOVIE_MODE, result.blocker?.code)
        assertTrue(transport.writes.isEmpty())
    }

    @Test
    fun `applyPreset blocks when 0xD23F is missing`() {
        val transport = FakePpTransport(includePpProp = false)
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.PROP_NOT_EXPOSED, result.blocker?.code)
        assertTrue(transport.writes.isEmpty())
    }

    @Test
    fun `applyPreset blocks and explains Log Shooting and HLG Still when 0xD23F is locked`() {
        listOf(
            Triple(0, PtpConstants.PROP_ENABLE_TRUE, "read-only"),
            Triple(1, PtpConstants.PROP_ENABLE_FALSE, "disabled"),
            Triple(1, PtpConstants.PROP_ENABLE_DISPLAY_ONLY, "display-only"),
        ).forEach { (gs, en, _) ->
            val transport = FakePpTransport(ppGetSet = gs, ppEnabled = en)
            val result = SonyPictureProfileApplier.applyPreset(
                transport,
                PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
            )
            assertEquals(PictureProfileBlockerCode.PROP_DISABLED_OR_LOCKED, result.blocker?.code)
            assertTrue(result.blocker!!.fixHint.contains("Log Shooting"))
            assertTrue(result.blocker!!.fixHint.contains("HLG Still Image"))
            assertTrue(transport.writes.isEmpty())
        }
    }

    @Test
    fun `applyPreset blocks omitted PP7-PP9 slots on a6700-like enum list`() {
        val transport = FakePpTransport(
            ppEnumValues = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L),
        )
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "Legacy S-Log3", slot = PictureProfileSlot.PP8),
        )
        assertEquals(PictureProfileBlockerCode.SLOT_NOT_AVAILABLE, result.blocker?.code)
        assertTrue(result.blocker!!.fixHint.contains("ILCE-6700"))
        assertTrue(transport.writes.isEmpty())
    }

    @Test
    fun `applyPreset blocks unadvertised PPLUT slots and allows explicitly advertised candidate`() {
        val unadvertised = FakePpTransport(
            exposureMode = 0x8053L,
            ppEnumValues = listOf(0L, 1L, 10L, 11L),
        )
        val blocked = SonyPictureProfileApplier.applyPreset(
            unadvertised,
            PictureProfilePreset(name = "LUT 1", slot = PictureProfileSlot.PPLUT1),
        )
        assertEquals(PictureProfileBlockerCode.PPLUT_CODE_UNVERIFIED, blocked.blocker?.code)
        assertTrue(unadvertised.writes.isEmpty())

        val advertised = FakePpTransport(
            exposureMode = 0x8053L,
            ppEnumValues = listOf(0L, 1L, 10L, 11L, 0x0CL),
        )
        val ok = SonyPictureProfileApplier.applyPreset(
            advertised,
            PictureProfilePreset(name = "LUT 1", slot = PictureProfileSlot.PPLUT1),
        )
        assertNull(ok.blocker)
        assertEquals(0x0CL, advertised.ppCurrent)
        assertTrue(ok.infoNotes.any { it.contains("1080p") })
    }

    @Test
    fun `applyPreset reports WRITE_REJECTED with accurate PTP description`() {
        val busy = FakePpTransport(ppWriteResponse = PtpConstants.RESP_DEVICE_BUSY)
        val busyRes = SonyPictureProfileApplier.applyPreset(
            busy,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.WRITE_REJECTED, busyRes.blocker?.code)
        assertTrue(busyRes.blocker!!.title.contains("Device Busy"))

        val denied = FakePpTransport(ppWriteResponse = PtpConstants.RESP_ACCESS_DENIED)
        val deniedRes = SonyPictureProfileApplier.applyPreset(
            denied,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.WRITE_REJECTED, deniedRes.blocker?.code)
        assertTrue(deniedRes.blocker!!.title.contains("Access Denied"))
    }

    @Test
    fun `applyPreset detects silent ignore when camera stays on previous slot`() {
        val transport = FakePpTransport(ppCurrent = 0x00L, silentlyIgnorePpWrite = true)
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.VALUE_DID_NOT_APPLY, result.blocker?.code)
    }

    @Test
    fun `applyPreset writes PP slot then Kelvin WB in safe order and captures undo snapshot`() {
        val transport = FakePpTransport(ppCurrent = 0x00L, wbCode = 0x0002L, colorTemp = 5500L)
        val profile = PictureProfilePreset(
            name = "Warm S-Cinetone",
            slot = PictureProfileSlot.PP11,
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 6200,
            wbShiftAmberBlue = 1.5,
            wbShiftGreenMagenta = -0.5,
        )

        val result = SonyPictureProfileApplier.applyPreset(transport, profile)

        assertNull(result.blocker)
        assertTrue(result.failedDetails.isEmpty())
        assertEquals(0x0BL, transport.ppCurrent)
        assertEquals(0x8012L, transport.wbCode)
        assertEquals(6200L, transport.colorTemp)
        assertEquals(3L, transport.abValue)
        assertEquals(-2L, transport.gmValue)
        assertNotNull(result.previousCameraProfile)
        assertEquals(PictureProfileSlot.OFF, result.previousCameraProfile?.slot)
        assertTrue(result.infoNotes.any { it.contains("Creative Look is fixed to [-]") })

        val ppIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_PICTURE_PROFILE }
        val wbIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_WHITE_BALANCE }
        val tempIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_COLOR_TEMP }
        assertTrue(ppIdx in 0 until wbIdx)
        assertTrue(wbIdx < tempIdx)
    }

    @Test
    fun `readCurrentProfile and resetToOff round-trip cleanly`() {
        val transport = FakePpTransport(ppCurrent = 0x0AL, wbCode = 0x0004L, abValue = 2L, gmValue = -1L)
        val imported = SonyPictureProfileApplier.readCurrentProfile(transport)
        assertEquals(PictureProfileSlot.PP10, imported.slot)
        assertEquals(WhiteBalanceMode.DAYLIGHT, imported.wbMode)
        assertEquals(1.0, imported.wbShiftAmberBlue, 1e-6)
        assertEquals(-0.25, imported.wbShiftGreenMagenta, 1e-6)

        val reset = SonyPictureProfileApplier.resetToOff(transport)
        assertNull(reset.blocker)
        assertEquals(0x00L, transport.ppCurrent)
        assertEquals(0x0002L, transport.wbCode)
        assertEquals(0L, transport.abValue)
        assertEquals(0L, transport.gmValue)
    }

    @Test
    fun `formatFullPropDump includes 0xD23F readiness and array elements`() {
        val transport = FakePpTransport(includeExtraArrayProp = true)
        val dump = SonyPictureProfileApplier.probe(transport)
        assertTrue(dump.contains("0xD23F"))
        assertTrue(dump.contains("PP11 Ready: YES"))
        assertTrue(dump.contains("arr=[1,2,3]"))
    }
}
