package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfileBlackGammaRange
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileDetailBwBalance
import com.sonycompanion.core.model.PictureProfileDetailMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileKneeSensitivity
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import java.util.UUID

enum class PictureProfileBlockerCode {
    RECORDING_ACTIVE,
    AUTO_SHOOTING_MODE,
    SCENE_SELECTION_MODE,
    PPLUT_REQUIRES_MOVIE_MODE,
    PROP_NOT_EXPOSED,
    PICTURE_PROFILE_ACTIVE,
    HLG_STILL_ACTIVE,
    LOG_SHOOTING_ACTIVE,
    PROP_DISABLED_OR_LOCKED,
    SLOT_NOT_AVAILABLE,
    PPLUT_CODE_UNVERIFIED,
    WRITE_REJECTED,
    VALUE_DID_NOT_APPLY,
}

/**
 * Structured plain-language explanation returned whenever the camera cannot change Picture Profile
 * or Creative Look. Technical diagnostics remain separated in [rawDetail].
 */
data class PictureProfileBlocker(
    val code: PictureProfileBlockerCode,
    val title: String,
    val message: String,
    val fixHint: String,
    val rawDetail: String = "",
    val canDisableHlgStill: Boolean = false,
    val canDisablePictureProfile: Boolean = false,
    val activeSlotCode: String? = null,
    val supportedSlots: List<PictureProfileSlot> = emptyList(),
) {
    fun toSummary(): String = "$title — $message"
}

/**
 * Snapshot of the connected camera's live Picture Profile & Creative Look readiness, active mode,
 * and supported slot list so the UI can warn cleanly before applying or editing.
 */
data class PictureProfileCameraReadiness(
    val modeLabel: String,
    val isMovieOrSnq: Boolean,
    val activeSlot: PictureProfileSlot?,
    val supportedSlots: List<PictureProfileSlot>,
    val ppWritable: Boolean,
    val globalBlocker: PictureProfileBlocker?,
    val lookWritable: Boolean = true,
    val lookBlocker: PictureProfileBlocker? = null,
    val checkedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun blockerFor(slot: PictureProfileSlot): PictureProfileBlocker? {
        if (globalBlocker != null) return globalBlocker
        if (slot.requiresMovieOrSnq && !isMovieOrSnq) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PPLUT_REQUIRES_MOVIE_MODE,
                title = "${slot.code} Needs Movie or S&Q",
                message = "User LUT profiles are only available in Movie or S&Q mode.",
                fixHint = "Switch your camera to Movie or S&Q mode, then try again.",
                supportedSlots = supportedSlots,
            )
        }
        if (supportedSlots.isNotEmpty() && slot !in supportedSlots) {
            val enumSummary = supportedSlots.filter { it != PictureProfileSlot.OFF }.joinToString(", ") { it.code }
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.SLOT_NOT_AVAILABLE,
                title = "${slot.code} Isn't Available",
                message = "Your camera doesn't offer ${slot.code} right now.",
                fixHint = buildString {
                    if (slot.isLogPreset) {
                        append("Cameras like the ILCE-6700 use Log Shooting instead of PP7–PP9. ")
                    }
                    append("Pick one of: $enumSummary.")
                },
                supportedSlots = supportedSlots,
            )
        }
        return null
    }
}

data class ApplyPictureProfileResult(
    val updatedCount: Int,
    val unchangedCount: Int,
    val failedDetails: List<String>,
    val summary: String,
    val previousCameraProfile: PictureProfilePreset? = null,
    val blocker: PictureProfileBlocker? = null,
    val infoNotes: List<String> = emptyList(),
    val readiness: PictureProfileCameraReadiness? = null,
)

/**
 * Shared Sony PTP Picture Profile (`0xD23F`) evaluator, applier, and full `0x9209` property dumper
 * used over both Wi-Fi PTP/IP and USB-C PTP.
 *
 * Reuses [SonyWhiteBalanceApplier] so White Balance ordering (`0x5005` -> 80 ms -> re-fetch `0x9209`
 * -> `0xD20F` -> `0xD21C` / `0xD210`) stays in a single place.
 */
object SonyPictureProfileApplier {

    private const val SLOT_SETTLE_MS = 80L
    private const val GAMMA_SETTLE_MS = 80L
    private const val MODE_SETTLE_MS = 60L
    private const val PARAM_STEP_MS = 20L
    private const val HLG_SETTLE_MS = 120L

