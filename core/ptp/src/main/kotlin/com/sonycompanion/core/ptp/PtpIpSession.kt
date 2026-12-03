package com.sonycompanion.core.ptp

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import com.sonycompanion.core.model.CreativeLookPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Properties
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

data class WifiPtpConfig(
    val host: String = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
    val useAccessAuthenSsh: Boolean = false,
    val sshUsername: String = "",
    val sshPassword: String = "",
    val socketFactory: SocketFactory? = null,
    val knownHostsFile: File? = null,
)

/**
 * Pure Kotlin PTP/IP client (ISO 15740 / CIPA DC-X005) over Wi-Fi/LAN on TCP port 15740,
 * with optional SSH port-forwarding (port 22) when Sony Access Authentication is enabled.
 */
class PtpIpSession {

    private val txCounter = AtomicInteger(1)
    private val sessionMutex = Mutex()
    @Volatile
    private var activeConnection: OpenIpConnection? = null

    fun abortActiveSession() {
        runCatching { activeConnection?.close() }
        activeConnection = null
    }

    private inner class OpenIpConnection(
        val cmdSocket: Socket,
        val evtSocket: Socket,
        val sshSession: Session? = null,
    ) : AutoCloseable {
        val cmdIn = DataInputStream(BufferedInputStream(cmdSocket.getInputStream()))
        val cmdOut = cmdSocket.getOutputStream()
        private val evtThread: Thread = Thread {
            runCatching {
                val evtIn = DataInputStream(BufferedInputStream(evtSocket.getInputStream()))
                val header = ByteArray(8)
                while (!evtSocket.isClosed) {
                    evtIn.readFully(header)
                    val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                    val len = buf.int
                    if (len < 8 || len > 1024 * 1024) break
                    val skipBytes = len - 8
                    if (skipBytes > 0) evtIn.skipBytes(skipBytes)
                }
            }
        }.apply {
            isDaemon = true
            name = "ptpip-evt-drain"
            start()
        }

        override fun close() {
            if (activeConnection === this) activeConnection = null
            runCatching { evtThread.interrupt() }
            runCatching { cmdSocket.close() }
            runCatching { evtSocket.close() }
            runCatching { sshSession?.disconnect() }
        }
    }

    /**
     * Discovers a Sony camera on Wi-Fi/Hotspot via:
     * 1) Direct camera AP (192.168.122.1) TCP probe on ports 15740 / 22
     * 2) SSDP M-SEARCH (ScalarWebAPI and rootdevice)
     * 3) Fast parallel /24 sweep of active Wi-Fi/hotspot subnets on ports 15740 / 22.
     */
    suspend fun discoverCameraHost(
        socketFactory: SocketFactory? = null,
        timeoutMs: Int = 2_000,
    ): String? = withContext(Dispatchers.IO) {
        val directPorts = probePtpPorts(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, socketFactory, timeoutMs = 450)
        if (directPorts.isNotEmpty()) {
            return@withContext PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        }

        val ssdpHost = probeSsdp(timeoutMs = minOf(timeoutMs, 1_500))
        if (ssdpHost != null && probePtpPorts(ssdpHost, socketFactory, timeoutMs = 500).isNotEmpty()) {
            return@withContext ssdpHost
        }

        val prefixes = localWifiSubnetPrefixes()
        for (prefix in prefixes) {
            val found = scanSubnetForCamera(prefix, socketFactory)
            if (found != null) return@withContext found
        }
        ssdpHost
    }

    suspend fun isHostReachable(
        host: String,
        socketFactory: SocketFactory? = null,
        timeoutMs: Int = 500,
    ): Boolean = withContext(Dispatchers.IO) {
        isLikelySonyHost(host, socketFactory, timeoutMs)
    }

