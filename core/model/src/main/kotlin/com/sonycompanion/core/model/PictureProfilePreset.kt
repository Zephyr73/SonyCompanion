package com.sonycompanion.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Sony Picture Profile slot selector (`0xD23F`).
 *
 * `OFF` (`0x00`) and `PP1..PP11` (`0x01..0x0B`) are confirmed across Sony PTP traces.
 * `PPLUT1..PPLUT4` wire values are not publicly standardized, so [sdkCode] is intentionally null
 * and [candidateCodes] are only ever sent when explicitly advertised in the camera's `0x9209` enum list.
 */
@Serializable
enum class PictureProfileSlot(
    val code: String,
    val label: String,
    val defaultSummary: String,
    val sdkCode: Int?,
    val candidateCodes: List<Int> = emptyList(),
    val requiresMovieOrSnq: Boolean = false,
    val groupLabel: String,
) {
    OFF(
        code = "Off",
        label = "Off",
        defaultSummary = "Standard processing (Creative Look enabled)",
        sdkCode = 0x00,
        groupLabel = "Off",
    ),
    PP1(
        code = "PP1",
        label = "Movie",
        defaultSummary = "Movie gamma default",
        sdkCode = 0x01,
        groupLabel = "PP1–6",
    ),
    PP2(
        code = "PP2",
        label = "Still",
        defaultSummary = "Still gamma default",
        sdkCode = 0x02,
        groupLabel = "PP1–6",
    ),
    PP3(
        code = "PP3",
        label = "ITU709",
        defaultSummary = "Natural color tone (ITU709 gamma)",
        sdkCode = 0x03,
        groupLabel = "PP1–6",
    ),
    PP4(
        code = "PP4",
        label = "ITU709 Matrix",
        defaultSummary = "Color tone faithful to ITU709",
        sdkCode = 0x04,
        groupLabel = "PP1–6",
    ),
    PP5(
        code = "PP5",
        label = "Cine1",
        defaultSummary = "Cine1 gamma default",
        sdkCode = 0x05,
        groupLabel = "PP1–6",
    ),
    PP6(
        code = "PP6",
        label = "Cine2",
        defaultSummary = "Cine2 gamma default",
        sdkCode = 0x06,
        groupLabel = "PP1–6",
    ),
    PP7(
        code = "PP7",
        label = "S-Log2",
        defaultSummary = "Legacy S-Log2 (omitted on α6700)",
        sdkCode = 0x07,
        groupLabel = "PP7–9",
    ),
    PP8(
        code = "PP8",
        label = "S-Log3 / S-Gamut3.Cine",
        defaultSummary = "Legacy S-Log3 (omitted on α6700)",
        sdkCode = 0x08,
        groupLabel = "PP7–9",
    ),
    PP9(
        code = "PP9",
        label = "S-Log3 / S-Gamut3",
        defaultSummary = "Legacy S-Log3 (omitted on α6700)",
        sdkCode = 0x09,
        groupLabel = "PP7–9",
    ),
    PP10(
        code = "PP10",
        label = "HLG2",
        defaultSummary = "HDR movie (HLG2 / BT.2020)",
        sdkCode = 0x0A,
        groupLabel = "PP10–11",
    ),
    PP11(
        code = "PP11",
        label = "S-Cinetone",
        defaultSummary = "Cinematic skin tones (S-Cinetone)",
        sdkCode = 0x0B,
        groupLabel = "PP10–11",
    ),
    PPLUT1(
        code = "PPLUT1",
        label = "User LUT 1",
        defaultSummary = "Registered LUT 1 (Movie / S&Q only)",
        sdkCode = null,
        candidateCodes = listOf(0x0C, 0x81, 0x101),
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    PPLUT2(
        code = "PPLUT2",
        label = "User LUT 2",
        defaultSummary = "Registered LUT 2 (Movie / S&Q only)",
        sdkCode = null,
        candidateCodes = listOf(0x0D, 0x82, 0x102),
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    PPLUT3(
        code = "PPLUT3",
        label = "User LUT 3",
        defaultSummary = "Registered LUT 3 (Movie / S&Q only)",
        sdkCode = null,
        candidateCodes = listOf(0x0E, 0x83, 0x103),
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    PPLUT4(
        code = "PPLUT4",
        label = "User LUT 4",
        defaultSummary = "Registered LUT 4 (Movie / S&Q only)",
        sdkCode = null,
        candidateCodes = listOf(0x0F, 0x84, 0x104),
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    ;

    val isLutSlot: Boolean get() = requiresMovieOrSnq
    val isLogPreset: Boolean get() = this == PP7 || this == PP8 || this == PP9

    companion object {
        fun fromConfirmedCode(raw: Long?): PictureProfileSlot? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * A locally saved Picture Profile preset storing a target PP slot (`0xD23F`) plus optional
 * White Balance settings (`0x5005` / `0xD20F` / `0xD21C` / `0xD210`).
 *
 * Sub-parameter recipe sliders (Gamma, Black Level, Knee, Color Depth, Detail) are intentionally
 * omitted until their exact `0x9209` PTP property codes are verified from live camera dumps.
 */
@Serializable
data class PictureProfilePreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val slot: PictureProfileSlot = PictureProfileSlot.PP11,
    val wbMode: WhiteBalanceMode = WhiteBalanceMode.KEEP_CAMERA,
    val whiteBalanceKelvin: Int = 5500,
    val wbShiftAmberBlue: Double = 0.0,
    val wbShiftGreenMagenta: Double = 0.0,
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val isFavorite: Boolean = false,
    val isStarter: Boolean = false,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun clamped(): PictureProfilePreset = copy(
        whiteBalanceKelvin = whiteBalanceKelvin.coerceIn(2500, 9900),
        wbShiftAmberBlue = CreativeLookPreset.snapShift(wbShiftAmberBlue, CreativeLookPreset.WB_AB_STEP),
        wbShiftGreenMagenta = CreativeLookPreset.snapShift(wbShiftGreenMagenta, CreativeLookPreset.WB_GM_STEP),
    )

    companion object {
        /**
         * Formats a human-readable White Balance summary shared by Creative Look and Picture Profile cards.
         */
        fun formatWhiteBalanceSummary(
            wbMode: WhiteBalanceMode,
            kelvin: Int,
            abShift: Double,
            gmShift: Double,
        ): String {
            val shiftParts = listOfNotNull(
                abShift.takeIf { it != 0.0 }?.let { CreativeLookPreset.formatAbShift(it) },
                gmShift.takeIf { it != 0.0 }?.let { CreativeLookPreset.formatGmShift(it) },
            )
            val shift = if (shiftParts.isNotEmpty()) " ${shiftParts.joinToString(" ")}" else ""
            return when (wbMode) {
                WhiteBalanceMode.KEEP_CAMERA -> "Keep Camera"
                WhiteBalanceMode.KELVIN -> "${kelvin}K$shift"
                else -> "${wbMode.shortLabel}$shift"
            }
        }
    }
}
