package com.sonycompanion.core.ptp

enum class SonyShutterOutcome {
    CAPTURED,
    AF_NOT_LOCKED,
    REJECTED,
}

data class SonyShutterResult(
    val responseCode: Int,
    val outcome: SonyShutterOutcome,
    val focusLocked: Boolean? = null,
) {
    val isOk: Boolean get() = responseCode == PtpConstants.RESP_OK
}

data class SonyHalfPressResult(
    val responseCode: Int,
    val isHeld: Boolean,
    val focusLocked: Boolean? = null,
)

internal data class ShutterTiming(
    val afMaxWaitMs: Long,
    val afInitialSettleMs: Long,
    val afPollIntervalMs: Long,
    val shutterPulseMs: Long,
    val afPostCheckDelayMs: Long,
    val mfS1SettleMs: Long = 40L,
)

internal object SonyShutterControl {

    /**
     * Polls `0xD213` (`DPC_SONY_FOCUS_INDICATION`) while S1 is held down until focus locks (`2`/`5`/`6`),
     * explicitly fails (`3`/`7`), or [maxWaitMs] elapses.
     *
     * Returns `true` on lock, `false` on failure/timeout, or `null` if the camera omits `0xD213`.
     */
    fun awaitFocusIndication(
        fetchProps: () -> Map<Int, SonyExtPropDesc>?,
        onFocusIndication: (SonyExtPropDesc) -> Unit,
        maxWaitMs: Long,
        initialSettleMs: Long,
        pollIntervalMs: Long,
    ): Boolean? {
        val deadlineNs = System.nanoTime() + maxWaitMs.coerceAtLeast(1L) * 1_000_000L
        var sawIndicationProp = false
        sleepIfPositive(initialSettleMs)
        while (true) {
            val updated = fetchProps()
            val ind = updated?.get(PtpConstants.DPC_SONY_FOCUS_INDICATION)
            if (ind != null) {
                sawIndicationProp = true
                onFocusIndication(ind)
                val cur = ind.currentValue
                if (SonyRemotePropCodec.isFocusLocked(cur)) return true
                if (SonyRemotePropCodec.isFocusFailed(cur)) return false
            } else if (updated != null && !sawIndicationProp) {
                return null
            }
            if (System.nanoTime() >= deadlineNs) {
                return if (sawIndicationProp) false else null
            }
            sleepIfPositive(pollIntervalMs)
        }
    }

