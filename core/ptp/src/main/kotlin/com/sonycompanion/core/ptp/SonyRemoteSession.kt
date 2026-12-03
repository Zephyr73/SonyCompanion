package com.sonycompanion.core.ptp

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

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
    val statusMessage: String = "Disconnected",
    val lastError: String? = null,
)

/**
 * Unified single-threaded actor managing a Sony Remote Camera session over Wi-Fi PTP/IP or USB PTP.
 *
 * Serializes Live View frame polling (`0xFFFFC002`), extended property reads (`0x9209`),
 * and control commands (`0x9205` / `0x9207`) on one dedicated thread to prevent PTP transaction collisions.
 */
class SonyRemoteSession {

    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SonyRemoteActor").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val wakeup = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(SonyRemoteState())
    val state: StateFlow<SonyRemoteState> = _state.asStateFlow()

    private val _liveViewFrames = MutableStateFlow<SonyLiveViewFrame?>(null)
    val liveViewFrames: StateFlow<SonyLiveViewFrame?> = _liveViewFrames.asStateFlow()

    private var activeEndpoint: PtpEndpoint? = null
    private val liveViewRequested = AtomicBoolean(false)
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
        runCatching {
            closeCurrentEndpointLocked()
            _liveViewFrames.value = null
            _state.update {
                it.copy(
                    status = SonyRemoteStatus.CONNECTING,
                    isLiveViewActive = false,
                    fps = 0f,
                    latencyMs = 0L,
                    statusMessage = "Opening Sony Remote session…",
                    lastError = null,
                )
            }

            val (endpoint, caps) = openEndpoint()
            activeEndpoint = endpoint

            val props = if (caps.supportsExtProps) {
                runCatching { fetchAllExtPropsLocked(endpoint) }.getOrDefault(emptyMap())
            } else {
                emptyMap()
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
            caps
        }.onFailure { err ->
            closeCurrentEndpointLocked()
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

    suspend fun stopLiveView(): Result<Unit> = enqueueOp { _ ->
        liveViewRequested.set(false)
        _state.update {
            val nextStatus = if (activeEndpoint != null) SonyRemoteStatus.CONNECTED else SonyRemoteStatus.DISCONNECTED
            it.copy(
                status = nextStatus,
                isLiveViewActive = false,
                fps = 0f,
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
            Thread.sleep(50)
            runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
                _state.update { it.copy(extProps = props) }
            }
        }
        rc
    }

    suspend fun setHalfPress(pressed: Boolean): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        val code = if (pressed) PtpConstants.CTRL_BUTTON_DOWN else PtpConstants.CTRL_BUTTON_UP
        sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, code)
    }

