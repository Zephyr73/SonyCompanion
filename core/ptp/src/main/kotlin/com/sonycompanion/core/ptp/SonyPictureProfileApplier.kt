package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import java.util.UUID

enum class PictureProfileBlockerCode {
    RECORDING_ACTIVE,
    AUTO_SHOOTING_MODE,
    PPLUT_REQUIRES_MOVIE_MODE,
    PROP_NOT_EXPOSED,
    PROP_DISABLED_OR_LOCKED,
    SLOT_NOT_AVAILABLE,
    PPLUT_CODE_UNVERIFIED,
    WRITE_REJECTED,
    VALUE_DID_NOT_APPLY,
}

/**
 * Structured explanation returned whenever a Sony camera cannot change Picture Profile (`0xD23F`).
 */
data class PictureProfileBlocker(
    val code: PictureProfileBlockerCode,
    val title: String,
    val message: String,
    val fixHint: String,
    val rawDetail: String = "",
) {
    fun toSummary(): String = "$title — $message"
}

data class ApplyPictureProfileResult(
    val updatedCount: Int,
    val unchangedCount: Int,
    val failedDetails: List<String>,
    val summary: String,
    val previousCameraProfile: PictureProfilePreset? = null,
    val blocker: PictureProfileBlocker? = null,
    val infoNotes: List<String> = emptyList(),
)

/**
 * Shared Sony PTP Picture Profile (`0xD23F`) evaluator, applier, and full `0x9209` property dumper
 * used over both Wi-Fi PTP/IP and USB-C PTP.
 *
 * Reuses [SonyWhiteBalanceApplier] so White Balance ordering (`0x5005` -> 80 ms -> re-fetch `0x9209`
 * -> `0xD20F` -> `0xD21C` / `0xD210`) stays in a single place.
 */
object SonyPictureProfileApplier {

