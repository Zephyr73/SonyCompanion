package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfileSlot

/**
 * Diagnostics text formatters for Sony `0x9209` extended property streams and Creative Look probes.
 */
internal object SonyPropDumpFormatter {

    fun formatCreativeLookProbe(props: List<SonyExtPropDesc>, map: CreativeLookPropMap): String {
        val sb = StringBuilder()
        sb.appendLine("Parsed ${props.size} Sony extended properties (0x9209).")
        fun fmt(label: String, d: SonyExtPropDesc?, showEnums: Boolean = false) {
            if (d == null) {
                sb.appendLine("  $label: <not found>")
            } else {
                sb.appendLine(
                    "  $label: 0x%04X type=0x%04X getSet=%d enabled=%d cur=%s range=[%s..%s step=%s] enum=%d".format(
                        d.propCode,
                        d.dataType,
                        d.getSet,
                        d.isEnabled,
                        d.currentValue,
                        d.minValue,
                        d.maxValue,
                        d.stepValue,
                        d.enumCount,
                    ),
                )
                if (showEnums && d.enumValues.isNotEmpty()) {
                    val hexList = d.enumValues.joinToString(", ") { "0x%04X".format(it) }
                    sb.appendLine("    enums=[$hexList]")
                }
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
        fmt("WhiteBalance", map.whiteBalance, showEnums = true)
        fmt("ColorTemp", map.colorTemp, showEnums = true)
        fmt("WB AB", map.abFilter, showEnums = true)
        fmt("WB GM", map.gmFilter, showEnums = true)
        return sb.toString().trim()
    }

    fun formatFullPropDump(
        props: List<SonyExtPropDesc>,
        evaluatePp11: (List<SonyExtPropDesc>) -> PictureProfileBlocker? = {
            SonyPictureProfileApplier.evaluateAvailability(it, PictureProfileSlot.PP11)
        },
    ): String {
        val byCode = props.associateBy { it.propCode }
        val sb = StringBuilder()
        sb.appendLine("Parsed ${props.size} Sony extended properties (0x9209).")

        val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]
        val expMode = byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE]
        val expProg = byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]
        val recState = byCode[PtpConstants.DPC_SONY_RECORDING_STATE]
        val creativeLook = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK]

        sb.appendLine("--- Picture Profile Readiness ---")
        sb.appendLine("  0xD23F PP: ${ppDesc?.let { formatDescLine(it, includeEnums = true) } ?: "<not found>"}")
        sb.appendLine("  Mode (0xD201): ${expMode?.let { "${SonyRemotePropCodec.formatExposureMode(it.currentValue ?: 0L)} (${formatDescLine(it, includeEnums = false)})" } ?: "<not found>"}")
        sb.appendLine("  Program (0x500E): ${expProg?.let { "${SonyRemotePropCodec.formatExposureMode(it.currentValue ?: 0L)} (${formatDescLine(it, includeEnums = false)})" } ?: "<not found>"}")
        sb.appendLine("  RecState (0xD21F): ${recState?.let { formatDescLine(it, includeEnums = false) } ?: "<not found>"}")
        sb.appendLine("  CreativeLook (0xD0FA): ${creativeLook?.let { formatDescLine(it, includeEnums = false) } ?: "<not found>"}")
        val sampleBlocker = evaluatePp11(props)
        sb.appendLine("  PP11 Ready: ${if (sampleBlocker == null) "YES" else "BLOCKED (${sampleBlocker.code}: ${sampleBlocker.title})"}")

        sb.appendLine("--- All Properties (sorted by code) ---")
        props.sortedBy { it.propCode }.forEach { desc ->
            sb.appendLine("  ${formatDescLine(desc, includeEnums = true)}")
        }
        return sb.toString().trim()
    }

    private fun formatDescLine(desc: SonyExtPropDesc, includeEnums: Boolean): String {
        val cur = desc.currentValue?.let { v ->
            if (desc.dataType == SonyExtPropParser.DTC_INT8 ||
                desc.dataType == SonyExtPropParser.DTC_INT16 ||
                desc.dataType == SonyExtPropParser.DTC_INT32
            ) {
                v.toString()
            } else {
                "$v (0x%X)".format(v)
            }
        } ?: "null"
        val rangePart = if (desc.minValue != null || desc.maxValue != null) {
            " range=[${desc.minValue}..${desc.maxValue} step=${desc.stepValue}]"
        } else {
            ""
        }
        val arrayPart = if (desc.arrayValues.isNotEmpty()) {
            " arr=[${desc.arrayValues.take(16).joinToString(",")}${if (desc.arrayValues.size > 16) ",..." else ""}]"
        } else {
            ""
        }
        val enumPart = if (includeEnums && desc.enumValues.isNotEmpty()) {
            " enum(${desc.enumValues.size})=[${desc.enumValues.take(24).joinToString(",") { "0x%X".format(it) }}${if (desc.enumValues.size > 24) ",..." else ""}]"
        } else {
            ""
        }
        return "0x%04X t=0x%04X gs=%d en=%d cur=%s%s%s%s".format(
            desc.propCode,
            desc.dataType,
            desc.getSet,
            desc.isEnabled,
            cur,
            rangePart,
            arrayPart,
            enumPart,
        )
    }
}
