package com.sonycompanion.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Base Creative Look profiles supported by the Sony A6700 (ILCE-6700).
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
 * Target slot on the Sony A6700: active look or Custom Look 1..6.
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
 * A locally saved Creative Look preset matching the Sony A6700 parameter ranges.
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
    val includeWhiteBalance: Boolean = false,
    val whiteBalanceKelvin: Int = 5500,
    val wbShiftAmberBlue: Int = 0,
    val wbShiftGreenMagenta: Int = 0,
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val isFavorite: Boolean = false,
    val isStarter: Boolean = false,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    /**
     * Clamps all numeric parameters to the exact hardware bounds of the Sony A6700.
     */
    fun clamped(): CreativeLookPreset = copy(
        contrast = contrast.coerceIn(-9, 9),
        highlights = highlights.coerceIn(-9, 9),
        shadows = shadows.coerceIn(-9, 9),
        fade = fade.coerceIn(0, 9),
        saturation = saturation.coerceIn(-9, 9),
        sharpness = sharpness.coerceIn(0, 9),
        sharpnessRange = sharpnessRange.coerceIn(1, 5),
        clarity = clarity.coerceIn(0, 9),
        whiteBalanceKelvin = whiteBalanceKelvin.coerceIn(2500, 9900),
        wbShiftAmberBlue = wbShiftAmberBlue.coerceIn(-7, 7),
        wbShiftGreenMagenta = wbShiftGreenMagenta.coerceIn(-7, 7),
    )
}

/**
 * Versioned portable JSON backup bundle exported/imported via Android SAF.
 */
@Serializable
data class CreativeLookBackupBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val cameraModel: String = "ILCE-6700",
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val presets: List<CreativeLookPreset>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
