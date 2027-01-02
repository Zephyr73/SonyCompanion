package com.sonycompanion.core.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class SonyPropOption(
    val rawValue: Long,
    val label: String,
)

/**
 * Formats and resolves Sony `0x9209` extended device properties for exposure, AF, and shooting mode controls.
 */
object SonyRemotePropCodec {

    fun extractOptions(
        desc: SonyExtPropDesc?,
        formatter: (Long) -> String,
    ): List<SonyPropOption> {
        if (desc == null) return emptyList()
        val values = when {
            desc.enumValues.isNotEmpty() -> desc.enumValues
            desc.minValue != null && desc.maxValue != null && desc.stepValue != null && desc.stepValue > 0L -> {
                val list = mutableListOf<Long>()
                var v = desc.minValue
                var guard = 0
                while (v <= desc.maxValue && guard < 200) {
                    list.add(v)
                    v += desc.stepValue
                    guard++
                }
                list
            }
            else -> emptyList()
        }
        return values.distinct().map { SonyPropOption(it, formatter(it)) }
    }

    fun formatAperture(raw: Long): String {
        val v = raw and 0xFFFFL
        if (v == 0L || v == 0xFFFFL) return "--"
        val f = v / 100.0
        return if (abs(f - f.roundToInt()) < 0.05) {
            "F${f.roundToInt()}"
        } else {
            String.format(Locale.US, "F%.1f", f)
        }
    }

    fun formatShutterSpeed(raw: Long): String {
        val u32 = raw and 0xFFFF_FFFFL
        if (u32 == 0L) return "BULB"
        if (u32 == 0xFFFF_FFFFL || u32 == 0x00FF_FFFFL) return "AUTO"
        val num = ((u32 ushr 16) and 0xFFFFL).toInt()
        val den = (u32 and 0xFFFFL).toInt()
        if (num <= 0 || den <= 0) return "--"
        if (num == 1 && den > 1) return "1/$den"
        if (den == 10) {
            val sec = num / 10.0
            return if (abs(sec - sec.roundToInt()) < 0.05) {
                "${sec.roundToInt()}\""
            } else {
                String.format(Locale.US, "%.1f\"", sec)
            }
        }
        if (den == 1) return "${num}\""
        return if (num < den) {
            "1/${(den.toDouble() / num).roundToInt()}"
        } else {
            val sec = num.toDouble() / den
            String.format(Locale.US, "%.1f\"", sec)
        }
    }

    fun formatIso(raw: Long): String {
        val u32 = raw and 0xFFFF_FFFFL
        if (u32 == 0L || u32 == 0xFFFF_FFFFL || u32 == 0x00FF_FFFFL) return "AUTO"
        val base = u32 and 0x00FF_FFFFL
        return if (base == 0L || base == 0x00FF_FFFFL) "AUTO" else base.toString()
    }

    fun formatExposureComp(raw: Long): String {
        val signed = raw.toShort().toInt()
        if (signed == 0) return "±0.0"
        val ev = signed / 1000.0
        return String.format(Locale.US, "%+.1f", ev)
    }

    fun formatFocusMode(raw: Long): String = when (raw and 0xFFFFL) {
        0x0001L -> "MF"
        0x0002L -> "AF-S"
        0x0003L, 0x8005L -> "AF-A"
        0x0004L, 0x8004L -> "AF-C"
        0x0006L, 0x8006L -> "DMF"
        else -> "0x%04X".format(raw and 0xFFFFL)
    }

    fun resolveApertureProp(props: Map<Int, SonyExtPropDesc>): SonyExtPropDesc? {
        props[PtpConstants.DPC_F_NUMBER]?.let { return it }
        val legacy = props[PtpConstants.DPC_SONY_F_NUMBER] ?: return null
        val cur = legacy.currentValue?.and(0xFFFFL)
        val hasRealisticValue = (cur != null && cur in 70L..65_534L) ||
            legacy.enumValues.any { (it and 0xFFFFL) in 70L..65_534L }
        return if (hasRealisticValue) legacy else null
    }

