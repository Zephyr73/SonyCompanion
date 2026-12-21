package com.sonycompanion.core.model

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Base Creative Look profiles supported by compatible Sony Alpha cameras.
 */
@Serializable
enum class CreativeLookBase(val code: String, val label: String, val sdkCode: Int) {
    ST("ST", "Standard", 0x0001),
    PT("PT", "Portrait", 0x0002),
    NT("NT", "Neutral", 0x0003),
    VV("VV", "Vivid", 0x0004),
    VV2("VV2", "Vivid 2", 0x0005),
    FL("FL", "Film", 0x0006),
    IN("IN", "Instant", 0x0007),
    SH("SH", "Soft High-key", 0x0008),
    BW("BW", "Black & White", 0x0009),
    SE("SE", "Sepia", 0x000A),
}

/**
 * Target slot on compatible Sony cameras: active look or Custom Look 1..6.
 */
@Serializable
enum class CreativeLookSlot(val label: String, val customSlotCode: Int?) {
    ACTIVE("Active Look", null),
    CUSTOM_1("Custom 1", 0x0101),
    CUSTOM_2("Custom 2", 0x0102),
    CUSTOM_3("Custom 3", 0x0103),
    CUSTOM_4("Custom 4", 0x0104),
    CUSTOM_5("Custom 5", 0x0105),
    CUSTOM_6("Custom 6", 0x0106),
}

/**
 * White balance mode stored with a Creative Look preset.
 */
@Serializable
enum class WhiteBalanceMode(
    val label: String,
    val shortLabel: String,
    val ptpCodes: List<Long>,
) {
    KEEP_CAMERA("Keep Camera", "Keep WB", emptyList()),
    AWB("Auto (AWB)", "AWB", listOf(0x0002L)),
    DAYLIGHT("Daylight", "Daylight", listOf(0x0004L)),
    SHADE("Shade", "Shade", listOf(0x8010L)),
    CLOUDY("Cloudy", "Cloudy", listOf(0x8011L)),
    INCANDESCENT("Incandescent", "Tungsten", listOf(0x0006L)),
    FLUORESCENT("Fluorescent", "Fluor", listOf(0x8001L, 0x0005L, 0x8002L, 0x8003L, 0x8004L)),
    KELVIN("Color Temp (K)", "Kelvin", listOf(0x8012L, 0x8007L)),
    ;

    companion object {
        fun fromPtpCode(code: Long?): WhiteBalanceMode? =
            if (code == null) null else entries.firstOrNull { code in it.ptpCodes }
    }
}

/**
 * A locally saved Creative Look preset matching Sony Creative Look parameter ranges.
 */
@Serializable
data class CreativeLookPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseLook: CreativeLookBase = CreativeLookBase.FL,
    val targetSlot: CreativeLookSlot = CreativeLookSlot.ACTIVE,
    val contrast: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
    val fade: Int = 0,
    val saturation: Int = 0,
    val sharpness: Int = 0,
    val sharpnessRange: Int = 3,
    val clarity: Int = 0,
    val wbMode: WhiteBalanceMode = WhiteBalanceMode.KEEP_CAMERA,
    val includeWhiteBalance: Boolean = false,
    val whiteBalanceKelvin: Int = 5500,
    val wbShiftAmberBlue: Double = 0.0,
    val wbShiftGreenMagenta: Double = 0.0,
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val isFavorite: Boolean = false,
    val isStarter: Boolean = false,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    /**
     * Resolves the effective WB mode, preserving compatibility with v1 presets that only set [includeWhiteBalance].
     */
    val effectiveWbMode: WhiteBalanceMode
        get() = when {
            wbMode != WhiteBalanceMode.KEEP_CAMERA -> wbMode
            includeWhiteBalance -> WhiteBalanceMode.KELVIN
            else -> WhiteBalanceMode.KEEP_CAMERA
        }

    /**
     * Clamps all numeric parameters to the valid Sony Creative Look hardware bounds.
     */
    fun clamped(): CreativeLookPreset {
        val resolvedWbMode = effectiveWbMode
        return copy(
            contrast = contrast.coerceIn(-9, 9),
            highlights = highlights.coerceIn(-9, 9),
            shadows = shadows.coerceIn(-9, 9),
            fade = fade.coerceIn(0, 9),
            saturation = saturation.coerceIn(-9, 9),
            sharpness = sharpness.coerceIn(0, 9),
            sharpnessRange = sharpnessRange.coerceIn(1, 5),
            clarity = clarity.coerceIn(0, 9),
            wbMode = resolvedWbMode,
            includeWhiteBalance = resolvedWbMode != WhiteBalanceMode.KEEP_CAMERA,
            whiteBalanceKelvin = whiteBalanceKelvin.coerceIn(2500, 9900),
            wbShiftAmberBlue = snapShift(wbShiftAmberBlue, WB_AB_STEP),
            wbShiftGreenMagenta = snapShift(wbShiftGreenMagenta, WB_GM_STEP),
        )
    }

    companion object {
        const val WB_SHIFT_MIN = -7.0
        const val WB_SHIFT_MAX = 7.0
        const val WB_AB_STEP = 0.5
        const val WB_GM_STEP = 0.25

        fun snapShift(value: Double, step: Double): Double {
            if (!value.isFinite() || step <= 0.0) return 0.0
            val clamped = value.coerceIn(WB_SHIFT_MIN, WB_SHIFT_MAX)
            val snapped = ((clamped / step).roundToInt() * step).coerceIn(WB_SHIFT_MIN, WB_SHIFT_MAX)
            return if (snapped == 0.0) 0.0 else snapped
        }

        fun formatShiftMagnitude(magnitude: Double): String {
            val quarterSteps = (abs(magnitude).coerceIn(0.0, WB_SHIFT_MAX) * 4.0).roundToInt()
            val whole = quarterSteps / 4
            return when (val rem = quarterSteps % 4) {
                0 -> whole.toString()
                2 -> "$whole.5"
                else -> "$whole.${rem * 25}"
            }
        }

        fun formatAbShift(shift: Double, zeroLabel: String = "A0"): String {
            val snapped = snapShift(shift, WB_AB_STEP)
            return when {
                snapped > 0.0 -> "A${formatShiftMagnitude(snapped)}"
                snapped < 0.0 -> "B${formatShiftMagnitude(-snapped)}"
                else -> zeroLabel
            }
        }

        fun formatGmShift(shift: Double, zeroLabel: String = "G0"): String {
            val snapped = snapShift(shift, WB_GM_STEP)
            return when {
                snapped > 0.0 -> "M${formatShiftMagnitude(snapped)}"
                snapped < 0.0 -> "G${formatShiftMagnitude(-snapped)}"
                else -> zeroLabel
            }
        }

        fun formatSigned(value: Int): String = if (value > 0) "+$value" else value.toString()
    }
}

/**
 * Versioned portable JSON backup bundle exported/imported via Android SAF.
 */
@Serializable
data class CreativeLookBackupBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val cameraModel: String = "Sony Camera",
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val presets: List<CreativeLookPreset>,
    val pictureProfiles: List<PictureProfilePreset> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 3
    }
}