    suspend fun triggerShutter(halfPressMs: Long = 160L): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
        Thread.sleep(halfPressMs.coerceIn(40L, 500L))
        val rc = sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S2_SHUTTER, PtpConstants.CTRL_BUTTON_DOWN)
        Thread.sleep(80L)
        sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S2_SHUTTER, PtpConstants.CTRL_BUTTON_UP)
        Thread.sleep(40L)
        sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_S1_SHUTTER, PtpConstants.CTRL_BUTTON_UP)
        Thread.sleep(60L)
        runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
            _state.update { it.copy(extProps = props) }
        }
        rc
    }

    suspend fun toggleMovieRecording(): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        val rc = sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_MOVIE_REC, PtpConstants.CTRL_BUTTON_DOWN)
        Thread.sleep(80L)
        sendControlBLocked(endpoint, PtpConstants.CTRL_SONY_MOVIE_REC, PtpConstants.CTRL_BUTTON_UP)
        Thread.sleep(80L)
        runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
            _state.update { it.copy(extProps = props) }
        }
        rc
    }

    suspend fun sendTouchFocus(normalizedX: Float, normalizedY: Float): Result<Int> = enqueueOp { endpoint ->
        if (endpoint == null) error("No active remote camera session")
        val x = (normalizedX.coerceIn(0f, 1f) * 639f).roundToInt().coerceIn(0, 639)
        val y = (normalizedY.coerceIn(0f, 1f) * 479f).roundToInt().coerceIn(0, 479)
        val packed = ((x and 0xFFFF) shl 16) or (y and 0xFFFF)
        val payload = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(packed).array()

        val props = _state.value.extProps
        val propCode = when {
            PtpConstants.DPC_SONY_TOUCH_FOCUS in props -> PtpConstants.DPC_SONY_TOUCH_FOCUS
            PtpConstants.DPC_SONY_TOUCH_FOCUS_LEGACY in props -> PtpConstants.DPC_SONY_TOUCH_FOCUS_LEGACY
            else -> PtpConstants.CTRL_SONY_TOUCH_FOCUS
        }

        var rc = endpoint.sendCommandWithData(
            PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A,
            intArrayOf(propCode),
            payload,
        )
        if (rc != PtpConstants.RESP_OK) {
            rc = endpoint.sendCommandWithData(
                PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B,
                intArrayOf(propCode),
                payload,
            )
        }
        Thread.sleep(60L)
        runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { updated ->
            _state.update { it.copy(extProps = updated) }
        }
        rc
    }

    suspend fun disconnect() {
        enqueueOp {
            liveViewRequested.set(false)
            closeCurrentEndpointLocked()
            _liveViewFrames.value = null
            _state.value = SonyRemoteState(status = SonyRemoteStatus.DISCONNECTED, statusMessage = "Disconnected")
        }
    }

    private suspend fun <T> enqueueOp(block: (PtpEndpoint?) -> T): Result<T> {
        val op = PendingOp(block)
        pendingOps.add(op)
        wakeup.trySend(Unit)
        return runCatching { op.result.await() }
    }

    private suspend fun runActorLoop() {
        var consecutiveErrors = 0
        var fpsWindowStart = System.currentTimeMillis()
        var fpsFrameCount = 0
        var lastPropSyncMs = 0L

        while (true) {
            drainPendingOps()

            val endpoint = activeEndpoint
            if (endpoint == null) {
                consecutiveErrors = 0
                fpsFrameCount = 0
                wakeup.receive()
                continue
            }

            if (!liveViewRequested.get()) {
                consecutiveErrors = 0
                fpsFrameCount = 0
                val now = System.currentTimeMillis()
                if (_state.value.capabilities?.supportsExtProps == true && now - lastPropSyncMs >= IDLE_PROP_SYNC_MS) {
                    lastPropSyncMs = now
                    runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
                        _state.update { it.copy(extProps = props) }
                    }
                }
                withTimeoutOrNull(IDLE_PROP_SYNC_MS) { wakeup.receive() }
                continue
            }

            val frameStart = System.currentTimeMillis()
            if (_state.value.capabilities?.supportsExtProps == true && frameStart - lastPropSyncMs >= STREAM_PROP_SYNC_MS) {
                lastPropSyncMs = frameStart
                runCatching { fetchAllExtPropsLocked(endpoint) }.getOrNull()?.let { props ->
                    _state.update { it.copy(extProps = props) }
                }
            }
            val frameResult = runCatching {
                endpoint.execute(
                    PtpConstants.OP_GET_OBJECT,
                    intArrayOf(PtpConstants.LIVE_VIEW_OBJECT_HANDLE),
                )
            }

            val ptpResult = frameResult.getOrNull()
            val jpegPair = if (ptpResult != null && ptpResult.responseCode == PtpConstants.RESP_OK && ptpResult.data != null) {
                SonyLiveViewParser.extractJpeg(ptpResult.data)
            } else {
                null
            }

            if (jpegPair != null) {
                consecutiveErrors = 0
                val now = System.currentTimeMillis()
                val latency = (now - frameStart).coerceAtLeast(1L)
                fpsFrameCount++
                val elapsed = now - fpsWindowStart
                var updatedFps: Float? = null
                if (elapsed >= 1_000L) {
                    updatedFps = (fpsFrameCount * 1000f) / elapsed.toFloat()
                    fpsFrameCount = 0
                    fpsWindowStart = now
                }

                val frame = SonyLiveViewFrame(
                    sequenceNumber = frameSeq.incrementAndGet(),
                    jpegBytes = jpegPair.first,
                    timestampMs = now,
                    headerSize = jpegPair.second,
                )
                _liveViewFrames.value = frame
                _state.update {
                    it.copy(
                        latencyMs = latency,
                        fps = updatedFps ?: it.fps,
                    )
                }
                // Brief yield between frames so pending control/property commands don't starve.
                Thread.sleep(5)
            } else {
                consecutiveErrors++
                val err = frameResult.exceptionOrNull()
                if (err != null) {
                    Log.w(TAG, "Live View transport error ($consecutiveErrors): ${err.message}")
                }
                if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                    val reason = err?.message
                        ?: ptpResult?.let { "Camera returned PTP 0x%04X for Live View".format(it.responseCode) }
                        ?: "Live View stream interrupted"
                    liveViewRequested.set(false)
                    closeCurrentEndpointLocked()
                    _state.update {
                        it.copy(
                            status = SonyRemoteStatus.ERROR,
                            isLiveViewActive = false,
                            fps = 0f,
                            statusMessage = reason,
                            lastError = reason,
                        )
                    }
                } else {
                    Thread.sleep(50)
                }
            }
        }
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
        if (liveViewProp != null && liveViewProp.getSet != 0 && liveViewProp.currentValue == 0L) {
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

    private fun closeCurrentEndpointLocked() {
        val ep = activeEndpoint ?: return
        activeEndpoint = null
        runCatching { ep.closeQuietly() }
        runCatching { ep.close() }
    }

    companion object {
        private const val TAG = "SonyRemoteSession"
        private const val MAX_CONSECUTIVE_ERRORS = 15
        private const val STREAM_PROP_SYNC_MS = 500L
        private const val IDLE_PROP_SYNC_MS = 1_200L
    }
}
