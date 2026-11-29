package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot

data class CreativeLookPropMap(
    val totalProps: Int,
    val creativeLook: SonyExtPropDesc? = null,
    val customLook: SonyExtPropDesc? = null,
    val contrast: SonyExtPropDesc? = null,
    val highlights: SonyExtPropDesc? = null,
    val shadows: SonyExtPropDesc? = null,
    val fade: SonyExtPropDesc? = null,
    val saturation: SonyExtPropDesc? = null,
    val sharpness: SonyExtPropDesc? = null,
    val sharpnessRange: SonyExtPropDesc? = null,
    val clarity: SonyExtPropDesc? = null,
    val whiteBalance: SonyExtPropDesc? = null,
    val colorTemp: SonyExtPropDesc? = null,
    val abFilter: SonyExtPropDesc? = null,
    val gmFilter: SonyExtPropDesc? = null,
)

data class ApplyPresetResult(
    val updatedCount: Int,
    val unchangedCount: Int,
    val failedDetails: List<String>,
    val summary: String,
    val previousCameraLook: CreativeLookPreset? = null,
)

interface SonyRemoteTransport {
    fun openSdioSession()
    fun fetchAllExtProps(): List<SonyExtPropDesc>
    fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int
    fun closeSessionQuietly() {}
}

/**
 * Shared Sony PTP Creative Look resolver and applier used over both Wi-Fi PTP/IP and USB-C PTP.
 */
object SonyCreativeLookApplier {

