package com.sonycompanion.core.ptp

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import com.sonycompanion.core.model.runCatchingCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

enum class CameraMediaKind {
    JPEG,
    RAW,
    VIDEO,
    OTHER,
}

data class CameraMediaItem(
    val objectHandle: Int,
    val filename: String,
    val objectFormat: Int,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val captureDateRaw: String,
    val kind: CameraMediaKind,
    val remoteSlot: Int = 0,
    val remoteContentId: Int = 0,
    val remoteFileId: Int = 0,
    val folder: String = "",
) {
    val isRemoteTransfer: Boolean get() = remoteContentId != 0

    /**
     * Finds a matching `.ARW` companion in [catalog] with the same folder, base filename,
     * and capture timestamp (case-insensitive on folder and filename).
     */
    fun findMatchingArw(catalog: Iterable<CameraMediaItem>): CameraMediaItem? {
        if (folder.isEmpty() || captureDateRaw.isEmpty()) return null
        val targetBase = filename.substringBeforeLast('.', missingDelimiterValue = "")
        if (targetBase.isEmpty()) return null
        return catalog.firstOrNull { candidate ->
            isMatchingArw(candidate, targetBase)
        }
    }

    private fun isMatchingArw(candidate: CameraMediaItem, targetBase: String): Boolean {
        if (candidate.objectHandle == objectHandle || candidate.kind != CameraMediaKind.RAW) return false
        if (!candidate.filename.substringAfterLast('.', "").equals("arw", ignoreCase = true)) return false
        if (!candidate.folder.equals(folder, ignoreCase = true)) return false
        if (candidate.captureDateRaw != captureDateRaw) return false
        return candidate.filename.substringBeforeLast('.', missingDelimiterValue = "")
            .equals(targetBase, ignoreCase = true)
    }

    /**
     * Short format tag for badges (`JPG`, `HIF`, `ARW`, `MP4`, ...), taken from the file extension first
     * so HEIF is not reported as JPEG, then from the PTP object format, then from [kind].
     */
    val formatLabel: String
        get() {
            val ext = filename.substringAfterLast('.', "").uppercase()
            return when {
                ext == "JPEG" -> "JPG"
                ext == "HEIC" || ext == "HEIF" -> ext
                ext.length in 2..4 && ext.all { it.isLetterOrDigit() } -> ext
                objectFormat == PtpConstants.FORMAT_HEIF || objectFormat == PtpConstants.FORMAT_SONY_HEIF -> "HIF"
                else -> when (kind) {
                    CameraMediaKind.RAW -> "RAW"
                    CameraMediaKind.JPEG -> "JPG"
                    CameraMediaKind.VIDEO -> "VIDEO"
                    CameraMediaKind.OTHER -> "FILE"
                }
            }
        }
}

/**
 * Pure Kotlin USB PTP/MTP client using Android's UsbDeviceConnection bulk endpoints.
 * Automatically handles both 'Image Transfer (MTP)' and 'PC Remote' USB modes,
 * multi-packet responses, single-session batch downloads, and direct streaming to MediaStore.
 */
