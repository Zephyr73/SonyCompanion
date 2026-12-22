package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfileSlot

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

/**
 * Result of attempting to disable HLG Still Image or Picture Profile inside an open session.
 */
internal sealed interface GuardUnlockResult {
    data class Ready(val props: List<SonyExtPropDesc>) : GuardUnlockResult
    data class Blocked(val blocker: PictureProfileBlocker, val props: List<SonyExtPropDesc>) : GuardUnlockResult
}

/**
 * Shared acyclic readiness evaluator and blocker resolver used by both
 * [SonyCreativeLookApplier] and [SonyPictureProfileApplier], eliminating circular coupling.
 */
object SonyCameraColorGuard {

    private const val SETTLE_POLL_INTERVAL_MS = 100L
    private const val MAX_SETTLE_POLLS = 6
    private const val HLG_OFF_SETTLE_MS = 120L

    /**
     * Queries the connected camera's live Picture Profile & Creative Look readiness snapshot.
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
        val globalBlocker = evaluatePictureProfileGlobalAvailability(props)
        val lookBlocker = evaluateCreativeLookAvailability(props)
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
     * Turns off HLG Still Image (`0xD15D = 1`) if currently active and writable, then re-inspects
     * readiness in the same PTP session. Keeps raw PTP opcodes out of UI controllers.
     */
    fun disableHlgStillAndInspectReadiness(
        transport: SonyRemoteTransport,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): PictureProfileCameraReadiness {
        return try {
            transport.openSdioSession()
            val props = transport.fetchAllExtProps()
            val hlg = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_HLG_STILL_IMAGE }
            if (hlg != null && hlg.isWritable && hlg.currentValue == PtpConstants.HLG_STILL_ON) {
                transport.setExtPropValue(hlg.propCode, hlg.dataType, PtpConstants.HLG_STILL_OFF)
                settleDelay(HLG_OFF_SETTLE_MS)
            }
            inspectReadiness(transport.fetchAllExtProps())
        } finally {
            transport.closeSessionQuietly()
        }
    }

    internal fun disablePictureProfileInOpenSession(
        transport: SonyRemoteTransport,
        initialProps: List<SonyExtPropDesc>,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): GuardUnlockResult {
        val ppDesc = initialProps.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }
        if (ppDesc != null && ppDesc.isWritable && (ppDesc.currentValue ?: 0L) != 0L) {
            val resp = transport.setExtPropValue(ppDesc.propCode, ppDesc.dataType, 0L)
            if (resp != PtpConstants.RESP_OK) {
                return GuardUnlockResult.Blocked(
                    blocker = PictureProfileBlocker(
                        code = PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE,
                        title = "Couldn't Turn Off Picture Profile",
                        message = "Turn Picture Profile Off on your camera, then retry.",
                        fixHint = "On your camera: Menu → Shooting → Color/Tone → Picture Profile → Off.",
                        rawDetail = "0xD23F resp=0x%04X".format(resp and 0xFFFF),
                        canDisablePictureProfile = false,
                    ),
                    props = initialProps,
                )
            }
            var refreshed = initialProps
            var polls = 0
            while (polls < MAX_SETTLE_POLLS) {
                polls++
                settleDelay(SETTLE_POLL_INTERVAL_MS)
                refreshed = transport.fetchAllExtProps()
                val ppNow = refreshed.firstOrNull { it.propCode == PtpConstants.DPC_SONY_PICTURE_PROFILE }?.currentValue
                val lookNow = findCreativeLookProp(refreshed)
                if (ppNow == 0L && (lookNow == null || lookNow.isWritable)) {
                    return GuardUnlockResult.Ready(refreshed)
                }
            }
            return GuardUnlockResult.Ready(refreshed)
        }
        return GuardUnlockResult.Ready(initialProps)
    }

    internal fun disableHlgStillInOpenSession(
        transport: SonyRemoteTransport,
        initialProps: List<SonyExtPropDesc>,
        failureTitle: String,
        failureMessage: (Int) -> String,
        settleDelay: (Long) -> Unit = Thread::sleep,
    ): GuardUnlockResult {
        val hlgDesc = initialProps.firstOrNull { it.propCode == PtpConstants.DPC_SONY_HLG_STILL_IMAGE }
        if (hlgDesc != null && hlgDesc.isWritable && hlgDesc.currentValue == PtpConstants.HLG_STILL_ON) {
            val resp = transport.setExtPropValue(
                hlgDesc.propCode,
                hlgDesc.dataType,
                PtpConstants.HLG_STILL_OFF,
            )
            if (resp != PtpConstants.RESP_OK) {
                return GuardUnlockResult.Blocked(
                    blocker = PictureProfileBlocker(
                        code = PictureProfileBlockerCode.HLG_STILL_ACTIVE,
                        title = failureTitle,
                        message = failureMessage(resp),
                        fixHint = "On your camera: Menu → Shooting → Image Quality/Rec → HLG Still Image → Off.",
                        rawDetail = "0xD15D resp=0x%04X".format(resp and 0xFFFF),
                        canDisableHlgStill = false,
                    ),
                    props = initialProps,
                )
            }
            var refreshed = initialProps
            var polls = 0
            while (polls < MAX_SETTLE_POLLS) {
                polls++
                settleDelay(SETTLE_POLL_INTERVAL_MS)
                refreshed = transport.fetchAllExtProps()
                val hlgNow = refreshed.firstOrNull { it.propCode == PtpConstants.DPC_SONY_HLG_STILL_IMAGE }?.currentValue
                if (hlgNow != PtpConstants.HLG_STILL_ON) {
                    return GuardUnlockResult.Ready(refreshed)
                }
            }
            return GuardUnlockResult.Ready(refreshed)
        }
        return GuardUnlockResult.Ready(initialProps)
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

    internal fun evaluatePictureProfileGlobalAvailability(
        props: List<SonyExtPropDesc>,
    ): PictureProfileBlocker? {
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
            !ppDesc.isWritable -> {
                detectHlgOrLogLock(byCode, rawContext) ?: PictureProfileBlocker(
                    code = PictureProfileBlockerCode.PROP_DISABLED_OR_LOCKED,
                    title = "Picture Profile Is Locked",
                    message = "Your camera isn't letting Picture Profile change right now.",
                    fixHint = "Exit Playback or camera menus, wait for saving to finish, and make sure Log Shooting and HLG Still Image are Off.",
                    rawDetail = "$rawContext lock(gs=${ppDesc.getSet},en=${ppDesc.isEnabled})",
                )
            }
            else -> null
        }
    }

    internal fun findCreativeLookProp(props: List<SonyExtPropDesc>): SonyExtPropDesc? {
        val byCode = props.associateBy { it.propCode }
        val coreLooks = listOf(1L, 2L, 3L, 4L, 6L) // ST, PT, NT, VV, FL
        return byCode[PtpConstants.DPC_SONY_CREATIVE_LOOK]
            ?: props.firstOrNull {
                it.dataType == SonyExtPropParser.DTC_UINT16 &&
                    it.enumValues.containsAll(coreLooks) &&
                    it.enumValues.any { v -> v == 0x0101L }
            }
            ?: byCode[PtpConstants.DPC_SONY_CREATIVE_STYLE]
    }

    internal fun evaluateCreativeLookAvailability(
        props: List<SonyExtPropDesc>,
        targetLookCode: Long? = null,
    ): PictureProfileBlocker? {
        evaluateSharedCameraBlockers(props)?.let { return it }
        val byCode = props.associateBy { it.propCode }
        val lookProp = findCreativeLookProp(props)
        val rawContext = buildRawContext(props.size, byCode)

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
            detectHlgOrLogLock(byCode, rawContext)?.let { return it }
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
}