    fun probe(transport: SonyRemoteTransport): String {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            val map = resolveMap(props)
            val sb = StringBuilder()
            sb.appendLine("Parsed ${props.size} Sony extended properties (0x9209).")
            fun fmt(label: String, d: SonyExtPropDesc?) {
                if (d == null) {
                    sb.appendLine("  $label: <not found>")
                } else {
                    sb.appendLine(
                        "  $label: 0x%04X type=0x%04X cur=%s range=[%s..%s] enum=%d".format(
                            d.propCode, d.dataType, d.currentValue, d.minValue, d.maxValue, d.enumCount,
                        ),
                    )
                }
            }
            fmt("CreativeLook", map.creativeLook)
            fmt("CustomLook", map.customLook)
            fmt("Contrast", map.contrast)
            fmt("Highlights", map.highlights)
            fmt("Shadows", map.shadows)
            fmt("Fade", map.fade)
            fmt("Saturation", map.saturation)
            fmt("Sharpness", map.sharpness)
            fmt("SharpnessRange", map.sharpnessRange)
            fmt("Clarity", map.clarity)
            fmt("WhiteBalance", map.whiteBalance)
            fmt("ColorTemp", map.colorTemp)
            fmt("WB AB", map.abFilter)
            fmt("WB GM", map.gmFilter)
            sb.toString().trim()
        } finally {
            transport.closeSessionQuietly()
        }
    }

    fun applyPreset(
        transport: SonyRemoteTransport,
        preset: CreativeLookPreset,
        capturePrevious: Boolean = true,
    ): ApplyPresetResult {
        return try {
            val clean = preset.clamped()
            transport.openSdioSession()
            var props = transport.fetchAllExtProps()
            var map = resolveMap(props)

            val lookProp = map.creativeLook ?: error(
                "Creative Look property not found in camera's 0x9209 list (${props.size} props). " +
                    "Switch camera dial out of Auto/Movie-only or Playback and confirm PC Remote is On.",
            )

            val previousSnapshot = if (capturePrevious) captureSnapshot(map) else null

            var updated = 0
            var unchanged = 0
            val failed = mutableListOf<String>()

            fun writeIfNeeded(label: String, desc: SonyExtPropDesc?, target: Long) {
                if (desc == null) {
                    failed.add("$label (missing code)")
                    return
                }
                if (desc.currentValue == target) {
                    unchanged++
                    return
                }
                val code = transport.setExtPropValue(desc.propCode, desc.dataType, target)
                if (code == PtpConstants.RESP_OK) {
                    updated++
                } else {
                    failed.add("$label (0x%04X -> 0x%04X)".format(desc.propCode, code))
                }
            }

            val targetLookCode = (clean.targetSlot.customSlotCode ?: clean.baseLook.sdkCode).toLong()
            writeIfNeeded("Look", lookProp, targetLookCode)
            Thread.sleep(80)

            if (clean.targetSlot != CreativeLookSlot.ACTIVE && map.customLook != null) {
                writeIfNeeded("CustomBase", map.customLook, clean.baseLook.sdkCode.toLong())
                Thread.sleep(60)
            }

            props = transport.fetchAllExtProps()
            map = resolveMap(props)

            val sliderWrites = listOf(
                Triple("Contrast", map.contrast, clean.contrast.toLong()),
                Triple("Highlights", map.highlights, clean.highlights.toLong()),
                Triple("Shadows", map.shadows, clean.shadows.toLong()),
                Triple("Fade", map.fade, clean.fade.toLong()),
                Triple("Saturation", map.saturation, clean.saturation.toLong()),
                Triple("Sharpness", map.sharpness, clean.sharpness.toLong()),
                Triple("SharpnessRange", map.sharpnessRange, clean.sharpnessRange.toLong()),
                Triple("Clarity", map.clarity, clean.clarity.toLong()),
            )
            for ((label, desc, value) in sliderWrites) {
                writeIfNeeded(label, desc, value)
                Thread.sleep(25)
            }

            if (clean.includeWhiteBalance) {
                map.whiteBalance?.let { wb ->
                    val ctempEnum = wb.enumValues.firstOrNull { it == 0x8012L || it == 0x8007L }
                    if (ctempEnum != null) {
                        writeIfNeeded("WB Mode", wb, ctempEnum)
                        Thread.sleep(30)
                    }
                }
                map.colorTemp?.let { writeIfNeeded("ColorTemp", it, clean.whiteBalanceKelvin.toLong()) }
                map.abFilter?.let { writeIfNeeded("WB A-B", it, clean.wbShiftAmberBlue.toLong()) }
                map.gmFilter?.let { writeIfNeeded("WB G-M", it, clean.wbShiftGreenMagenta.toLong()) }
            }

            val summary = buildString {
                append("Applied '${clean.name}' (${clean.baseLook.code}): $updated updated, $unchanged matching")
                if (failed.isNotEmpty()) {
                    append(", ${failed.size} skipped [${failed.joinToString()}]")
                }
            }
            ApplyPresetResult(updated, unchanged, failed, summary, previousSnapshot)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Reads the camera's currently active Creative Look + sliders (+ optional Kelvin WB).
     */
    fun readCurrentLook(transport: SonyRemoteTransport): CreativeLookPreset {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            val map = resolveMap(props)
            if (map.creativeLook == null) {
                error(
                    "Creative Look property not found in camera's 0x9209 list (${props.size} props). " +
                        "Switch camera dial out of Auto/Playback and confirm PC Remote is On.",
                )
            }
            val snap = captureSnapshot(map)
                ?: error("Camera did not report an active Creative Look value.")
            val customName = if (snap.targetSlot == CreativeLookSlot.ACTIVE) {
                "Imported ${snap.baseLook.code} (${snap.baseLook.label})"
            } else {
                "Imported ${snap.targetSlot.label} (${snap.baseLook.code})"
            }
            snap.copy(
                id = java.util.UUID.randomUUID().toString(),
                name = customName,
                notes = "Imported live from A6700",
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Resets the camera's currently active Creative Look adjustments to neutral defaults (ST + 0s).
     */
    fun resetActiveLookToDefaults(transport: SonyRemoteTransport): ApplyPresetResult {
        val neutral = CreativeLookPreset(
            name = "Camera Default (ST)",
            baseLook = CreativeLookBase.ST,
            targetSlot = CreativeLookSlot.ACTIVE,
            contrast = 0,
            highlights = 0,
            shadows = 0,
            fade = 0,
            saturation = 0,
            sharpness = 3,
            sharpnessRange = 3,
            clarity = 0,
        )
        return applyPreset(transport, neutral, capturePrevious = false)
    }

    private fun captureSnapshot(map: CreativeLookPropMap): CreativeLookPreset? {
        val rawLookCode = map.creativeLook?.currentValue?.toInt() ?: return null
        val slot = CreativeLookSlot.entries.firstOrNull { it.customSlotCode == rawLookCode }
            ?: CreativeLookSlot.ACTIVE
        val baseCode = if (slot == CreativeLookSlot.ACTIVE) {
            rawLookCode
        } else {
            map.customLook?.currentValue?.toInt() ?: CreativeLookBase.ST.sdkCode
        }
        val base = CreativeLookBase.entries.firstOrNull { it.sdkCode == baseCode } ?: CreativeLookBase.ST
        val wbMode = map.whiteBalance?.currentValue
        val wbIsKelvin = wbMode == 0x8012L || wbMode == 0x8007L
        val kelvin = map.colorTemp?.currentValue?.toInt()?.coerceIn(2500, 9900) ?: 5500
        val ab = map.abFilter?.currentValue?.toInt()?.coerceIn(-7, 7) ?: 0
        val gm = map.gmFilter?.currentValue?.toInt()?.coerceIn(-7, 7) ?: 0
        return CreativeLookPreset(
            name = "Previous Camera Look (${base.code})",
            baseLook = base,
            targetSlot = slot,
            contrast = map.contrast?.currentValue?.toInt() ?: 0,
            highlights = map.highlights?.currentValue?.toInt() ?: 0,
            shadows = map.shadows?.currentValue?.toInt() ?: 0,
            fade = map.fade?.currentValue?.toInt() ?: 0,
            saturation = map.saturation?.currentValue?.toInt() ?: 0,
            sharpness = map.sharpness?.currentValue?.toInt() ?: 3,
            sharpnessRange = map.sharpnessRange?.currentValue?.toInt() ?: 3,
            clarity = map.clarity?.currentValue?.toInt() ?: 0,
            includeWhiteBalance = wbIsKelvin,
            whiteBalanceKelvin = kelvin,
            wbShiftAmberBlue = ab,
            wbShiftGreenMagenta = gm,
        ).clamped()
    }

    fun resolveMap(props: List<SonyExtPropDesc>): CreativeLookPropMap {
        val byCode = props.associateBy { it.propCode }
        val coreLooks = listOf(1L, 2L, 3L, 4L, 6L) // ST, PT, NT, VV, FL

        val creativeLook = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK]
            ?: props.firstOrNull {
                it.dataType == SonyExtPropParser.DTC_UINT16 &&
                    it.enumValues.containsAll(coreLooks) &&
                    it.enumValues.any { v -> v == 0x0101L }
            }
            ?: byCode[PtpConstants.DPC_SONY_CREATIVE_STYLE]

        val customLook = props.firstOrNull {
            it.propCode != creativeLook?.propCode &&
                it.dataType == SonyExtPropParser.DTC_UINT16 &&
                it.enumValues.containsAll(coreLooks) &&
                it.enumValues.none { v -> v >= 0x0100L }
        }

        val sliders = findSliderBlock(props)
        val contrast = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_CONTRAST] ?: sliders?.get(0)
        val highlights = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_HIGHLIGHTS] ?: sliders?.get(1)
        val shadows = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_SHADOWS] ?: sliders?.get(2)
        val fade = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_FADE] ?: sliders?.get(3)
        val saturation = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_SATURATION] ?: sliders?.get(4)
        val sharpness = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS] ?: sliders?.get(5)
        val sharpnessRange = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_SHARPNESS_RANGE] ?: sliders?.get(6)
        val clarity = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK_CLARITY] ?: sliders?.get(7)

        val wb = byCode[PtpConstants.DPC_WHITE_BALANCE]
        val colorTemp = byCode[PtpConstants.DPC_SONY_COLOR_TEMP] ?: props.firstOrNull {
            it.dataType == SonyExtPropParser.DTC_UINT16 &&
                it.minValue != null && it.maxValue != null &&
                it.minValue in 2000L..2500L && it.maxValue in 9000L..10000L
        }
        val abFilter = byCode[PtpConstants.DPC_SONY_WB_AB]
        val gmFilter = byCode[PtpConstants.DPC_SONY_WB_GM]

        return CreativeLookPropMap(
            totalProps = props.size,
            creativeLook = creativeLook,
            customLook = customLook,
            contrast = contrast,
            highlights = highlights,
            shadows = shadows,
            fade = fade,
            saturation = saturation,
            sharpness = sharpness,
            sharpnessRange = sharpnessRange,
            clarity = clarity,
            whiteBalance = wb,
            colorTemp = colorTemp,
            abFilter = abFilter,
            gmFilter = gmFilter,
        )
    }

    private fun findSliderBlock(props: List<SonyExtPropDesc>): List<SonyExtPropDesc>? {
        val expected = listOf(
            -9L to 9L,
            -9L to 9L,
            -9L to 9L,
            0L to 9L,
            -9L to 9L,
            0L to 9L,
            1L to 5L,
            0L to 9L,
        )
        if (props.size < expected.size) return null
        for (start in 0..(props.size - expected.size)) {
            val window = props.subList(start, start + expected.size)
            val matched = window.zip(expected).all { (desc, bounds) ->
                desc.dataType == SonyExtPropParser.DTC_INT8 &&
                    desc.minValue == bounds.first &&
                    desc.maxValue == bounds.second
            }
            if (matched) return window
        }
        return null
    }
}