    fun resolveExposureCompProp(props: Map<Int, SonyExtPropDesc>): SonyExtPropDesc? {
        props[PtpConstants.DPC_EXPOSURE_COMP]?.let { return it }
        val legacy = props[PtpConstants.DPC_SONY_EXPOSURE_COMP] ?: return null
        return if (legacy.dataType == SonyExtPropParser.DTC_INT16) legacy else null
    }

    fun resolveFocusModeProp(props: Map<Int, SonyExtPropDesc>): SonyExtPropDesc? =
        listOfNotNull(
            props[PtpConstants.DPC_FOCUS_MODE],
            props[PtpConstants.DPC_SONY_FOCUS_MODE],
        ).let { cands -> cands.firstOrNull { it.isWritable } ?: cands.firstOrNull() }

    fun isManualFocus(props: Map<Int, SonyExtPropDesc>): Boolean =
        resolveFocusModeProp(props)?.currentValue?.and(0xFFFFL) == 0x0001L

    fun isFocusLocked(indication: Long?): Boolean =
        indication == 2L || indication == 5L || indication == 6L

    fun isFocusFailed(indication: Long?): Boolean =
        indication == 3L || indication == 7L

    fun formatFocusArea(raw: Long): String = when (raw and 0xFFFFL) {
        0x0001L -> "Wide"
        0x0002L -> "Zone"
        0x0003L -> "Center"
        0x0004L -> "Spot S"
        0x0005L -> "Spot M"
        0x0006L -> "Spot L"
        0x0007L -> "Expand Spot"
        0x0008L -> "Tracking"
        0x0101L -> "Track: Wide"
        0x0102L -> "Track: Zone"
        0x0103L -> "Track: Center"
        0x0104L -> "Track: Spot S"
        0x0105L -> "Track: Spot M"
        0x0106L -> "Track: Spot L"
        0x0107L -> "Track: Expand"
        else -> "Area 0x%04X".format(raw and 0xFFFFL)
    }

    fun formatWhiteBalance(raw: Long): String = when (raw and 0xFFFFL) {
        0x0002L -> "AWB"
        0x0004L -> "Daylight"
        0x0006L -> "Tungsten"
        0x0007L -> "Flash"
        0x8001L -> "Fluor Warm"
        0x8002L -> "Fluor Cool"
        0x8003L -> "Fluor Day"
        0x8004L -> "Fluor Daylight"
        0x8010L -> "Cloudy"
        0x8011L -> "Shade"
        0x8012L -> "Color Temp"
        0x8020L -> "Custom 1"
        0x8021L -> "Custom 2"
        0x8022L -> "Custom 3"
        0x8030L -> "Underwater"
        else -> "WB 0x%04X".format(raw and 0xFFFFL)
    }

    fun formatExposureMode(raw: Long): String = when (val code = raw and 0xFFFFL) {
        0x0001L -> "M"
        0x0002L -> "P"
        0x0003L -> "A"
        0x0004L -> "S"
        0x0007L -> "Scene (Portrait)"
        0x8000L -> "Auto"
        0x8001L -> "Auto+"
        in 0x8010L..0x801FL -> "Scene Selection"
        0x8050L -> "Movie P"
        0x8051L -> "Movie A"
        0x8052L -> "Movie S"
        0x8053L -> "Movie M"
        0x8054L -> "Movie Auto"
        0x8055L, 0x805AL -> "S&Q P"
        0x8056L, 0x805BL -> "S&Q A"
        0x8057L, 0x805CL -> "S&Q S"
        0x8058L, 0x805DL -> "S&Q M"
        0x8059L -> "S&Q Auto"
        else -> "Mode 0x%04X".format(code)
    }

    fun isSceneSelectionMode(raw: Long): Boolean {
        val code = raw and 0xFFFFL
        return code in 0x8010L..0x801FL || code == 0x0007L
    }

