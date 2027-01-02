package com.sonycompanion.core.ptp

import android.util.Log
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import com.sonycompanion.core.model.runCatchingCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class SonyRemoteStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    STREAMING,
    ERROR,
}

data class SonyRemoteCapabilities(
    val transportLabel: String,
    val manufacturer: String = "Sony",
    val cameraModel: String = "Sony Camera",
    val deviceVersion: String = "",
    val sdioProtocolVersion: Int = PtpConstants.SDIO_PROTOCOL_V3,
    val supportsLiveView: Boolean = true,
    val supportsExtProps: Boolean = true,
    val supportsControlA: Boolean = true,
    val supportsControlB: Boolean = true,
) {
    companion object {
        fun fromDeviceInfo(
            transportLabel: String,
            devInfo: PtpDeviceInfo?,
            sdioVersion: Int = PtpConstants.SDIO_PROTOCOL_V3,
        ): SonyRemoteCapabilities {
            val ops = devInfo?.operationsSupported.orEmpty()
            val hasOp = { op: Short -> (op.toInt() and 0xFFFF) in ops }
            return SonyRemoteCapabilities(
                transportLabel = transportLabel,
                manufacturer = devInfo?.manufacturer?.takeIf { it.isNotBlank() } ?: "Sony",
                cameraModel = devInfo?.model?.takeIf { it.isNotBlank() } ?: "Sony Camera",
                deviceVersion = devInfo?.deviceVersion.orEmpty(),
                sdioProtocolVersion = sdioVersion,
                supportsLiveView = ops.isEmpty() || hasOp(PtpConstants.OP_GET_OBJECT),
                supportsExtProps = ops.isEmpty() || hasOp(PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO),
                supportsControlA = ops.isEmpty() || hasOp(PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A),
                supportsControlB = ops.isEmpty() || hasOp(PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B),
            )
        }
    }
}

data class SonyRemoteState(
    val status: SonyRemoteStatus = SonyRemoteStatus.DISCONNECTED,
    val capabilities: SonyRemoteCapabilities? = null,
    val isLiveViewActive: Boolean = false,
    val fps: Float = 0f,
    val latencyMs: Long = 0L,
    val extProps: Map<Int, SonyExtPropDesc> = emptyMap(),
    val isHalfPressActive: Boolean = false,
    val halfPressFocusLocked: Boolean? = null,
    val statusMessage: String = "Disconnected",
    val lastError: String? = null,
)

/**
 * Unified single-threaded actor managing a Sony Remote Camera session over Wi-Fi PTP/IP or USB PTP.
 *
 * Serializes Live View frame polling (`0xFFFFC002`), extended property reads (`0x9209`),
 * and control commands (`0x9205` / `0x9207`) on one dedicated thread to prevent PTP transaction collisions.
 */
