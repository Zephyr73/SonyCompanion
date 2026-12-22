package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfileSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SonyCameraColorGuardTest {

    private class FakeGuardTransport(
        var ppValue: Long = 0x00L,
        var ppGetSet: Int = 1,
        var ppEnabled: Int = PtpConstants.PROP_ENABLE_TRUE,
        var lookEnabled: Int = PtpConstants.PROP_ENABLE_TRUE,
        var expProgram: Long = 0x00020003L, // Still A
        var expMode: Long = 0x0001L, // DRO on a6700
        var recordingState: Long = 1L,
        var recordingEnums: List<Long> = listOf(1L, 2L),
        var hlgValue: Long = PtpConstants.HLG_STILL_OFF,
        var hlgEnabled: Int = PtpConstants.PROP_ENABLE_TRUE,
        var logActive: Boolean = false,
        var writeResponse: Int = PtpConstants.RESP_OK,
    ) : SonyRemoteTransport {
        val writes = mutableListOf<Pair<Int, Long>>()

        override fun openSdioSession() = Unit

        override fun fetchAllExtProps(): List<SonyExtPropDesc> = listOf(
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_PICTURE_PROFILE,
                dataType = SonyExtPropParser.DTC_UINT8,
                getSet = ppGetSet,
                isEnabled = ppEnabled,
                currentValue = ppValue,
                enumValues = listOf(0L, 1L, 2L, 3L, 4L, 10L, 11L, 0x41L),
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_CREATIVE_LOOK,
                dataType = SonyExtPropParser.DTC_UINT16,
                getSet = 1,
                isEnabled = if (ppValue != 0L) PtpConstants.PROP_ENABLE_DISPLAY_ONLY else lookEnabled,
                currentValue = 1L,
                enumValues = listOf(1L, 2L, 3L, 4L, 6L, 0x0101L),
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_EXPOSURE_PROGRAM,
                dataType = SonyExtPropParser.DTC_UINT32,
                getSet = 0,
                isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                currentValue = expProgram,
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_EXPOSURE_MODE,
                dataType = SonyExtPropParser.DTC_UINT16,
                getSet = 0,
                isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                currentValue = expMode,
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_RECORDING_STATE,
                dataType = SonyExtPropParser.DTC_UINT8,
                getSet = 0,
                isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                currentValue = recordingState,
                enumValues = recordingEnums,
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_HLG_STILL_IMAGE,
                dataType = SonyExtPropParser.DTC_UINT8,
                getSet = 1,
                isEnabled = hlgEnabled,
                currentValue = hlgValue,
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_LOG_SHOOTING_SUB,
                dataType = SonyExtPropParser.DTC_UINT8,
                getSet = 0,
                isEnabled = if (logActive) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                currentValue = if (logActive) 1L else 0L,
            ),
        )

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            writes.add(propCode to value)
            if (writeResponse != PtpConstants.RESP_OK) return writeResponse
            when (propCode) {
                PtpConstants.DPC_SONY_PICTURE_PROFILE -> ppValue = value
                PtpConstants.DPC_SONY_HLG_STILL_IMAGE -> hlgValue = value
            }
            return PtpConstants.RESP_OK
        }
    }

    @Test
    fun `inspectReadiness prefers 0x500E over 0xD201 and reports PP mutual exclusion for Creative Look`() {
        val transport = FakeGuardTransport(
            ppValue = 0x04L,
            expProgram = 0x00078051L, // Movie
            expMode = 0x0001L, // DRO value on a6700
        )

        val readiness = SonyCameraColorGuard.inspectReadiness(transport)
        assertTrue(readiness.isMovieOrSnq)
        assertEquals(PictureProfileSlot.PP4, readiness.activeSlot)
        assertTrue(readiness.ppWritable)
        assertNull(readiness.globalBlocker)
        assertFalse(readiness.lookWritable)
        assertEquals(PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE, readiness.lookBlocker?.code)
        assertTrue(readiness.lookBlocker!!.canDisablePictureProfile)
    }

    @Test
    fun `inspectReadiness detects recording, Auto, Scene, HLG Still, and Log Shooting blockers`() {
        val rec = FakeGuardTransport(recordingState = 2L)
        assertEquals(
            PictureProfileBlockerCode.RECORDING_ACTIVE,
            SonyCameraColorGuard.inspectReadiness(rec).globalBlocker?.code,
        )

        val auto = FakeGuardTransport(expProgram = 0x00048000L)
        assertEquals(
            PictureProfileBlockerCode.AUTO_SHOOTING_MODE,
            SonyCameraColorGuard.inspectReadiness(auto).globalBlocker?.code,
        )

        val scene = FakeGuardTransport(expProgram = 0x00058011L)
        assertEquals(
            PictureProfileBlockerCode.SCENE_SELECTION_MODE,
            SonyCameraColorGuard.inspectReadiness(scene).globalBlocker?.code,
        )

        val hlg = FakeGuardTransport(
            ppEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
            hlgValue = PtpConstants.HLG_STILL_ON,
        )
        assertEquals(
            PictureProfileBlockerCode.HLG_STILL_ACTIVE,
            SonyCameraColorGuard.inspectReadiness(hlg).globalBlocker?.code,
        )

        val log = FakeGuardTransport(
            ppEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
            logActive = true,
        )
        assertEquals(
            PictureProfileBlockerCode.LOG_SHOOTING_ACTIVE,
            SonyCameraColorGuard.inspectReadiness(log).globalBlocker?.code,
        )
    }

    @Test
    fun `disableHlgStillAndInspectReadiness writes 0xD15D off, settles 120ms, and re-inspects`() {
        val transport = FakeGuardTransport(
            ppEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
            hlgValue = PtpConstants.HLG_STILL_ON,
        )
        val delays = mutableListOf<Long>()

        val readiness = SonyCameraColorGuard.disableHlgStillAndInspectReadiness(transport) { ms ->
            delays.add(ms)
            transport.ppEnabled = PtpConstants.PROP_ENABLE_TRUE
        }

        assertEquals(listOf(PtpConstants.DPC_SONY_HLG_STILL_IMAGE to PtpConstants.HLG_STILL_OFF), transport.writes)
        assertEquals(listOf(120L), delays)
        assertNull(readiness.globalBlocker)
        assertTrue(readiness.ppWritable)
    }

    @Test
    fun `disablePictureProfileInOpenSession handles success and PTP rejection`() {
        val okTransport = FakeGuardTransport(ppValue = 0x0BL)
        val delays = mutableListOf<Long>()
        val ready = SonyCameraColorGuard.disablePictureProfileInOpenSession(
            transport = okTransport,
            initialProps = okTransport.fetchAllExtProps(),
            settleDelay = { delays.add(it) },
        )
        assertTrue(ready is GuardUnlockResult.Ready)
        assertEquals(0x00L, okTransport.ppValue)
        assertEquals(listOf(100L), delays)

        val rejectTransport = FakeGuardTransport(ppValue = 0x0BL, writeResponse = PtpConstants.RESP_ACCESS_DENIED)
        val blocked = SonyCameraColorGuard.disablePictureProfileInOpenSession(
            transport = rejectTransport,
            initialProps = rejectTransport.fetchAllExtProps(),
            settleDelay = {},
        )
        assertTrue(blocked is GuardUnlockResult.Blocked)
        val blocker = (blocked as GuardUnlockResult.Blocked).blocker
        assertEquals(PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE, blocker.code)
        assertFalse(blocker.canDisablePictureProfile)
        assertNotNull(blocker.rawDetail)
    }

    @Test
    fun `resolveMap never misidentifies 0xD0E9 PP Color Mode as CustomLook`() {
        val props = listOf(
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_CREATIVE_LOOK,
                dataType = SonyExtPropParser.DTC_UINT16,
                getSet = 1,
                isEnabled = PtpConstants.PROP_ENABLE_FALSE,
                currentValue = 0L,
                enumValues = listOf(1L, 2L, 3L, 4L, 5L, 6L, 0x0101L),
            ),
            SonyExtPropDesc(
                propCode = PtpConstants.DPC_SONY_PP_COLOR_MODE,
                dataType = SonyExtPropParser.DTC_UINT16,
                getSet = 1,
                isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                currentValue = 3L,
                enumValues = listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L),
            ),
        )
        val map = SonyCreativeLookApplier.resolveMap(props)
        assertNull(map.customLook)
    }
}