    /**
     * Queries the connected camera's live Picture Profile readiness, active mode, and supported slots.
     */
    fun inspectReadiness(transport: SonyRemoteTransport): PictureProfileCameraReadiness {
        return try {
            transport.openSdioSession()
            inspectReadiness(transport.fetchAllExtProps())
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Builds a [PictureProfileCameraReadiness] snapshot from an already-fetched `0x9209` descriptor list.
     */
    fun inspectReadiness(props: List<SonyExtPropDesc>): PictureProfileCameraReadiness {
        val byCode = props.associateBy { it.propCode }
        val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]
        val expProgRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]?.currentValue
        val expModeRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE]?.currentValue
        val primaryModeRaw = expProgRaw ?: expModeRaw
        val modeLabel = primaryModeRaw?.let { SonyRemotePropCodec.formatExposureMode(it) } ?: "Unknown"
        val isMovieOrSnq = listOfNotNull(expProgRaw, expModeRaw).any { SonyRemotePropCodec.isMovieMode(it) }
        val supportedSlots = ppDesc?.enumValues
            ?.mapNotNull { PictureProfileSlot.fromConfirmedCode(it) }
            .orEmpty()
        val globalBlocker = evaluateGlobalAvailability(props)
        val lookBlocker = SonyCreativeLookApplier.evaluateAvailability(props)
        return PictureProfileCameraReadiness(
            modeLabel = modeLabel,
            isMovieOrSnq = isMovieOrSnq,
            activeSlot = PictureProfileSlot.fromConfirmedCode(ppDesc?.currentValue),
            supportedSlots = supportedSlots,
            ppWritable = ppDesc?.isWritable == true && globalBlocker == null,
            globalBlocker = globalBlocker,
            lookWritable = lookBlocker == null,
            lookBlocker = lookBlocker,
        )
    }

    /**
     * Evaluates shared camera blockers (recording active, Auto mode, Scene Selection) reused by
     * both Picture Profile and Creative Look appliers.
     */
    internal fun evaluateSharedCameraBlockers(props: List<SonyExtPropDesc>): PictureProfileBlocker? {
        val byCode = props.associateBy { it.propCode }
        val expProgRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]?.currentValue
        val expModeRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE]?.currentValue
        val primaryModeRaw = expProgRaw ?: expModeRaw
        val recStateDesc = byCode[PtpConstants.DPC_SONY_RECORDING_STATE]
        val rawContext = buildRawContext(props.size, byCode)

        return when {
            SonyRemotePropCodec.isRecordingActive(recStateDesc) -> PictureProfileBlocker(
                code = PictureProfileBlockerCode.RECORDING_ACTIVE,
                title = "Camera Is Recording",
                message = "Stop video recording before changing looks or profiles.",
                fixHint = "Stop recording on your camera, then tap Retry.",
                rawDetail = rawContext,
            )
            primaryModeRaw != null && SonyRemotePropCodec.isAutoExposureMode(primaryModeRaw) -> {
                val modeLabel = SonyRemotePropCodec.formatExposureMode(primaryModeRaw)
                PictureProfileBlocker(
                    code = PictureProfileBlockerCode.AUTO_SHOOTING_MODE,
                    title = "Switch Out of $modeLabel Mode",
                    message = "Looks and Picture Profiles can't be changed in $modeLabel mode.",
                    fixHint = "Turn the mode dial to P, A, S, M, Movie, or S&Q.",
                    rawDetail = rawContext,
                )
            }
            primaryModeRaw != null && SonyRemotePropCodec.isSceneSelectionMode(primaryModeRaw) -> {
                val modeLabel = SonyRemotePropCodec.formatExposureMode(primaryModeRaw)
                PictureProfileBlocker(
                    code = PictureProfileBlockerCode.SCENE_SELECTION_MODE,
                    title = "Switch Out of Scene Mode",
                    message = "Looks and Picture Profiles can't be changed in $modeLabel mode.",
                    fixHint = "Turn the mode dial to P, A, S, M, Movie, or S&Q.",
                    rawDetail = rawContext,
                )
            }
            else -> null
        }
    }

    /**
     * Checks whether HLG Still Image or Log Shooting Setting is currently locking color controls.
     */
    internal fun detectHlgOrLogLock(
        byCode: Map<Int, SonyExtPropDesc>,
        rawContext: String,
    ): PictureProfileBlocker? {
        val hlgDesc = byCode[PtpConstants.DPC_SONY_HLG_STILL_IMAGE]
        if (hlgDesc != null &&
            hlgDesc.isEnabled != PtpConstants.PROP_ENABLE_FALSE &&
            hlgDesc.currentValue == PtpConstants.HLG_STILL_ON
        ) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.HLG_STILL_ACTIVE,
                title = "HLG Still Image Is On",
                message = "Turn off HLG Still Image to use Creative Looks or Picture Profiles.",
                fixHint = if (hlgDesc.isWritable) {
                    "Tap 'Turn Off HLG & Apply', or switch it off in Shooting → Image Quality/Rec → HLG Still Image."
                } else {
                    "On your camera: Menu → Shooting → Image Quality/Rec → HLG Still Image → Off."
                },
                rawDetail = rawContext,
                canDisableHlgStill = hlgDesc.isWritable,
            )
        }

        val logLutActive = byCode[PtpConstants.DPC_SONY_LOG_SELECT_LUT]?.isEnabled == PtpConstants.PROP_ENABLE_TRUE
        val logSubActive = byCode[PtpConstants.DPC_SONY_LOG_SHOOTING_SUB]?.isEnabled == PtpConstants.PROP_ENABLE_TRUE
        if (logLutActive || logSubActive) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.LOG_SHOOTING_ACTIVE,
                title = "Log Shooting Is On",
                message = "Log Shooting locks Creative Looks and Picture Profiles.",
                fixHint = "On your camera: Menu → Shooting → Image Quality/Rec → Log Shooting Setting → Off.",
                rawDetail = rawContext,
            )
        }
        return null
    }

    /**
     * Evaluates all known camera-side conditions that prevent changing Picture Profile to [targetSlot].
     * Returns `null` when the camera appears ready to accept the write, or a specific [PictureProfileBlocker].
     */
    fun evaluateAvailability(
        props: List<SonyExtPropDesc>,
        targetSlot: PictureProfileSlot,
    ): PictureProfileBlocker? {
        evaluateGlobalAvailability(props)?.let { return it }

        val byCode = props.associateBy { it.propCode }
        val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE] ?: return null
        val expProgRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]?.currentValue
        val expModeRaw = byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE]?.currentValue
        val modeCandidates = listOfNotNull(expProgRaw, expModeRaw)
        val isMovieOrSnq = modeCandidates.any { SonyRemotePropCodec.isMovieMode(it) }
        val rawContext = buildRawContext(props.size, byCode)
        val supportedSlots = ppDesc.enumValues.mapNotNull { PictureProfileSlot.fromConfirmedCode(it) }

        if (targetSlot.requiresMovieOrSnq && modeCandidates.isNotEmpty() && !isMovieOrSnq) {
            return PictureProfileBlocker(
                code = PictureProfileBlockerCode.PPLUT_REQUIRES_MOVIE_MODE,
                title = "${targetSlot.code} Needs Movie or S&Q",
                message = "User LUT profiles are only available in Movie or S&Q mode.",
                fixHint = "Switch your camera to Movie or S&Q mode, then try again.",
                rawDetail = rawContext,
                supportedSlots = supportedSlots,
            )
        }
        if (resolveTargetWireCode(ppDesc, targetSlot) == null) {
            return buildUnavailableSlotBlocker(ppDesc, targetSlot, rawContext, supportedSlots)
        }
        return null
    }

    private fun evaluateGlobalAvailability(props: List<SonyExtPropDesc>): PictureProfileBlocker? {
        evaluateSharedCameraBlockers(props)?.let { return it }
        val byCode = props.associateBy { it.propCode }
        val ppDesc = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]
        val rawContext = buildRawContext(props.size, byCode)

        return when {
            ppDesc == null -> PictureProfileBlocker(
                code = PictureProfileBlockerCode.PROP_NOT_EXPOSED,
                title = "Picture Profile Unavailable",
                message = "Your camera isn't exposing Picture Profile controls right now.",
                fixHint = "Turn on PC Remote, exit Playback or menus, and make sure you're in P, A, S, M, or Movie mode.",
                rawDetail = rawContext,
            )
            !ppDesc.isWritable -> buildLockedBlocker(ppDesc, byCode, rawContext)
            else -> null
        }
    }

    internal fun buildRawContext(
        propCount: Int,
        byCode: Map<Int, SonyExtPropDesc>,
    ): String = buildString {
        append("props=$propCount")
        byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]?.let {
            append(
                " 0xD23F(gs=${it.getSet},en=${it.isEnabled}," +
                    "cur=${it.currentValue?.let { v -> "0x%02X".format(v) } ?: "null"}," +
                    "enums=${it.enumValues.size})",
            )
        }
        byCode[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]?.currentValue?.let {
            append(" prog=${SonyRemotePropCodec.formatExposureMode(it)}(0x%08X)".format(it))
        }
        byCode[PtpConstants.DPC_SONY_EXPOSURE_MODE]?.currentValue?.let {
            append(" mode=${SonyRemotePropCodec.formatExposureMode(it)}(0x%04X)".format(it and 0xFFFFL))
        }
        byCode[PtpConstants.DPC_SONY_RECORDING_STATE]?.let {
            append(" rec=${it.currentValue}(enums=${it.enumValues})")
        }
        byCode[PtpConstants.DPC_SONY_HLG_STILL_IMAGE]?.let {
            append(" hlg(en=${it.isEnabled},cur=${it.currentValue})")
        }
        byCode[PtpConstants.DPC_SONY_LOG_SHOOTING_SUB]?.let {
            append(" log(en=${it.isEnabled},cur=${it.currentValue})")
        }
        byCode[PtpConstants.DPC_SONY_LOG_SELECT_LUT]?.let {
            append(" lutSel(en=${it.isEnabled})")
        }
        byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK]?.let { append(" cl(en=${it.isEnabled})") }
    }

    private fun buildLockedBlocker(
        ppDesc: SonyExtPropDesc,
        byCode: Map<Int, SonyExtPropDesc>,
        rawContext: String,
    ): PictureProfileBlocker {
        detectHlgOrLogLock(byCode, rawContext)?.let { return it }
        return PictureProfileBlocker(
            code = PictureProfileBlockerCode.PROP_DISABLED_OR_LOCKED,
            title = "Picture Profile Is Locked",
            message = "Your camera isn't letting Picture Profile change right now.",
            fixHint = "Exit Playback or camera menus, wait for saving to finish, and make sure Log Shooting and HLG Still Image are Off.",
            rawDetail = "$rawContext lock(gs=${ppDesc.getSet},en=${ppDesc.isEnabled})",
        )
    }

    private fun buildUnavailableSlotBlocker(
        ppDesc: SonyExtPropDesc,
        targetSlot: PictureProfileSlot,
        rawContext: String,
        supportedSlots: List<PictureProfileSlot>,
    ): PictureProfileBlocker {
        val enumSummary = formatEnumList(ppDesc)
        val selectableList = supportedSlots
            .filter { it != PictureProfileSlot.OFF }
            .joinToString(", ") { it.code }
            .ifBlank { enumSummary }
        return if (targetSlot.sdkCode == null) {
            PictureProfileBlocker(
                code = PictureProfileBlockerCode.PPLUT_CODE_UNVERIFIED,
                title = "${targetSlot.code} Isn't Available",
                message = "Your camera didn't list ${targetSlot.code} in this shooting mode.",
                fixHint = "Switch to Movie or S&Q mode and register a User LUT first.",
                rawDetail = "$rawContext enums=[$enumSummary]",
                supportedSlots = supportedSlots,
            )
        } else {
            PictureProfileBlocker(
                code = PictureProfileBlockerCode.SLOT_NOT_AVAILABLE,
                title = "${targetSlot.code} Isn't Available",
                message = "Your camera doesn't offer ${targetSlot.code} right now.",
                fixHint = buildString {
                    if (targetSlot.isLogPreset) {
                        append("Cameras like the ILCE-6700 use Log Shooting instead of PP7–PP9. ")
                    }
                    append("Pick one of: $selectableList.")
                },
                rawDetail = "$rawContext enums=[$enumSummary]",
                supportedSlots = supportedSlots,
            )
        }
    }

    fun applyPreset(
        transport: SonyRemoteTransport,
        preset: PictureProfilePreset,
        capturePrevious: Boolean = true,
    ): ApplyPictureProfileResult {
        return try {
            transport.openSdioSession()
            applyPresetInOpenSession(transport, preset, capturePrevious)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    /**
     * Turns off `HLG Still Image` (`0xD15D = 1`) when writable, then applies [preset] in the same session.
     */
    fun disableHlgStillAndApply(
        transport: SonyRemoteTransport,
        preset: PictureProfilePreset,
        capturePrevious: Boolean = true,
    ): ApplyPictureProfileResult {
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
                    val readiness = inspectReadiness(props)
                    val blocker = PictureProfileBlocker(
                        code = PictureProfileBlockerCode.HLG_STILL_ACTIVE,
                        title = "Failed to Turn Off HLG Still Image",
                        message = "Camera returned PTP 0x%04X (%s) when turning off HLG Still Image.".format(
                            resp and 0xFFFF,
                            describePtpResponse(resp),
                        ),
                        fixHint = "On the camera: Menu → Shooting → Image Quality/Rec → HLG Still Image → Off.",
                        rawDetail = "0xD15D resp=0x%04X".format(resp and 0xFFFF),
                        canDisableHlgStill = false,
                    )
                    return ApplyPictureProfileResult(
                        updatedCount = 0,
                        unchangedCount = 0,
                        failedDetails = listOf(blocker.title),
                        summary = blocker.toSummary(),
                        blocker = blocker,
                        readiness = readiness,
                    )
                }
                Thread.sleep(HLG_SETTLE_MS)
            }
            applyPresetInOpenSession(transport, preset, capturePrevious)
        } finally {
            transport.closeSessionQuietly()
        }
    }

    private fun applyPresetInOpenSession(
        transport: SonyRemoteTransport,
        preset: PictureProfilePreset,
        capturePrevious: Boolean,
    ): ApplyPictureProfileResult {
        val clean = preset.clamped()
        var props = transport.fetchAllExtProps()
        val readiness = inspectReadiness(props)

        val blocker = evaluateAvailability(props, clean.slot)
        if (blocker != null) {
            return ApplyPictureProfileResult(
                updatedCount = 0,
                unchangedCount = 0,
                failedDetails = listOf(blocker.title),
                summary = blocker.toSummary(),
                blocker = blocker,
                readiness = readiness,
            )
        }

        val ppDesc = props.first { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }
        val targetCode = resolveTargetWireCode(ppDesc, clean.slot)
            ?: error("Target slot ${clean.slot.code} could not be resolved.")
        val previousSnapshot = if (capturePrevious) captureSnapshot(props) else null

        val counters = ApplyCounters()
        val infoNotes = buildInfoNotes(clean).toMutableList()

        if (ppDesc.currentValue == targetCode) {
            counters.unchanged++
        } else {
            val resp = transport.setExtPropValue(ppDesc.propCode, ppDesc.dataType, targetCode)
            if (resp != PtpConstants.RESP_OK) {
                val rejectBlocker = buildWriteRejectedBlocker(resp, clean.slot, props)
                return ApplyPictureProfileResult(
                    updatedCount = counters.updated,
                    unchangedCount = counters.unchanged,
                    failedDetails = listOf(rejectBlocker.title),
                    summary = rejectBlocker.toSummary(),
                    previousCameraProfile = previousSnapshot,
                    blocker = rejectBlocker,
                    readiness = readiness,
                )
            }
            counters.updated++
            Thread.sleep(SLOT_SETTLE_MS)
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
                    unchangedCount = counters.unchanged,
                    failedDetails = listOf(mismatchBlocker.title),
                    summary = mismatchBlocker.toSummary(),
                    previousCameraProfile = previousSnapshot,
                    blocker = mismatchBlocker,
                    readiness = inspectReadiness(props),
                )
            }
        }

        if (clean.slot.isLutSlot && clean.userLutIndex != null) {
            writeSubParam(
                transport = transport,
                label = "User LUT",
                desc = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PP_USER_LUT },
                target = clean.userLutIndex!!.toLong(),
                counters = counters,
                infoNotes = infoNotes,
                sleepMs = PARAM_STEP_MS,
            )
        } else if (clean.customizeParameters && clean.slot != PictureProfileSlot.OFF) {
            props = applyRecipeParameters(
                transport = transport,
                initialProps = props,
                params = clean.parameters,
                counters = counters,
                infoNotes = infoNotes,
            )
        }

        if (clean.wbMode != WhiteBalanceMode.KEEP_CAMERA) {
            SonyWhiteBalanceApplier.applyWhiteBalance(
                transport = transport,
                initialWbProps = SonyWhiteBalanceApplier.resolveProps(props),
                wbMode = clean.wbMode,
                kelvin = clean.whiteBalanceKelvin,
                abShift = clean.wbShiftAmberBlue,
                gmShift = clean.wbShiftGreenMagenta,
                writeIfNeeded = { label, desc, target ->
                    writeWbIfNeeded(transport, label, desc, target, counters)
                },
            )
        }

        val summary = buildString {
            append("Applied '${clean.name}' (${clean.slot.code})")
            if (counters.failed.isNotEmpty()) {
                append(" • ${counters.failed.size} skipped")
            }
        }
        return ApplyPictureProfileResult(
            updatedCount = counters.updated,
            unchangedCount = counters.unchanged,
            failedDetails = counters.failed,
            summary = summary,
            previousCameraProfile = previousSnapshot,
            infoNotes = infoNotes.distinct(),
            readiness = inspectReadiness(props),
        )
    }

    private class ApplyCounters(
        var updated: Int = 0,
        var unchanged: Int = 0,
        val failed: MutableList<String> = mutableListOf(),
    )

    private fun writeWbIfNeeded(
        transport: SonyRemoteTransport,
        label: String,
        desc: SonyExtPropDesc?,
        target: Long,
        counters: ApplyCounters,
    ) {
        if (desc == null) {
            counters.failed.add("$label (missing code)")
            return
        }
        if (desc.currentValue == target) {
            counters.unchanged++
            return
        }
        val code = transport.setExtPropValue(desc.propCode, desc.dataType, target)
        if (code == PtpConstants.RESP_OK) {
            counters.updated++
        } else {
            counters.failed.add("$label (0x%04X -> 0x%04X ${describePtpResponse(code)})".format(desc.propCode, code))
        }
    }

    private fun writeSubParam(
        transport: SonyRemoteTransport,
        label: String,
        desc: SonyExtPropDesc?,
        target: Long,
        counters: ApplyCounters,
        infoNotes: MutableList<String>,
        sleepMs: Long = 0L,
    ): Boolean {
        if (desc == null) {
            counters.failed.add("$label (missing)")
            return false
        }
        if (!desc.isWritable) {
            if (desc.currentValue == target) {
                counters.unchanged++
            } else {
                infoNotes.add("$label locked by camera.")
            }
            return false
        }
        if (desc.enumValues.isNotEmpty() && target !in desc.enumValues) {
            counters.failed.add("$label (unsupported value)")
            return false
        }
        if (desc.currentValue == target) {
            counters.unchanged++
            return false
        }
        val code = transport.setExtPropValue(desc.propCode, desc.dataType, target)
        if (code == PtpConstants.RESP_OK) {
            counters.updated++
            if (sleepMs > 0L) Thread.sleep(sleepMs)
            return true
        }
        counters.failed.add("$label (0x%04X -> 0x%04X ${describePtpResponse(code)})".format(desc.propCode, code))
        return false
    }

    private fun applyRecipeParameters(
        transport: SonyRemoteTransport,
        initialProps: List<SonyExtPropDesc>,
        params: PictureProfileParameters,
        counters: ApplyCounters,
        infoNotes: MutableList<String>,
    ): List<SonyExtPropDesc> {
        var props = initialProps
        var byCode = props.associateBy { it.propCode }

        // 1. Write Gamma first because it controls HLG Color Mode enums and Black Gamma lockouts.
        val gammaWritten = writeSubParam(
            transport = transport,
            label = "Gamma",
            desc = byCode[PtpConstants.DPC_SONY_PP_GAMMA],
            target = params.gamma.sdkCode.toLong(),
            counters = counters,
            infoNotes = infoNotes,
        )
        if (gammaWritten) {
            Thread.sleep(GAMMA_SETTLE_MS)
            props = transport.fetchAllExtProps()
            byCode = props.associateBy { it.propCode }
        }

        // 2. Write mode selectors next and settle before dependent fields.
        val modeSelectors = listOf(
            Triple("Color Mode", PtpConstants.DPC_SONY_PP_COLOR_MODE, params.colorMode.sdkCode.toLong()),
            Triple("Knee Mode", PtpConstants.DPC_SONY_PP_KNEE_MODE, params.kneeMode.sdkCode.toLong()),
            Triple("Detail Adjust Mode", PtpConstants.DPC_SONY_PP_DETAIL_ADJUST_MODE, params.detailAdjustMode.sdkCode.toLong()),
            Triple("Black Gamma Range", PtpConstants.DPC_SONY_PP_BLACK_GAMMA_RANGE, params.blackGammaRange.sdkCode.toLong()),
        )
        var anyModeWritten = false
        for ((label, propCode, target) in modeSelectors) {
            if (writeSubParam(transport, label, byCode[propCode], target, counters, infoNotes)) {
                anyModeWritten = true
            }
        }
        if (anyModeWritten) {
            Thread.sleep(MODE_SETTLE_MS)
            props = transport.fetchAllExtProps()
            byCode = props.associateBy { it.propCode }
        }

        // 3. Write remaining numeric and detail sub-parameters.
        val remaining = listOf(
            Triple("Black Level", PtpConstants.DPC_SONY_PP_BLACK_LEVEL, params.blackLevel.toLong()),
            Triple("Black Gamma Level", PtpConstants.DPC_SONY_PP_BLACK_GAMMA_LEVEL, params.blackGammaLevel.toLong()),
            Triple("Knee Auto Max", PtpConstants.DPC_SONY_PP_KNEE_AUTO_MAX_POINT, params.kneeAutoMaxPoint.toLong()),
            Triple("Knee Auto Sens", PtpConstants.DPC_SONY_PP_KNEE_AUTO_SENSITIVITY, params.kneeAutoSensitivity.sdkCode.toLong()),
            Triple("Knee Manual Point", PtpConstants.DPC_SONY_PP_KNEE_MANUAL_POINT, params.kneeManualPoint.toLong()),
            Triple("Knee Manual Slope", PtpConstants.DPC_SONY_PP_KNEE_MANUAL_SLOPE, params.kneeManualSlope.toLong()),
            Triple("Saturation", PtpConstants.DPC_SONY_PP_SATURATION, params.saturation.toLong()),
            Triple("Color Phase", PtpConstants.DPC_SONY_PP_COLOR_PHASE, params.colorPhase.toLong()),
            Triple("Color Depth R", PtpConstants.DPC_SONY_PP_COLOR_DEPTH_RED, params.colorDepthRed.toLong()),
            Triple("Color Depth G", PtpConstants.DPC_SONY_PP_COLOR_DEPTH_GREEN, params.colorDepthGreen.toLong()),
            Triple("Color Depth B", PtpConstants.DPC_SONY_PP_COLOR_DEPTH_BLUE, params.colorDepthBlue.toLong()),
            Triple("Color Depth C", PtpConstants.DPC_SONY_PP_COLOR_DEPTH_CYAN, params.colorDepthCyan.toLong()),
            Triple("Color Depth M", PtpConstants.DPC_SONY_PP_COLOR_DEPTH_MAGENTA, params.colorDepthMagenta.toLong()),
            Triple("Color Depth Y", PtpConstants.DPC_SONY_PP_COLOR_DEPTH_YELLOW, params.colorDepthYellow.toLong()),
            Triple("Detail Level", PtpConstants.DPC_SONY_PP_DETAIL_LEVEL, params.detailLevel.toLong()),
            Triple("Detail V/H Balance", PtpConstants.DPC_SONY_PP_DETAIL_VH_BALANCE, params.detailVhBalance.toLong()),
            Triple("Detail B/W Balance", PtpConstants.DPC_SONY_PP_DETAIL_BW_BALANCE, params.detailBwBalance.sdkCode.toLong()),
            Triple("Detail Limit", PtpConstants.DPC_SONY_PP_DETAIL_LIMIT, params.detailLimit.toLong()),
            Triple("Detail Crispening", PtpConstants.DPC_SONY_PP_DETAIL_CRISPENING, params.detailCrispening.toLong()),
            Triple("Detail Hi-Light", PtpConstants.DPC_SONY_PP_DETAIL_HI_LIGHT, params.detailHiLight.toLong()),
        )
        for ((label, propCode, target) in remaining) {
            writeSubParam(transport, label, byCode[propCode], target, counters, infoNotes, sleepMs = PARAM_STEP_MS)
        }
        return props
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
        val byCode = props.associateBy { it.propCode }
        val rawPp = byCode[PtpConstants.DPC_SONY_PICTURE_PROFILE]?.currentValue ?: return null
        val slot = PictureProfileSlot.fromConfirmedCode(rawPp) ?: return null
        val wbSnap = SonyWhiteBalanceApplier.captureSnapshot(SonyWhiteBalanceApplier.resolveProps(props))

        val gammaDesc = byCode[PtpConstants.DPC_SONY_PP_GAMMA]
        val hasLiveParams = slot != PictureProfileSlot.OFF &&
            !slot.isLutSlot &&
            gammaDesc != null &&
            gammaDesc.isEnabled != PtpConstants.PROP_ENABLE_FALSE
        val parameters = if (hasLiveParams) {
            readParameters(byCode, PictureProfileParameters.defaultsForSlot(slot))
        } else {
            PictureProfileParameters.defaultsForSlot(slot)
        }

        val lutDesc = byCode[PtpConstants.DPC_SONY_PP_USER_LUT]
        val userLutIndex = if (slot.isLutSlot && lutDesc?.isEnabled == PtpConstants.PROP_ENABLE_TRUE) {
            lutDesc.currentValue?.toInt()?.takeIf {
                it in PictureProfilePreset.MIN_USER_LUT_INDEX..PictureProfilePreset.MAX_USER_LUT_INDEX
            }
        } else {
            null
        }

        return PictureProfilePreset(
            name = "Previous Camera PP (${slot.code})",
            slot = slot,
            customizeParameters = hasLiveParams,
            parameters = parameters,
            userLutIndex = userLutIndex,
            wbMode = wbSnap.mode,
            whiteBalanceKelvin = wbSnap.kelvin,
            wbShiftAmberBlue = wbSnap.abShift,
            wbShiftGreenMagenta = wbSnap.gmShift,
        ).clamped()
    }

    private fun readParameters(
        byCode: Map<Int, SonyExtPropDesc>,
        fallback: PictureProfileParameters,
    ): PictureProfileParameters {
        fun intVal(code: Int, default: Int): Int = byCode[code]?.currentValue?.toInt() ?: default
        return PictureProfileParameters(
            blackLevel = intVal(PtpConstants.DPC_SONY_PP_BLACK_LEVEL, fallback.blackLevel),
            gamma = PictureProfileGamma.fromCode(byCode[PtpConstants.DPC_SONY_PP_GAMMA]?.currentValue) ?: fallback.gamma,
            blackGammaRange = PictureProfileBlackGammaRange.fromCode(
                byCode[PtpConstants.DPC_SONY_PP_BLACK_GAMMA_RANGE]?.currentValue,
            ) ?: fallback.blackGammaRange,
            blackGammaLevel = intVal(PtpConstants.DPC_SONY_PP_BLACK_GAMMA_LEVEL, fallback.blackGammaLevel),
            kneeMode = PictureProfileKneeMode.fromCode(byCode[PtpConstants.DPC_SONY_PP_KNEE_MODE]?.currentValue)
                ?: fallback.kneeMode,
            kneeAutoMaxPoint = intVal(PtpConstants.DPC_SONY_PP_KNEE_AUTO_MAX_POINT, fallback.kneeAutoMaxPoint),
            kneeAutoSensitivity = PictureProfileKneeSensitivity.fromCode(
                byCode[PtpConstants.DPC_SONY_PP_KNEE_AUTO_SENSITIVITY]?.currentValue,
            ) ?: fallback.kneeAutoSensitivity,
            kneeManualPoint = intVal(PtpConstants.DPC_SONY_PP_KNEE_MANUAL_POINT, fallback.kneeManualPoint),
            kneeManualSlope = intVal(PtpConstants.DPC_SONY_PP_KNEE_MANUAL_SLOPE, fallback.kneeManualSlope),
            colorMode = PictureProfileColorMode.fromCode(byCode[PtpConstants.DPC_SONY_PP_COLOR_MODE]?.currentValue)
                ?: fallback.colorMode,
            saturation = intVal(PtpConstants.DPC_SONY_PP_SATURATION, fallback.saturation),
            colorPhase = intVal(PtpConstants.DPC_SONY_PP_COLOR_PHASE, fallback.colorPhase),
            colorDepthRed = intVal(PtpConstants.DPC_SONY_PP_COLOR_DEPTH_RED, fallback.colorDepthRed),
            colorDepthGreen = intVal(PtpConstants.DPC_SONY_PP_COLOR_DEPTH_GREEN, fallback.colorDepthGreen),
            colorDepthBlue = intVal(PtpConstants.DPC_SONY_PP_COLOR_DEPTH_BLUE, fallback.colorDepthBlue),
            colorDepthCyan = intVal(PtpConstants.DPC_SONY_PP_COLOR_DEPTH_CYAN, fallback.colorDepthCyan),
            colorDepthMagenta = intVal(PtpConstants.DPC_SONY_PP_COLOR_DEPTH_MAGENTA, fallback.colorDepthMagenta),
            colorDepthYellow = intVal(PtpConstants.DPC_SONY_PP_COLOR_DEPTH_YELLOW, fallback.colorDepthYellow),
            detailLevel = intVal(PtpConstants.DPC_SONY_PP_DETAIL_LEVEL, fallback.detailLevel),
            detailAdjustMode = PictureProfileDetailMode.fromCode(
                byCode[PtpConstants.DPC_SONY_PP_DETAIL_ADJUST_MODE]?.currentValue,
            ) ?: fallback.detailAdjustMode,
            detailVhBalance = intVal(PtpConstants.DPC_SONY_PP_DETAIL_VH_BALANCE, fallback.detailVhBalance),
            detailBwBalance = PictureProfileDetailBwBalance.fromCode(
                byCode[PtpConstants.DPC_SONY_PP_DETAIL_BW_BALANCE]?.currentValue,
            ) ?: fallback.detailBwBalance,
            detailLimit = intVal(PtpConstants.DPC_SONY_PP_DETAIL_LIMIT, fallback.detailLimit),
            detailCrispening = intVal(PtpConstants.DPC_SONY_PP_DETAIL_CRISPENING, fallback.detailCrispening),
            detailHiLight = intVal(PtpConstants.DPC_SONY_PP_DETAIL_HI_LIGHT, fallback.detailHiLight),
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

    private fun buildInfoNotes(preset: PictureProfilePreset): List<String> = buildList {
        val slot = preset.slot
        if (slot != PictureProfileSlot.OFF) {
            add("Creative Look is fixed to [-] and D-Range Optimizer / Auto HDR are Off while Picture Profile is active.")
        }
        if (slot.requiresMovieOrSnq) {
            add("PPLUT1–4 may cap HDMI output at 1080p unless Rec. Media dur HDMI Output is Off (HDMI Only).")
        }
        if (slot.isLogPreset || (preset.customizeParameters && preset.parameters.gamma.isLog)) {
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