    fun isMovieMode(raw: Long): Boolean {
        val code = raw and 0xFFFFL
        return code in 0x8050L..0x805FL
    }

    fun isSnqMode(raw: Long): Boolean {
        val code = raw and 0xFFFFL
        return code in 0x8055L..0x805FL
    }

    fun isAutoExposureMode(raw: Long): Boolean = when (raw and 0xFFFFL) {
        0x8000L, // Auto
        0x8001L, // Auto+
        0x8054L, // Movie Auto
        0x8059L -> true // S&Q Auto
        else -> false
    }

    /**
     * Decodes Sony `0xD21F` (`DPC_SONY_RECORDING_STATE`):
     * - Legacy `[0, 1]` cameras report `0 = idle`, `1 = recording`.
     * - Newer bodies (e.g. ILCE-6700) report `1 = idle`, `2 = recording` (no `0` in enum).
     */
    fun isRecordingActive(desc: SonyExtPropDesc?, fallback: Boolean = false): Boolean {
        val cur = desc?.currentValue ?: return fallback
        if (cur == 0L) return false
        if (cur == 2L) return true
        return 0L in desc.enumValues
    }

    fun findModeSwitchTarget(desc: SonyExtPropDesc?, toVideo: Boolean): Long? {
        if (desc == null || !desc.isWritable || desc.enumValues.isEmpty()) return null
        return if (toVideo) {
            desc.enumValues.firstOrNull { (it and 0xFFFFL) == 0x8053L }
                ?: desc.enumValues.firstOrNull { (it and 0xFFFFL) == 0x8050L }
                ?: desc.enumValues.firstOrNull { isMovieMode(it) }
        } else {
            desc.enumValues.firstOrNull { (it and 0xFFFFL) == 0x0001L }
                ?: desc.enumValues.firstOrNull { (it and 0xFFFFL) == 0x0003L }
                ?: desc.enumValues.firstOrNull { !isMovieMode(it) }
        }
    }

    /**
     * Guards exposure properties against cameras that leave enum lists populated on DisplayOnly
     * properties in semi-auto / auto exposure modes (e.g., Shutter Speed in Aperture Priority).
     */
    fun isPropertyEditableForExposureMode(propCode: Int, exposureModeRaw: Long?): Boolean {
        val mode = exposureModeRaw?.and(0xFFFFL) ?: return true
        return when (propCode) {
            PtpConstants.DPC_SONY_SHUTTER_SPEED -> when (mode) {
                0x0002L, // P
                0x0003L, // A
                0x8000L, 0x8001L, // Auto / Auto+
                0x8050L, 0x8051L, 0x8054L, // Movie P / A / Auto
                0x8055L, 0x8056L, 0x8059L -> false // S&Q P / A / Auto
                else -> true
            }
            PtpConstants.DPC_SONY_F_NUMBER,
            PtpConstants.DPC_F_NUMBER -> when (mode) {
                0x0002L, // P
                0x0004L, // S
                0x8000L, 0x8001L, // Auto / Auto+
                0x8050L, 0x8052L, 0x8054L, // Movie P / S / Auto
                0x8055L, 0x8057L, 0x8059L -> false // S&Q P / S / Auto
                else -> true
            }
            else -> true
        }
    }

    /**
     * Packs normalized `(0..1, 0..1)` coordinates into Sony's `UInt32` `(x << 16) | y`
     * over `X = 0..639`, `Y = 0..479` (little-endian on wire).
     */
    fun packTouchCoordinates(normalizedX: Float, normalizedY: Float): ByteArray {
        val x = (normalizedX.coerceIn(0f, 1f) * 639f).roundToInt().coerceIn(0, 639)
        val y = (normalizedY.coerceIn(0f, 1f) * 479f).roundToInt().coerceIn(0, 479)
        val packed = ((x and 0xFFFF) shl 16) or (y and 0xFFFF)
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(packed).array()
    }
}
