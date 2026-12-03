package com.sonycompanion.core.ptp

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
        0x0003L -> "AF-A"
        0x0004L -> "AF-C"
        0x0006L -> "DMF"
        else -> "0x%04X".format(raw and 0xFFFFL)
    }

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

    fun formatExposureMode(raw: Long): String = when (raw and 0xFFFFL) {
        0x0001L -> "M"
        0x0002L -> "P"
        0x0003L -> "A"
        0x0004L -> "S"
        0x8000L -> "Auto"
        0x8001L -> "Auto+"
        0x8050L -> "Movie P"
        0x8051L -> "Movie A"
        0x8052L -> "Movie S"
        0x8053L -> "Movie M"
        0x8054L -> "Movie Auto"
        0x8055L -> "S&Q P"
        0x8056L -> "S&Q A"
        0x8057L -> "S&Q S"
        0x8058L -> "S&Q M"
        0x8059L -> "S&Q Auto"
        else -> "Mode 0x%04X".format(raw and 0xFFFFL)
    }

    fun isMovieMode(raw: Long): Boolean {
        val code = raw and 0xFFFFL
        return code in 0x8050L..0x805FL
    }

    fun findModeSwitchTarget(desc: SonyExtPropDesc?, toVideo: Boolean): Long? {
        if (desc == null || desc.getSet == 0 || desc.enumValues.isEmpty()) return null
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
}
