package com.sonycompanion.app

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SonyLookColorSimulatorTest {

    @Test
    fun `BW look produces monochrome gray across all swatches`() {
        val bw = CreativeLookPreset(name = "Mono", baseLook = CreativeLookBase.BW)
        SonyLookColorSimulator.referenceSwatches.forEach { spec ->
            val c = SonyLookColorSimulator.simulateSwatch(spec, bw)
            assertTrue("Expected equal R/G for ${spec.label}", abs(c.red - c.green) < 0.01f)
            assertTrue("Expected equal G/B for ${spec.label}", abs(c.green - c.blue) < 0.01f)
        }
    }

    @Test
    fun `SE sepia look shifts channels warmer than blue`() {
        val sepia = CreativeLookPreset(name = "Sepia", baseLook = CreativeLookBase.SE)
        val skin = SonyLookColorSimulator.referenceSwatches.first { it.role == SwatchRole.SKIN }
        val c = SonyLookColorSimulator.simulateSwatch(skin, sepia)
        assertTrue(c.red > c.green)
        assertTrue(c.green > c.blue)
    }

    @Test
    fun `Kelvin warm shift increases red and lowers blue relative to neutral`() {
        val neutral = CreativeLookPreset(
            name = "Neutral",
            baseLook = CreativeLookBase.ST,
            wbMode = WhiteBalanceMode.KEEP_CAMERA,
        )
        val warm = neutral.copy(
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 8000,
        )
        val ref = SonyLookColorSimulator.referenceSwatches.first { it.role == SwatchRole.HIGHLIGHT }
        val cNeutral = SonyLookColorSimulator.simulateSwatch(ref, neutral)
        val cWarm = SonyLookColorSimulator.simulateSwatch(ref, warm)
        assertNotEquals(cNeutral, cWarm)
        assertTrue(cWarm.blue < cNeutral.blue)
    }

    @Test
    fun `clamped enforces valid hardware parameter bounds`() {
        val outOfBounds = CreativeLookPreset(
            name = "Extreme",
            contrast = 99,
            highlights = -99,
            fade = -5,
            sharpnessRange = 99,
            whiteBalanceKelvin = 12000,
            wbShiftAmberBlue = -20.0,
            wbShiftGreenMagenta = 20.0,
        ).clamped()

        assertEquals(9, outOfBounds.contrast)
        assertEquals(-9, outOfBounds.highlights)
        assertEquals(0, outOfBounds.fade)
        assertEquals(5, outOfBounds.sharpnessRange)
        assertEquals(9900, outOfBounds.whiteBalanceKelvin)
        assertEquals(-7.0, outOfBounds.wbShiftAmberBlue, 1e-6)
        assertEquals(7.0, outOfBounds.wbShiftGreenMagenta, 1e-6)
    }
}