    /**
     * Opens a persistent Wi-Fi PTP/IP endpoint for [MediaSessionActor].
     * Prefers non-blocking Sony RemoteTransfer (0x923B-0x923E) so the camera body stays unlocked for shooting.
     */
    fun openMediaEndpoint(config: WifiPtpConfig): Pair<PtpEndpoint, MediaSessionSource> {
        val ip = openPtpIpWithRetry(config)
        activeConnection = ip
        try {
            ensureSessionOpen(ip)
            val devInfo = runCatching {
                executeCommand(ip, PtpConstants.OP_GET_DEVICE_INFO).data?.let { PtpObjectParser.parseDeviceInfo(it) }
            }.getOrNull()
            val supportsRemoteTransfer = devInfo != null &&
                (PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST.toInt() and 0xFFFF) in devInfo.operationsSupported &&
                (PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST.toInt() and 0xFFFF) in devInfo.operationsSupported &&
                (PtpConstants.OP_SONY_GET_CONTENTS_DATA.toInt() and 0xFFFF) in devInfo.operationsSupported &&
                (PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA.toInt() and 0xFFFF) in devInfo.operationsSupported

            val source: MediaSessionSource = if (supportsRemoteTransfer) {
                trySonySdioHandshake(ip)
                MediaSessionSource.RemoteTransfer(devInfo, slots = listOf(1))
            } else {
                val storageIds = fetchStorageIds(ip)
                val handles = collectAllHandles(ip, storageIds)
                MediaSessionSource.LegacyPtp(devInfo, handles)
            }

            val endpoint = object : PtpEndpoint {
                override val label: String = "Wi-Fi(${config.host})"
                override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                    val res = executeCommand(ip, opCode, params)
                    return PtpResult(res.responseCode, res.data)
                }

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                    sendCommandWithData(ip, opCode, params, payload)

                override fun streamData(
                    opCode: Short,
                    params: IntArray,
                    destination: OutputStream,
                    onProgress: (Long) -> Unit,
                ): Int = streamCommandData(ip, opCode, params, destination, onProgress)

                override fun closeQuietly() {
                    if (!supportsRemoteTransfer) {
                        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 0, 1)) }
                    }
                    runCatching { executeCommand(ip, PtpConstants.OP_CLOSE_SESSION) }
                }

                override fun close() {
                    if (activeConnection === ip) {
                        activeConnection = null
                    }
                    ip.close()
                }
            }
            return endpoint to source
        } catch (t: Throwable) {
            if (activeConnection === ip) {
                activeConnection = null
            }
            runCatching { closeMediaSessionQuietly(ip) }
            ip.close()
            throw t
        }
    }

    /**
     * Opens a long-lived Sony Remote Control / Live View endpoint over Wi-Fi PTP/IP.
     */
    fun openRemoteEndpoint(config: WifiPtpConfig): Pair<PtpEndpoint, SonyRemoteCapabilities> {
        val ip = openPtpIpWithRetry(config)
        activeConnection = ip
        try {
            ensureSessionOpen(ip)
            val devInfo = runCatching {
                executeCommand(ip, PtpConstants.OP_GET_DEVICE_INFO).data?.let { PtpObjectParser.parseDeviceInfo(it) }
            }.getOrNull()
            val sdioVersion = negotiateSdioHandshake(ip)
            val caps = SonyRemoteCapabilities.fromDeviceInfo(
                transportLabel = "Wi-Fi (${config.host})",
                devInfo = devInfo,
                sdioVersion = sdioVersion,
            )
            val endpoint = object : PtpEndpoint {
                override val label: String = caps.transportLabel
                override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                    val res = executeCommand(ip, opCode, params)
                    return PtpResult(res.responseCode, res.data)
                }

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                    sendCommandWithData(ip, opCode, params, payload)

                override fun streamData(
                    opCode: Short,
                    params: IntArray,
                    destination: OutputStream,
                    onProgress: (Long) -> Unit,
                ): Int = streamCommandData(ip, opCode, params, destination, onProgress)

                override fun closeQuietly() {
                    runCatching { executeCommand(ip, PtpConstants.OP_CLOSE_SESSION) }
                }

                override fun close() {
                    if (activeConnection === ip) {
                        activeConnection = null
                    }
                    ip.close()
                }
            }
            return endpoint to caps
        } catch (t: Throwable) {
            if (activeConnection === ip) {
                activeConnection = null
            }
            runCatching { executeCommand(ip, PtpConstants.OP_CLOSE_SESSION) }
            ip.close()
            throw t
        }
    }

    private fun negotiateSdioHandshake(ip: OpenIpConnection): Int {
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0)) }
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0)) }
        val v3Resp = runCatching {
            executeCommand(ip, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V3))
        }.getOrNull()
        val version = if (v3Resp?.responseCode == PtpConstants.RESP_OK) {
            PtpConstants.SDIO_PROTOCOL_V3
        } else {
            val v2Resp = runCatching {
                executeCommand(ip, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V2))
            }.getOrNull()
            if (v2Resp?.responseCode == PtpConstants.RESP_OK) PtpConstants.SDIO_PROTOCOL_V2 else PtpConstants.SDIO_PROTOCOL_V3
        }
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0)) }
        return version
    }

    suspend fun listCameraMedia(
        config: WifiPtpConfig,
        onBatchLoaded: suspend (List<CameraMediaItem>) -> Unit = {},
    ): Result<List<CameraMediaItem>> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            runCatching {
                openPtpIpWithRetry(config).use { ip ->
                    activeConnection = ip
                    try {
                        ensureSessionOpen(ip)
                        val storageIds = fetchStorageIds(ip)
                        val handles = collectAllHandles(ip, storageIds)

                        // Pass 1: Fast ObjectInfo catalog in reverse order (newest first) so items appear right away.
                        val items = mutableListOf<CameraMediaItem>()
                        val seen = HashSet<Int>()
                        var pendingEmit = 0
                        for (handle in handles.reversed()) {
                            currentCoroutineContext().ensureActive()
                            if (!seen.add(handle)) continue
                            val infoResp = runCatching {
                                executeCommand(ip, PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(handle))
                            }.getOrNull() ?: continue
                            val infoData = infoResp.data ?: continue
                            val parsed = PtpObjectParser.parseObjectInfo(handle, infoData) ?: continue
                            if (parsed.objectFormat == PtpConstants.FORMAT_ASSOCIATION) continue

                            items.add(parsed)
                            pendingEmit++
                            if (pendingEmit >= 40) {
                                onBatchLoaded(items.toList())
                                pendingEmit = 0
                            }
                        }
                        items.sortByDescending { it.captureDateRaw.ifBlank { "%010d".format(it.objectHandle) } }
                        if (pendingEmit > 0 || items.isNotEmpty()) {
                            onBatchLoaded(items.toList())
                        }

                        // Pass 2: Stream thumbnails progressively over the same open PTP/IP socket.
                        var thumbBatch = 0
                        var thumbSuccessCount = 0
                        var firstThumbErr: Int? = null
                        var firstThumbHeadHex: String? = null
                        for (i in items.indices) {
                            currentCoroutineContext().ensureActive()
                            val item = items[i]
                            if (item.kind == CameraMediaKind.OTHER) continue
                            val thumbResp = runCatching {
                                executeCommand(ip, PtpConstants.OP_GET_THUMB, intArrayOf(item.objectHandle))
                            }.getOrNull()
                            val thumbBytes = thumbResp?.data
                            if (thumbResp != null && thumbResp.responseCode != PtpConstants.RESP_OK && firstThumbErr == null) {
                                firstThumbErr = thumbResp.responseCode
                            }
                            if (thumbBytes != null && thumbBytes.isNotEmpty()) {
                                if (firstThumbHeadHex == null) {
                                    firstThumbHeadHex = thumbBytes.take(4).joinToString("") { "%02X".format(it) }
                                }
                                items[i] = item.copy(thumbnailBytes = thumbBytes)
                                thumbSuccessCount++
                                thumbBatch++
                                if (thumbBatch >= 4) {
                                    onBatchLoaded(items.toList())
                                    thumbBatch = 0
                                }
                            }
                        }
                        if (thumbBatch > 0) {
                            onBatchLoaded(items.toList())
                        }
                        if (thumbSuccessCount == 0 && (firstThumbErr != null || items.isNotEmpty())) {
                            error(
                                "Loaded ${items.size} files, 0 thumbnails (0x100A code=${
                                    firstThumbErr?.let { "0x%04X".format(it) } ?: "empty"
                                }, hdr=$firstThumbHeadHex)",
                            )
                        }
                        items.toList()
                    } finally {
                        closeMediaSessionQuietly(ip)
                    }
                }
            }
        }
    }

    /**
     * Streams multiple objects in a single open SSH + PTP/IP session so we don't re-handshake
     * SSH port 22 and PTP/IP InitCommand for every photo/video.
     */
    suspend fun downloadObjects(
        config: WifiPtpConfig,
        items: List<CameraMediaItem>,
        onItemStart: (index: Int, item: CameraMediaItem) -> Unit,
        saveItem: suspend (item: CameraMediaItem, writer: suspend (OutputStream) -> Unit) -> Result<Unit>,
    ): Pair<Int, String?> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            var savedCount = 0
            var lastError: String? = null
            try {
                openPtpIpWithRetry(config).use { ip ->
                    activeConnection = ip
                    try {
                        ensureSessionOpen(ip)
                        prepareSonyMediaMode(ip)
                        items.forEachIndexed { idx, item ->
                            onItemStart(idx, item)
                            val res = saveItem(item) { out ->
                                val code = streamCommandData(ip, PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
                                if (code != PtpConstants.RESP_OK) {
                                    error("GetObject(${item.filename}) returned 0x%04X".format(code))
                                }
                            }
                            if (res.isSuccess) {
                                savedCount++
                            } else {
                                lastError = res.exceptionOrNull()?.message ?: "Save failed"
                            }
                        }
                    } finally {
                        closeMediaSessionQuietly(ip)
                    }
                }
            } catch (t: Throwable) {
                lastError = t.message ?: "Wi-Fi transfer failed"
            }
            savedCount to lastError
        }
    }

    suspend fun fetchViewerData(
        config: WifiPtpConfig,
        item: CameraMediaItem,
        fetchFullJpeg: Boolean = true,
    ): Result<Pair<ByteArray?, MediaExifMetadata>> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            runCatching {
                openPtpIpWithRetry(config).use { ip ->
                    activeConnection = ip
                    try {
                        ensureSessionOpen(ip)
                        val devInfo = runCatching {
                            executeCommand(ip, PtpConstants.OP_GET_DEVICE_INFO).data?.let { PtpObjectParser.parseDeviceInfo(it) }
                        }.getOrNull()
                        prepareSonyMediaMode(ip)

                        var previewBytes: ByteArray? = null
                        var exifBytes: ByteArray? = null
                        var getObjCode: Int? = null

                        if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && item.sizeBytes <= 40L * 1024 * 1024) {
                            val out = ByteArrayOutputStream()
                            val code = streamCommandData(ip, PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
                            getObjCode = code
                            if (code == PtpConstants.RESP_OK && out.size() > 0) {
                                previewBytes = out.toByteArray()
                                exifBytes = previewBytes
                            }
                        }

                        if (exifBytes == null && devInfo?.supportsPartialObject == true && item.kind != CameraMediaKind.VIDEO) {
                            val headerLen = minOf(item.sizeBytes, 131_072L).toInt().coerceAtLeast(1)
                            val partialResp = runCatching {
                                executeCommand(
                                    ip,
                                    PtpConstants.OP_GET_PARTIAL_OBJECT,
                                    intArrayOf(item.objectHandle, 0, headerLen),
                                )
                            }.getOrNull()
                            if (partialResp?.responseCode == PtpConstants.RESP_OK && partialResp.data != null) {
                                exifBytes = partialResp.data
                            }
                        }

                        if (previewBytes == null) {
                            val thumbResp = runCatching {
                                executeCommand(ip, PtpConstants.OP_GET_THUMB, intArrayOf(item.objectHandle))
                            }.getOrNull()
                            previewBytes = item.thumbnailBytes ?: thumbResp?.data
                            if (exifBytes == null) exifBytes = previewBytes
                            if (previewBytes == null) {
                                error(
                                    "Preview unavailable (GetObject=${getObjCode?.let { "0x%04X".format(it) } ?: "-"}, " +
                                        "GetThumb=${thumbResp?.let { "0x%04X".format(it.responseCode) } ?: "-"})",
                                )
                            }
                        }

                        val meta = if (exifBytes != null) {
                            MediaMetadataExtractor.extract(exifBytes, item.width, item.height)
                        } else {
                            MediaExifMetadata(
                                dimensions = if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else null,
                            )
                        }
                        previewBytes to meta
                    } finally {
                        closeMediaSessionQuietly(ip)
                    }
                }
            }
        }
    }

    suspend fun probeContentsProtocol(config: WifiPtpConfig): Result<String> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            runCatching {
                openPtpIpWithRetry(config).use { ip ->
                    activeConnection = ip
                try {
                    ensureSessionOpen(ip)
                    val sb = StringBuilder()
                    val devInfo = runCatching {
                        executeCommand(ip, PtpConstants.OP_GET_DEVICE_INFO).data?.let { PtpObjectParser.parseDeviceInfo(it) }
                    }.getOrNull()
                    sb.appendLine("Model: ${devInfo?.model ?: "?"} | SDIO=${devInfo?.supportsSonySdio} | PartialObj=${devInfo?.supportsPartialObject}")
                    sb.appendLine("Ops(${devInfo?.operationsSupported?.size ?: 0}): ${devInfo?.operationsSupported?.sorted()?.joinToString { "0x%04X".format(it) } ?: "none"}")

                    val s1 = runCatching { executeCommand(ip, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
                    val ids1 = s1?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
                    sb.appendLine("Initial GetStorageIDs: code=0x%04X ids=${ids1.map { "0x%08X".format(it) }}".format(s1?.responseCode ?: 0))

                    trySonySdioHandshake(ip)
                    val ct1 = runCatching { executeCommand(ip, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 1, 0)) }.getOrNull()
                    sb.appendLine("0x9212(2,1,0): code=0x%04X".format(ct1?.responseCode ?: 0))
                    val s2 = runCatching { executeCommand(ip, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
                    val ids2 = s2?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
                    sb.appendLine("Post-SDIO GetStorageIDs: code=0x%04X ids=${ids2.map { "0x%08X".format(it) }}".format(s2?.responseCode ?: 0))
                    sb.toString().trim()
                } finally {
                    closeMediaSessionQuietly(ip)
                }
            }
        }
        }
    }

    suspend fun downloadObject(
        config: WifiPtpConfig,
        objectHandle: Int,
        destination: OutputStream,
        onProgress: (bytesCopied: Long) -> Unit = {},
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            openPtpIp(config).use { ip ->
                ensureSessionOpen(ip)
                streamCommandData(ip, PtpConstants.OP_GET_OBJECT, intArrayOf(objectHandle), destination, onProgress)
            }
        }
    }

    suspend fun probeCreativeLookProperties(config: WifiPtpConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            openPtpIp(config).use { ip ->
                SonyCreativeLookApplier.probe(ipTransport(ip))
            }
        }
    }

    suspend fun applyCreativeLookPreset(
        config: WifiPtpConfig,
        preset: CreativeLookPreset,
        capturePrevious: Boolean = true,
    ): Result<ApplyPresetResult> = withContext(Dispatchers.IO) {
        runCatching {
            openPtpIp(config).use { ip ->
                SonyCreativeLookApplier.applyPreset(ipTransport(ip), preset, capturePrevious)
            }
        }
    }

    suspend fun resetCreativeLookToDefaults(config: WifiPtpConfig): Result<ApplyPresetResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                openPtpIp(config).use { ip ->
                    SonyCreativeLookApplier.resetActiveLookToDefaults(ipTransport(ip))
                }
            }
        }

    suspend fun readCurrentCreativeLook(config: WifiPtpConfig): Result<CreativeLookPreset> =
        withContext(Dispatchers.IO) {
            runCatching {
                openPtpIp(config).use { ip ->
                    SonyCreativeLookApplier.readCurrentLook(ipTransport(ip))
                }
            }
        }

    /**
     * Immediately commands the Sony camera to exit Wi-Fi Direct / power off its Wi-Fi module
     * over PTP/IP (`SDIO_ControlDeviceB` 0xD308 / 0xD2E8).
     */
    suspend fun turnOffCameraWifi(config: WifiPtpConfig): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openPtpIp(config).use { ip ->
                    ensureSessionOpen(ip)
                    trySonySdioHandshake(ip)
                    val pressPayload = byteArrayOf(0x01, 0x00)
                    sendCommandWithData(
                        ip,
                        PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B,
                        intArrayOf(PtpConstants.CTRL_SONY_WIFI_DIRECT_MODE_OFF),
                        pressPayload,
                    )
                    sendCommandWithData(
                        ip,
                        PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B,
                        intArrayOf(PtpConstants.CTRL_SONY_WIFI_POWER_OFF),
                        pressPayload,
                    )
                    runCatching { executeCommand(ip, PtpConstants.OP_CLOSE_SESSION) }
                    Unit
                }
            }
        }

    private fun ipTransport(ip: OpenIpConnection): SonyRemoteTransport = object : SonyRemoteTransport {
        override fun openSdioSession() {
            ensureSessionOpen(ip)
            trySonySdioHandshake(ip)
        }

        override fun fetchAllExtProps(): List<SonyExtPropDesc> {
            val raw = executeCommand(ip, PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO).data
                ?: error("GetAllExtDevicePropInfo returned empty payload over Wi-Fi")
            return SonyExtPropParser.parseAll(raw)
        }

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            val payload = SonyExtPropParser.encodeValue(dataType, value)
            return sendCommandWithData(ip, PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A, intArrayOf(propCode), payload)
        }

        override fun closeSessionQuietly() {
            runCatching { executeCommand(ip, PtpConstants.OP_CLOSE_SESSION) }
        }
    }

    private fun prepareSonyMediaMode(ip: OpenIpConnection): String {
        val c1 = runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0)) }.getOrNull()?.responseCode ?: -1
        val c2 = runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0)) }.getOrNull()?.responseCode ?: -1
        val ext = runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(0x012C)) }.getOrNull()?.responseCode ?: -1
        val c3 = runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0)) }.getOrNull()?.responseCode ?: -1
        val ct2 = runCatching {
            executeCommand(ip, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 1, 0))
        }.getOrNull()?.responseCode ?: -1
        val ct1 = if (ct2 != PtpConstants.RESP_OK) {
            runCatching {
                executeCommand(ip, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(1, 1, 0))
            }.getOrNull()?.responseCode ?: -1
        } else {
            -1
        }
        return "SDIO(0x%04X,0x%04X,ext=0x%04X,0x%04X) 0x9212=(0x%04X/0x%04X)".format(c1, c2, ext, c3, ct2, ct1)
    }

    private fun closeMediaSessionQuietly(ip: OpenIpConnection) {
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 0, 1)) }
        runCatching { executeCommand(ip, PtpConstants.OP_CLOSE_SESSION) }
    }

    private fun fetchStorageIds(ip: OpenIpConnection): List<Int> {
        val initial = runCatching { executeCommand(ip, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
        val ids = initial?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
        if (ids.isNotEmpty()) return ids

        val devInfo = runCatching {
            executeCommand(ip, PtpConstants.OP_GET_DEVICE_INFO).data?.let { PtpObjectParser.parseDeviceInfo(it) }
        }.getOrNull()

        // Activate Sony SDIO + ContentsTransferMode (0x9212) and poll briefly for storage readiness.
        val diag = prepareSonyMediaMode(ip)
        var lastCode = 0
        for (attempt in 0 until 8) {
            if (attempt > 0) Thread.sleep(250)
            val retry = runCatching { executeCommand(ip, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
            lastCode = retry?.responseCode ?: -1
            val retryIds = retry?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
            if (retryIds.isNotEmpty()) return retryIds
        }

        val vendorOps = devInfo?.operationsSupported
            ?.filter { it >= 0x9000 }
            ?.sorted()
            ?.joinToString(",") { "0x%04X".format(it) }
            ?: "none"
        error(
            "No storage IDs over Wi-Fi PTP/IP (init=0x%04X, retry=0x%04X, $diag, ops=[$vendorOps])"
                .format(initial?.responseCode ?: 0, lastCode),
        )
    }

    private fun trySonySdioHandshake(ip: OpenIpConnection) {
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0)) }
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0)) }
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(0x012C)) }
        runCatching { executeCommand(ip, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0)) }
    }

    private fun collectAllHandles(ip: OpenIpConnection, storageIds: List<Int>): List<Int> {
        val allHandles = mutableListOf<Int>()
        for (storageId in storageIds) {
            // 0x00000000 returns all objects across all folders in storage.
            val allResp = runCatching {
                executeCommand(ip, PtpConstants.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, 0x00000000, 0x00000000))
            }.getOrNull()
            val handles = allResp?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
            if (handles.isNotEmpty()) {
                allHandles.addAll(handles)
                continue
            }

            // Fallback: walk from root directory (0xFFFFFFFF) if camera requires per-folder traversal.
            val queue = ArrayDeque<Int>()
            queue.addLast(0xFFFFFFFF.toInt())
            val seenFolders = HashSet<Int>()
            while (queue.isNotEmpty()) {
                val parent = queue.removeFirst()
                if (!seenFolders.add(parent)) continue
                val childData = runCatching {
                    executeCommand(ip, PtpConstants.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, 0x00000000, parent)).data
                }.getOrNull() ?: continue
                val children = PtpObjectParser.parseUint32Array(childData)
                for (child in children) {
                    val info = runCatching {
                        executeCommand(ip, PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(child)).data
                    }.getOrNull()?.let { PtpObjectParser.parseObjectInfo(child, it) }
                    if (info?.objectFormat == PtpConstants.FORMAT_ASSOCIATION) {
                        queue.addLast(child)
                    } else if (info != null) {
                        allHandles.add(child)
                    }
                }
            }
        }
        return allHandles
    }

    private fun openPtpIpWithRetry(config: WifiPtpConfig, maxAttempts: Int = 3): OpenIpConnection {
        var lastErr: Throwable? = null
        for (attempt in 0 until maxAttempts) {
            if (attempt > 0) Thread.sleep(400L * attempt)
            try {
                return openPtpIp(config)
            } catch (t: Throwable) {
                lastErr = t
                if (t.message?.contains("type=5") != true) throw t
            }
        }
        throw lastErr ?: error("PTP/IP InitCommand failed")
    }

    private fun openPtpIp(config: WifiPtpConfig): OpenIpConnection {
        val port22Open = isTcpPortOpen(config.host, PtpConstants.SSH_ACCESS_AUTHEN_PORT, config.socketFactory, 1_200)
        val port15740Open = isTcpPortOpen(config.host, PtpConstants.PTPIP_DEFAULT_PORT, config.socketFactory, 1_200)

        if (!port22Open && !port15740Open) {
            val extraPorts = listOf(80, 443, 8080, 10000)
                .filter { isTcpPortOpen(config.host, it, config.socketFactory, 600) }
            val extraHint = if (extraPorts.isNotEmpty()) " (open ports: ${extraPorts.joinToString()})" else ""
            error(
                "Cannot reach Sony camera at ${config.host} on port 22 or 15740$extraHint. " +
                    "Enable PC Remote (or Wi-Fi Direct Info) on your camera and confirm phone & camera share the same Wi-Fi/hotspot.",
            )
        }

        val shouldUseSsh = port22Open && config.useAccessAuthenSsh && config.sshUsername.isNotBlank()
        if (!shouldUseSsh && !port15740Open && port22Open) {
            error(
                "Camera at ${config.host} requires Access Authen. (SSH port 22 is open; direct port 15740 is closed). " +
                    "Enable 'Access Authen. (SSH Port 22)' and enter your camera's Access Authen. username & password, or set Access Authen. = Off on the camera.",
            )
        }

        var targetHost = config.host
        var targetPort = PtpConstants.PTPIP_DEFAULT_PORT
        var sshSession: Session? = null

        if (shouldUseSsh) {
            val jsch = JSch()
            val knownHosts = config.knownHostsFile
            if (knownHosts != null) {
                knownHosts.parentFile?.mkdirs()
                if (!knownHosts.exists()) knownHosts.createNewFile()
                jsch.setKnownHosts(knownHosts.absolutePath)
            }
            val session = jsch.getSession(config.sshUsername, config.host, PtpConstants.SSH_ACCESS_AUTHEN_PORT)
            session.setPassword(config.sshPassword)
            if (knownHosts != null) {
                // Trust-on-first-use (TOFU): accept and pin unknown keys, reject changed keys.
                session.userInfo = object : UserInfo {
                    override fun getPassphrase(): String? = null
                    override fun getPassword(): String? = config.sshPassword
                    override fun promptPassword(message: String?): Boolean = true
                    override fun promptPassphrase(message: String?): Boolean = false
                    override fun promptYesNo(message: String?): Boolean = true
                    override fun showMessage(message: String?) = Unit
                }
                session.setConfig(Properties().apply {
                    put("StrictHostKeyChecking", "ask")
                })
            } else {
                session.setConfig(Properties().apply {
                    put("StrictHostKeyChecking", "no")
                })
            }
            config.socketFactory?.let { sf ->
                session.setSocketFactory(object : com.jcraft.jsch.SocketFactory {
                    override fun createSocket(host: String, port: Int): Socket = sf.createSocket(host, port)
                    override fun getInputStream(socket: Socket) = socket.getInputStream()
                    override fun getOutputStream(socket: Socket) = socket.getOutputStream()
                })
            }
            try {
                session.connect(8_000)
            } catch (e: JSchException) {
                val msg = e.message.orEmpty()
                if (msg.contains("HostKey has been changed", ignoreCase = true) ||
                    msg.contains("Remote host identification has changed", ignoreCase = true)
                ) {
                    error(
                        "Camera SSH host key changed for ${config.host} (possible network spoofing or camera reset). " +
                            "Use 'Forget Saved Camera' in Settings if you switched cameras.",
                    )
                }
                error("SSH Access Authen. failed for '${config.sshUsername}' at ${config.host}: ${e.message}")
            }
            targetPort = session.setPortForwardingL(0, "127.0.0.1", PtpConstants.PTPIP_DEFAULT_PORT)
            targetHost = "127.0.0.1"
            sshSession = session
        }

        val factory = if (sshSession == null && config.socketFactory != null) {
            config.socketFactory
        } else {
            SocketFactory.getDefault()
        }

        val cmdSocket = factory.createSocket()
        cmdSocket.connect(InetSocketAddress(targetHost, targetPort), 6_000)
        cmdSocket.soTimeout = 15_000

        return try {
            val cmdIn = DataInputStream(BufferedInputStream(cmdSocket.getInputStream()))
            val cmdOut = cmdSocket.getOutputStream()

            val guidBytes = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
                val id = UUID.nameUUIDFromBytes("SonyCompanion".toByteArray())
                putLong(id.mostSignificantBits)
                putLong(id.leastSignificantBits)
            }.array()
            val nameUtf16 = ("SonyCompanion\u0000").toByteArray(Charsets.UTF_16LE)
            val initLen = 8 + 16 + nameUtf16.size + 4

            val initReq = ByteBuffer.allocate(initLen).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(initLen)
                putInt(PKT_INIT_COMMAND_REQUEST)
                put(guidBytes)
                put(nameUtf16)
                putInt(0x00010000)
            }.array()
            cmdOut.write(initReq)
            cmdOut.flush()

            val (_, ackType, ackPayload) = readPacket(cmdIn)
            if (ackType != PKT_INIT_COMMAND_ACK || ackPayload.size < 4) {
                error("PTP/IP InitCommand failed (type=$ackType)")
            }
            val connectionNumber = ByteBuffer.wrap(ackPayload, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int

            val evtSocket = factory.createSocket()
            evtSocket.connect(InetSocketAddress(targetHost, targetPort), 6_000)
            evtSocket.soTimeout = 15_000
            val evtOut = evtSocket.getOutputStream()
            val evtIn = DataInputStream(BufferedInputStream(evtSocket.getInputStream()))

            val initEvt = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(12)
                putInt(PKT_INIT_EVENT_REQUEST)
                putInt(connectionNumber)
            }.array()
            evtOut.write(initEvt)
            evtOut.flush()

            val (_, evtAckType, _) = readPacket(evtIn)
            if (evtAckType != PKT_INIT_EVENT_ACK) {
                evtSocket.close()
                error("PTP/IP InitEvent failed (type=$evtAckType)")
            }

            OpenIpConnection(cmdSocket, evtSocket, sshSession)
        } catch (t: Throwable) {
            runCatching { cmdSocket.close() }
            runCatching { sshSession?.disconnect() }
            throw t
        }
    }

    private fun probeSsdp(timeoutMs: Int): String? {
        val searchTargets = listOf(
            "urn:schemas-sony-com:service:ScalarWebAPI:1",
            "upnp:rootdevice",
        )
        for (st in searchTargets) {
            val hit = runCatching {
                DatagramSocket().use { socket ->
                    socket.soTimeout = timeoutMs
                    val query = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 1\r\n" +
                            "ST: $st\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    val dest = InetAddress.getByName("239.255.255.250")
                    socket.send(DatagramPacket(query, query.size, dest, 1900))
                    val buf = ByteArray(2048)
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.US_ASCII)
                    if (st.contains("ScalarWebAPI") || text.contains("Sony", ignoreCase = true) || text.contains("ScalarWebAPI", ignoreCase = true)) {
                        packet.address.hostAddress
                    } else null
                }
            }.getOrNull()
            if (hit != null) return hit
        }
        return null
    }

    private suspend fun scanSubnetForCamera(
        subnetPrefix: String,
        socketFactory: SocketFactory?,
    ): String? = coroutineScope {
        val semaphore = Semaphore(48)
        val jobs = (1..254).map { hostOctet ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val candidate = "$subnetPrefix.$hostOctet"
                    if (isLikelySonyHost(candidate, socketFactory, timeoutMs = 260)) {
                        candidate
                    } else null
                }
            }
        }
        jobs.awaitAll().firstOrNull { it != null }
    }

    private fun isLikelySonyHost(host: String, socketFactory: SocketFactory?, timeoutMs: Int): Boolean {
        if (isTcpPortOpen(host, PtpConstants.PTPIP_DEFAULT_PORT, socketFactory, timeoutMs)) return true
        if (isTcpPortOpen(host, 64321, socketFactory, timeoutMs)) return true
        if (!isTcpPortOpen(host, PtpConstants.SSH_ACCESS_AUTHEN_PORT, socketFactory, timeoutMs)) return false

        // Ignore Linux/Windows OpenSSH servers on a home LAN when scanning for Sony Access Authen. SSH.
        val banner = readSshBanner(host, socketFactory, timeoutMs)
        return banner != null &&
            !banner.contains("OpenSSH", ignoreCase = true) &&
            !banner.contains("dropbear", ignoreCase = true)
    }

    private fun readSshBanner(host: String, socketFactory: SocketFactory?, timeoutMs: Int): String? = runCatching {
        val factory = socketFactory ?: SocketFactory.getDefault()
        factory.createSocket().use { socket ->
            socket.connect(InetSocketAddress(host, PtpConstants.SSH_ACCESS_AUTHEN_PORT), timeoutMs)
            socket.soTimeout = timeoutMs
            val buf = ByteArray(96)
            val n = socket.getInputStream().read(buf)
            if (n > 0) String(buf, 0, n, Charsets.US_ASCII).trim() else ""
        }
    }.getOrNull()

    private fun localWifiSubnetPrefixes(): List<String> {
        val prefixes = LinkedHashSet<String>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback || iface.isPointToPoint) continue
            val name = iface.name.lowercase()
            if (name.startsWith("tun") || name.startsWith("tap") || name.startsWith("wg") ||
                name.startsWith("tailscale") || name.startsWith("rmnet") || name.startsWith("ccmni")
            ) {
                continue
            }
            for (addr in iface.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    val parts = host.split('.')
                    if (parts.size == 4) {
                        prefixes.add("${parts[0]}.${parts[1]}.${parts[2]}")
                    }
                }
            }
        }
        return prefixes.toList()
    }

    private fun probePtpPorts(host: String, socketFactory: SocketFactory?, timeoutMs: Int): Set<Int> {
        val open = LinkedHashSet<Int>()
        if (isTcpPortOpen(host, PtpConstants.PTPIP_DEFAULT_PORT, socketFactory, timeoutMs)) {
            open.add(PtpConstants.PTPIP_DEFAULT_PORT)
        }
        if (isTcpPortOpen(host, PtpConstants.SSH_ACCESS_AUTHEN_PORT, socketFactory, timeoutMs)) {
            open.add(PtpConstants.SSH_ACCESS_AUTHEN_PORT)
        }
        return open
    }

    private fun isTcpPortOpen(
        host: String,
        port: Int,
        socketFactory: SocketFactory?,
        timeoutMs: Int,
    ): Boolean = runCatching {
        val factory = socketFactory ?: SocketFactory.getDefault()
        factory.createSocket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    private fun ensureSessionOpen(ip: OpenIpConnection) {
        val resp = executeCommand(ip, PtpConstants.OP_OPEN_SESSION, intArrayOf(1))
        if (resp.responseCode != PtpConstants.RESP_OK && resp.responseCode != PtpConstants.RESP_SESSION_ALREADY_OPEN) {
            error("PTP/IP OpenSession failed with 0x%04X".format(resp.responseCode))
        }
    }

    private fun executeCommand(
        ip: OpenIpConnection,
        opCode: Short,
        params: IntArray = intArrayOf(),
    ): PtpResult {
        val out = ByteArrayOutputStream()
        val respCode = streamCommandData(ip, opCode, params, out) {}
        return PtpResult(respCode, if (out.size() > 0) out.toByteArray() else null)
    }

    private fun sendCommandWithData(
        ip: OpenIpConnection,
        opCode: Short,
        params: IntArray,
        payload: ByteArray,
    ): Int {
        val txId = txCounter.getAndIncrement()
        val reqLen = 8 + 4 + 2 + 4 + params.size * 4
        val reqBuf = ByteBuffer.allocate(reqLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(reqLen)
            putInt(PKT_CMD_REQUEST)
            putInt(2) // dataPhaseInfo = 2 (data out: host -> camera)
            putShort(opCode)
            putInt(txId)
            params.forEach { putInt(it) }
        }.array()
        ip.cmdOut.write(reqBuf)

        val startBuf = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(20)
            putInt(PKT_START_DATA)
            putInt(txId)
            putLong(payload.size.toLong())
        }.array()
        ip.cmdOut.write(startBuf)

        val endLen = 12 + payload.size
        val endBuf = ByteBuffer.allocate(endLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(endLen)
            putInt(PKT_END_DATA)
            putInt(txId)
            put(payload)
        }.array()
        ip.cmdOut.write(endBuf)
        ip.cmdOut.flush()

        while (true) {
            val (_, pktType, respPayload) = readPacket(ip.cmdIn)
            if (pktType == PKT_CMD_RESPONSE) {
                if (respPayload.size < 2) error("Short PTP/IP CmdResponse")
                return ByteBuffer.wrap(respPayload, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            }
        }
    }

    private fun streamCommandData(
        ip: OpenIpConnection,
        opCode: Short,
        params: IntArray,
        destination: OutputStream,
        onProgress: (Long) -> Unit,
    ): Int {
        val txId = txCounter.getAndIncrement()
        val reqLen = 8 + 4 + 2 + 4 + params.size * 4
        val reqBuf = ByteBuffer.allocate(reqLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(reqLen)
            putInt(PKT_CMD_REQUEST)
            putInt(1)
            putShort(opCode)
            putInt(txId)
            params.forEach { putInt(it) }
        }.array()
        ip.cmdOut.write(reqBuf)
        ip.cmdOut.flush()

        var bytesWritten = 0L
        while (true) {
            val (_, pktType, payload) = readPacket(ip.cmdIn)
            when (pktType) {
                PKT_START_DATA -> Unit
                PKT_DATA, PKT_END_DATA -> {
                    if (payload.size > 4) {
                        val chunkLen = payload.size - 4
                        destination.write(payload, 4, chunkLen)
                        bytesWritten += chunkLen
                        onProgress(bytesWritten)
                    }
                }
                PKT_CMD_RESPONSE -> {
                    if (payload.size < 2) error("Short PTP/IP CmdResponse")
                    return ByteBuffer.wrap(payload, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                }
                else -> error("Unexpected PTP/IP packet type: $pktType")
            }
        }
    }

    private fun readPacket(input: DataInputStream): Triple<Int, Int, ByteArray> {
        val header = ByteArray(8)
        input.readFully(header)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val totalLen = buf.int
        val pktType = buf.int
        if (totalLen < 8 || totalLen > 64 * 1024 * 1024) {
            error("Invalid PTP/IP packet length: $totalLen")
        }
        val payload = ByteArray(totalLen - 8)
        if (payload.isNotEmpty()) {
            input.readFully(payload)
        }
        return Triple(totalLen, pktType, payload)
    }

    companion object {
        private const val PKT_INIT_COMMAND_REQUEST = 1
        private const val PKT_INIT_COMMAND_ACK = 2
        private const val PKT_INIT_EVENT_REQUEST = 3
        private const val PKT_INIT_EVENT_ACK = 4
        private const val PKT_CMD_REQUEST = 6
        private const val PKT_CMD_RESPONSE = 7
        private const val PKT_START_DATA = 9
        private const val PKT_DATA = 10
        private const val PKT_END_DATA = 12
    }
}
