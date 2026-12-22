package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SonyCreativeLookApplierTest {

    private class FakeTransport(
        var abRange: LongRange = -7L..7L,
        var gmRange: LongRange = -7L..7L,
        initialWb: Long = 0x0002L,
        initialKelvin: Long = 5500L,
        initialAb: Long = 0L,
        initialGm: Long = 0L,
    ) : SonyRemoteTransport {
        var lookCode: Long = 0x0001L
        var contrast: Long = 0L
        var highlights: Long = 0L
        var shadows: Long = 0L
        var fade: Long = 0L
        var saturation: Long = 0L
        var sharpness: Long = 3L
        var sharpnessRange: Long = 3L
        var clarity: Long = 0L
        var wbCode: Long = initialWb
        var colorTemp: Long = initialKelvin
        var abValue: Long = initialAb
        var gmValue: Long = initialGm
        var ppValue: Long = 0L
        var ppEnabled: Int = PtpConstants.PROP_ENABLE_TRUE
        var hlgValue: Long = PtpConstants.HLG_STILL_OFF
        var hlgEnabled: Int = PtpConstants.PROP_ENABLE_DISPLAY_ONLY
        var logShootingActive: Boolean = false
        var exposureProgram: Long? = null
        var recordingState: Long? = null

        val writes = mutableListOf<Pair<Int, Long>>()

        override fun openSdioSession() = Unit

        override fun fetchAllExtProps(): List<SonyExtPropDesc> {
            val isKelvin = wbCode == 0x8012L
            val lookEnabled = if (ppValue != 0L || hlgValue == PtpConstants.HLG_STILL_ON || logShootingActive) {
                PtpConstants.PROP_ENABLE_FALSE
            } else {
                PtpConstants.PROP_ENABLE_TRUE
            }
            return buildList {
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_CREATIVE_LOOK,
                        dataType = SonyExtPropParser.DTC_UINT16,
                        getSet = 1,
                        isEnabled = lookEnabled,
                        currentValue = if (lookEnabled == PtpConstants.PROP_ENABLE_TRUE) lookCode else 0L,
                        enumCount = 11,
                        enumValues = listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 0x0101L),
                    ),
                )
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_PICTURE_PROFILE,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = 1,
                        isEnabled = if (hlgValue == PtpConstants.HLG_STILL_ON || logShootingActive) {
                            PtpConstants.PROP_ENABLE_FALSE
                        } else {
                            ppEnabled
                        },
                        currentValue = ppValue,
                        enumCount = 9,
                        enumValues = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L),
                    ),
                )
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_HLG_STILL_IMAGE,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = 1,
                        isEnabled = hlgEnabled,
                        currentValue = hlgValue,
                        enumCount = 2,
                        enumValues = listOf(2L, 1L),
                    ),
                )
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_LOG_SHOOTING_SUB,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = 1,
                        isEnabled = if (logShootingActive) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                        currentValue = if (logShootingActive) 2L else 0L,
                    ),
                )
                exposureProgram?.let { prog ->
                    add(
                        SonyExtPropDesc(
                            propCode = PtpConstants.DPC_SONY_EXPOSURE_PROGRAM,
                            dataType = SonyExtPropParser.DTC_UINT32,
                            getSet = 1,
                            isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
                            currentValue = prog,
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
                            enumCount = 2,
                            enumValues = listOf(1L, 2L),
                        ),
                    )
                }
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_CONTRAST, SonyExtPropParser.DTC_INT8, 1, lookEnabled, contrast, -9, 9, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_HIGHLIGHTS, SonyExtPropParser.DTC_INT8, 1, lookEnabled, highlights, -9, 9, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SHADOWS, SonyExtPropParser.DTC_INT8, 1, lookEnabled, shadows, -9, 9, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_FADE, SonyExtPropParser.DTC_INT8, 1, lookEnabled, fade, 0, 9, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SATURATION, SonyExtPropParser.DTC_INT8, 1, lookEnabled, saturation, -9, 9, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS, SonyExtPropParser.DTC_INT8, 1, lookEnabled, sharpness, 0, 9, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS_RANGE, SonyExtPropParser.DTC_INT8, 1, lookEnabled, sharpnessRange, 1, 5, 1))
                add(SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_CLARITY, SonyExtPropParser.DTC_INT8, 1, lookEnabled, clarity, 0, 9, 1))
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_WHITE_BALANCE,
                        dataType = SonyExtPropParser.DTC_UINT16,
                        getSet = 1,
                        isEnabled = 1,
                        currentValue = wbCode,
                        enumCount = 7,
                        enumValues = listOf(0x0002L, 0x0004L, 0x8010L, 0x8011L, 0x0006L, 0x8001L, 0x8012L),
                    ),
                )
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_COLOR_TEMP,
                        dataType = SonyExtPropParser.DTC_UINT16,
                        getSet = 1,
                        isEnabled = if (isKelvin) 1 else 0,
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
                        isEnabled = 1,
                        currentValue = abValue,
                        minValue = abRange.first,
                        maxValue = abRange.last,
                        stepValue = 1L,
                    ),
                )
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_WB_GM,
                        dataType = SonyExtPropParser.DTC_INT8,
                        getSet = 1,
                        isEnabled = 1,
                        currentValue = gmValue,
                        minValue = gmRange.first,
                        maxValue = gmRange.last,
                        stepValue = 1L,
                    ),
                )
            }
        }

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            writes.add(propCode to value)
            when (propCode) {
                PtpConstants.DPC_SONY_CREATIVE_LOOK -> lookCode = value
                PtpConstants.DPC_SONY_PICTURE_PROFILE -> ppValue = value
                PtpConstants.DPC_SONY_HLG_STILL_IMAGE -> hlgValue = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_CONTRAST -> contrast = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_HIGHLIGHTS -> highlights = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_SHADOWS -> shadows = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_FADE -> fade = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_SATURATION -> saturation = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS -> sharpness = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS_RANGE -> sharpnessRange = value
                PtpConstants.DPC_SONY_CREATIVE_LOOK_CLARITY -> clarity = value
                PtpConstants.DPC_WHITE_BALANCE -> wbCode = value
                PtpConstants.DPC_SONY_COLOR_TEMP -> {
                    if (wbCode != 0x8012L) return 0x201C // rejected if not in Kelvin mode
                    colorTemp = value
                }
                PtpConstants.DPC_SONY_WB_AB -> abValue = value
                PtpConstants.DPC_SONY_WB_GM -> gmValue = value
            }
            return PtpConstants.RESP_OK
        }
    }

    @Test
    fun `applyPreset with KELVIN switches WB mode before writing ColorTemp and shifts`() {
        val transport = FakeTransport(initialWb = 0x0002L, initialKelvin = 5500L)
        val preset = CreativeLookPreset(
            name = "Warm Film",
            baseLook = CreativeLookBase.FL,
            contrast = 3,
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 6400,
            wbShiftAmberBlue = 2.0,
            wbShiftGreenMagenta = -1.0,
        )

        val delays = mutableListOf<Long>()
        val result = SonyCreativeLookApplier.applyPreset(transport, preset, settleDelay = { delays.add(it) })

        assertTrue(result.failedDetails.isEmpty())
        assertEquals(0x8012L, transport.wbCode)
        assertEquals(6400L, transport.colorTemp)
        assertEquals(2L, transport.abValue)
        assertEquals(1L, transport.gmValue)
        // WB mode changed -> 80ms settle delay runs before ColorTemp/shifts.
        assertTrue(delays.contains(80L))

        val wbWriteIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_WHITE_BALANCE }
        val tempWriteIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_COLOR_TEMP }
        assertTrue(wbWriteIdx in 0 until tempWriteIdx)

        // Re-applying identical state triggers zero settle delays.
        val repeatDelays = mutableListOf<Long>()
        val repeatResult = SonyCreativeLookApplier.applyPreset(transport, preset, settleDelay = { repeatDelays.add(it) })
        assertTrue(repeatResult.failedDetails.isEmpty())
        assertTrue("Expected zero delays on unchanged apply, got $repeatDelays", repeatDelays.isEmpty())
    }

    @Test
    fun `applyPreset with DAYLIGHT writes WB mode and shifts without ColorTemp`() {
        val transport = FakeTransport(initialWb = 0x8012L, initialKelvin = 5500L)
        val preset = CreativeLookPreset(
            name = "Classic Neg",
            baseLook = CreativeLookBase.FL,
            wbMode = WhiteBalanceMode.DAYLIGHT,
            wbShiftAmberBlue = 1.0,
            wbShiftGreenMagenta = -2.0,
        )

        val result = SonyCreativeLookApplier.applyPreset(transport, preset, settleDelay = {})

        assertTrue(result.failedDetails.isEmpty())
        assertEquals(0x0004L, transport.wbCode)
        assertEquals(1L, transport.abValue)
        assertEquals(2L, transport.gmValue)
        assertTrue(transport.writes.none { it.first == PtpConstants.DPC_SONY_COLOR_TEMP })
    }

    @Test
    fun `applyPreset and readCurrentLook preserve 0_5 A-B and 0_25 G-M steps on fine-step camera`() {
        val transport = FakeTransport(
            abRange = -14L..14L,
            gmRange = -28L..28L,
            initialWb = 0x0002L,
        )
        val preset = CreativeLookPreset(
            name = "Fine Shift",
            baseLook = CreativeLookBase.FL,
            wbMode = WhiteBalanceMode.AWB,
            wbShiftAmberBlue = 2.5,
            wbShiftGreenMagenta = -0.75,
        )

        val result = SonyCreativeLookApplier.applyPreset(transport, preset, settleDelay = {})

        assertTrue(result.failedDetails.isEmpty())
        assertEquals(5L, transport.abValue)
        assertEquals(3L, transport.gmValue)

        val imported = SonyCreativeLookApplier.readCurrentLook(transport)
        assertEquals(2.5, imported.wbShiftAmberBlue, 1e-6)
        assertEquals(-0.75, imported.wbShiftGreenMagenta, 1e-6)
    }

    @Test
    fun `applyPreset and readCurrentLook preserve 0_5 A-B and 0_25 G-M steps on unsigned offset camera`() {
        val transport = FakeTransport(
            abRange = 0L..28L,
            gmRange = 0L..56L,
            initialWb = 0x8011L,
            initialAb = 13L, // B0.5
            initialGm = 29L, // G0.25 on wire -> -0.25 in model
        )
        transport.lookCode = CreativeLookBase.IN.sdkCode.toLong()

        val imported = SonyCreativeLookApplier.readCurrentLook(transport)
        assertEquals(-0.5, imported.wbShiftAmberBlue, 1e-6)
        assertEquals(-0.25, imported.wbShiftGreenMagenta, 1e-6)

        val updated = imported.copy(wbShiftAmberBlue = -5.5, wbShiftGreenMagenta = -1.25)
        val result = SonyCreativeLookApplier.applyPreset(transport, updated, settleDelay = {})
        assertTrue(result.failedDetails.isEmpty())
        assertEquals(3L, transport.abValue) // 14 + (-5.5 * 2) = 3
        assertEquals(33L, transport.gmValue) // 28 + (1.25 * 4) = 33
    }

    @Test
    fun `resetActiveLookToDefaults sets ST and AWB with neutral AB and GM`() {
        val transport = FakeTransport(
            abRange = 0L..14L,
            gmRange = 0L..14L,
            initialWb = 0x8012L,
            initialKelvin = 6200L,
            initialAb = 10L,
            initialGm = 4L,
        )
        transport.lookCode = 0x0006L
        transport.contrast = 5L
        transport.sharpness = 0L

        val result = SonyCreativeLookApplier.resetActiveLookToDefaults(transport, settleDelay = {})

        assertTrue(result.failedDetails.isEmpty())
        assertEquals(CreativeLookBase.ST.sdkCode.toLong(), transport.lookCode)
        assertEquals(0L, transport.contrast)
        assertEquals(3L, transport.sharpness)
        assertEquals(3L, transport.sharpnessRange)
        assertEquals(0x0002L, transport.wbCode)
        assertEquals(7L, transport.abValue)
        assertEquals(7L, transport.gmValue)
    }

    @Test
    fun `readCurrentLook captures WB mode and decodes offset-encoded shifts`() {
        val transport = FakeTransport(
            abRange = 0L..14L,
            gmRange = 0L..14L,
            initialWb = 0x8011L, // Cloudy
            initialAb = 9L, // +2
            initialGm = 5L, // -2
        )
        transport.lookCode = CreativeLookBase.IN.sdkCode.toLong()

        val imported = SonyCreativeLookApplier.readCurrentLook(transport)

        assertEquals(CreativeLookBase.IN, imported.baseLook)
        assertEquals(CreativeLookSlot.ACTIVE, imported.targetSlot)
        assertEquals(WhiteBalanceMode.CLOUDY, imported.wbMode)
        assertEquals(2.0, imported.wbShiftAmberBlue, 1e-6)
        assertEquals(2.0, imported.wbShiftGreenMagenta, 1e-6)
    }

    @Test
    fun `applyPreset blocks when Picture Profile is active and disablePictureProfileAndApply switches cleanly`() {
        val transport = FakeTransport().apply { ppValue = 4L }
        val preset = CreativeLookPreset(name = "Daily FL", baseLook = CreativeLookBase.FL, contrast = 2)

        val blocked = SonyCreativeLookApplier.applyPreset(transport, preset, settleDelay = {})
        assertNotNull(blocked.blocker)
        assertEquals(PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE, blocked.blocker?.code)
        assertTrue(blocked.blocker!!.canDisablePictureProfile)
        assertEquals("PP4", blocked.blocker?.activeSlotCode)
        assertTrue(transport.writes.isEmpty())

        val fixed = SonyCreativeLookApplier.disablePictureProfileAndApply(transport, preset, settleDelay = {})
        assertNull(fixed.blocker)
        assertEquals(0L, transport.ppValue)
        assertEquals(CreativeLookBase.FL.sdkCode.toLong(), transport.lookCode)
        assertEquals(2L, transport.contrast)
    }

    @Test
    fun `applyPreset detects HLG Still, Log Shooting, Recording, Auto, and Scene modes`() {
        val hlg = FakeTransport().apply {
            hlgValue = PtpConstants.HLG_STILL_ON
            hlgEnabled = PtpConstants.PROP_ENABLE_TRUE
        }
        val preset = CreativeLookPreset(name = "Film", baseLook = CreativeLookBase.FL)
        val hlgBlocked = SonyCreativeLookApplier.applyPreset(hlg, preset, settleDelay = {})
        assertEquals(PictureProfileBlockerCode.HLG_STILL_ACTIVE, hlgBlocked.blocker?.code)
        assertTrue(hlgBlocked.blocker!!.canDisableHlgStill)

        val hlgFixed = SonyCreativeLookApplier.disableHlgStillAndApply(hlg, preset, settleDelay = {})
        assertNull(hlgFixed.blocker)
        assertEquals(PtpConstants.HLG_STILL_OFF, hlg.hlgValue)

        val log = FakeTransport().apply { logShootingActive = true }
        assertEquals(PictureProfileBlockerCode.LOG_SHOOTING_ACTIVE, SonyCreativeLookApplier.applyPreset(log, preset, settleDelay = {}).blocker?.code)

        val rec = FakeTransport().apply { recordingState = 2L }
        assertEquals(PictureProfileBlockerCode.RECORDING_ACTIVE, SonyCreativeLookApplier.applyPreset(rec, preset, settleDelay = {}).blocker?.code)

        val auto = FakeTransport().apply { exposureProgram = 0x00048000L }
        assertEquals(PictureProfileBlockerCode.AUTO_SHOOTING_MODE, SonyCreativeLookApplier.applyPreset(auto, preset, settleDelay = {}).blocker?.code)

        val scene = FakeTransport().apply { exposureProgram = 0x00058011L }
        assertEquals(PictureProfileBlockerCode.SCENE_SELECTION_MODE, SonyCreativeLookApplier.applyPreset(scene, preset, settleDelay = {}).blocker?.code)
    }

    @Test(expected = IllegalStateException::class)
    fun `readCurrentLook throws clear error when Picture Profile is active`() {
        val transport = FakeTransport().apply { ppValue = 11L }
        SonyCreativeLookApplier.readCurrentLook(transport)
    }
}
