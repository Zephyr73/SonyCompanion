package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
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

        val writes = mutableListOf<Pair<Int, Long>>()

        override fun openSdioSession() = Unit

        override fun fetchAllExtProps(): List<SonyExtPropDesc> {
            val isKelvin = wbCode == 0x8012L
            return listOf(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_CREATIVE_LOOK,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = 1,
                    currentValue = lookCode,
                    enumCount = 11,
                    enumValues = listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 0x0101L),
                ),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_CONTRAST, SonyExtPropParser.DTC_INT8, 1, 1, contrast, -9, 9, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_HIGHLIGHTS, SonyExtPropParser.DTC_INT8, 1, 1, highlights, -9, 9, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SHADOWS, SonyExtPropParser.DTC_INT8, 1, 1, shadows, -9, 9, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_FADE, SonyExtPropParser.DTC_INT8, 1, 1, fade, 0, 9, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SATURATION, SonyExtPropParser.DTC_INT8, 1, 1, saturation, -9, 9, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS, SonyExtPropParser.DTC_INT8, 1, 1, sharpness, 0, 9, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS_RANGE, SonyExtPropParser.DTC_INT8, 1, 1, sharpnessRange, 1, 5, 1),
                SonyExtPropDesc(PtpConstants.DPC_SONY_CREATIVE_LOOK_CLARITY, SonyExtPropParser.DTC_INT8, 1, 1, clarity, 0, 9, 1),
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_WHITE_BALANCE,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = 1,
                    currentValue = wbCode,
                    enumCount = 7,
                    enumValues = listOf(0x0002L, 0x0004L, 0x8010L, 0x8011L, 0x0006L, 0x8001L, 0x8012L),
                ),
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

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            writes.add(propCode to value)
            when (propCode) {
                PtpConstants.DPC_SONY_CREATIVE_LOOK -> lookCode = value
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

        val result = SonyCreativeLookApplier.applyPreset(transport, preset)

        assertTrue(result.failedDetails.isEmpty())
        assertEquals(0x8012L, transport.wbCode)
        assertEquals(6400L, transport.colorTemp)
        assertEquals(2L, transport.abValue)
        assertEquals(1L, transport.gmValue)

        val wbWriteIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_WHITE_BALANCE }
        val tempWriteIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_COLOR_TEMP }
        assertTrue(wbWriteIdx in 0 until tempWriteIdx)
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

        val result = SonyCreativeLookApplier.applyPreset(transport, preset)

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

        val result = SonyCreativeLookApplier.applyPreset(transport, preset)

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
        val result = SonyCreativeLookApplier.applyPreset(transport, updated)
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

        val result = SonyCreativeLookApplier.resetActiveLookToDefaults(transport)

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
}