class UsbPtpSession(
    private val context: Context,
    private val diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
    private val dispatchers: AppDispatchers = AppDispatchers.default(),
) {

    private val txCounter = AtomicInteger(1)
    private val sessionMutex = Mutex()
    @Volatile
    private var lastCloseNanos = 0L

    private class OpenConnection(
        val conn: UsbDeviceConnection,
        val intf: UsbInterface,
        val bulkIn: UsbEndpoint,
        val bulkOut: UsbEndpoint,
        val intIn: UsbEndpoint? = null,
        val onClosed: () -> Unit = {},
    ) : AutoCloseable {
        val readBuf = ByteArray(32_768)
        @Volatile
        var eventListener: ((Int) -> Unit)? = null
        @Volatile
        private var closed = false
        private var intThread: Thread? = null

        fun startEventReaderIfSupported() {
            val ep = intIn ?: return
            if (intThread != null) return
            intThread = Thread {
                val buf = ByteArray(ep.maxPacketSize.coerceIn(64, 512))
                while (!closed) {
                    val n = runCatching { conn.bulkTransfer(ep, buf, buf.size, 1_500) }.getOrDefault(-1)
                    if (n >= 12) {
                        val hdr = ByteBuffer.wrap(buf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
                        hdr.int // len
                        val type = hdr.short
                        val code = hdr.short.toInt() and 0xFFFF
                        if (type == PtpConstants.CONTAINER_EVENT) {
                            eventListener?.invoke(code)
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "usb-ptp-evt"
                start()
            }
        }

        override fun close() {
            closed = true
            eventListener = null
            runCatching { intThread?.interrupt() }
            runCatching { conn.releaseInterface(intf) }
            runCatching { conn.close() }
            onClosed()
        }
    }

    private val onClosedCallback: () -> Unit = { lastCloseNanos = System.nanoTime() }

    private fun awaitReopenCooldown() {
        val last = lastCloseNanos
        if (last == 0L) return
        val elapsedMs = (System.nanoTime() - last) / 1_000_000L
        val remaining = USB_REOPEN_COOLDOWN_MS - elapsedMs
        if (remaining > 0L) {
            runCatching { Thread.sleep(remaining) }
        }
    }

    private fun openSonyUsb(device: UsbDevice): OpenConnection {
        awaitReopenCooldown()
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(device)) {
            error("USB permission not granted for ${device.productName ?: device.deviceName}")
        }

        var ptpInterface: UsbInterface? = null
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE) {
                ptpInterface = intf
                break
            }
        }
        if (ptpInterface == null && device.interfaceCount > 0) {
            ptpInterface = device.getInterface(0)
        }
        ptpInterface ?: error("No USB PTP/MTP interface found")

        var bulkIn: UsbEndpoint? = null
        var bulkOut: UsbEndpoint? = null
        var intIn: UsbEndpoint? = null
        for (i in 0 until ptpInterface.endpointCount) {
            val ep = ptpInterface.getEndpoint(i)
            when {
                ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK -> {
                    if (ep.direction == UsbConstants.USB_DIR_IN) bulkIn = ep else bulkOut = ep
                }
                ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && ep.direction == UsbConstants.USB_DIR_IN -> {
                    intIn = ep
                }
            }
        }
        if (bulkIn == null || bulkOut == null) error("Missing USB Bulk IN/OUT endpoints")

        val conn = usbManager.openDevice(device) ?: error("Failed to open USB device")
        if (!conn.claimInterface(ptpInterface, true)) {
            conn.close()
            error("Failed to claim USB interface")
        }
        return OpenConnection(conn, ptpInterface, bulkIn, bulkOut, intIn, onClosed = onClosedCallback)
    }

    /**
     * Opens a persistent USB PTP/MTP endpoint for [MediaSessionActor].
     * Uses non-blocking Sony RemoteTransfer (0x923B-0x923E) when in PC Remote mode,
     * and standard bulk PTP/MTP when in Image Transfer (MTP) mode.
     */
    fun openMediaEndpoint(device: UsbDevice): Pair<PtpEndpoint, MediaSessionSource> {
        val usb = openSonyUsb(device)
        try {
            ensureSessionOpen(usb)
            val devInfo = fetchDeviceInfo(usb)
            val supportsRemoteTransfer = devInfo?.supportsRemoteTransfer == true
            diagnosticsSink.record(
                DiagChannel.USB,
                DiagSeverity.INFO,
                "MediaOpen",
                "VID=0x%04X PID=0x%04X model=${devInfo?.model ?: "?"} remoteTransfer=$supportsRemoteTransfer".format(
                    device.vendorId,
                    device.productId,
                ),
            )

            val source: MediaSessionSource = if (supportsRemoteTransfer) {
                SonySdioProtocol.openSdioHandshake(
                    execute = { op, params, expectOut -> executeCommand(usb, op, params, expectOut) },
                )
                MediaSessionSource.RemoteTransfer(devInfo, slots = listOf(1, 2))
            } else {
                val storageIds = fetchStorageIdsForMedia(usb, devInfo)
                val handles = mutableListOf<Int>()
                for (sid in storageIds) {
                    handles.addAll(collectStorageHandles(usb, sid))
                }
                MediaSessionSource.LegacyPtp(devInfo, handles)
            }

            val endpoint = createEndpoint(
                usb = usb,
                label = "USB(${device.productName ?: device.deviceName})",
                onCloseQuietly = {
                    if (!supportsRemoteTransfer && devInfo?.supportsSonySdio == true) {
                        runCatching {
                            executeCommand(usb, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 0, 1), expectDataOut = false)
                        }
                    }
                    runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION) }
                },
            )
            return endpoint to source
        } catch (t: Throwable) {
            usb.close()
            throw t
        }
    }

    /**
     * Opens a long-lived Sony Remote Control / Live View endpoint over USB-C PTP.
     */
    fun openRemoteEndpoint(device: UsbDevice): Pair<PtpEndpoint, SonyRemoteCapabilities> {
        val usb = openSonyUsb(device)
        try {
            ensureSessionOpen(usb)
            val devInfo = fetchDeviceInfo(usb)
            val sdioVersion = negotiateSdioHandshake(usb)
            val caps = SonyRemoteCapabilities.fromDeviceInfo(
                transportLabel = "USB (${device.productName ?: device.deviceName})",
                devInfo = devInfo,
                sdioVersion = sdioVersion,
            )
            val endpoint = createEndpoint(
                usb = usb,
                label = caps.transportLabel,
                onCloseQuietly = {
                    runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION, expectDataOut = false) }
                },
            )
            return endpoint to caps
        } catch (t: Throwable) {
            runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION, expectDataOut = false) }
            usb.close()
            throw t
        }
    }

    private fun createEndpoint(
        usb: OpenConnection,
        label: String,
        onCloseQuietly: () -> Unit,
    ): PtpEndpoint = object : PtpEndpoint {
        override val label: String = label
        override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
            val res = executeCommand(usb, opCode, params, expectDataOut)
            return PtpResult(res.responseCode, res.data)
        }

        override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
            sendCommandWithData(usb, opCode, params, payload)

        override fun streamData(
            opCode: Short,
            params: IntArray,
            destination: OutputStream,
            onProgress: (Long) -> Unit,
        ): Int = streamCommandData(usb, opCode, params, destination, onProgress)

        override fun setEventListener(listener: ((Int) -> Unit)?) {
            usb.eventListener = listener
            if (listener != null) {
                usb.startEventReaderIfSupported()
            }
        }

        override fun closeQuietly() = onCloseQuietly()

        override fun close() {
            usb.close()
        }
    }

    private fun negotiateSdioHandshake(usb: OpenConnection): Int =
        SonySdioProtocol.negotiateHandshake { op, params, expectOut -> executeCommand(usb, op, params, expectOut) }

    /**
     * Diagnostic probe for USB storage / contents transfer capabilities across MTP and PC Remote modes.
     */
    suspend fun probeContentsProtocol(device: UsbDevice): Result<String> = withContext(dispatchers.io) {
        sessionMutex.withLock {
            runCatchingCancellable {
                openSonyUsb(device).use { usb ->
                    runContentsProtocolProbe(
                        ensureOpen = { ensureSessionOpen(usb) },
                        execute = { op, params, expectOut -> executeCommand(usb, op, params, expectOut) },
                    )
                }
            }
        }
    }

    private fun fetchDeviceInfo(usb: OpenConnection): PtpDeviceInfo? {
        val resp = runCatching { executeCommand(usb, PtpConstants.OP_GET_DEVICE_INFO) }.getOrNull() ?: return null
        return resp.data?.let { PtpObjectParser.parseDeviceInfo(it) }
    }

    private fun prepareSonyMediaMode(usb: OpenConnection) {
        SonySdioProtocol.prepareLegacyMediaMode { op, params, expectOut ->
            executeCommand(usb, op, params, expectOut)
        }
    }

    private fun fetchStorageIdsForMedia(usb: OpenConnection, devInfo: PtpDeviceInfo?): List<Int> {
        val initial = runCatching { executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
        val ids = initial?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
        if (ids.isNotEmpty()) return ids

        prepareSonyMediaMode(usb)
        val (retryIds, lastCode) = SonySdioProtocol.pollStorageIdsWithRetry(
            readStorageIds = {
                runCatching { executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
                    ?.let { PtpResult(it.responseCode, it.data) }
            },
            maxAttempts = 4,
        )
        if (retryIds.isNotEmpty()) return retryIds
        val vendorOps = devInfo?.operationsSupported
            ?.filter { it >= 0x9000 }
            ?.sorted()
            ?.joinToString(",") { "0x%04X".format(it) }
            ?: "none"
        error(
            "No storage IDs over USB (init=0x%04X, retry=0x%04X, ops=[$vendorOps])"
                .format(initial?.responseCode ?: 0, lastCode),
        )
    }

    private fun collectStorageHandles(usb: OpenConnection, storageId: Int): List<Int> =
        PtpObjectParser.collectStorageHandles(
            storageIds = listOf(storageId),
            getHandles = { sid, parentHandle ->
                runCatching {
                    executeCommand(
                        usb,
                        PtpConstants.OP_GET_OBJECT_HANDLES,
                        intArrayOf(sid, 0x00000000, parentHandle),
                    ).data
                }.getOrNull()?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
            },
            getObjectInfo = { child ->
                runCatching {
                    executeCommand(usb, PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(child)).data
                }.getOrNull()?.let { PtpObjectParser.parseObjectInfo(child, it) }
            },
        )

    /**
     * Probes Sony PC Remote mode (0x9201 -> 0x9202 -> 0x9209) to dump supported extended property IDs.
     */
    suspend fun probePcRemoteProperties(device: UsbDevice): Result<String> = withContext(dispatchers.io) {
        sessionMutex.withLock {
            runCatchingCancellable {
                openSonyUsb(device).use { usb ->
                    ensureSessionOpen(usb)
                    val sb = StringBuilder()

                    val c1 = executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), expectDataOut = false)
                    sb.appendLine("SDIO_Connect(1): code=0x%04X".format(c1.responseCode))
                    val c2 = executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), expectDataOut = false)
                    sb.appendLine("SDIO_Connect(2): code=0x%04X".format(c2.responseCode))

                    val extInfo = executeCommand(usb, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(0x012C))
                    sb.appendLine("SDIO_GetExtDeviceInfo: code=0x%04X, bytes=${extInfo.data?.size ?: 0}".format(extInfo.responseCode))

                    val c3 = executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), expectDataOut = false)
                    sb.appendLine("SDIO_Connect(3): code=0x%04X".format(c3.responseCode))

                    val propResp = executeCommand(usb, PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO)
                    val raw = propResp.data
                    sb.appendLine("GetAllExtDevicePropInfo: code=0x%04X, bytes=${raw?.size ?: 0}".format(propResp.responseCode))
                    if (raw != null && raw.size > 8) {
                        val props = SonyExtPropParser.parseAll(raw)
                        sb.appendLine(SonyPictureProfileApplier.formatFullPropDump(props))
                    }
                    sb.toString().trim()
                }
            }
        }
    }

    /**
     * Opens a transient USB PTP session under [sessionMutex] and invokes [block]
     * against a [SonyRemoteTransport] before releasing the USB interface.
     */
    suspend fun <T> withRemoteTransport(
        device: UsbDevice,
        block: (SonyRemoteTransport) -> T,
    ): Result<T> = withContext(dispatchers.io) {
        sessionMutex.withLock {
            runCatchingCancellable {
                openSonyUsb(device).use { usb ->
                    block(usbTransport(usb))
                }
            }
        }
    }

    private fun usbTransport(usb: OpenConnection): SonyRemoteTransport =
        SonySdioProtocol.createRemoteTransport(
            transportName = "USB",
            ensureSessionOpen = { ensureSessionOpen(usb) },
            execute = { op, params, expectOut -> executeCommand(usb, op, params, expectOut) },
            sendCommandWithData = { op, params, payload -> sendCommandWithData(usb, op, params, payload) },
        )

    private fun sendCommandWithData(
        usb: OpenConnection,
        opCode: Short,
        params: IntArray,
        payload: ByteArray,
    ): Int {
        val txId = txCounter.getAndIncrement()
        val cmdLen = 12 + params.size * 4
        val cmdBuf = ByteBuffer.allocate(cmdLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(cmdLen)
            putShort(PtpConstants.CONTAINER_COMMAND)
            putShort(opCode)
            putInt(txId)
            params.forEach { putInt(it) }
        }.array()
        val sentCmd = usb.conn.bulkTransfer(usb.bulkOut, cmdBuf, cmdBuf.size, 5_000)
        if (sentCmd != cmdBuf.size) ioError("USB bulk OUT command failed ($sentCmd/${cmdBuf.size})")

        val dataLen = 12 + payload.size
        val dataBuf = ByteBuffer.allocate(dataLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(dataLen)
            putShort(PtpConstants.CONTAINER_DATA)
            putShort(opCode)
            putInt(txId)
            put(payload)
        }.array()
        val sentData = usb.conn.bulkTransfer(usb.bulkOut, dataBuf, dataBuf.size, 5_000)
        if (sentData != dataBuf.size) ioError("USB bulk OUT data failed ($sentData/${dataBuf.size})")

        val respBuf = ByteArray(512)
        val respLen = usb.conn.bulkTransfer(usb.bulkIn, respBuf, respBuf.size, 5_000)
        if (respLen < 12) ioError("Missing PTP Response container ($respLen)")
        val respHdr = ByteBuffer.wrap(respBuf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        respHdr.int
        respHdr.short
        return respHdr.short.toInt() and 0xFFFF
    }

    private fun ensureSessionOpen(usb: OpenConnection) {
        val resp = try {
            executeCommand(usb, PtpConstants.OP_OPEN_SESSION, intArrayOf(1))
        } catch (firstErr: IOException) {
            // Sony Alpha bodies occasionally fail the very first bulk OUT (-1) right after a prior interface release.
            if (firstErr.message?.contains("USB bulk OUT failed (-1/") == true) {
                runCatching { Thread.sleep(USB_OPEN_RETRY_MS) }
                executeCommand(usb, PtpConstants.OP_OPEN_SESSION, intArrayOf(1))
            } else {
                throw firstErr
            }
        }
        if (resp.responseCode != PtpConstants.RESP_OK && resp.responseCode != PtpConstants.RESP_SESSION_ALREADY_OPEN) {
            error("OpenSession failed with 0x%04X".format(resp.responseCode))
        }
    }

    private fun executeCommand(
        usb: OpenConnection,
        opCode: Short,
        params: IntArray = intArrayOf(),
        expectDataOut: Boolean = false,
    ): PtpResult {
        val out = if (expectDataOut) null else PreSizedByteArrayOutputStream()
        val respCode = streamCommandData(usb, opCode, params, out) {}
        return PtpResult(respCode, if (out != null && out.size() > 0) out.toExactByteArray() else null)
    }

    private fun streamCommandData(
        usb: OpenConnection,
        opCode: Short,
        params: IntArray,
        destination: OutputStream?,
        onProgress: (Long) -> Unit,
    ): Int {
        val txId = txCounter.getAndIncrement()
        val cmdLen = 12 + params.size * 4
        val cmdBuf = ByteBuffer.allocate(cmdLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(cmdLen)
            putShort(PtpConstants.CONTAINER_COMMAND)
            putShort(opCode)
            putInt(txId)
            params.forEach { putInt(it) }
        }.array()

        val sent = usb.conn.bulkTransfer(usb.bulkOut, cmdBuf, cmdBuf.size, 5_000)
        if (sent != cmdBuf.size) ioError("USB bulk OUT failed ($sent/${cmdBuf.size})")

        val readBuf = usb.readBuf
        val firstLen = usb.conn.bulkTransfer(usb.bulkIn, readBuf, readBuf.size, 10_000)
        if (firstLen < 12) ioError("USB bulk IN header short read ($firstLen)")

        val hdr = ByteBuffer.wrap(readBuf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        val containerLen = hdr.int.toLong() and 0xFFFFFFFFL
        val containerType = hdr.short
        val containerCode = hdr.short.toInt() and 0xFFFF
        hdr.int // txId

        if (containerType == PtpConstants.CONTAINER_RESPONSE) {
            return containerCode
        }
        if (containerType != PtpConstants.CONTAINER_DATA) {
            error("Unexpected PTP container type: $containerType")
        }

        if (destination is PreSizedByteArrayOutputStream && containerLen - 12L in 1L..8_388_608L) {
            destination.ensureCapacity((containerLen - 12L).toInt())
        }

        val initialPayload = minOf(
            (firstLen - 12).toLong(),
            (containerLen - 12L).coerceAtLeast(0L),
        ).toInt()
        if (initialPayload > 0) {
            destination?.write(readBuf, 12, initialPayload)
        }
        var totalRead = firstLen.toLong()
        onProgress((totalRead - 12).coerceAtLeast(0))

        // If the camera packed a trailing RESPONSE container into the same first packet
        if (firstLen.toLong() > containerLen && firstLen.toLong() - containerLen >= 12) {
            val respHdr = ByteBuffer.wrap(readBuf, containerLen.toInt(), 12).order(ByteOrder.LITTLE_ENDIAN)
            respHdr.int
            val trailingType = respHdr.short
            val trailingCode = respHdr.short.toInt() and 0xFFFF
            if (trailingType == PtpConstants.CONTAINER_RESPONSE) {
                return trailingCode
            }
        }

        while (totalRead < containerLen) {
            val n = usb.conn.bulkTransfer(usb.bulkIn, readBuf, readBuf.size, 15_000)
            if (n <= 0) ioError("USB bulk IN interrupted at $totalRead/$containerLen")
            val remainingLong = containerLen - totalRead
            val dataBytes = minOf(n.toLong(), remainingLong).toInt()
            if (dataBytes > 0) {
                destination?.write(readBuf, 0, dataBytes)
            }
            totalRead += n
            onProgress((totalRead - 12).coerceAtLeast(0))
            if (n.toLong() > remainingLong && n.toLong() - remainingLong >= 12L) {
                val respHdr = ByteBuffer.wrap(readBuf, dataBytes, 12).order(ByteOrder.LITTLE_ENDIAN)
                respHdr.int
                val trailingType = respHdr.short
                val trailingCode = respHdr.short.toInt() and 0xFFFF
                if (trailingType == PtpConstants.CONTAINER_RESPONSE) {
                    return trailingCode
                }
            }
        }

        // Read trailing Response container (retry once if USB bulk endpoint sends a 0-byte ZLP)
        val respBuf = ByteArray(512)
        var respLen = usb.conn.bulkTransfer(usb.bulkIn, respBuf, respBuf.size, 5_000)
        if (respLen == 0) {
            diagnosticsSink.record(DiagChannel.USB, DiagSeverity.PROTO, "BulkIN", "0-byte ZLP received; retrying trailing response")
            respLen = usb.conn.bulkTransfer(usb.bulkIn, respBuf, respBuf.size, 5_000)
        }
        if (respLen < 12) ioError("Missing trailing PTP Response container ($respLen)")
        val respHdr = ByteBuffer.wrap(respBuf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        respHdr.int
        respHdr.short
        return respHdr.short.toInt() and 0xFFFF
    }

    private fun ioError(message: String): Nothing = throw IOException(message)

    companion object {
        private const val USB_REOPEN_COOLDOWN_MS = 220L
        private const val USB_OPEN_RETRY_MS = 180L
    }
}

internal fun runContentsProtocolProbe(
    ensureOpen: () -> Unit,
    execute: (opCode: Short, params: IntArray, expectDataOut: Boolean) -> PtpResult,
): String {
    var sessionOpened = false
    var enteredSonyMediaMode = false
    try {
        ensureOpen()
        sessionOpened = true
        val devInfo = runCatching { execute(PtpConstants.OP_GET_DEVICE_INFO, intArrayOf(), false) }
            .getOrNull()?.data?.let { PtpObjectParser.parseDeviceInfo(it) }
        val s1 = runCatching { execute(PtpConstants.OP_GET_STORAGE_IDS, intArrayOf(), false) }.getOrNull()
        val ids1 = s1?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()

        var activeIds = ids1
        var s2Result: PtpResult? = null
        if (devInfo?.supportsSonySdio == true) {
            enteredSonyMediaMode = true
            SonySdioProtocol.prepareLegacyMediaMode(execute)
            val s2 = runCatching { execute(PtpConstants.OP_GET_STORAGE_IDS, intArrayOf(), false) }.getOrNull()
            s2Result = s2?.let { PtpResult(it.responseCode, it.data) }
            val ids2 = s2?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
            if (ids2.isNotEmpty()) activeIds = ids2
        }
        val extras = buildList {
            if (activeIds.isNotEmpty()) {
                val sid = activeIds.first()
                val handles = PtpObjectParser.collectStorageHandles(
                    storageIds = listOf(sid),
                    getHandles = { storageId, parentHandle ->
                        runCatching {
                            execute(
                                PtpConstants.OP_GET_OBJECT_HANDLES,
                                intArrayOf(storageId, 0x00000000, parentHandle),
                                false,
                            ).data
                        }.getOrNull()?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
                    },
                    getObjectInfo = { child ->
                        runCatching {
                            execute(PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(child), false).data
                        }.getOrNull()?.let { PtpObjectParser.parseObjectInfo(child, it) }
                    },
                )
                add("Handles(0x%08X): count=${handles.size}".format(sid))
                handles.lastOrNull()?.let { h ->
                    val th = runCatching { execute(PtpConstants.OP_GET_THUMB, intArrayOf(h), false) }.getOrNull()
                    add("Sample GetThumb(0x%08X): code=0x%04X bytes=${th?.data?.size ?: 0}".format(h, th?.responseCode ?: 0))
                }
            }
        }
        return SonySdioProtocol.formatContentsProtocolProbe(
            devInfo = devInfo,
            initialStorage = s1?.let { PtpResult(it.responseCode, it.data) },
            postSdioStorage = s2Result,
            extraLines = extras,
        )
    } finally {
        if (enteredSonyMediaMode) {
            runCatching {
                execute(PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 0, 1), false)
            }
        }
        if (sessionOpened) {
            runCatching { execute(PtpConstants.OP_CLOSE_SESSION, intArrayOf(), false) }
        }
    }
}