    /**
     * Evaluates all known camera-side conditions that prevent changing Picture Profile to [targetSlot].
     * Returns `null` when the camera appears ready to accept the write, or a specific [PictureProfileBlocker].
     */
    fun evaluateAvailability(
        props: List<SonyExtPropDesc>,
        targetSlot: PictureProfileSlot,
    ): PictureProfileBlocker? {
        val byCode = props.associateBy { it.propCode }
        val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]
        val expModeRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE]?.currentValue
            ?: byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]?.currentValue
        val recStateDesc = byCode[PtpConstants.DPC_SONY_RECORDING_STATE]
        val creativeLookDesc = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK]

        val rawContext = buildString {
            append("props=${props.size}")
            ppDesc?.let { append(" 0xD23F(gs=${it.getSet},en=${it.isEnabled},cur=${it.currentValue?.let { v -> "0x%02X".format(v) } ?: "null"},enums=${it.enumValues.size})") }
            expModeRaw?.let { append(" mode=${SonyRemotePropCodec.formatExposureMode(it)}(0x%04X)".format(it and 0xFFFFL)) }
            recStateDesc?.let { append(" rec=${it.currentValue}(enums=${it.enumValues})") }
            creativeLookDesc?.let { append(" cl(en=${it.isEnabled})") }
        }

        // 1. Active movie recording always locks Picture Profile changes.
        if (SonyRemotePropCodec.isRecordingActive(recStateDesc)) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.RECORDING_ACTIVE,
                title = "Recording Active",
                message = "The camera is currently recording video, which locks Picture Profile changes.",
                fixHint = "Stop movie recording on the camera, then tap Apply again.",
                rawDetail = rawContext,
            )
        }

        // 2. Auto / Intelligent Auto / Auto+ modes lock Picture Profile to Off / camera control.
        if (expModeRaw != null && SonyRemotePropCodec.isAutoExposureMode(expModeRaw)) {
            val modeLabel = SonyRemotePropCodec.formatExposureMode(expModeRaw)
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.AUTO_SHOOTING_MODE,
                title = "Auto Mode Active ($modeLabel)",
                message = "Picture Profile cannot be changed while the camera is in $modeLabel mode.",
                fixHint = "Switch the mode dial to P, A, S, M, Movie (P/A/S/M), or S&Q (P/A/S/M).",
                rawDetail = rawContext,
            )
        }

        // 3. PPLUT1-PPLUT4 are strictly Movie / S&Q mode features on Sony bodies (e.g., ILCE-6700).
        if (targetSlot.requiresMovieOrSnq && expModeRaw != null && !SonyRemotePropCodec.isMovieMode(expModeRaw)) {
            val modeLabel = SonyRemotePropCodec.formatExposureMode(expModeRaw)
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PPLUT_REQUIRES_MOVIE_MODE,
                title = "${targetSlot.code} Requires Movie / S&Q",
                message = "User LUT Picture Profiles (PPLUT1–PPLUT4) are unavailable in $modeLabel mode.",
                fixHint = "Switch the camera to Movie or S&Q mode (P/A/S/M) and ensure a User LUT is registered in the slot.",
                rawDetail = rawContext,
            )
        }

        // 4. Property missing entirely from camera's 0x9209 descriptor stream.
        if (ppDesc == null) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PROP_NOT_EXPOSED,
                title = "Picture Profile Not Exposed",
                message = "Your camera did not report Picture Profile (0xD23F) over PC Remote (${props.size} properties returned).",
                fixHint = "Confirm PC Remote is On, exit Playback or menus, switch dial to P/A/S/M or Movie, and verify this body supports remote Picture Profile control.",
                rawDetail = rawContext,
            )
        }

        // 5. Property exists but is read-only or currently disabled by camera firmware.
        if (!ppDesc.isWritable) {
            val stateHint = when {
                ppDesc.getSet == 0 -> "read-only (getSet=0)"
                ppDesc.isEnabled == PtpConstants.PROP_ENABLE_DISPLAY_ONLY -> "display-only (en=2)"
                else -> "disabled (en=${ppDesc.isEnabled})"
            }
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PROP_DISABLED_OR_LOCKED,
                title = "Picture Profile Locked by Camera",
                message = "Picture Profile is currently $stateHint on the camera.",
                fixHint = buildString {
                    appendLine("Check these common Sony blockers:")
                    appendLine("• Log Shooting Setting is On (Flexible ISO / Cine EI / Cine EI Quick) — turn it Off under Shooting → Image Quality/Rec.")
                    appendLine("• HLG Still Image is On (HEIF HDR stills) — turn it Off under Shooting → Image Quality/Rec.")
                    appendLine("• Scene Selection, Panorama, USB Streaming, or Playback is active.")
                    append("• Card write / buffer flush is still in progress.")
                },
                rawDetail = rawContext,
            )
        }

        // 6. Verify target wire value against the camera's active enum list (never send unverified PPLUT codes).
        val targetCode = resolveTargetWireCode(ppDesc, targetSlot)
        if (targetCode == null) {
            val enumSummary = formatEnumList(ppDesc)
            return if (targetSlot.sdkCode == null) {
                PictureProfileBlocker(
                    code = PictureProfileBlockerCode.PPLUT_CODE_UNVERIFIED,
                    title = "${targetSlot.code} Not Advertised",
                    message = "The camera did not advertise a matching ${targetSlot.code} entry in its active Picture Profile list.",
                    fixHint = "Switch to Movie or S&Q mode and register a User LUT. If the issue persists, run 'Dump 0x9209' in Settings → Advanced Diagnostics so we can confirm your camera's exact PPLUT codes.",
                    rawDetail = "$rawContext enums=[$enumSummary]",
                )
            } else {
                PictureProfileBlocker(
                    code = PictureProfileBlockerCode.SLOT_NOT_AVAILABLE,
                    title = "${targetSlot.code} Not Available",
                    message = "This camera does not offer ${targetSlot.code} in its active Picture Profile list right now.",
                    fixHint = buildString {
                        if (targetSlot.isLogPreset) {
                            append("Newer bodies like the ILCE-6700 omit PP7–PP9 (S-Log3 moved to Log Shooting Setting). ")
                        }
                        append("Supported slots right now: $enumSummary.")
                    },
                    rawDetail = "$rawContext enums=[$enumSummary]",
                )
            }
        }

        return null
    }

    fun applyPreset(
        transport: SonyRemoteTransport,
        preset: PictureProfilePreset,
        capturePrevious: Boolean = true,
    ): ApplyPictureProfileResult {
        return try {
            val clean = preset.clamped()
            transport.openSdioSession()
            var props = transport.fetchAllExtProps()

            val blocker = evaluateAvailability(props, clean.slot)
            if (blocker != null) {
                return ApplyPictureProfileResult(
                    updatedCount = 0,
                    unchangedCount = 0,
                    failedDetails = listOf(blocker.title),
                    summary = blocker.toSummary(),
                    blocker = blocker,
                )
            }

            val ppDesc = props.first { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }
            val targetCode = resolveTargetWireCode(ppDesc, clean.slot)
                ?: error("Target slot ${clean.slot.code} could not be resolved.")
            val previousSnapshot = if (capturePrevious) captureSnapshot(props) else null

            var updated = 0
            var unchanged = 0
            val failed = mutableListOf<String>()

            if (ppDesc.currentValue == targetCode) {
                unchanged++
            } else {
                val resp = transport.setExtPropValue(ppDesc.propCode, ppDesc.dataType, targetCode)
                if (resp != PtpConstants.RESP_OK) {
                    val rejectBlocker = buildWriteRejectedBlocker(resp, clean.slot, props)
                    return ApplyPictureProfileResult(
                        updatedCount = updated,
                        unchangedCount = unchanged,
                        failedDetails = listOf(rejectBlocker.title),
                        summary = rejectBlocker.toSummary(),
                        previousCameraProfile = previousSnapshot,
                        blocker = rejectBlocker,
                    )
                }
                updated++
                Thread.sleep(80)
                props = transport.fetchAllExtProps()
                val verified = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }?.currentValue
                if (verified != null && verified != targetCode) {
                    val mismatchBlocker = PictureProfileBlocker(
                        code = PictureProfileBlockerCode.VALUE_DID_NOT_APPLY,
                        title = "Camera Did Not Switch to ${clean.slot.code}",
                        message = "The camera accepted the command (0x2001) but stayed on ${formatSlotValue(verified)}.",
                        fixHint = "Check that Log Shooting Setting and HLG Still Image are Off, and try again while idle in P/A/S/M or Movie mode.",
                        rawDetail = "expected=0x%02X actual=0x%02X".format(targetCode, verified),
                    )
                    return ApplyPictureProfileResult(
                        updatedCount = 0,
                        unchangedCount = unchanged,
                        failedDetails = listOf(mismatchBlocker.title),
                        summary = mismatchBlocker.toSummary(),
                        previousCameraProfile = previousSnapshot,
                        blocker = mismatchBlocker,
                    )
                }
            }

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
                    failed.add("$label (0x%04X -> 0x%04X ${describePtpResponse(code)})".format(desc.propCode, code))
                }
            }

            if (clean.wbMode != WhiteBalanceMode.KEEP_CAMERA) {
                SonyWhiteBalanceApplier.applyWhiteBalance(
                    transport = transport,
                    initialWbProps = SonyWhiteBalanceApplier.resolveProps(props),
                    wbMode = clean.wbMode,
                    kelvin = clean.whiteBalanceKelvin,
                    abShift = clean.wbShiftAmberBlue,
                    gmShift = clean.wbShiftGreenMagenta,
                    writeIfNeeded = ::writeIfNeeded,
                )
            }

            val notes = buildInfoNotes(clean.slot)
            val summary = buildString {
                append("Applied '${clean.name}' (${clean.slot.code}): $updated updated, $unchanged matching")
                if (failed.isNotEmpty()) {
                    append(", ${failed.size} skipped [${failed.joinToString()}]")
                }
            }
            ApplyPictureProfileResult(
                updatedCount = updated,
                unchangedCount = unchanged,
                failedDetails = failed,
                summary = summary,
                previousCameraProfile = previousSnapshot,
                infoNotes = notes,
            )
        } finally {
            transport.closeSessionQuietly()
        }
    }

    fun readCurrentProfile(transport: SonyRemoteTransport): PictureProfilePreset {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            val ppDesc = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }
                ?: error(
                    "Picture Profile (0xD23F) not found in camera's 0x9209 list (${props.size} props). " +
                        "Switch dial out of Auto/Playback and confirm PC Remote is On.",
                )
            val snap = captureSnapshot(props)
                ?: error(
                    "Camera reported unmapped Picture Profile value ${ppDesc.currentValue?.let { "0x%02X".format(it) } ?: "null"}. " +
                        "Run 'Dump 0x9209' in Settings → Advanced Diagnostics to inspect supported slot codes.",
                )
            snap.copy(
                id = UUID.randomUUID().toString(),
                name = "Imported ${snap.slot.code} (${snap.slot.label})",
                notes = "Imported live from camera",
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        } finally {
            transport.closeSessionQuietly()
        }
    }

    fun resetToOff(transport: SonyRemoteTransport): ApplyPictureProfileResult {
        val offPreset = PictureProfilePreset(
            name = "Picture Profile Off",
            slot = PictureProfileSlot.OFF,
            wbMode = WhiteBalanceMode.AWB,
            wbShiftAmberBlue = 0.0,
            wbShiftGreenMagenta = 0.0,
        )
        return applyPreset(transport, offPreset, capturePrevious = false)
    }

    fun probe(transport: SonyRemoteTransport): String {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            formatFullPropDump(props)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Formats the complete `0x9209` property stream for USB/Wi-Fi diagnostics so unknown Picture Profile
     * sub-parameters, Log Shooting flags, and HLG Still flags can be mapped by diffing live dumps.
     */
    fun formatFullPropDump(props: List<SonyExtPropDesc>): String {
        val byCode = props.associateBy { it.propCode }
        val sb = StringBuilder()
        sb.appendLine("Parsed ${props.size} Sony extended properties (0x9209).")

        val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]
        val expMode = byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE] ?: byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]
        val recState = byCode[PtpConstants.DPC_SONY_RECORDING_STATE]
        val creativeLook = byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK]

        sb.appendLine("--- Picture Profile Readiness ---")
        sb.appendLine("  0xD23F PP: ${ppDesc?.let { formatDescLine(it, includeEnums = true) } ?: "<not found>"}")
        sb.appendLine("  Mode: ${expMode?.let { "${SonyRemotePropCodec.formatExposureMode(it.currentValue ?: 0L)} (${formatDescLine(it, includeEnums = false)})" } ?: "<not found>"}")
        sb.appendLine("  RecState (0xD21F): ${recState?.let { formatDescLine(it, includeEnums = false) } ?: "<not found>"}")
        sb.appendLine("  CreativeLook (0xD0FA): ${creativeLook?.let { formatDescLine(it, includeEnums = false) } ?: "<not found>"}")
        val sampleBlocker = evaluateAvailability(props, PictureProfileSlot.PP11)
        sb.appendLine("  PP11 Ready: ${if (sampleBlocker == null) "YES" else "BLOCKED (${sampleBlocker.code}: ${sampleBlocker.title})"}")

        sb.appendLine("--- All Properties (sorted by code) ---")
        props.sortedBy { it.propCode }.forEach { desc ->
            sb.appendLine("  ${formatDescLine(desc, includeEnums = true)}")
        }
        return sb.toString().trim()
    }

    fun describePtpResponse(code: Int): String = when (code and 0xFFFF) {
        PtpConstants.RESP_OK -> "OK"
        PtpConstants.RESP_GENERAL_ERROR -> "General Error"
        PtpConstants.RESP_SESSION_NOT_OPEN -> "Session Not Open"
        PtpConstants.RESP_OPERATION_NOT_SUPPORTED -> "Operation Not Supported"
        PtpConstants.RESP_DEVICE_PROP_NOT_SUPPORTED -> "Property Not Supported"
        PtpConstants.RESP_ACCESS_DENIED -> "Access Denied"
        PtpConstants.RESP_DEVICE_BUSY -> "Device Busy"
        PtpConstants.RESP_INVALID_DEVICE_PROP_FORMAT -> "Invalid Property Format"
        PtpConstants.RESP_INVALID_DEVICE_PROP_VALUE -> "Invalid Property Value"
        PtpConstants.RESP_INVALID_PARAMETER -> "Invalid Parameter"
        else -> "Unknown PTP Error"
    }

    internal fun resolveTargetWireCode(desc: SonyExtPropDesc, slot: PictureProfileSlot): Long? {
        slot.sdkCode?.let { confirmed ->
            val target = confirmed.toLong()
            return if (desc.enumValues.isEmpty() || target in desc.enumValues) target else null
        }
        // Unverified PPLUT slots: only match when explicitly advertised by the camera's active enum list.
        return slot.candidateCodes.map { it.toLong() }.firstOrNull { it in desc.enumValues }
    }

    private fun captureSnapshot(props: List<SonyExtPropDesc>): PictureProfilePreset? {
        val rawPp = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }?.currentValue ?: return null
        val slot = PictureProfileSlot.fromConfirmedCode(rawPp) ?: return null
        val wbSnap = SonyWhiteBalanceApplier.captureSnapshot(SonyWhiteBalanceApplier.resolveProps(props))
        return PictureProfilePreset(
            name = "Previous Camera PP (${slot.code})",
            slot = slot,
            wbMode = wbSnap.mode,
            whiteBalanceKelvin = wbSnap.kelvin,
            wbShiftAmberBlue = wbSnap.abShift,
            wbShiftGreenMagenta = wbSnap.gmShift,
        ).clamped()
    }

    private fun buildWriteRejectedBlocker(
        respCode: Int,
        slot: PictureProfileSlot,
        props: List<SonyExtPropDesc>,
    ): PictureProfileBlocker {
        val codeName = describePtpResponse(respCode)
        val hint = when (respCode and 0xFFFF) {
            PtpConstants.RESP_DEVICE_BUSY ->
                "The camera is busy (recording, flushing buffer, or focusing). Wait until idle and retry."
            PtpConstants.RESP_ACCESS_DENIED ->
                "Turn off Log Shooting Setting and HLG Still Image on the camera, and ensure the dial is out of Auto/Scene modes."
            PtpConstants.RESP_INVALID_DEVICE_PROP_VALUE,
            PtpConstants.RESP_INVALID_PARAMETER,
            -> "The camera rejected ${slot.code} in the current shooting mode. Verify the slot exists on this body and Log Shooting / HLG Still are Off."
            PtpConstants.RESP_DEVICE_PROP_NOT_SUPPORTED,
            PtpConstants.RESP_OPERATION_NOT_SUPPORTED,
            -> "This camera or firmware may not allow remote Picture Profile writes over PC Remote."
            else -> "Turn off Log Shooting Setting and HLG Still Image, switch to P/A/S/M or Movie mode, and retry."
        }
        val ppDesc = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }
        return PictureProfileBlocker(
            code = PictureProfileBlockerCode.WRITE_REJECTED,
            title = "Camera Rejected ${slot.code} ($codeName)",
            message = "Setting Picture Profile to ${slot.code} returned PTP 0x%04X (%s).".format(respCode and 0xFFFF, codeName),
            fixHint = hint,
            rawDetail = "resp=0x%04X 0xD23F(gs=%s,en=%s,cur=%s)".format(
                respCode and 0xFFFF,
                ppDesc?.getSet ?: -1,
                ppDesc?.isEnabled ?: -1,
                ppDesc?.currentValue?.let { "0x%02X".format(it) } ?: "null",
            ),
        )
    }

    private fun buildInfoNotes(slot: PictureProfileSlot): List<String> = buildList {
        if (slot != PictureProfileSlot.OFF) {
            add("Creative Look is fixed to [-] and D-Range Optimizer / Auto HDR are Off while Picture Profile is active.")
        }
        if (slot.requiresMovieOrSnq) {
            add("PPLUT1–4 may cap HDMI output at 1080p unless Rec. Media dur HDMI Output is Off (HDMI Only).")
        }
        if (slot.isLogPreset) {
            add("S-Log2/3 raises the camera's minimum base ISO (e.g. ISO 800 on many bodies).")
        }
    }

    private fun formatEnumList(desc: SonyExtPropDesc): String {
        if (desc.enumValues.isEmpty()) return "<none reported>"
        return desc.enumValues.joinToString(", ") { formatSlotValue(it) }
    }

    private fun formatSlotValue(raw: Long): String {
        val known = PictureProfileSlot.fromConfirmedCode(raw)
        return if (known != null) known.code else "0x%02X".format(raw)
    }

    private fun formatDescLine(desc: SonyExtPropDesc, includeEnums: Boolean): String {
        val cur = desc.currentValue?.let { v ->
            if (desc.dataType == SonyExtPropParser.DTC_INT8 || desc.dataType == SonyExtPropParser.DTC_INT16 || desc.dataType == SonyExtPropParser.DTC_INT32) {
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
