package com.sonycompanion.core.ptp

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.sonycompanion.core.model.AppDispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class UsbProbeReport(
    val deviceCount: Int,
    val sonyDevices: List<SonyUsbDeviceSummary>,
    val diagnosticLog: String,
)

data class SonyUsbDeviceSummary(
    val deviceName: String,
    val productName: String,
    val vendorId: Int,
    val productId: Int,
    val hasPermission: Boolean,
    val interfaceCount: Int,
    val isStillImageClass: Boolean,
)

/**
 * Phase 0 USB Host diagnostic probe for Sony cameras (VID 0x054C).
 * Inspects USB endpoints and performs a read-only PTP GetDeviceInfo (0x1001) query.
 */
class UsbPtpProbe(
    private val context: Context,
    private val dispatchers: AppDispatchers = AppDispatchers.default(),
) {

    fun inspectConnectedDevices(): UsbProbeReport {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = usbManager.deviceList.values.toList()
        val log = StringBuilder()
        log.appendLine("USB Host devices detected: ${devices.size}")

        val sonySummaries = devices.filter { it.vendorId == PtpConstants.SONY_USB_VENDOR_ID }.map { dev ->
            val hasPerm = usbManager.hasPermission(dev)
            var stillImage = false
            log.appendLine("Sony Device: ${dev.productName ?: dev.deviceName} (VID=0x%04X, PID=0x%04X, perm=%s)".format(dev.vendorId, dev.productId, hasPerm))
            for (i in 0 until dev.interfaceCount) {
                val intf = dev.getInterface(i)
                if (intf.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE) {
                    stillImage = true
                }
                log.appendLine("  Interface #$i: class=${intf.interfaceClass}, subclass=${intf.interfaceSubclass}, proto=${intf.interfaceProtocol}, endpoints=${intf.endpointCount}")
            }
            SonyUsbDeviceSummary(
                deviceName = dev.deviceName,
                productName = dev.productName ?: "Sony Camera",
                vendorId = dev.vendorId,
                productId = dev.productId,
                hasPermission = hasPerm,
                interfaceCount = dev.interfaceCount,
                isStillImageClass = stillImage,
            )
        }

        if (sonySummaries.isEmpty()) {
            log.appendLine("No Sony USB device (VID 0x054C) found. Connect your Sony camera via USB-C data cable.")
        }

        return UsbProbeReport(
            deviceCount = devices.size,
            sonyDevices = sonySummaries,
            diagnosticLog = log.toString().trim(),
        )
    }

    fun findFirstSonyDevice(): UsbDevice? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return usbManager.deviceList.values.firstOrNull { it.vendorId == PtpConstants.SONY_USB_VENDOR_ID }
    }

    /**
     * Sends a standard PTP GetDeviceInfo (0x1001) command over USB Bulk endpoints
     * to verify MTP vs PC Remote mode and list supported operations/properties.
     */
    suspend fun queryPtpDeviceInfo(device: UsbDevice): Result<String> = withContext(dispatchers.io) {
        runCatching {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(device)) {
                error("USB permission not granted for ${device.productName ?: device.deviceName}")
            }

            val ptpInterface = findPtpInterface(device)
                ?: error("No USB Still Image / Bulk interface found on device")

            var bulkIn: UsbEndpoint? = null
            var bulkOut: UsbEndpoint? = null
            for (i in 0 until ptpInterface.endpointCount) {
                val ep = ptpInterface.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) bulkIn = ep else bulkOut = ep
                }
            }
            if (bulkIn == null || bulkOut == null) {
                error("Missing Bulk IN or Bulk OUT endpoint")
            }

            val conn = usbManager.openDevice(device) ?: error("Failed to open USB device")
            try {
                if (!conn.claimInterface(ptpInterface, true)) {
                    error("Failed to claim USB interface")
                }

                // Send PTP GetDeviceInfo (0x1001), transactionId = 1
                val cmd = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putInt(12)
                    putShort(PtpConstants.CONTAINER_COMMAND)
                    putShort(PtpConstants.OP_GET_DEVICE_INFO)
                    putInt(1)
                }.array()

                val sent = conn.bulkTransfer(bulkOut, cmd, cmd.size, 3000)
                if (sent < 0) error("Bulk OUT failed ($sent)")

                val buf = ByteArray(16384)
                val firstRead = conn.bulkTransfer(bulkIn, buf, buf.size, 3000)
                if (firstRead < 12) error("Bulk IN failed or short read ($firstRead)")

                val header = ByteBuffer.wrap(buf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
                val totalLen = header.int
                val containerType = header.short
                val code = header.short.toInt() and 0xFFFF
                val txId = header.int

                val report = StringBuilder()
                report.appendLine("PTP GetDeviceInfo response: len=$totalLen, type=$containerType, code=0x%04X, tx=$txId".format(code))

                if (containerType == PtpConstants.CONTAINER_DATA && firstRead >= 12) {
                    val payloadLen = minOf(firstRead, totalLen)
                    val hexPreview = buf.copyOfRange(12, minOf(payloadLen, 76)).joinToString(" ") { "%02X".format(it) }
                    report.appendLine("Data preview (${payloadLen - 12} bytes in first packet): $hexPreview")
                }

                // Read trailing Response container if Data container came first
                if (containerType == PtpConstants.CONTAINER_DATA) {
                    val respBuf = ByteArray(64)
                    val respLen = conn.bulkTransfer(bulkIn, respBuf, respBuf.size, 2000)
                    if (respLen >= 12) {
                        val respHdr = ByteBuffer.wrap(respBuf, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
                        respHdr.int
                        respHdr.short
                        val respCode = respHdr.short.toInt() and 0xFFFF
                        report.appendLine("Status Response: 0x%04X".format(respCode))
                    }
                }

                report.toString().trim()
            } finally {
                conn.releaseInterface(ptpInterface)
                conn.close()
            }
        }
    }

    private fun findPtpInterface(device: UsbDevice): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE) return intf
        }
        return if (device.interfaceCount > 0) device.getInterface(0) else null
    }
}
