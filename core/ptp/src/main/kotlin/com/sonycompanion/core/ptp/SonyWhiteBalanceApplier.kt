package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class WhiteBalanceProps(
    val whiteBalance: SonyExtPropDesc? = null,
    val colorTemp: SonyExtPropDesc? = null,
    val abFilter: SonyExtPropDesc? = null,
    val gmFilter: SonyExtPropDesc? = null,
)

internal data class WhiteBalanceSnapshot(
    val mode: WhiteBalanceMode,
    val kelvin: Int,
    val abShift: Double,
    val gmShift: Double,
)

/**
 * Shared Sony White Balance sequencing, range encoding, and snapshot decoding reused by
 * both [SonyCreativeLookApplier] and [SonyPictureProfileApplier].
 *
 * Enforces Sony's ordering invariant: write `0x5005` first, wait ~80 ms, and re-fetch `0x9209`
 * before writing `0xD20F` (`ColorTemp`) and `0xD21C` / `0xD210` (`A-B` / `G-M` shifts).
 */
internal object SonyWhiteBalanceApplier {

    fun resolveProps(props: List<SonyExtPropDesc>): WhiteBalanceProps {
        val byCode = props.associateBy { it.propCode }
        val wb = byCode[PtpConstants.DPC_WHITE_BALANCE]
        val colorTemp = byCode[PtpConstants.DPC_SONY_COLOR_TEMP] ?: props.firstOrNull {
            it.dataType == SonyExtPropParser.DTC_UINT16 &&
                it.minValue != null && it.maxValue != null &&
                it.minValue in 2000L..2500L && it.maxValue in 9000L..10000L
        }
        return WhiteBalanceProps(
            whiteBalance = wb,
            colorTemp = colorTemp,
            abFilter = byCode[PtpConstants.DPC_SONY_WB_AB],
            gmFilter = byCode[PtpConstants.DPC_SONY_WB_GM],
        )
    }

    fun captureSnapshot(wbProps: WhiteBalanceProps): WhiteBalanceSnapshot {
        val detectedMode = WhiteBalanceMode.fromPtpCode(wbProps.whiteBalance?.currentValue)
            ?: WhiteBalanceMode.KEEP_CAMERA
        val kelvin = wbProps.colorTemp?.currentValue?.toInt()?.takeIf { it in 2500..9900 } ?: 5500
        val ab = decodeFilterShift(wbProps.abFilter, CreativeLookPreset.WB_AB_STEP)
        // Sony PTP 0xD210 uses negative values for Magenta and positive for Green,
        // opposite to the app model (+ = M, - = G).
        val gm = -decodeFilterShift(wbProps.gmFilter, CreativeLookPreset.WB_GM_STEP)
        return WhiteBalanceSnapshot(
            mode = detectedMode,
            kelvin = kelvin,
            abShift = ab,
            gmShift = gm,
        )
    }

    fun applyWhiteBalance(
        transport: SonyRemoteTransport,
        initialWbProps: WhiteBalanceProps,
        wbMode: WhiteBalanceMode,
        kelvin: Int,
        abShift: Double,
        gmShift: Double,
        writeIfNeeded: (label: String, desc: SonyExtPropDesc?, target: Long) -> Boolean,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ) {
        if (wbMode == WhiteBalanceMode.KEEP_CAMERA) return

        var wbProps = initialWbProps
        val wbDesc = wbProps.whiteBalance
        val wbModeWritten = if (wbDesc == null) {
            writeIfNeeded("WB Mode", null, 0L)
        } else {
            val targetWbCode = resolveWbEnumCode(wbDesc, wbMode)
            if (targetWbCode == null) {
                writeIfNeeded("WB Mode (${wbMode.shortLabel})", null, 0L)
            } else {
                writeIfNeeded("WB Mode", wbDesc, targetWbCode)
            }
        }
        // Preserve Sony's 0x5005 ordering invariant: re-fetch 0x9209 after WB mode changes
        // (or if ColorTemp is still locked/disabled in KELVIN mode) before writing 0xD20F/0xD21C/0xD210.
        if (wbModeWritten || (wbMode == WhiteBalanceMode.KELVIN && wbProps.colorTemp?.isWritable != true)) {
            settleDelay(80)
            wbProps = resolveProps(transport.fetchAllExtProps())
        }

        if (wbMode == WhiteBalanceMode.KELVIN) {
            val colorTempDesc = wbProps.colorTemp
            val targetKelvin = if (colorTempDesc != null) encodeColorTemp(colorTempDesc, kelvin) else kelvin.toLong()
            if (writeIfNeeded("ColorTemp", colorTempDesc, targetKelvin)) {
                settleDelay(25)
            }
        }

        if (writeIfNeeded(
                "WB A-B",
                wbProps.abFilter,
                wbProps.abFilter?.let { encodeFilterShift(it, abShift) } ?: abShift.roundToLong(),
            )
        ) {
            settleDelay(25)
        }

        // Sony PTP 0xD210 uses negative values for Magenta and positive for Green,
        // opposite to the app model (+ = M, - = G).
        val negatedGmShift = -gmShift
        writeIfNeeded(
            "WB G-M",
            wbProps.gmFilter,
            wbProps.gmFilter?.let { encodeFilterShift(it, negatedGmShift) } ?: negatedGmShift.roundToLong(),
        )
    }

