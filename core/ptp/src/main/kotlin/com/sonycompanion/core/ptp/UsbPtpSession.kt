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
)

/**
 * Pure Kotlin USB PTP/MTP client using Android's UsbDeviceConnection bulk endpoints.
 * Handles multi-packet responses and direct streaming to OutputStream for large RAW/MP4 files.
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

    suspend fun listCameraMedia(
        device: UsbDevice,
        onBatchLoaded: suspend (List<CameraMediaItem>) -> Unit = {},
    ): Result<List<CameraMediaItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                openSonyUsb(device).use { usb ->
                    ensureSessionOpen(usb)

                    val storagesData = executeCommand(usb, PtpConstants.OP_GET_STORAGE_IDS)
                        .data ?: error("No storage IDs returned (is camera in Image Transfer MTP mode?)")
                    val storageIds = PtpObjectParser.parseUint32Array(storagesData)
                    if (storageIds.isEmpty()) error("No SD card storage found")

                    val items = mutableListOf<CameraMediaItem>()
                    val batch = mutableListOf<CameraMediaItem>()
                    for (storageId in storageIds) {
                        val handlesData = executeCommand(
                            usb,
                            PtpConstants.OP_GET_OBJECT_HANDLES,
                            intArrayOf(storageId, 0x00000000, 0xFFFFFFFF.toInt()),
                        ).data ?: continue

                        val handles = PtpObjectParser.parseUint32Array(handlesData)
                        for (handle in handles.reversed()) {
                            val infoResp = runCatching {
                                executeCommand(usb, PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(handle))
                            }.getOrNull() ?: continue
                            val infoData = infoResp.data ?: continue
                            val parsed = PtpObjectParser.parseObjectInfo(handle, infoData) ?: continue
                            if (parsed.objectFormat == PtpConstants.FORMAT_ASSOCIATION) continue

                            val thumbBytes = if (parsed.kind != CameraMediaKind.OTHER) {
                                runCatching {
                                    executeCommand(usb, PtpConstants.OP_GET_THUMB, intArrayOf(handle)).data
                                }.getOrNull()
                            } else null

                            val item = parsed.copy(thumbnailBytes = thumbBytes)
                            items.add(item)
                            batch.add(item)
                            if (batch.size >= 24) {
                                onBatchLoaded(items.toList())
                                batch.clear()
                            }
                        }
                    }
                    if (batch.isNotEmpty()) {
                        onBatchLoaded(items.toList())
                    }
                    items
                }
            }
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
                    // Highlight Range (-9..9, 0..9, 1..5) and CreativeLook-like UINT16 properties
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

    private data class PtpResult(val responseCode: Int, val data: ByteArray?)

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

        val initialPayload = firstLen - 12
        if (initialPayload > 0) {
            destination?.write(readBuf, 12, initialPayload)
        }
        var totalRead = firstLen.toLong()
        onProgress((totalRead - 12).coerceAtLeast(0))

        while (totalRead < containerLen) {
            val n = usb.conn.bulkTransfer(usb.bulkIn, readBuf, readBuf.size, 15_000)
            if (n <= 0) error("USB bulk IN interrupted at $totalRead/$containerLen")
            destination?.write(readBuf, 0, n)
            totalRead += n
            onProgress((totalRead - 12).coerceAtLeast(0))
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
