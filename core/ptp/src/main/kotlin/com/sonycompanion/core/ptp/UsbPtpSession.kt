package com.sonycompanion.core.ptp

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.sonycompanion.core.model.CreativeLookPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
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
    val thumbnailBytes: ByteArray? = null,
    val remoteSlot: Int = 0,
    val remoteContentId: Int = 0,
    val remoteFileId: Int = 0,
) {
    val isRemoteTransfer: Boolean get() = remoteContentId != 0
}

/**
 * Pure Kotlin USB PTP/MTP client using Android's UsbDeviceConnection bulk endpoints.
 * Automatically handles both 'Image Transfer (MTP)' and 'PC Remote' USB modes,
 * multi-packet responses, single-session batch downloads, and direct streaming to MediaStore.
 */
class UsbPtpSession(private val context: Context) {

    private val txCounter = AtomicInteger(1)

    private data class OpenConnection(
        val conn: UsbDeviceConnection,
        val intf: UsbInterface,
        val bulkIn: UsbEndpoint,
        val bulkOut: UsbEndpoint,
    ) : AutoCloseable {
        override fun close() {
            runCatching { conn.releaseInterface(intf) }
            runCatching { conn.close() }
        }
    }

    private fun openSonyUsb(device: UsbDevice): OpenConnection {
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
        for (i in 0 until ptpInterface.endpointCount) {
            val ep = ptpInterface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_IN) bulkIn = ep else bulkOut = ep
            }
        }
        if (bulkIn == null || bulkOut == null) error("Missing USB Bulk IN/OUT endpoints")

        val conn = usbManager.openDevice(device) ?: error("Failed to open USB device")
        if (!conn.claimInterface(ptpInterface, true)) {
            conn.close()
            error("Failed to claim USB interface")
        }
        return OpenConnection(conn, ptpInterface, bulkIn, bulkOut)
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
            val supportsRemoteTransfer = devInfo != null &&
                (PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST.toInt() and 0xFFFF) in devInfo.operationsSupported &&
                (PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST.toInt() and 0xFFFF) in devInfo.operationsSupported &&
                (PtpConstants.OP_SONY_GET_CONTENTS_DATA.toInt() and 0xFFFF) in devInfo.operationsSupported &&
                (PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA.toInt() and 0xFFFF) in devInfo.operationsSupported

            val source: MediaSessionSource = if (supportsRemoteTransfer) {
                runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), expectDataOut = false) }
                runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), expectDataOut = false) }
                runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(0x012C)) }
                runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), expectDataOut = false) }
                MediaSessionSource.RemoteTransfer(devInfo, slots = listOf(1))
            } else {
                val storageIds = fetchStorageIdsForMedia(usb, devInfo)
                val handles = mutableListOf<Int>()
                for (sid in storageIds) {
                    handles.addAll(collectStorageHandles(usb, sid))
                }
                MediaSessionSource.LegacyPtp(devInfo, handles)
            }

            val endpoint = object : PtpEndpoint {
                override val label: String = "USB(${device.productName ?: device.deviceName})"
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

                override fun closeQuietly() {
                    if (!supportsRemoteTransfer && devInfo?.supportsSonySdio == true) {
                        runCatching {
                            executeCommand(usb, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 0, 1), expectDataOut = false)
                        }
                    }
                    runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION) }
                }

                override fun close() {
                    usb.close()
                }
            }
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
            val endpoint = object : PtpEndpoint {
                override val label: String = caps.transportLabel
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

                override fun closeQuietly() {
                    runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION, expectDataOut = false) }
                }

                override fun close() {
                    usb.close()
                }
            }
            return endpoint to caps
        } catch (t: Throwable) {
            runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION, expectDataOut = false) }
            usb.close()
            throw t
        }
    }

    private fun negotiateSdioHandshake(usb: OpenConnection): Int {
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), expectDataOut = false) }
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), expectDataOut = false) }
        val v3Resp = runCatching {
            executeCommand(usb, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V3))
        }.getOrNull()
        val version = if (v3Resp?.responseCode == PtpConstants.RESP_OK) {
            PtpConstants.SDIO_PROTOCOL_V3
        } else {
            val v2Resp = runCatching {
                executeCommand(usb, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(PtpConstants.SDIO_PROTOCOL_V2))
            }.getOrNull()
            if (v2Resp?.responseCode == PtpConstants.RESP_OK) PtpConstants.SDIO_PROTOCOL_V2 else PtpConstants.SDIO_PROTOCOL_V3
        }
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), expectDataOut = false) }
        return version
    }

    suspend fun listCameraMedia(
        device: UsbDevice,
        onBatchLoaded: suspend (List<CameraMediaItem>) -> Unit = {},
    ): Result<List<CameraMediaItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                openSonyUsb(device).use { usb ->
                    ensureSessionOpen(usb)
                    val devInfo = fetchDeviceInfo(usb)
                    val storageIds = fetchStorageIdsForMedia(usb, devInfo)

                    val items = mutableListOf<CameraMediaItem>()
                    val seenHandles = HashSet<Int>()
                    var pendingEmit = 0

                    for (storageId in storageIds) {
                        val handles = collectStorageHandles(usb, storageId)
                        for (handle in handles.reversed()) {
                            if (!seenHandles.add(handle)) continue
                            val infoResp = runCatching {
                                executeCommand(usb, PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(handle))
                            }.getOrNull() ?: continue
                            val infoData = infoResp.data ?: continue
                            val parsed = PtpObjectParser.parseObjectInfo(handle, infoData) ?: continue
                            if (parsed.objectFormat == PtpConstants.FORMAT_ASSOCIATION) continue

                            items.add(parsed)
                            pendingEmit++
                            if (pendingEmit >= 50) {
                                onBatchLoaded(items.toList())
                                pendingEmit = 0
                            }
                        }
                    }

                    items.sortByDescending { it.captureDateRaw.ifBlank { "%010d".format(it.objectHandle) } }
                    if (pendingEmit > 0 || items.isNotEmpty()) {
                        onBatchLoaded(items.toList())
                    }

                    // Pass 2: Stream thumbnails progressively (newest first) over the same open USB session.
                    var thumbBatch = 0
                    var thumbSuccessCount = 0
                    var firstThumbErr: Int? = null
                    for (i in items.indices) {
                        val item = items[i]
                        if (item.kind == CameraMediaKind.OTHER) continue
                        val thumbResp = runCatching {
                            executeCommand(usb, PtpConstants.OP_GET_THUMB, intArrayOf(item.objectHandle))
                        }.getOrNull()
                        val thumbBytes = thumbResp?.data
                        if (thumbResp != null && thumbResp.responseCode != PtpConstants.RESP_OK && firstThumbErr == null) {
                            firstThumbErr = thumbResp.responseCode
                        }
                        if (thumbBytes != null && thumbBytes.isNotEmpty()) {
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
                    if (thumbSuccessCount == 0 && firstThumbErr != null) {
                        error("Loaded ${items.size} files, but GetThumb (0x100A) returned 0x%04X".format(firstThumbErr))
                    }
                    items.toList()
                }
            }
        }

    /**
     * Streams multiple objects in a single open USB PTP session so we never tear down
     * and reopen the interface between files.
     */
    suspend fun downloadObjects(
        device: UsbDevice,
        items: List<CameraMediaItem>,
        onItemStart: (index: Int, item: CameraMediaItem) -> Unit,
        saveItem: suspend (item: CameraMediaItem, writer: suspend (OutputStream) -> Unit) -> Result<Unit>,
    ): Pair<Int, String?> = withContext(Dispatchers.IO) {
        var savedCount = 0
        var lastError: String? = null
        try {
            openSonyUsb(device).use { usb ->
                ensureSessionOpen(usb)
                val devInfo = fetchDeviceInfo(usb)
                if (devInfo?.supportsSonySdio == true) {
                    prepareSonyMediaMode(usb)
                }
                items.forEachIndexed { idx, item ->
                    onItemStart(idx, item)
                    val res = saveItem(item) { out ->
                        val code = streamCommandData(
                            usb,
                            PtpConstants.OP_GET_OBJECT,
                            intArrayOf(item.objectHandle),
                            out,
                        ) {}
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
            }
        } catch (t: Throwable) {
            lastError = t.message ?: "USB transfer failed"
        }
        savedCount to lastError
    }

    suspend fun downloadObject(
        device: UsbDevice,
        objectHandle: Int,
        destination: OutputStream,
        onProgress: (bytesCopied: Long) -> Unit = {},
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            openSonyUsb(device).use { usb ->
                ensureSessionOpen(usb)
                streamCommandData(usb, PtpConstants.OP_GET_OBJECT, intArrayOf(objectHandle), destination, onProgress)
            }
        }
    }

    /**
     * Fetches preview bytes and EXIF metadata for the photo viewer.
     * Uses OP_GET_PARTIAL_OBJECT (0x101B) when supported for fast header-only EXIF on large RAW/JPEG,
     * and fetches full JPEG when requested.
     */
    suspend fun fetchViewerData(
        device: UsbDevice,
        item: CameraMediaItem,
        fetchFullJpeg: Boolean = true,
    ): Result<Pair<ByteArray?, MediaExifMetadata>> = withContext(Dispatchers.IO) {
        runCatching {
            openSonyUsb(device).use { usb ->
                ensureSessionOpen(usb)
                val devInfo = fetchDeviceInfo(usb)
                if (devInfo?.supportsSonySdio == true) {
                    prepareSonyMediaMode(usb)
                }

                var previewBytes: ByteArray? = null
                var exifBytes: ByteArray? = null

                if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && item.sizeBytes <= 40L * 1024 * 1024) {
                    val out = ByteArrayOutputStream()
                    val code = streamCommandData(usb, PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
                    if (code == PtpConstants.RESP_OK && out.size() > 0) {
                        previewBytes = out.toByteArray()
                        exifBytes = previewBytes
                    }
                }

                if (exifBytes == null && devInfo?.supportsPartialObject == true && item.kind != CameraMediaKind.VIDEO) {
                    val headerLen = minOf(item.sizeBytes, 131_072L).toInt().coerceAtLeast(1)
                    val partialResp = runCatching {
                        executeCommand(
                            usb,
                            PtpConstants.OP_GET_PARTIAL_OBJECT,
                            intArrayOf(item.objectHandle, 0, headerLen),
                        )
                    }.getOrNull()
                    if (partialResp?.responseCode == PtpConstants.RESP_OK && partialResp.data != null) {
                        exifBytes = partialResp.data
                    }
                }

                if (previewBytes == null) {
                    previewBytes = item.thumbnailBytes ?: runCatching {
                        executeCommand(usb, PtpConstants.OP_GET_THUMB, intArrayOf(item.objectHandle)).data
                    }.getOrNull()
                    if (exifBytes == null) exifBytes = previewBytes
                }

                val meta = if (exifBytes != null) {
                    MediaMetadataExtractor.extract(exifBytes, item.width, item.height)
                } else {
                    MediaExifMetadata(
                        dimensions = if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else null,
                    )
                }
                previewBytes to meta
            }
        }
    }

    /**
     * Diagnostic probe for USB storage / contents transfer capabilities across MTP and PC Remote modes.
     */
    suspend fun probeContentsProtocol(device: UsbDevice): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            openSonyUsb(device).use { usb ->
                ensureSessionOpen(usb)
                val sb = StringBuilder()
                val devInfo = fetchDeviceInfo(usb)
                sb.appendLine("Model: ${devInfo?.model ?: "?"} | SDIO=${devInfo?.supportsSonySdio} | PartialObj=${devInfo?.supportsPartialObject}")
                sb.appendLine("Ops(${devInfo?.operationsSupported?.size ?: 0}): ${devInfo?.operationsSupported?.sorted()?.joinToString { "0x%04X".format(it) } ?: "none"}")

                val s1 = runCatching { executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
                val ids1 = s1?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
                sb.appendLine("Initial GetStorageIDs: code=0x%04X ids=${ids1.map { "0x%08X".format(it) }}".format(s1?.responseCode ?: 0))

                var activeIds = ids1
                if (devInfo?.supportsSonySdio == true) {
                    prepareSonyMediaMode(usb)
                    val s2 = runCatching { executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
                    val ids2 = s2?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
                    sb.appendLine("Post-SDIO GetStorageIDs: code=0x%04X ids=${ids2.map { "0x%08X".format(it) }}".format(s2?.responseCode ?: 0))
                    if (ids2.isNotEmpty()) activeIds = ids2
                }
                if (activeIds.isNotEmpty()) {
                    val handles = collectStorageHandles(usb, activeIds.first())
                    sb.appendLine("Handles(0x%08X): count=${handles.size}".format(activeIds.first()))
                    handles.lastOrNull()?.let { h ->
                        val th = runCatching { executeCommand(usb, PtpConstants.OP_GET_THUMB, intArrayOf(h)) }.getOrNull()
                        sb.appendLine("Sample GetThumb(0x%08X): code=0x%04X bytes=${th?.data?.size ?: 0}".format(h, th?.responseCode ?: 0))
                    }
                }
                sb.toString().trim()
            }
        }
    }

    private fun fetchDeviceInfo(usb: OpenConnection): PtpDeviceInfo? {
        val resp = runCatching { executeCommand(usb, PtpConstants.OP_GET_DEVICE_INFO) }.getOrNull() ?: return null
        return resp.data?.let { PtpObjectParser.parseDeviceInfo(it) }
    }

    private fun prepareSonyMediaMode(usb: OpenConnection) {
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), expectDataOut = false) }
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), expectDataOut = false) }
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(0x012C)) }
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), expectDataOut = false) }
        runCatching { executeCommand(usb, PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE, intArrayOf(2, 1, 0), expectDataOut = false) }
    }

    private fun fetchStorageIdsForMedia(usb: OpenConnection, devInfo: PtpDeviceInfo?): List<Int> {
        val initial = runCatching { executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
        val ids = initial?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
        if (ids.isNotEmpty()) return ids

        prepareSonyMediaMode(usb)
        var lastCode = 0
        for (attempt in 0 until 4) {
            if (attempt > 0) Thread.sleep(250)
            val retry = runCatching { executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS) }.getOrNull()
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
            "No storage IDs over USB (init=0x%04X, retry=0x%04X, ops=[$vendorOps])"
                .format(initial?.responseCode ?: 0, lastCode),
        )
    }

    private fun collectStorageHandles(usb: OpenConnection, storageId: Int): List<Int> {
        // 0x00000000 asks for all handles across all folders in storage.
        val flatResp = runCatching {
            executeCommand(usb, PtpConstants.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, 0x00000000, 0x00000000))
        }.getOrNull()
        val flatHandles = flatResp?.data?.let { PtpObjectParser.parseUint32Array(it) }.orEmpty()
        if (flatHandles.isNotEmpty()) {
            return flatHandles
        }

        // Fallback: recursive folder walk starting at root (0xFFFFFFFF).
        val result = mutableListOf<Int>()
        val queue = ArrayDeque<Int>()
        queue.addLast(0xFFFFFFFF.toInt())
        val seenFolders = HashSet<Int>()
        while (queue.isNotEmpty()) {
            val parent = queue.removeFirst()
            if (!seenFolders.add(parent)) continue
            val childData = runCatching {
                executeCommand(usb, PtpConstants.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, 0x00000000, parent)).data
            }.getOrNull() ?: continue
            val children = PtpObjectParser.parseUint32Array(childData)
            for (child in children) {
                val info = runCatching {
                    executeCommand(usb, PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(child)).data
                }.getOrNull()?.let { PtpObjectParser.parseObjectInfo(child, it) }
                if (info?.objectFormat == PtpConstants.FORMAT_ASSOCIATION) {
                    queue.addLast(child)
                } else if (info != null) {
                    result.add(child)
                }
            }
        }
        return result
    }

    /**
     * Probes Sony PC Remote mode (0x9201 -> 0x9202 -> 0x9209) to dump supported extended property IDs.
     */
    suspend fun probePcRemoteProperties(device: UsbDevice): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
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
                    sb.appendLine("Parsed ${props.size} properties:")
                    val candidates = props.filter { p ->
                        (p.minValue == -9L && p.maxValue == 9L) ||
                            (p.minValue == 0L && p.maxValue == 9L) ||
                            (p.minValue == 1L && p.maxValue == 5L) ||
                            (p.dataType == SonyExtPropParser.DTC_UINT16 && p.enumCount in 8..20)
                    }
                    sb.appendLine("CreativeLook candidates (${candidates.size}):")
                    candidates.forEach { p ->
                        sb.appendLine(
                            "  0x%04X type=0x%04X gs=%d en=%d cur=%s range=[%s..%s] enum=%d".format(
                                p.propCode, p.dataType, p.getSet, p.isEnabled, p.currentValue, p.minValue, p.maxValue, p.enumCount,
                            ),
                        )
                    }
                }
                sb.toString().trim()
            }
        }
    }

    suspend fun probeCreativeLookProperties(device: UsbDevice): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            openSonyUsb(device).use { usb ->
                SonyCreativeLookApplier.probe(usbTransport(usb))
            }
        }
    }

    suspend fun applyCreativeLookPreset(
        device: UsbDevice,
        preset: CreativeLookPreset,
        capturePrevious: Boolean = true,
    ): Result<ApplyPresetResult> = withContext(Dispatchers.IO) {
        runCatching {
            openSonyUsb(device).use { usb ->
                SonyCreativeLookApplier.applyPreset(usbTransport(usb), preset, capturePrevious)
            }
        }
    }

    suspend fun resetCreativeLookToDefaults(device: UsbDevice): Result<ApplyPresetResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                openSonyUsb(device).use { usb ->
                    SonyCreativeLookApplier.resetActiveLookToDefaults(usbTransport(usb))
                }
            }
        }

    suspend fun readCurrentCreativeLook(device: UsbDevice): Result<CreativeLookPreset> =
        withContext(Dispatchers.IO) {
            runCatching {
                openSonyUsb(device).use { usb ->
                    SonyCreativeLookApplier.readCurrentLook(usbTransport(usb))
                }
            }
        }

    private fun usbTransport(usb: OpenConnection): SonyRemoteTransport = object : SonyRemoteTransport {
        override fun openSdioSession() {
            ensureSessionOpen(usb)
            executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(1, 0, 0), expectDataOut = false)
            executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(2, 0, 0), expectDataOut = false)
            executeCommand(usb, PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO, intArrayOf(0x012C))
            executeCommand(usb, PtpConstants.OP_SONY_SDIO_CONNECT, intArrayOf(3, 0, 0), expectDataOut = false)
        }

        override fun fetchAllExtProps(): List<SonyExtPropDesc> {
            val raw = executeCommand(usb, PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO).data
                ?: error("GetAllExtDevicePropInfo returned empty payload over USB")
            return SonyExtPropParser.parseAll(raw)
        }

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            val payload = SonyExtPropParser.encodeValue(dataType, value)
            return sendCommandWithData(usb, PtpConstants.OP_SONY_SET_CONTROL_DEVICE_A, intArrayOf(propCode), payload)
        }

        override fun closeSessionQuietly() {
            runCatching { executeCommand(usb, PtpConstants.OP_CLOSE_SESSION, expectDataOut = false) }
        }
    }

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
        if (sentCmd != cmdBuf.size) error("USB bulk OUT command failed ($sentCmd/${cmdBuf.size})")

        val dataLen = 12 + payload.size
        val dataBuf = ByteBuffer.allocate(dataLen).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(dataLen)
            putShort(PtpConstants.CONTAINER_DATA)
            putShort(opCode)
            putInt(txId)
            put(payload)
        }.array()
        val sentData = usb.conn.bulkTransfer(usb.bulkOut, dataBuf, dataBuf.size, 5_000)
        if (sentData != dataBuf.size) error("USB bulk OUT data failed ($sentData/${dataBuf.size})")

        val respBuf = ByteArray(512)
        val respLen = usb.conn.bulkTransfer(usb.bulkIn, respBuf, respBuf.size, 5_000)
        if (respLen < 12) error("Missing PTP Response container ($respLen)")
        val respHdr = ByteBuffer.wrap(respBuf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        respHdr.int
        respHdr.short
        return respHdr.short.toInt() and 0xFFFF
    }

    private fun ensureSessionOpen(usb: OpenConnection) {
        val resp = executeCommand(usb, PtpConstants.OP_OPEN_SESSION, intArrayOf(1))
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
        val out = ByteArrayOutputStream()
        val respCode = streamCommandData(usb, opCode, params, if (expectDataOut) null else out) {}
        return PtpResult(respCode, if (out.size() > 0) out.toByteArray() else null)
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
        if (sent != cmdBuf.size) error("USB bulk OUT failed ($sent/${cmdBuf.size})")

        val readBuf = ByteArray(16_384)
        val firstLen = usb.conn.bulkTransfer(usb.bulkIn, readBuf, readBuf.size, 10_000)
        if (firstLen < 12) error("USB bulk IN header short read ($firstLen)")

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

        val initialPayload = minOf(firstLen - 12, (containerLen - 12).coerceAtLeast(0L).toInt())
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
            if (n <= 0) error("USB bulk IN interrupted at $totalRead/$containerLen")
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

        // Read trailing Response container
        val respBuf = ByteArray(512)
        val respLen = usb.conn.bulkTransfer(usb.bulkIn, respBuf, respBuf.size, 5_000)
        if (respLen < 12) error("Missing trailing PTP Response container ($respLen)")
        val respHdr = ByteBuffer.wrap(respBuf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        respHdr.int
        respHdr.short
        return respHdr.short.toInt() and 0xFFFF
    }
}
