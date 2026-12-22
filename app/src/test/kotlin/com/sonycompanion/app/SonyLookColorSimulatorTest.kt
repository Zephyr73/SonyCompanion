package com.sonycompanion.app

import androidx.compose.ui.graphics.Color
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SonyLookColorSimulatorTest {

    private fun luma(c: Color): Float = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

    private fun chroma(c: Color): Float {
        val lab = SonyColorMath.linearRgbToOklab(
            SonyColorMath.srgbToLinear(c.red),
            SonyColorMath.srgbToLinear(c.green),
            SonyColorMath.srgbToLinear(c.blue),
        )
        return SonyColorMath.oklabToOklch(lab)[1]
    }

    private fun swatch(role: SwatchRole): PaletteSwatchSpec =
        SonyLookColorSimulator.referenceSwatches.first { it.role == role }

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
        val c = SonyLookColorSimulator.simulateSwatch(swatch(SwatchRole.SKIN), sepia)
        assertTrue(c.red > c.green)
        assertTrue(c.green > c.blue)
    }

    @Test
    fun `Kelvin warm shift increases red and lowers blue while keeping pure black neutral`() {
        val neutral = CreativeLookPreset(
            name = "Neutral",
            baseLook = CreativeLookBase.ST,
            wbMode = WhiteBalanceMode.KEEP_CAMERA,
        )
        val warm = neutral.copy(
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 8000,
        )
        val ref = swatch(SwatchRole.HIGHLIGHT)
        val cNeutral = SonyLookColorSimulator.simulateSwatch(ref, neutral)
        val cWarm = SonyLookColorSimulator.simulateSwatch(ref, warm)
        assertNotEquals(cNeutral, cWarm)
        assertTrue(cWarm.blue < cNeutral.blue)

        val pureBlack = PaletteSwatchSpec("Black", Color.Black, SwatchRole.DEEP_BLACK)
        val blackWarm = SonyLookColorSimulator.simulateSwatch(pureBlack, warm)
        assertTrue(abs(blackWarm.red - blackWarm.blue) < 0.01f)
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

    @Test
    fun `S-Log3 lifts deep blacks and compresses highlights compared to Movie and Still`() {
        val movie = PictureProfilePreset(
            name = "Movie",
            slot = PictureProfileSlot.PP1,
            customizeParameters = true,
            parameters = PictureProfileParameters(gamma = PictureProfileGamma.MOVIE),
        )
        val still = movie.copy(
            parameters = PictureProfileParameters(gamma = PictureProfileGamma.STILL),
        )
        val slog3 = movie.copy(
            parameters = PictureProfileParameters(gamma = PictureProfileGamma.SLOG3, colorMode = PictureProfileColorMode.SGAMUT3_CINE),
        )

        val blkMovie = SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.DEEP_BLACK), movie)
        val blkSlog = SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.DEEP_BLACK), slog3)
        assertTrue("S-Log3 should lift blacks", luma(blkSlog) > luma(blkMovie))

        val hlStill = SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.HIGHLIGHT), still)
        val hlSlog = SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.HIGHLIGHT), slog3)
        assertTrue("S-Log3 should compress highlights", luma(hlSlog) < luma(hlStill))
    }

    @Test
    fun `Picture Profile BW color mode and minus-32 saturation produce monochrome gray`() {
        val bw = PictureProfilePreset(
            name = "BW",
            slot = PictureProfileSlot.PP1,
            customizeParameters = true,
            parameters = PictureProfileParameters(colorMode = PictureProfileColorMode.BW),
        )
        val desat = PictureProfilePreset(
            name = "Desat",
            slot = PictureProfileSlot.PP1,
            customizeParameters = true,
            parameters = PictureProfileParameters(saturation = -32),
        )
        SonyLookColorSimulator.referenceSwatches.forEach { spec ->
            val cBw = SonyLookColorSimulator.simulateProfileSwatch(spec, bw)
            assertTrue("BW R/G mismatch for ${spec.label}", abs(cBw.red - cBw.green) < 0.01f)
            assertTrue("BW G/B mismatch for ${spec.label}", abs(cBw.green - cBw.blue) < 0.01f)

            val cDesat = SonyLookColorSimulator.simulateProfileSwatch(spec, desat)
            assertTrue("Desat R/G mismatch for ${spec.label}", abs(cDesat.red - cDesat.green) < 0.01f)
            assertTrue("Desat G/B mismatch for ${spec.label}", abs(cDesat.green - cDesat.blue) < 0.01f)
        }
    }

    @Test
    fun `SGamut3 produces lower chroma than Movie and Saturation plus32 increases chroma`() {
        val red = swatch(SwatchRole.RED)
        val movie = PictureProfilePreset(
            name = "Movie",
            slot = PictureProfileSlot.PP1,
            customizeParameters = true,
            parameters = PictureProfileParameters(colorMode = PictureProfileColorMode.MOVIE),
        )
        val sgamut = movie.copy(parameters = PictureProfileParameters(colorMode = PictureProfileColorMode.SGAMUT3))
        val boosted = movie.copy(parameters = PictureProfileParameters(saturation = 32))

        val cMovie = chroma(SonyLookColorSimulator.simulateProfileSwatch(red, movie))
        val cSGamut = chroma(SonyLookColorSimulator.simulateProfileSwatch(red, sgamut))
        val cBoost = chroma(SonyLookColorSimulator.simulateProfileSwatch(red, boosted))

        assertTrue(cSGamut < cMovie)
        assertTrue(cBoost > cMovie)
    }

    @Test
    fun `Black Level and Black Gamma behave accurately including HLG lock`() {
        val blackMinus = PictureProfilePreset(
            name = "B-",
            slot = PictureProfileSlot.PP1,
            customizeParameters = true,
            parameters = PictureProfileParameters(blackLevel = -15),
        )
        val blackPlus = blackMinus.copy(parameters = PictureProfileParameters(blackLevel = 15))
        assertTrue(
            luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.DEEP_BLACK), blackPlus)) >
                luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.DEEP_BLACK), blackMinus)),
        )

        val bgLow = blackMinus.copy(parameters = PictureProfileParameters(blackGammaLevel = -7))
        val bgHigh = blackMinus.copy(parameters = PictureProfileParameters(blackGammaLevel = 7))
        assertTrue(
            luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.SHADOW), bgHigh)) >
                luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.SHADOW), bgLow)),
        )

        val hlgLow = blackMinus.copy(
            parameters = PictureProfileParameters(
                gamma = PictureProfileGamma.HLG2,
                colorMode = PictureProfileColorMode.BT2020,
                blackGammaLevel = -7,
            ),
        )
        val hlgHigh = hlgLow.copy(parameters = hlgLow.parameters.copy(blackGammaLevel = 7))
        assertEquals(
            SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.SHADOW), hlgLow),
            SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.SHADOW), hlgHigh),
        )
    }

    @Test
    fun `Knee Manual compression, Color Depth Red density, and Color Phase shift accurately`() {
        val kneeOff = PictureProfilePreset(
            name = "KneeOff",
            slot = PictureProfileSlot.PP1,
            customizeParameters = true,
            parameters = PictureProfileParameters(
                kneeMode = PictureProfileKneeMode.MANUAL,
                kneeManualPoint = 7500,
                kneeManualSlope = 5,
            ),
        )
        val kneeStrong = kneeOff.copy(
            parameters = kneeOff.parameters.copy(kneeManualSlope = -5),
        )
        assertTrue(
            luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.HIGHLIGHT), kneeStrong)) <
                luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.HIGHLIGHT), kneeOff)),
        )

        val neutral = PictureProfilePreset(name = "N", slot = PictureProfileSlot.PP1, customizeParameters = true)
        val redDeep = neutral.copy(parameters = PictureProfileParameters(colorDepthRed = 7))
        val redLight = neutral.copy(parameters = PictureProfileParameters(colorDepthRed = -7))
        assertTrue(
            luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.RED), redDeep)) <
                luma(SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.RED), redLight)),
        )
        assertEquals(
            SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.BLUE), neutral),
            SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.BLUE), redDeep),
        )

        val phaseShifted = neutral.copy(parameters = PictureProfileParameters(colorPhase = 7))
        assertNotEquals(
            SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.RED), neutral),
            SonyLookColorSimulator.simulateProfileSwatch(swatch(SwatchRole.RED), phaseShifted),
        )
    }
}
