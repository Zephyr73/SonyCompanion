package com.sonycompanion.core.database

import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetBackupCodecTest {

    @Test
    fun `v1 backup without wbMode maps includeWhiteBalance true to KELVIN`() {
        val v1Json = """
            {
              "schemaVersion": 1,
              "cameraModel": "ILCE-6700",
              "exportedAtEpochMs": 1700000000000,
              "presets": [
                {
                  "id": "p1",
                  "name": "Legacy Warm",
                  "includeWhiteBalance": true,
                  "whiteBalanceKelvin": 5800,
                  "wbShiftAmberBlue": 2,
                  "wbShiftGreenMagenta": -1
                },
                {
                  "id": "p2",
                  "name": "Legacy Keep",
                  "includeWhiteBalance": false
                }
              ]
            }
        """.trimIndent()

        val bundle = PresetBackupCodec.decode(v1Json).getOrThrow()
        assertEquals(2, bundle.presets.size)

        val p1 = bundle.presets[0]
        assertEquals(WhiteBalanceMode.KELVIN, p1.wbMode)
        assertTrue(p1.includeWhiteBalance)
        assertEquals(5800, p1.whiteBalanceKelvin)
        assertEquals(2, p1.wbShiftAmberBlue)
        assertEquals(-1, p1.wbShiftGreenMagenta)

        val p2 = bundle.presets[1]
        assertEquals(WhiteBalanceMode.KEEP_CAMERA, p2.wbMode)
        assertFalse(p2.includeWhiteBalance)
    }

    @Test
    fun `v2 backup round-trips all WhiteBalanceMode values`() {
        val presets = WhiteBalanceMode.entries.mapIndexed { idx, mode ->
            CreativeLookPreset(
                id = "id-$idx",
                name = "Preset ${mode.name}",
                wbMode = mode,
                whiteBalanceKelvin = 6200,
                wbShiftAmberBlue = 3,
                wbShiftGreenMagenta = -2,
            )
        }

        val encoded = PresetBackupCodec.encode(presets)
        val decoded = PresetBackupCodec.decode(encoded).getOrThrow()

        assertEquals(presets.size, decoded.presets.size)
        presets.zip(decoded.presets).forEach { (expected, actual) ->
            assertEquals(expected.wbMode, actual.wbMode)
            assertEquals(expected.wbMode != WhiteBalanceMode.KEEP_CAMERA, actual.includeWhiteBalance)
        }
    }

    @Test
    fun `starter presets all specify explicit white balance`() {
        val starters = StarterPresets.defaults()
        assertTrue(starters.isNotEmpty())
        starters.forEach { preset ->
            assertTrue(
                "Starter ${preset.name} should have explicit WB mode",
                preset.effectiveWbMode != WhiteBalanceMode.KEEP_CAMERA,
            )
        }
    }
}