class SonyRemoteSession internal constructor(
    private val diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
    private val retryDelayMs: Long = ERROR_RETRY_DELAY_MS,
    private val transientBackoffMs: Long = TRANSIENT_BACKOFF_MS,
    private val transientNoticeDelayMs: Long = LIVE_VIEW_PAUSE_NOTICE_MS,
    private val streamPropSyncMs: Long = STREAM_PROP_SYNC_MS,
    private val afMaxWaitMs: Long = AF_MAX_WAIT_MS,
    private val afInitialSettleMs: Long = AF_INITIAL_SETTLE_MS,
    private val afPollIntervalMs: Long = AF_POLL_INTERVAL_MS,
    private val shutterPulseMs: Long = SHUTTER_PULSE_MS,
    private val afPostCheckDelayMs: Long = AF_POST_CHECK_DELAY_MS,
) {
    constructor(diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp) : this(
        diagnosticsSink = diagnosticsSink,
        retryDelayMs = ERROR_RETRY_DELAY_MS,
    )

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SonyRemoteActor").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val shutdownRequested = AtomicBoolean(false)

    private val _state = MutableStateFlow(SonyRemoteState())
    val state: StateFlow<SonyRemoteState> = _state.asStateFlow()

    private val _liveViewFrames = MutableStateFlow<SonyLiveViewFrame?>(null)
    val liveViewFrames: StateFlow<SonyLiveViewFrame?> = _liveViewFrames.asStateFlow()

    private var activeEndpoint: PtpEndpoint? = null
    private val liveViewRequested = AtomicBoolean(false)
    private val propSyncRequested = AtomicBoolean(false)
    private val halfPressHeld = AtomicBoolean(false)
    private val captureEventSeq = AtomicLong(0L)
    private val frameSeq = AtomicLong(0L)

    private class PendingOp<T>(
        val block: (PtpEndpoint?) -> T,
        val result: CompletableDeferred<T> = CompletableDeferred(),
    )

    private val pendingOps = ConcurrentLinkedQueue<PendingOp<*>>()

    init {
        scope.launch {
            runActorLoop()
        }
    }

    suspend fun connect(
        openEndpoint: () -> Pair<PtpEndpoint, SonyRemoteCapabilities>,
    ): Result<SonyRemoteCapabilities> = withContext(dispatcher) {
        runCatchingCancellable {
            halfPressHeld.set(false)
            closeCurrentEndpointLocked()
            _liveViewFrames.value = null
            _state.update {
                it.copy(
                    status = SonyRemoteStatus.CONNECTING,
                    isLiveViewActive = false,
                    fps = 0f,
                    latencyMs = 0L,
                    isHalfPressActive = false,
                    halfPressFocusLocked = null,
                    statusMessage = "Opening Sony Remote session…",
                    lastError = null,
                )
            }

            val (endpoint, caps) = openEndpoint()
            activeEndpoint = endpoint
            endpoint.setEventListener { eventCode ->
                if (eventCode == PtpConstants.EVENT_SONY_CAPTURE_COMPLETE ||
                    eventCode == PtpConstants.EVENT_SONY_OBJECT_ADDED
                ) {
                    captureEventSeq.incrementAndGet()
                }
                if (eventCode == PtpConstants.EVENT_SONY_PROPERTY_CHANGED ||
                    eventCode == PtpConstants.EVENT_PTP_DEVICE_PROP_CHANGED ||
                    eventCode == PtpConstants.EVENT_SONY_CAPTURE_COMPLETE ||
                    eventCode == PtpConstants.EVENT_SONY_OBJECT_ADDED
                ) {
                    propSyncRequested.set(true)
                    wakeup.trySend(Unit)
                }
            }

            val props = if (caps.supportsExtProps) {
                runCatching { fetchAllExtPropsLocked(endpoint) }.getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
            if (props.isNotEmpty()) {
                val summary = listOf(
                    PtpConstants.DPC_SONY_EXPOSURE_PROGRAM,
                    PtpConstants.DPC_SONY_EXPOSURE_MODE,
                    PtpConstants.DPC_F_NUMBER,
                    PtpConstants.DPC_SONY_F_NUMBER,
                    PtpConstants.DPC_SONY_SHUTTER_SPEED,
                    PtpConstants.DPC_SONY_ISO,
                    PtpConstants.DPC_SONY_EXPOSURE_COMP,
                    PtpConstants.DPC_SONY_FOCUS_MODE,
                    PtpConstants.DPC_SONY_FOCUS_AREA,
                    PtpConstants.DPC_SONY_RECORDING_STATE,
                    PtpConstants.DPC_WHITE_BALANCE,
                ).mapNotNull { code ->
                    props[code]?.let { d ->
                        "0x%04X(gs=%d,en=%d,cur=%s,n=%d,enums=%s)".format(
                            code,
                            d.getSet,
                            d.isEnabled,
                            d.currentValue,
                            d.enumCount,
                            d.enumValues.take(4),
                        )
                    }
                }.joinToString(" ")
                Log.i(TAG, "Connected 0x9209 key props: $summary")
            }

            _state.update {
                it.copy(
                    status = SonyRemoteStatus.CONNECTED,
                    capabilities = caps,
                    extProps = props,
                    statusMessage = "Connected to ${caps.cameraModel} (${caps.transportLabel})",
                    lastError = null,
                )
            }
            Log.i(TAG, "Connected ${caps.cameraModel} (${caps.transportLabel}), SDIO v${caps.sdioProtocolVersion}, props=${props.size}")
            diagnosticsSink.record(
                DiagChannel.LIVE,
                DiagSeverity.INFO,
                "Connect",
                "${caps.cameraModel} (${caps.transportLabel}), SDIO v${caps.sdioProtocolVersion}, props=${props.size}",
            )
            caps
        }.onFailure { err ->
            Log.w(TAG, "Remote connect failed: ${err.message}", err)
            closeCurrentEndpointLocked()
            diagnosticsSink.record(DiagChannel.LIVE, DiagSeverity.ERROR, "Connect", err.message ?: "Connection failed")
            _state.update {
                it.copy(
                    status = SonyRemoteStatus.ERROR,
                    capabilities = null,
                    isLiveViewActive = false,
                    statusMessage = "Connection failed: ${err.message}",
                    lastError = err.message ?: "Connection failed",
                )
            }
        }
    }

    suspend fun startLiveView(): Result<Unit> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        enableLiveViewIfSupported(endpoint)
        liveViewRequested.set(true)
        _state.update {
            it.copy(
                status = SonyRemoteStatus.STREAMING,
                isLiveViewActive = true,
                statusMessage = "Live View active (${it.capabilities?.cameraModel ?: "Camera"})",
                lastError = null,
            )
        }
        wakeup.trySend(Unit)
    }

    suspend fun stopLiveView(): Result<Unit> = enqueueOp { endpoint ->
        liveViewRequested.set(false)
        releaseHalfPressLocked(endpoint)
        _state.update {
            val nextStatus = if (activeEndpoint != null) SonyRemoteStatus.CONNECTED else SonyRemoteStatus.DISCONNECTED
            it.copy(
                status = nextStatus,
                isLiveViewActive = false,
                fps = 0f,
                isHalfPressActive = false,
                halfPressFocusLocked = null,
                statusMessage = if (activeEndpoint != null) {
                    "Connected to ${it.capabilities?.cameraModel ?: "Camera"}"
                } else {
                    "Disconnected"
                },
            )
        }
    }

    suspend fun refreshProperties(): Result<Map<Int, SonyExtPropDesc>> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        val props = fetchAllExtPropsLocked(endpoint)
        _state.update { it.copy(extProps = props) }
        props
    }

    suspend fun setProperty(propCode: Int, dataType: Int, value: Long): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        val payload = SonyExtPropParser.encodeValue(dataType, value)
        val rc = endpoint.sendCommandWithData(
            PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A,
            intArrayOf(propCode),
            payload,
        )
        if (rc == PtpConstants.RESP_OK) {
            // Reflect the accepted value immediately in extProps so frame telemetry updates don't flash old values.
            _state.update { cur ->
                val existing = cur.extProps[propCode]
                if (existing != null) {
                    cur.copy(extProps = cur.extProps + (propCode to existing.copy(currentValue = value)))
                } else {
                    cur
                }
            }
            Thread.sleep(120)
            runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
                _state.update { it.copy(extProps = props) }
            }
        }
        rc
    }

    suspend fun setHalfPress(pressed: Boolean): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        if (!pressed) {
            releaseHalfPressLocked(endpoint)
        } else {
            val rc = sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
            if (rc == PtpConstants.RESP_OK) {
                halfPressHeld.set(true)
                _state.update { it.copy(isHalfPressActive = true, halfPressFocusLocked = false) }
            }
            rc
        }
    }

    suspend fun toggleHalfPressFocus(): Result<SonyHalfPressResult> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        if (halfPressHeld.get()) {
            val rc = releaseHalfPressLocked(endpoint)
            return@enqueueOp SonyHalfPressResult(rc, isHeld = false, focusLocked = null)
        }
        if (SonyRemotePropCodec.isManualFocus(_state.value.extProps)) {
            error("AF is unavailable in Manual Focus (MF)")
        }
        val downRc = sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
        if (downRc != PtpConstants.RESP_OK) {
            return@enqueueOp SonyHalfPressResult(downRc, isHeld = false, focusLocked = null)
        }
        halfPressHeld.set(true)
        _state.update { it.copy(isHalfPressActive = true, halfPressFocusLocked = false) }
        val locked = awaitFocusLocked(endpoint)
        _state.update { it.copy(isHalfPressActive = true, halfPressFocusLocked = locked) }
        SonyHalfPressResult(downRc, isHeld = true, focusLocked = locked)
    }

    suspend fun triggerShutter(halfPressMs: Long = AF_MISSING_FALLBACK_MS): Result<SonyShutterResult> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        SonyShutterControl.executeShutter(
            preProps = _state.value.extProps,
            wasHalfPressHeld = halfPressHeld.get(),
            existingHalfPressFocusLocked = _state.value.halfPressFocusLocked,
            halfPressFallbackMs = halfPressMs,
            timing = ShutterTiming(
                afMaxWaitMs = afMaxWaitMs,
                afInitialSettleMs = afInitialSettleMs,
                afPollIntervalMs = afPollIntervalMs,
                shutterPulseMs = shutterPulseMs,
                afPostCheckDelayMs = afPostCheckDelayMs,
            ),
            preCaptureEventSeq = captureEventSeq.get(),
            readCaptureEventSeq = captureEventSeq::get,
            sendControlB = { code, value -> sendControlBLocked(endpoint, code, value) },
            markHalfPressHeld = { halfPressHeld.set(true) },
            releaseHalfPress = { releaseHalfPressLocked(endpoint) },
            fetchProps = { runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull() },
            onFocusIndication = ::patchFocusIndicationLocked,
            refreshProps = { refreshPropsQuietlyLocked(endpoint) },
        )
    }

    suspend fun toggleMovieRecording(): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        releaseHalfPressLocked(endpoint)
        val rc = sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_MOVIE_REC, PtpConstants.CTRL_BUTTON_DOWN)
        sleepIfPositive(shutterPulseMs)
        sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_MOVIE_REC, PtpConstants.CTRL_BUTTON_UP)
        sleepIfPositive(shutterPulseMs)
        refreshPropsQuietlyLocked(endpoint)
        rc
    }

    suspend fun triggerHalfPressFocus(): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        if (SonyRemotePropCodec.isManualFocus(_state.value.extProps)) {
            error("AF is unavailable in Manual Focus (MF)")
        }
        val rc = pulseS1FocusLocked(endpoint)
        refreshPropsQuietlyLocked(endpoint)
        rc
    }

    suspend fun sendTouchFocus(normalizedX: Float, normalizedY: Float): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        if (SonyRemotePropCodec.isManualFocus(_state.value.extProps)) {
            error("Touch AF is unavailable in Manual Focus (MF)")
        }
        releaseHalfPressLocked(endpoint)
        SonyShutterControl.executeTouchFocus(
            endpoint = endpoint,
            normalizedX = normalizedX,
            normalizedY = normalizedY,
            pulseFocus = { pulseS1FocusLocked(endpoint) },
            postDelayMs = shutterPulseMs * 3L / 4L,
            refreshProps = { refreshPropsQuietlyLocked(endpoint) },
        )
    }

    private fun pulseS1FocusLocked(endpoint: PtpEndpoint, maxWaitMs: Long = 650L): Int {
        val downRc = sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
        if (downRc != PtpConstants.RESP_OK) return downRc
        try {
            awaitFocusLocked(endpoint, maxWaitMs = maxWaitMs)
        } finally {
            runCatching { sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_UP) }
        }
        return downRc
    }

    private fun awaitFocusLocked(endpoint: PtpEndpoint, maxWaitMs: Long = afMaxWaitMs): Boolean? =
        SonyShutterControl.awaitFocusIndication(
            fetchProps = { runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull() },
            onFocusIndication = ::patchFocusIndicationLocked,
            maxWaitMs = maxWaitMs,
            initialSettleMs = afInitialSettleMs,
            pollIntervalMs = afPollIntervalMs,
        )

    private fun patchFocusIndicationLocked(ind: SonyExtPropDesc) {
        // Only patch focus indication during S1 down; full extProps mid-S1 mark HUD controls DisplayOnly and would flicker the UI.
        _state.update { cur ->
            cur.copy(extProps = cur.extProps + (PtpConstants.DPC_SONY_FOCUS_INDICATION to ind))
        }
    }

    private fun releaseHalfPressLocked(endpoint: PtpEndpoint?): Int {
        val wasHeld = halfPressHeld.getAndSet(false)
        _state.update { cur ->
            if (cur.isHalfPressActive || cur.halfPressFocusLocked != null) {
                cur.copy(isHalfPressActive = false, halfPressFocusLocked = null)
            } else {
                cur
            }
        }
        if (!wasHeld || endpoint == null) return PtpConstants.RESP_OK
        return runCatching {
            sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_UP)
        }.getOrDefault(PtpConstants.RESP_OK)
    }

    private fun refreshPropsQuietlyLocked(endpoint: PtpEndpoint): Map<Int, SonyExtPropDesc>? =
        runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.also { updated ->
            _state.update { it.copy(extProps = updated) }
        }

    private fun sleepIfPositive(ms: Long) {
        if (ms > 0L) Thread.sleep(ms)
    }

    suspend fun disconnect() {
        enqueueOp {
            liveViewRequested.set(false)
            releaseHalfPressLocked(activeEndpoint)
            closeCurrentEndpointLocked()
            _liveViewFrames.value = null
            _state.value = SonyRemoteState(status = SonyRemoteStatus.DISCONNECTED, statusMessage = "Disconnected")
        }
    }

    /**
     * Permanently tears down the actor thread and active endpoint (called from ViewModel.onCleared).
     */
    fun shutdown() {
        if (!shutdownRequested.compareAndSet(false, true)) return
        liveViewRequested.set(false)
        scope.cancel()
        wakeup.close()
        runCatching { closeCurrentEndpointLocked(sendCloseSession = false) }
        _liveViewFrames.value = null
        runCatching { dispatcher.close() }
        runCatching { executor.shutdownNow() }
    }

    private suspend fun <T> enqueueOp(block: (PtpEndpoint?) -> T): Result<T> {
        val op = PendingOp(block)
        pendingOps.add(op)
        wakeup.trySend(Unit)
        return runCatchingCancellable { op.result.await() }
    }

    private suspend fun runActorLoop() {
        var consecutiveErrors = 0
        var transientMissCount = 0
        var transientStartNs = 0L
        var liveViewPaused = false
        var fpsWindowStartNs = System.nanoTime()
        var fpsFrameCount = 0
        var lastPropSyncNs = 0L
        var lastTelemetryEmitNs = 0L
        val streamPropSyncNs = streamPropSyncMs * 1_000_000L

        while (!shutdownRequested.get()) {
            drainPendingOps()

            val endpoint = activeEndpoint
            if (endpoint == null) {
                consecutiveErrors = 0
                transientMissCount = 0
                transientStartNs = 0L
                liveViewPaused = false
                fpsFrameCount = 0
                if (wakeup.receiveCatching().isClosed) break
                continue
            }

            if (!liveViewRequested.get()) {
                consecutiveErrors = 0
                transientMissCount = 0
                transientStartNs = 0L
                liveViewPaused = false
                fpsFrameCount = 0
                val nowNs = System.nanoTime()
                val eventTriggered = propSyncRequested.getAndSet(false)
                if (_state.value.capabilities?.supportsExtProps == true &&
                    (eventTriggered || lastPropSyncNs == 0L || nowNs - lastPropSyncNs >= IDLE_PROP_SYNC_NS)
                ) {
                    lastPropSyncNs = nowNs
                    runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
                        _state.update { it.copy(extProps = props) }
                    }
                }
                withTimeoutOrNull(IDLE_PROP_SYNC_MS) { wakeup.receive() }
                continue
            }

            val frameStartNs = System.nanoTime()
            val eventTriggered = propSyncRequested.getAndSet(false)
            if (_state.value.capabilities?.supportsExtProps == true &&
                (eventTriggered || lastPropSyncNs == 0L || frameStartNs - lastPropSyncNs >= streamPropSyncNs)
            ) {
                lastPropSyncNs = frameStartNs
                val propErr = syncStreamingPropsLocked(endpoint)
                if (propErr != null) {
                    consecutiveErrors++
                    val tornDown = handleTransportDropLocked(propErr, consecutiveErrors, tag = "Props")
                    if (tornDown) {
                        consecutiveErrors = 0
                        transientMissCount = 0
                        transientStartNs = 0L
                        liveViewPaused = false
                    } else {
                        withTimeoutOrNull(retryDelayMs) { wakeup.receive() }
                    }
                    continue
                }
            }
            val frameResult = runCatching {
                endpoint.execute(
                    PtpConstants.OP_GET_OBJECT,
                    intArrayOf(PtpConstants.LIVE_VIEW_OBJECT_HANDLE),
                )
            }

            val ptpResult = frameResult.getOrNull()
            val jpegSlice = if (ptpResult != null && ptpResult.responseCode == PtpConstants.RESP_OK && ptpResult.data != null) {
                SonyLiveViewParser.extractJpegSlice(ptpResult.data)
            } else {
                null
            }

            if (jpegSlice != null) {
                consecutiveErrors = 0
                val nowNs = System.nanoTime()
                val wasPaused = liveViewPaused
                if (wasPaused) {
                    val pausedMs = ((nowNs - transientStartNs) / 1_000_000L).coerceAtLeast(0L)
                    diagnosticsSink.record(DiagChannel.LIVE, DiagSeverity.INFO, "Stream", "Live View resumed after $pausedMs ms")
                    fpsWindowStartNs = nowNs
                    fpsFrameCount = 0
                }
                transientMissCount = 0
                transientStartNs = 0L
                liveViewPaused = false

                val latency = ((nowNs - frameStartNs) / 1_000_000L).coerceAtLeast(1L)
                fpsFrameCount++
                val elapsedMs = (nowNs - fpsWindowStartNs) / 1_000_000L
                var updatedFps: Float? = null
                if (elapsedMs >= 1_000L) {
                    updatedFps = (fpsFrameCount * 1000f) / elapsedMs.toFloat()
                    fpsFrameCount = 0
                    fpsWindowStartNs = nowNs
                }

                val frame = SonyLiveViewFrame(
                    sequenceNumber = frameSeq.incrementAndGet(),
                    jpegBytes = jpegSlice.buffer,
                    timestampMs = System.currentTimeMillis(),
                    headerSize = jpegSlice.headerSize,
                    jpegOffset = jpegSlice.offset,
                    jpegLength = jpegSlice.length,
                )
                _liveViewFrames.value = frame
                if (wasPaused || updatedFps != null || lastTelemetryEmitNs == 0L || nowNs - lastTelemetryEmitNs >= TELEMETRY_UPDATE_INTERVAL_NS) {
                    lastTelemetryEmitNs = nowNs
                    _state.update {
                        it.copy(
                            latencyMs = latency,
                            fps = updatedFps ?: it.fps,
                            statusMessage = if (wasPaused) {
                                "Live View active (${it.capabilities?.cameraModel ?: "Camera"})"
                            } else {
                                it.statusMessage
                            },
                        )
                    }
                }
                // Brief yield between frames while waking immediately if a pending control op arrives.
                withTimeoutOrNull(5L) { wakeup.receive() }
            } else {
                val err = frameResult.exceptionOrNull()
                if (err == null && ptpResult != null && isTransientLiveViewResponse(ptpResult)) {
                    consecutiveErrors = 0
                    transientMissCount++
                    val nowNs = System.nanoTime()
                    if (transientStartNs == 0L) transientStartNs = nowNs
                    if (!liveViewPaused && (nowNs - transientStartNs) / 1_000_000L >= transientNoticeDelayMs) {
                        liveViewPaused = true
                        fpsFrameCount = 0
                        fpsWindowStartNs = nowNs
                        recordLiveViewPausedLocked(ptpResult.responseCode)
                    }
                    val waitMs = if (transientMissCount <= TRANSIENT_FAST_RETRIES) retryDelayMs else transientBackoffMs
                    withTimeoutOrNull(waitMs) { wakeup.receive() }
                } else {
                    consecutiveErrors++
                    if (handleNonTransientFrameFailureLocked(err, ptpResult, consecutiveErrors)) {
                        consecutiveErrors = 0
                        transientMissCount = 0
                        transientStartNs = 0L
                        liveViewPaused = false
                    } else {
                        withTimeoutOrNull(retryDelayMs) { wakeup.receive() }
                    }
                }
            }
        }
    }

    private fun recordLiveViewPausedLocked(responseCode: Int) {
        diagnosticsSink.record(
            DiagChannel.LIVE,
            DiagSeverity.INFO,
            "Stream",
            "Live View paused (camera busy: PTP 0x%04X)".format(responseCode),
        )
        _state.update { it.copy(fps = 0f, statusMessage = "Camera busy / exposing…") }
    }

    private fun handleNonTransientFrameFailureLocked(
        err: Throwable?,
        ptpResult: PtpResult?,
        attempt: Int,
    ): Boolean {
        if (err is IOException) {
            return handleTransportDropLocked(err, attempt, tag = "Frame")
        }
        if (err != null) {
            val detail = formatException(err)
            Log.w(TAG, "Live View error ($attempt): $detail")
            diagnosticsSink.record(DiagChannel.LIVE, DiagSeverity.WARN, "Frame", "Error #$attempt: $detail")
        }
        if (attempt < MAX_CONSECUTIVE_ERRORS) return false
        val reason = err?.let(::formatException)
            ?: ptpResult?.let { "Camera returned PTP 0x%04X for Live View".format(it.responseCode) }
            ?: "Live View stream interrupted"
        failStreamLocked(reason, isTransportDrop = false)
        return true
    }

    private fun syncStreamingPropsLocked(endpoint: PtpEndpoint): IOException? = try {
        val props = fetchAllExtPropsLocked(endpoint)
        _state.update { it.copy(extProps = props) }
        null
    } catch (io: IOException) {
        io
    } catch (_: Throwable) {
        null
    }

    private fun handleTransportDropLocked(err: IOException, attempt: Int, tag: String): Boolean {
        val detail = formatException(err)
        Log.w(TAG, "Live View transport error ($attempt): $detail")
        diagnosticsSink.record(DiagChannel.LIVE, DiagSeverity.WARN, tag, "Transport error #$attempt: $detail")
        val threshold = if (err is SocketTimeoutException || err is EOFException) 1 else MAX_TRANSPORT_ERRORS
        if (attempt < threshold) return false
        failStreamLocked(detail, isTransportDrop = true)
        return true
    }

    private fun failStreamLocked(reason: String, isTransportDrop: Boolean) {
        diagnosticsSink.record(DiagChannel.LIVE, DiagSeverity.ERROR, "Stream", reason)
        liveViewRequested.set(false)
        halfPressHeld.set(false)
        closeCurrentEndpointLocked(sendCloseSession = !isTransportDrop)
        _state.update {
            it.copy(
                status = SonyRemoteStatus.ERROR,
                isLiveViewActive = false,
                fps = 0f,
                isHalfPressActive = false,
                halfPressFocusLocked = null,
                statusMessage = reason,
                lastError = reason,
            )
        }
    }

    private fun isTransientLiveViewResponse(result: PtpResult): Boolean =
        result.responseCode == PtpConstants.RESP_ACCESS_DENIED ||
            result.responseCode == PtpConstants.RESP_DEVICE_BUSY ||
            result.responseCode == PtpConstants.RESP_OK

    private fun formatException(err: Throwable): String {
        val name = err.javaClass.simpleName.ifBlank { "Exception" }
        val msg = err.message
        return if (msg.isNullOrBlank()) name else "$name: $msg"
    }

    private fun drainPendingOps() {
        while (true) {
            val op = pendingOps.poll() ?: break
            @Suppress("UNCHECKED_CAST")
            val typed = op as PendingOp<Any?>
            try {
                typed.result.complete(typed.block(activeEndpoint))
            } catch (t: Throwable) {
                typed.result.completeExceptionally(t)
            }
        }
    }

    private fun enableLiveViewIfSupported(endpoint: PtpEndpoint) {
        val liveViewProp = _state.value.extProps[PtpConstants.DPC_SONY_LIVE_VIEW_STATUS]
        if (liveViewProp != null && liveViewProp.isWritable && liveViewProp.currentValue == 0L) {
            val targetVal = liveViewProp.enumValues.firstOrNull { it != 0L } ?: 1L
            val payload = SonyExtPropParser.encodeValue(liveViewProp.dataType, targetVal)
            runCatching {
                endpoint.sendCommandWithData(
                    PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A,
                    intArrayOf(PtpConstants.DPC_SONY_LIVE_VIEW_STATUS),
                    payload,
                )
            }
        }
    }

    private fun sendControlBLocked(endpoint: PtpEndpoint, controlCode: Int, value: Int): Int {
        val payload = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()
        return endpoint.sendCommandWithData(
            PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B,
            intArrayOf(controlCode),
            payload,
        )
    }

    private fun fetchAllExtPropsLocked(endpoint: PtpEndpoint): Map<Int, SonyExtPropDesc> {
        val resp = endpoint.execute(PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO)
        val data = resp.data ?: return emptyMap()
        return SonyExtPropParser.parseAll(data).associateBy { it.propCode }
    }

    private fun closeCurrentEndpointLocked(sendCloseSession: Boolean = true) {
        val ep = activeEndpoint ?: return
        activeEndpoint = null
        if (sendCloseSession) {
            runCatching { ep.closeQuietly() }
        }
        runCatching { ep.close() }
    }

    companion object {
        private const val TAG = "SonyRemoteSession"
        private const val MAX_CONSECUTIVE_ERRORS = 15
        private const val MAX_TRANSPORT_ERRORS = 2
        private const val ERROR_RETRY_DELAY_MS = 50L
        private const val TRANSIENT_FAST_RETRIES = 3
        private const val TRANSIENT_BACKOFF_MS = 250L
        private const val LIVE_VIEW_PAUSE_NOTICE_MS = 1_000L
        private const val AF_MAX_WAIT_MS = 2_500L
        private const val AF_INITIAL_SETTLE_MS = 100L
        private const val AF_POLL_INTERVAL_MS = 80L
        private const val AF_MISSING_FALLBACK_MS = 250L
        private const val AF_POST_CHECK_DELAY_MS = 150L
        private const val SHUTTER_PULSE_MS = 80L
        private const val STREAM_PROP_SYNC_MS = 1_000L
        private const val IDLE_PROP_SYNC_MS = 3_500L
        private const val IDLE_PROP_SYNC_NS = IDLE_PROP_SYNC_MS * 1_000_000L
        private const val TELEMETRY_UPDATE_INTERVAL_MS = 500L
        private const val TELEMETRY_UPDATE_INTERVAL_NS = TELEMETRY_UPDATE_INTERVAL_MS * 1_000_000L
    }
}
