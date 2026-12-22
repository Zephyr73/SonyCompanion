package com.sonycompanion.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Sony Picture Profile slot selector (`0xD23F`).
 *
 * Confirmed on live ILCE-6700 `0x9209` dumps:
 * - `OFF` (`0x00`), `PP1..PP6` (`0x01..0x06`), `PP10` (`0x0A`), `PP11` (`0x0B`).
 * - `PPLUT1..PPLUT4` (`0x41..0x44`) in Movie / S&Q mode.
 * - `PP7..PP9` (`0x07..0x09`) are legacy S-Log slots omitted on α6700.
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
        sdkCode = 0x41,
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    PPLUT2(
        code = "PPLUT2",
        label = "User LUT 2",
        defaultSummary = "Registered LUT 2 (Movie / S&Q only)",
        sdkCode = 0x42,
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    PPLUT3(
        code = "PPLUT3",
        label = "User LUT 3",
        defaultSummary = "Registered LUT 3 (Movie / S&Q only)",
        sdkCode = 0x43,
        requiresMovieOrSnq = true,
        groupLabel = "LUT",
    ),
    PPLUT4(
        code = "PPLUT4",
        label = "User LUT 4",
        defaultSummary = "Registered LUT 4 (Movie / S&Q only)",
        sdkCode = 0x44,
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
 * Sony Picture Profile Gamma (`0xD0E1`, UINT16).
 */
@Serializable
enum class PictureProfileGamma(
    val label: String,
    val sdkCode: Int,
    val isHlg: Boolean = false,
    val disablesAutoKnee: Boolean = false,
    val isLegacyOnly: Boolean = false,
) {
    MOVIE("Movie", 0x0001),
    STILL("Still", 0x0002, disablesAutoKnee = true),
    S_CINETONE("S-Cinetone", 0x0003),
    CINE1("Cine1", 0x0101, disablesAutoKnee = true),
    CINE2("Cine2", 0x0102, disablesAutoKnee = true),
    CINE3("Cine3", 0x0103),
    CINE4("Cine4", 0x0104),
    ITU709("ITU709", 0x0201),
    ITU709_800("ITU709(800%)", 0x0202, disablesAutoKnee = true, isLegacyOnly = true),
    SLOG2("S-Log2", 0x0302, disablesAutoKnee = true, isLegacyOnly = true),
    SLOG3("S-Log3", 0x0303, disablesAutoKnee = true),
    HLG("HLG", 0x0401, isHlg = true, disablesAutoKnee = true),
    HLG1("HLG1", 0x0402, isHlg = true, disablesAutoKnee = true),
    HLG2("HLG2", 0x0403, isHlg = true, disablesAutoKnee = true),
    HLG3("HLG3", 0x0404, isHlg = true, disablesAutoKnee = true),
    ;

    val isLog: Boolean get() = this == SLOG2 || this == SLOG3

    companion object {
        fun fromCode(raw: Long?): PictureProfileGamma? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * Sony Picture Profile Black Gamma Range (`0xD0E2`, UINT8).
 */
@Serializable
enum class PictureProfileBlackGammaRange(val label: String, val sdkCode: Int) {
    WIDE("Wide", 0x01),
    MIDDLE("Middle", 0x02),
    NARROW("Narrow", 0x03),
    ;

    companion object {
        fun fromCode(raw: Long?): PictureProfileBlackGammaRange? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * Sony Picture Profile Knee Mode (`0xD0E4`, UINT8).
 */
@Serializable
enum class PictureProfileKneeMode(val label: String, val sdkCode: Int) {
    AUTO("Auto", 0x01),
    MANUAL("Manual", 0x02),
    ;

    companion object {
        fun fromCode(raw: Long?): PictureProfileKneeMode? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * Sony Picture Profile Knee Auto Sensitivity (`0xD0E6`, UINT8).
 */
@Serializable
enum class PictureProfileKneeSensitivity(val label: String, val sdkCode: Int) {
    HIGH("High", 0x03),
    MID("Mid", 0x02),
    LOW("Low", 0x01),
    ;

    companion object {
        fun fromCode(raw: Long?): PictureProfileKneeSensitivity? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * Sony Picture Profile Color Mode (`0xD0E9`, UINT16).
 * Standard gammas accept `0x01..0x09`; HLG gammas restrict to `[BT2020 (0x0A), REC709 (0x0B)]`.
 */
@Serializable
enum class PictureProfileColorMode(
    val label: String,
    val sdkCode: Int,
    val isHlgOnly: Boolean = false,
) {
    MOVIE("Movie", 0x01),
    STILL("Still", 0x02),
    S_CINETONE("S-Cinetone", 0x03),
    CINEMA("Cinema", 0x04),
    PRO("Pro", 0x05),
    ITU709_MATRIX("ITU709 Matrix", 0x06),
    BW("B&W", 0x07),
    SGAMUT3_CINE("S-Gamut3.Cine", 0x08),
    SGAMUT3("S-Gamut3", 0x09),
    BT2020("BT.2020", 0x0A, isHlgOnly = true),
    REC709("709", 0x0B, isHlgOnly = true),
    ;

    companion object {
        fun fromCode(raw: Long?): PictureProfileColorMode? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }

        fun entriesForGamma(gamma: PictureProfileGamma): List<PictureProfileColorMode> =
            entries.filter { it.isHlgOnly == gamma.isHlg }
    }
}

/**
 * Sony Picture Profile Detail Adjust Mode (`0xD0F3`, UINT8).
 */
@Serializable
enum class PictureProfileDetailMode(val label: String, val sdkCode: Int) {
    AUTO("Auto", 0x01),
    MANUAL("Manual", 0x02),
    ;

    companion object {
        fun fromCode(raw: Long?): PictureProfileDetailMode? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * Sony Picture Profile Detail B/W Balance (`0xD0F5`, UINT8).
 */
@Serializable
enum class PictureProfileDetailBwBalance(val label: String, val sdkCode: Int) {
    TYPE1("Type 1", 0x01),
    TYPE2("Type 2", 0x02),
    TYPE3("Type 3", 0x03),
    TYPE4("Type 4", 0x04),
    TYPE5("Type 5", 0x05),
    ;

    companion object {
        fun fromCode(raw: Long?): PictureProfileDetailBwBalance? {
            if (raw == null) return null
            val code = raw.toInt()
            return entries.firstOrNull { it.sdkCode == code }
        }
    }
}

/**
 * All 25 editable Sony Picture Profile sub-parameters (`0xD0E0`–`0xD0F8`).
 */
@Serializable
data class PictureProfileParameters(
    val blackLevel: Int = 0,
    val gamma: PictureProfileGamma = PictureProfileGamma.MOVIE,
    val blackGammaRange: PictureProfileBlackGammaRange = PictureProfileBlackGammaRange.MIDDLE,
    val blackGammaLevel: Int = 0,
    val kneeMode: PictureProfileKneeMode = PictureProfileKneeMode.AUTO,
    val kneeAutoMaxPoint: Int = 10000,
    val kneeAutoSensitivity: PictureProfileKneeSensitivity = PictureProfileKneeSensitivity.MID,
    val kneeManualPoint: Int = 9500,
    val kneeManualSlope: Int = 0,
    val colorMode: PictureProfileColorMode = PictureProfileColorMode.MOVIE,
    val saturation: Int = 0,
    val colorPhase: Int = 0,
    val colorDepthRed: Int = 0,
    val colorDepthGreen: Int = 0,
    val colorDepthBlue: Int = 0,
    val colorDepthCyan: Int = 0,
    val colorDepthMagenta: Int = 0,
    val colorDepthYellow: Int = 0,
    val detailLevel: Int = 0,
    val detailAdjustMode: PictureProfileDetailMode = PictureProfileDetailMode.AUTO,
    val detailVhBalance: Int = 0,
    val detailBwBalance: PictureProfileDetailBwBalance = PictureProfileDetailBwBalance.TYPE3,
    val detailLimit: Int = 7,
    val detailCrispening: Int = 0,
    val detailHiLight: Int = 0,
) {
    fun clamped(): PictureProfileParameters {
        val reconciledColorMode = when {
            gamma.isHlg && !colorMode.isHlgOnly -> PictureProfileColorMode.BT2020
            !gamma.isHlg && colorMode.isHlgOnly -> PictureProfileColorMode.MOVIE
            else -> colorMode
        }
        return copy(
            blackLevel = blackLevel.coerceIn(BLACK_LEVEL_MIN, BLACK_LEVEL_MAX),
            blackGammaLevel = blackGammaLevel.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            kneeAutoMaxPoint = snapToStep(kneeAutoMaxPoint, KNEE_AUTO_MIN, KNEE_AUTO_MAX, KNEE_STEP),
            kneeManualPoint = snapToStep(kneeManualPoint, KNEE_MANUAL_MIN, KNEE_MANUAL_MAX, KNEE_STEP),
            kneeManualSlope = kneeManualSlope.coerceIn(KNEE_SLOPE_MIN, KNEE_SLOPE_MAX),
            colorMode = reconciledColorMode,
            saturation = saturation.coerceIn(SATURATION_MIN, SATURATION_MAX),
            colorPhase = colorPhase.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            colorDepthRed = colorDepthRed.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            colorDepthGreen = colorDepthGreen.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            colorDepthBlue = colorDepthBlue.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            colorDepthCyan = colorDepthCyan.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            colorDepthMagenta = colorDepthMagenta.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            colorDepthYellow = colorDepthYellow.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            detailLevel = detailLevel.coerceIn(SIGNED_7_MIN, SIGNED_7_MAX),
            detailVhBalance = detailVhBalance.coerceIn(DETAIL_VH_MIN, DETAIL_VH_MAX),
            detailLimit = detailLimit.coerceIn(0, SIGNED_7_MAX),
            detailCrispening = detailCrispening.coerceIn(0, SIGNED_7_MAX),
            detailHiLight = detailHiLight.coerceIn(0, DETAIL_HILIGHT_MAX),
        )
    }

    fun hasAnyColorDepth(): Boolean =
        colorDepthRed != 0 ||
            colorDepthGreen != 0 ||
            colorDepthBlue != 0 ||
            colorDepthCyan != 0 ||
            colorDepthMagenta != 0 ||
            colorDepthYellow != 0

    companion object {
        const val BLACK_LEVEL_MIN = -15
        const val BLACK_LEVEL_MAX = 15
        const val SIGNED_7_MIN = -7
        const val SIGNED_7_MAX = 7
        const val SATURATION_MIN = -32
        const val SATURATION_MAX = 32
        const val KNEE_STEP = 250
        const val KNEE_AUTO_MIN = 9000
        const val KNEE_AUTO_MAX = 10000
        const val KNEE_MANUAL_MIN = 7500
        const val KNEE_MANUAL_MAX = 10500
        const val KNEE_SLOPE_MIN = -5
        const val KNEE_SLOPE_MAX = 5
        const val DETAIL_VH_MIN = -2
        const val DETAIL_VH_MAX = 2
        const val DETAIL_HILIGHT_MAX = 4

        fun snapToStep(value: Int, min: Int, max: Int, step: Int): Int {
            val clamped = value.coerceIn(min, max)
            val offset = Math.round((clamped - min).toFloat() / step.toFloat()) * step
            return (min + offset).coerceIn(min, max)
        }

        fun formatKneePoint(pctX100: Int): String {
            val whole = pctX100 / 100
            val frac = (pctX100 % 100)
            return when (frac) {
                0 -> "$whole%"
                50 -> "$whole.5%"
                25 -> "$whole.25%"
                75 -> "$whole.75%"
                else -> "$whole.${frac.toString().padStart(2, '0')}%"
            }
        }

        fun defaultsForSlot(slot: PictureProfileSlot): PictureProfileParameters = when (slot) {
            PictureProfileSlot.PP2 -> PictureProfileParameters(
                gamma = PictureProfileGamma.STILL,
                colorMode = PictureProfileColorMode.STILL,
            )
            PictureProfileSlot.PP3 -> PictureProfileParameters(
                gamma = PictureProfileGamma.ITU709,
                colorMode = PictureProfileColorMode.PRO,
            )
            PictureProfileSlot.PP4 -> PictureProfileParameters(
                gamma = PictureProfileGamma.ITU709,
                colorMode = PictureProfileColorMode.ITU709_MATRIX,
            )
            PictureProfileSlot.PP5 -> PictureProfileParameters(
                gamma = PictureProfileGamma.CINE1,
                kneeManualSlope = 5,
                colorMode = PictureProfileColorMode.CINEMA,
            )
            PictureProfileSlot.PP6 -> PictureProfileParameters(
                gamma = PictureProfileGamma.CINE2,
                kneeManualSlope = 5,
                colorMode = PictureProfileColorMode.CINEMA,
            )
            PictureProfileSlot.PP7 -> PictureProfileParameters(
                blackLevel = -15,
                gamma = PictureProfileGamma.SLOG2,
                kneeMode = PictureProfileKneeMode.MANUAL,
                kneeManualPoint = 10000,
                kneeManualSlope = 5,
                colorMode = PictureProfileColorMode.SGAMUT3_CINE,
                detailLevel = -7,
            )
            PictureProfileSlot.PP8 -> PictureProfileParameters(
                gamma = PictureProfileGamma.SLOG3,
                kneeMode = PictureProfileKneeMode.MANUAL,
                kneeManualPoint = 10000,
                kneeManualSlope = 5,
                colorMode = PictureProfileColorMode.SGAMUT3_CINE,
                detailLevel = -7,
            )
            PictureProfileSlot.PP9 -> PictureProfileParameters(
                gamma = PictureProfileGamma.SLOG3,
                kneeMode = PictureProfileKneeMode.MANUAL,
                kneeManualPoint = 10000,
                kneeManualSlope = 5,
                colorMode = PictureProfileColorMode.SGAMUT3,
                detailLevel = -7,
            )
            PictureProfileSlot.PP10 -> PictureProfileParameters(
                gamma = PictureProfileGamma.HLG2,
                kneeMode = PictureProfileKneeMode.MANUAL,
                kneeManualPoint = 10000,
                kneeManualSlope = 5,
                colorMode = PictureProfileColorMode.BT2020,
            )
            PictureProfileSlot.PP11 -> PictureProfileParameters(
                gamma = PictureProfileGamma.S_CINETONE,
                colorMode = PictureProfileColorMode.S_CINETONE,
                detailLevel = -5,
            )
            else -> PictureProfileParameters()
        }
    }
}

/**
 * A locally saved Picture Profile preset storing a target PP slot (`0xD23F`), optional
 * full recipe parameters (`0xD0E0`–`0xD0F8`), optional User LUT index (`0xD0CC` for `PPLUT1–4`),
 * and optional White Balance settings (`0x5005` / `0xD20F` / `0xD21C` / `0xD210`).
 */
@Serializable
data class PictureProfilePreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val slot: PictureProfileSlot = PictureProfileSlot.PP11,
    val customizeParameters: Boolean = false,
    val parameters: PictureProfileParameters = PictureProfileParameters.defaultsForSlot(slot),
    val userLutIndex: Int? = null,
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
        parameters = parameters.clamped(),
        userLutIndex = userLutIndex?.coerceIn(MIN_USER_LUT_INDEX, MAX_USER_LUT_INDEX),
        whiteBalanceKelvin = whiteBalanceKelvin.coerceIn(2500, 9900),
        wbShiftAmberBlue = CreativeLookPreset.snapShift(wbShiftAmberBlue, CreativeLookPreset.WB_AB_STEP),
        wbShiftGreenMagenta = CreativeLookPreset.snapShift(wbShiftGreenMagenta, CreativeLookPreset.WB_GM_STEP),
    )

    companion object {
        const val MIN_USER_LUT_INDEX = 1
        const val MAX_USER_LUT_INDEX = 16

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
