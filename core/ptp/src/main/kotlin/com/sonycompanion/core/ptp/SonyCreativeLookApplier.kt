package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode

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
    val blocker: PictureProfileBlocker? = null,
    val readiness: PictureProfileCameraReadiness? = null,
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
            sb.toString().trim()
        } finally {
            transport.closeSessionQuietly()
        }
    }

    private const val PP_OFF_SETTLE_MS = 100L
    private const val HLG_OFF_SETTLE_MS = 120L

    /**
     * Evaluates whether Creative Looks can currently be changed on the camera, detecting
     * Picture Profile mutual exclusion (`0xD23F != 0`), HLG Still, Log Shooting, recording,
     * Auto/Scene modes, and unsupported look slots.
     */
    fun evaluateAvailability(
        props: List<SonyExtPropDesc>,
        targetLookCode: Long? = null,
    ): PictureProfileBlocker? {
        SonyPictureProfileApplier.evaluateSharedCameraBlockers(props)?.let { return it }
        val byCode = props.associateBy { it.propCode }
        val map = resolveMap(props)
        val lookProp = map.creativeLook
        val rawContext = SonyPictureProfileApplier.buildRawContext(props.size, byCode)

        if (lookProp == null) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PROP_NOT_EXPOSED,
                title = "Creative Look Unavailable",
                message = "Your camera isn't exposing Creative Look controls right now.",
                fixHint = "Confirm PC Remote is On and exit menus or Playback.",
                rawDetail = rawContext,
            )
        }
        if (!lookProp.isWritable) {
            val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]
            val ppVal = ppDesc?.currentValue
            if (ppDesc != null && ppVal != null && ppVal != 0L) {
                val activeSlot = PictureProfileSlot.fromConfirmedCode(ppVal)
                val slotLabel = activeSlot?.code ?: "Active"
                return PictureProfileBlocker(
                    code = PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE,
                    title = "Picture Profile ($slotLabel) Is On",
                    message = "Creative Looks are turned off while a Picture Profile is active.",
                    fixHint = if (ppDesc.isWritable) {
                        "Tap 'Turn Off PP & Apply' below to switch back to Creative Looks."
                    } else {
                        "Turn Picture Profile Off on your camera first, then try again."
                    },
                    rawDetail = rawContext,
                    canDisablePictureProfile = ppDesc.isWritable,
                    activeSlotCode = activeSlot?.code,
                )
            }
            SonyPictureProfileApplier.detectHlgOrLogLock(byCode, rawContext)?.let { return it }
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PROP_DISABLED_OR_LOCKED,
                title = "Creative Look Is Locked",
                message = "Your camera isn't letting Creative Look change right now.",
                fixHint = "Exit Playback or menus, wait for saving to finish, and make sure Picture Profile, Log Shooting, and HLG Still are Off.",
                rawDetail = "$rawContext cl(gs=${lookProp.getSet},en=${lookProp.isEnabled})",
            )
        }
        if (targetLookCode != null && lookProp.enumValues.isNotEmpty() && targetLookCode !in lookProp.enumValues) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.SLOT_NOT_AVAILABLE,
                title = "Look Not Supported",
                message = "Your camera doesn't offer this Creative Look slot right now.",
                fixHint = "Choose a different base look or switch to Active Look.",
                rawDetail = "$rawContext target=0x%04X".format(targetLookCode),
            )
        }
        return null
    }

    fun applyPreset(
        transport: SonyRemoteTransport,
        preset: CreativeLookPreset,
        capturePrevious: Boolean = true,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): ApplyPresetResult {
        return try {
            transport.openSdioSession()
            applyPresetInOpenSession(transport, preset, capturePrevious, settleDelay)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Turns Picture Profile Off (`0xD23F = 0`) when writable, then applies [preset] in one session.
     */
    fun disablePictureProfileAndApply(
        transport: SonyRemoteTransport,
        preset: CreativeLookPreset,
        capturePrevious: Boolean = true,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): ApplyPresetResult {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            val ppDesc = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }
            if (ppDesc != null && ppDesc.isWritable && (ppDesc.currentValue ?: 0L) != 0L) {
                val resp = transport.setExtPropValue(ppDesc.propCode, ppDesc.dataType, 0L)
                if (resp != PtpConstants.RESP_OK) {
                    val blocker = PictureProfileBlocker(
                        code = PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE,
                        title = "Couldn't Turn Off Picture Profile",
                        message = "Turn Picture Profile Off on your camera, then retry.",
                        fixHint = "On your camera: Menu → Shooting → Color/Tone → Picture Profile → Off.",
                        rawDetail = "0xD23F resp=0x%04X".format(resp and 0xFFFF),
                        canDisablePictureProfile = false,
                    )
                    return ApplyPresetResult(
                        updatedCount = 0,
                        unchangedCount = 0,
                        failedDetails = listOf(blocker.title),
                        summary = blocker.toSummary(),
                        blocker = blocker,
                        readiness = SonyPictureProfileApplier.inspectReadiness(props),
                    )
                }
                settleDelay(PP_OFF_SETTLE_MS)
            }
            applyPresetInOpenSession(transport, preset, capturePrevious, settleDelay)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Turns HLG Still Image Off (`0xD15D = 1`) when writable, then applies [preset] in one session.
     */
    fun disableHlgStillAndApply(
        transport: SonyRemoteTransport,
        preset: CreativeLookPreset,
        capturePrevious: Boolean = true,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): ApplyPresetResult {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            val hlgDesc = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_HLG_STILL_IMAGE }
            if (hlgDesc != null && hlgDesc.isWritable && hlgDesc.currentValue == PtpConstants.HLG_STILL_ON) {
                val resp = transport.setExtPropValue(
                    hlgDesc.propCode,
                    hlgDesc.dataType,
                    PtpConstants.HLG_STILL_OFF,
                )
                if (resp != PtpConstants.RESP_OK) {
                    val blocker = PictureProfileBlocker(
                        code = PictureProfileBlockerCode.HLG_STILL_ACTIVE,
                        title = "Couldn't Turn Off HLG Still Image",
                        message = "Turn HLG Still Image Off on your camera, then retry.",
                        fixHint = "On your camera: Menu → Shooting → Image Quality/Rec → HLG Still Image → Off.",
                        rawDetail = "0xD15D resp=0x%04X".format(resp and 0xFFFF),
                        canDisableHlgStill = false,
                    )
                    return ApplyPresetResult(
                        updatedCount = 0,
                        unchangedCount = 0,
                        failedDetails = listOf(blocker.title),
                        summary = blocker.toSummary(),
                        blocker = blocker,
                        readiness = SonyPictureProfileApplier.inspectReadiness(props),
                    )
                }
                settleDelay(HLG_OFF_SETTLE_MS)
            }
            applyPresetInOpenSession(transport, preset, capturePrevious, settleDelay)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    private fun applyPresetInOpenSession(
        transport: SonyRemoteTransport,
        preset: CreativeLookPreset,
        capturePrevious: Boolean,
        settleDelay: (Long) -> Unit,
    ): ApplyPresetResult {
        val clean = preset.clamped()
        var props = transport.fetchAllExtProps()
        var map = resolveMap(props)
        val targetLookCode = (clean.targetSlot.customSlotCode ?: clean.baseLook.sdkCode).toLong()

        val blocker = evaluateAvailability(props, targetLookCode)
        if (blocker != null) {
            return ApplyPresetResult(
                updatedCount = 0,
                unchangedCount = 0,
                failedDetails = listOf(blocker.title),
                summary = blocker.toSummary(),
                blocker = blocker,
                readiness = SonyPictureProfileApplier.inspectReadiness(props),
            )
        }

        val lookProp = map.creativeLook!!
        val previousSnapshot = if (capturePrevious) captureSnapshot(map) else null

        var updated = 0
        var unchanged = 0
        val failed = mutableListOf<String>()

        fun writeIfNeeded(label: String, desc: SonyExtPropDesc?, target: Long): Boolean {
            if (desc == null) {
                failed.add("$label (missing code)")
                return false
            }
            if (desc.currentValue == target) {
                unchanged++
                return false
            }
            val code = transport.setExtPropValue(desc.propCode, desc.dataType, target)
            if (code == PtpConstants.RESP_OK) {
                updated++
                return true
            }
            failed.add("$label (0x%04X -> 0x%04X)".format(desc.propCode, code))
            return false
        }

        val lookChanged = writeIfNeeded("Look", lookProp, targetLookCode)
        if (lookChanged) {
            settleDelay(80)
        }

        val customBaseChanged = if (clean.targetSlot != CreativeLookSlot.ACTIVE && map.customLook != null) {
            writeIfNeeded("CustomBase", map.customLook, clean.baseLook.sdkCode.toLong()).also { wrote ->
                if (wrote) settleDelay(60)
            }
        } else {
            false
        }

        if (lookChanged || customBaseChanged) {
            props = transport.fetchAllExtProps()
            map = resolveMap(props)
        }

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
            if (writeIfNeeded(label, desc, value)) {
                settleDelay(25)
            }
        }

        val wbMode = clean.effectiveWbMode
        if (wbMode != WhiteBalanceMode.KEEP_CAMERA) {
            SonyWhiteBalanceApplier.applyWhiteBalance(
                transport = transport,
                initialWbProps = WhiteBalanceProps(
                    whiteBalance = map.whiteBalance,
                    colorTemp = map.colorTemp,
                    abFilter = map.abFilter,
                    gmFilter = map.gmFilter,
                ),
                wbMode = wbMode,
                kelvin = clean.whiteBalanceKelvin,
                abShift = clean.wbShiftAmberBlue,
                gmShift = clean.wbShiftGreenMagenta,
                writeIfNeeded = ::writeIfNeeded,
                settleDelay = settleDelay,
            )
        }

        val summary = buildString {
            append("Applied '${clean.name}' (${clean.baseLook.code})")
            if (failed.isNotEmpty()) {
                append(" • ${failed.size} skipped")
            }
        }
        return ApplyPresetResult(
            updatedCount = updated,
            unchangedCount = unchanged,
            failedDetails = failed,
            summary = summary,
            previousCameraLook = previousSnapshot,
            readiness = SonyPictureProfileApplier.inspectReadiness(props),
        )
    }

    /**
     * Reads the camera's currently active Creative Look + sliders (+ optional Kelvin WB).
     */
    fun readCurrentLook(transport: SonyRemoteTransport): CreativeLookPreset {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            evaluateAvailability(props)?.let { blocker ->
                error("${blocker.title} — ${blocker.message}")
            }
            val map = resolveMap(props)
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
                notes = "Imported live from camera",
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Resets the camera's currently active Creative Look adjustments to neutral defaults (ST + 0s)
     * and restores White Balance to AWB with A-B = 0, G-M = 0.
     */
    fun resetActiveLookToDefaults(
        transport: SonyRemoteTransport,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): ApplyPresetResult {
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
            wbMode = WhiteBalanceMode.AWB,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 0.0,
            wbShiftGreenMagenta = 0.0,
        )
        return applyPreset(transport, neutral, capturePrevious = false, settleDelay = settleDelay)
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
        val wbSnap = SonyWhiteBalanceApplier.captureSnapshot(
            WhiteBalanceProps(
                whiteBalance = map.whiteBalance,
                colorTemp = map.colorTemp,
                abFilter = map.abFilter,
                gmFilter = map.gmFilter,
            ),
        )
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
            wbMode = wbSnap.mode,
            includeWhiteBalance = wbSnap.mode != WhiteBalanceMode.KEEP_CAMERA,
            whiteBalanceKelvin = wbSnap.kelvin,
            wbShiftAmberBlue = wbSnap.abShift,
            wbShiftGreenMagenta = wbSnap.gmShift,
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

        val wbProps = SonyWhiteBalanceApplier.resolveProps(props)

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
            whiteBalance = wbProps.whiteBalance,
            colorTemp = wbProps.colorTemp,
            abFilter = wbProps.abFilter,
            gmFilter = wbProps.gmFilter,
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