    fun executeShutter(
        preProps: Map<Int, SonyExtPropDesc>,
        wasHalfPressHeld: Boolean,
        existingHalfPressFocusLocked: Boolean?,
        halfPressFallbackMs: Long,
        timing: ShutterTiming,
        preCaptureEventSeq: Long,
        readCaptureEventSeq: () -> Long,
        sendControlB: (Int, Int) -> Int,
        markHalfPressHeld: () -> Unit,
        releaseHalfPress: () -> Int,
        fetchProps: () -> Map<Int, SonyExtPropDesc>?,
        onFocusIndication: (SonyExtPropDesc) -> Unit,
        refreshProps: () -> Map<Int, SonyExtPropDesc>?,
    ): SonyShutterResult {
        var focusLocked: Boolean? = null
        var s2Rc = PtpConstants.RESP_OK
        try {
            if (wasHalfPressHeld) {
                focusLocked = existingHalfPressFocusLocked
            } else {
                val downRc = sendControlB(PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
                if (downRc != PtpConstants.RESP_OK) {
                    return SonyShutterResult(downRc, SonyShutterOutcome.REJECTED, null)
                }
                markHalfPressHeld()
                focusLocked = when {
                    SonyRemotePropCodec.isManualFocus(preProps) -> {
                        sleepIfPositive(timing.shutterPulseMs.coerceAtMost(timing.mfS1SettleMs))
                        null
                    }
                    preProps.containsKey(PtpConstants.DPC_SONY_FOCUS_INDICATION) -> awaitFocusIndication(
                        fetchProps = fetchProps,
                        onFocusIndication = onFocusIndication,
                        maxWaitMs = timing.afMaxWaitMs,
                        initialSettleMs = timing.afInitialSettleMs,
                        pollIntervalMs = timing.afPollIntervalMs,
                    )
                    else -> {
                        sleepIfPositive(halfPressFallbackMs.coerceIn(40L, 500L))
                        null
                    }
                }
            }
            s2Rc = sendControlB(PtpConstants.CTRL_SONY_S2_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
            try {
                sleepIfPositive(timing.shutterPulseMs)
            } finally {
                runCatching { sendControlB(PtpConstants.CTRL_SONY_S2_SHUTTER, PtpConstants.CTRL_BUTTON_UP) }
            }
            sleepIfPositive(timing.shutterPulseMs / 2L)
        } finally {
            releaseHalfPress()
        }

        if (s2Rc != PtpConstants.RESP_OK) {
            refreshProps()
            return SonyShutterResult(s2Rc, SonyShutterOutcome.REJECTED, focusLocked)
        }
        val settleMs = if (focusLocked == false) timing.afPostCheckDelayMs else (timing.shutterPulseMs * 3L / 4L)
        sleepIfPositive(settleMs)
        val postProps = refreshProps()
        val outcome = if (focusLocked == false &&
            !hasCaptureEvidence(preProps, postProps, preCaptureEventSeq, readCaptureEventSeq())
        ) {
            SonyShutterOutcome.AF_NOT_LOCKED
        } else {
            SonyShutterOutcome.CAPTURED
        }
        return SonyShutterResult(s2Rc, outcome, focusLocked)
    }

    /**
     * Checks camera-agnostic post-shot signals (async capture events, remaining-shots delta,
     * buffered-object delta, or active exposure busy flags) to detect whether a Release-Priority
     * camera still fired a shot even though AF did not report locked.
     */
    fun hasCaptureEvidence(
        preProps: Map<Int, SonyExtPropDesc>,
        postProps: Map<Int, SonyExtPropDesc>?,
        preCaptureEventSeq: Long,
        postCaptureEventSeq: Long,
    ): Boolean {
        if (postCaptureEventSeq > preCaptureEventSeq) return true
        if (postProps == null) return true
        val preRem = preProps[PtpConstants.DPC_SONY_REMAINING_SHOTS]?.currentValue
        val postRem = postProps[PtpConstants.DPC_SONY_REMAINING_SHOTS]?.currentValue
        if (preRem != null && postRem != null && postRem < preRem) return true
        val preMem = preProps[PtpConstants.DPC_SONY_OBJECT_IN_MEMORY]?.currentValue
        val postMem = postProps[PtpConstants.DPC_SONY_OBJECT_IN_MEMORY]?.currentValue
        if (preMem != null && postMem != null && postMem > preMem) return true
        if (postProps[PtpConstants.DPC_SONY_CAPTURE_BUSY]?.currentValue == 2L) return true
        val preShutterEn = preProps[PtpConstants.DPC_SONY_SHUTTER_SPEED]?.isEnabled
        val postShutterEn = postProps[PtpConstants.DPC_SONY_SHUTTER_SPEED]?.isEnabled
        return preShutterEn == PtpConstants.PROP_ENABLE_TRUE &&
            postShutterEn == PtpConstants.PROP_ENABLE_DISPLAY_ONLY
    }

    private fun sleepIfPositive(ms: Long) {
        if (ms > 0L) Thread.sleep(ms)
    }

    fun executeTouchFocus(
        endpoint: PtpEndpoint,
        normalizedX: Float,
        normalizedY: Float,
        pulseFocus: () -> Int,
        postDelayMs: Long,
        refreshProps: () -> Map<Int, SonyExtPropDesc>?,
    ): Int {
        val payload = SonyRemotePropCodec.packTouchCoordinates(normalizedX, normalizedY)
        // 1. Prefer Sony RemoteTouchOperation (0xD2E4) over ControlDeviceB (0x9207) on modern Alpha bodies.
        var rc = endpoint.sendCommandWithData(
            PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B,
            intArrayOf(PtpConstants.CTRL_SONY_REMOTE_TOUCH),
            payload,
        )
        // 2. Fall back to AFAreaPosition (0xD2DC) if RemoteTouchOperation is unsupported/disabled.
        if (rc != PtpConstants.RESP_OK) {
            rc = endpoint.sendCommandWithData(
                PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B,
                intArrayOf(PtpConstants.CTRL_SONY_TOUCH_FOCUS),
                payload,
            )
            if (rc != PtpConstants.RESP_OK) {
                rc = endpoint.sendCommandWithData(
                    PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A,
                    intArrayOf(PtpConstants.DPC_SONY_TOUCH_FOCUS),
                    payload,
                )
            }
        }
        if (rc == PtpConstants.RESP_OK) {
            pulseFocus()
        }
        sleepIfPositive(postDelayMs)
        refreshProps()
        return rc
    }
}
