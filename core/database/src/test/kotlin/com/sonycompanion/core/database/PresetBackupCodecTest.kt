package com.sonycompanion.core.database

import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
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
        assertEquals(2.0, p1.wbShiftAmberBlue, 1e-6)
        assertEquals(-1.0, p1.wbShiftGreenMagenta, 1e-6)

        val p2 = bundle.presets[1]
        assertEquals(WhiteBalanceMode.KEEP_CAMERA, p2.wbMode)
        assertFalse(p2.includeWhiteBalance)
    }

    @Test
    fun `v2 backup round-trips all WhiteBalanceMode values and fractional WB shifts`() {
        val presets = WhiteBalanceMode.entries.mapIndexed { idx, mode ->
            CreativeLookPreset(
                id = "id-$idx",
                name = "Preset ${mode.name}",
                wbMode = mode,
                whiteBalanceKelvin = 6200,
                wbShiftAmberBlue = 2.5,
                wbShiftGreenMagenta = -0.75,
            )
        }

        val encoded = PresetBackupCodec.encode(presets)
        val decoded = PresetBackupCodec.decode(encoded).getOrThrow()

        assertEquals(presets.size, decoded.presets.size)
        presets.zip(decoded.presets).forEach { (expected, actual) ->
            assertEquals(expected.wbMode, actual.wbMode)
            assertEquals(expected.wbMode != WhiteBalanceMode.KEEP_CAMERA, actual.includeWhiteBalance)
            assertEquals(2.5, actual.wbShiftAmberBlue, 1e-6)
            assertEquals(-0.75, actual.wbShiftGreenMagenta, 1e-6)
        }
    }

    @Test
    fun `clamped snaps A-B to 0_5 and G-M to 0_25 within -7 to 7`() {
        val snapped = CreativeLookPreset(
            name = "Snap Test",
            wbShiftAmberBlue = 2.3,
            wbShiftGreenMagenta = -0.68,
        ).clamped()

        assertEquals(2.5, snapped.wbShiftAmberBlue, 1e-6)
        assertEquals(-0.75, snapped.wbShiftGreenMagenta, 1e-6)

        val bounded = CreativeLookPreset(
            name = "Bounds Test",
            wbShiftAmberBlue = -8.2,
            wbShiftGreenMagenta = 9.4,
        ).clamped()

        assertEquals(-7.0, bounded.wbShiftAmberBlue, 1e-6)
        assertEquals(7.0, bounded.wbShiftGreenMagenta, 1e-6)

        assertEquals("A2.5", CreativeLookPreset.formatAbShift(2.5))
        assertEquals("B0.5", CreativeLookPreset.formatAbShift(-0.5))
        assertEquals("G0.75", CreativeLookPreset.formatGmShift(-0.75))
        assertEquals("M1.25", CreativeLookPreset.formatGmShift(1.25))
    }

    @Test
    fun `v3 backup round-trips both Creative Looks and Picture Profiles`() {
        val looks = listOf(CreativeLookPreset(id = "look-1", name = "Daily FL", wbMode = WhiteBalanceMode.DAYLIGHT))
        val profiles = listOf(
            PictureProfilePreset(
                id = "pp-1",
                name = "S-Cinetone Interview",
                slot = PictureProfileSlot.PP11,
                wbMode = WhiteBalanceMode.KELVIN,
                whiteBalanceKelvin = 5600,
                wbShiftAmberBlue = 1.0,
                wbShiftGreenMagenta = -0.25,
            ),
        )

        val encoded = PresetBackupCodec.encode(presets = looks, pictureProfiles = profiles, cameraModel = "ILCE-6700")
        val decoded = PresetBackupCodec.decode(encoded).getOrThrow()

        assertEquals(1, decoded.presets.size)
        assertEquals(1, decoded.pictureProfiles.size)
        assertEquals(PictureProfileSlot.PP11, decoded.pictureProfiles.first().slot)
        assertEquals(WhiteBalanceMode.KELVIN, decoded.pictureProfiles.first().wbMode)
        assertEquals(5600, decoded.pictureProfiles.first().whiteBalanceKelvin)
        assertEquals(1.0, decoded.pictureProfiles.first().wbShiftAmberBlue, 1e-6)
        assertEquals(-0.25, decoded.pictureProfiles.first().wbShiftGreenMagenta, 1e-6)
    }

    @Test
    fun `v4 backup round-trips custom PP parameters and decodes legacy v3 profiles`() {
        val customProfile = PictureProfilePreset(
            id = "pp-custom",
            name = "Custom Cine",
            slot = PictureProfileSlot.PP2,
            customizeParameters = true,
            parameters = PictureProfileParameters(
                blackLevel = -5,
                gamma = PictureProfileGamma.CINE1,
                kneeMode = PictureProfileKneeMode.MANUAL,
                kneeManualPoint = 8750,
                kneeManualSlope = 2,
                colorMode = PictureProfileColorMode.SGAMUT3,
                saturation = 12,
                colorDepthRed = -3,
                detailLevel = -2,
            ),
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 5600,
        )
        val lutProfile = PictureProfilePreset(
            id = "pp-lut",
            name = "LUT 1",
            slot = PictureProfileSlot.PPLUT1,
            userLutIndex = 4,
        )
        val encoded = PresetBackupCodec.encode(emptyList(), listOf(customProfile, lutProfile))
        val decoded = PresetBackupCodec.decode(encoded).getOrThrow()
        assertEquals(2, decoded.pictureProfiles.size)
        val decCustom = decoded.pictureProfiles[0]
        assertTrue(decCustom.customizeParameters)
        assertEquals(-5, decCustom.parameters.blackLevel)
        assertEquals(PictureProfileGamma.CINE1, decCustom.parameters.gamma)
        assertEquals(8750, decCustom.parameters.kneeManualPoint)
        assertEquals(PictureProfileColorMode.SGAMUT3, decCustom.parameters.colorMode)
        assertEquals(-3, decCustom.parameters.colorDepthRed)
        assertEquals(4, decoded.pictureProfiles[1].userLutIndex)

        val v3Legacy = """
            {
              "schemaVersion": 3,
              "cameraModel": "ILCE-6700",
              "exportedAtEpochMs": 1700000000000,
              "presets": [],
              "pictureProfiles": [
                { "id": "legacy-pp", "name": "Legacy PP11", "slot": "PP11" }
              ]
            }
        """.trimIndent()
        val legacyDecoded = PresetBackupCodec.decode(v3Legacy).getOrThrow()
        assertEquals(1, legacyDecoded.pictureProfiles.size)
        assertFalse(legacyDecoded.pictureProfiles.first().customizeParameters)
        assertEquals(PictureProfileSlot.PP11, legacyDecoded.pictureProfiles.first().slot)
    }

    @Test
    fun `decode recovers backup with BOM and trailing stale overwrite bytes`() {
        val corrupted = "\uFEFF" + """
            {
                "schemaVersion": 3,
                "cameraModel": "ILCE-6700",
                "exportedAtEpochMs": 1797820412223,
                "presets": [
                    {
                        "id": "p-notes",
                        "name": "Classic Neg",
                        "baseLook": "FL",
                        "notes": "Contains {braces} and \"quoted\" text",
                        "wbMode": "AWB",
                        "includeWhiteBalance": true,
                        "wbShiftAmberBlue": 2.0,
                        "wbShiftGreenMagenta": 1.5
                    }
                ],
                "pictureProfiles": []
            }datedAtEpochMs": 1797647115898
                    }
                ]
            }
        """.trimIndent()

        val result = PresetBackupCodec.decode(corrupted)
        assertTrue("Expected corrupted trailing-bytes backup to recover", result.isSuccess)
        val bundle = result.getOrThrow()
        assertEquals(1, bundle.presets.size)
        assertEquals("Classic Neg", bundle.presets.first().name)
        assertEquals("Contains {braces} and \"quoted\" text", bundle.presets.first().notes)
        assertEquals(0, bundle.pictureProfiles.size)
    }

    @Test
    fun `decode rejects completely invalid text and unrelated JSON`() {
        assertTrue(PresetBackupCodec.decode("not json at all").isFailure)
        assertTrue(PresetBackupCodec.decode("""{"hello": "world"}""").isFailure)
        assertTrue(PresetBackupCodec.decode("""{"hello": "world"} trailing""").isFailure)
    }

    @Test
    fun `public builds keep StarterPresets empty and room migrations cover versions 1 to 5`() {
        val starters = StarterPresets.defaults()
        assertTrue("Repository/FOSS builds must keep StarterPresets empty", starters.isEmpty())
        assertEquals(1, SonyCompanionDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, SonyCompanionDatabase.MIGRATION_1_2.endVersion)
        assertEquals(2, SonyCompanionDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, SonyCompanionDatabase.MIGRATION_2_3.endVersion)
        assertEquals(3, SonyCompanionDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, SonyCompanionDatabase.MIGRATION_3_4.endVersion)
        assertEquals(4, SonyCompanionDatabase.MIGRATION_4_5.startVersion)
        assertEquals(5, SonyCompanionDatabase.MIGRATION_4_5.endVersion)
    }
}
