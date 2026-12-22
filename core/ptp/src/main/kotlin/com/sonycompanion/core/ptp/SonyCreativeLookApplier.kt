package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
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
            SonyPropDumpFormatter.formatCreativeLookProbe(props, resolveMap(props))
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Evaluates whether Creative Looks can currently be changed on the camera, detecting
     * Picture Profile mutual exclusion (`0xD23F != 0`), HLG Still, Log Shooting, recording,
     * Auto/Scene modes, and unsupported look slots.
     */
    fun evaluateAvailability(
        props: List<SonyExtPropDesc>,
        targetLookCode: Long? = null,
    ): PictureProfileBlocker? = SonyCameraColorGuard.evaluateCreativeLookAvailability(props, targetLookCode)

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
            when (val unlock = SonyCameraColorGuard.disablePictureProfileInOpenSession(transport, transport.fetchAllExtProps(), settleDelay)) {
                is GuardUnlockResult.Blocked -> ApplyPresetResult(
                    updatedCount = 0,
                    unchangedCount = 0,
                    failedDetails = listOf(unlock.blocker.title),
                    summary = unlock.blocker.toSummary(),
                    blocker = unlock.blocker,
                    readiness = SonyCameraColorGuard.inspectReadiness(unlock.props),
                )
                is GuardUnlockResult.Ready -> applyPresetInOpenSession(transport, preset, capturePrevious, settleDelay, unlock.props)
            }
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
            val unlock = SonyCameraColorGuard.disableHlgStillInOpenSession(
                transport = transport,
                initialProps = transport.fetchAllExtProps(),
                failureTitle = "Couldn't Turn Off HLG Still Image",
                failureMessage = { "Turn HLG Still Image Off on your camera, then retry." },
                settleDelay = settleDelay,
            )
            when (unlock) {
                is GuardUnlockResult.Blocked -> ApplyPresetResult(
                    updatedCount = 0,
                    unchangedCount = 0,
                    failedDetails = listOf(unlock.blocker.title),
                    summary = unlock.blocker.toSummary(),
                    blocker = unlock.blocker,
                    readiness = SonyCameraColorGuard.inspectReadiness(unlock.props),
                )
                is GuardUnlockResult.Ready -> applyPresetInOpenSession(transport, preset, capturePrevious, settleDelay, unlock.props)
            }
        } finally {
            transport.closeSessionQuietly()
        }
    }

    private fun applyPresetInOpenSession(
        transport: SonyRemoteTransport,
        preset: CreativeLookPreset,
        capturePrevious: Boolean,
        settleDelay: (Long) -> Unit,
        preloadedProps: List<SonyExtPropDesc>? = null,
    ): ApplyPresetResult {
        val clean = preset.clamped()
        var props = preloadedProps ?: transport.fetchAllExtProps()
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
                readiness = SonyCameraColorGuard.inspectReadiness(props),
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
            readiness = SonyCameraColorGuard.inspectReadiness(props),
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

        val creativeLook = SonyCameraColorGuard.findCreativeLookProp(props)

        val customLook = byCode[0xD0C8] ?: props.firstOrNull {
            it.propCode != creativeLook?.propCode &&
                it.propCode !in PtpConstants.DPC_SONY_PP_BLACK_LEVEL..PtpConstants.DPC_SONY_PP_COPY &&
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