    fun resolveWbEnumCode(wbDesc: SonyExtPropDesc, mode: WhiteBalanceMode): Long? {
        if (mode == WhiteBalanceMode.KEEP_CAMERA) return null
        return if (wbDesc.enumValues.isNotEmpty()) {
            mode.ptpCodes.firstOrNull { it in wbDesc.enumValues }
        } else {
            mode.ptpCodes.firstOrNull()
        }
    }

    fun encodeColorTemp(desc: SonyExtPropDesc, kelvin: Int): Long {
        val min = desc.minValue ?: 2500L
        val max = desc.maxValue ?: 9900L
        val step = desc.stepValue?.takeIf { it > 1L } ?: 100L
        val clamped = kelvin.toLong().coerceIn(min, max)
        return (min + (((clamped - min).toDouble() / step).roundToLong() * step)).coerceIn(min, max)
    }

    fun encodeFilterShift(desc: SonyExtPropDesc, shift: Double): Long {
        val clamped = shift.coerceIn(CreativeLookPreset.WB_SHIFT_MIN, CreativeLookPreset.WB_SHIFT_MAX)
        val min = desc.minValue ?: desc.enumValues.minOrNull()
        val max = desc.maxValue ?: desc.enumValues.maxOrNull()
        if (min == null || max == null || min >= max) return clamped.roundToLong()
        val step = desc.stepValue?.takeIf { it > 1L }
        val encoded = if (min < 0L && min == -max) {
            var scaled = (clamped * (max / 7.0)).roundToLong().coerceIn(min, max)
            if (step != null) {
                scaled = ((scaled.toDouble() / step).roundToLong() * step).coerceIn(min, max)
            }
            scaled
        } else if (min >= 0L) {
            val mid = (min + max) / 2.0
            val halfSpan = (max - min) / 2.0
            var value = (mid + (clamped / 7.0) * halfSpan).roundToLong().coerceIn(min, max)
            if (step != null) {
                value = (min + (((value - min).toDouble() / step).roundToLong() * step)).coerceIn(min, max)
            }
            value
        } else {
            clamped.roundToLong().coerceIn(min, max)
        }
        return if (desc.enumValues.isNotEmpty() && encoded !in desc.enumValues) {
            desc.enumValues.minByOrNull { abs(it - encoded) } ?: encoded
        } else {
            encoded
        }
    }

    fun decodeFilterShift(
        desc: SonyExtPropDesc?,
        stepIncrement: Double = CreativeLookPreset.WB_AB_STEP,
    ): Double {
        val raw = desc?.currentValue ?: return 0.0
        val min = desc.minValue ?: desc.enumValues.minOrNull()
        val max = desc.maxValue ?: desc.enumValues.maxOrNull()
        if (min == null || max == null || min >= max) {
            return CreativeLookPreset.snapShift(raw.toDouble(), stepIncrement)
        }
        val decoded = if (min < 0L && min == -max) {
            raw.toDouble() / (max / 7.0)
        } else if (min >= 0L) {
            val mid = (min + max) / 2.0
            val halfSpan = (max - min) / 2.0
            ((raw - mid) / halfSpan) * 7.0
        } else {
            raw.toDouble()
        }
        return CreativeLookPreset.snapShift(decoded, stepIncrement)
    }
}
