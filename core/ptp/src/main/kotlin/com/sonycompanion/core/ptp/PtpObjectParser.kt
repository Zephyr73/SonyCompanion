package com.sonycompanion.core.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

data class PtpDeviceInfo(
    val standardVersion: Int,
    val vendorExtensionId: Int,
    val operationsSupported: Set<Int>,
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
) {
    val supportsSonySdio: Boolean
        get() = (PtpConstants.OP_SONY_SDIO_CONNECT.toInt() and 0xFFFF) in operationsSupported

    val supportsPartialObject: Boolean
        get() = (PtpConstants.OP_GET_PARTIAL_OBJECT.toInt() and 0xFFFF) in operationsSupported

    val supportsContentsTransferMode: Boolean
        get() = (PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE.toInt() and 0xFFFF) in operationsSupported

    val supportsRemoteTransfer: Boolean
        get() = (PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST.toInt() and 0xFFFF) in operationsSupported &&
            (PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST.toInt() and 0xFFFF) in operationsSupported &&
            (PtpConstants.OP_SONY_GET_CONTENTS_DATA.toInt() and 0xFFFF) in operationsSupported &&
            (PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA.toInt() and 0xFFFF) in operationsSupported
}

/**
 * Shared parser for ISO 15740 PTP DeviceInfo, ObjectInfo, and uint32 array payloads across USB and PTP/IP.
 */
object PtpObjectParser {

    /**
     * Collects object handles across [storageIds], trying flat retrieval (`parent=0x00000000`) first
     * and falling back to recursive folder traversal (`parent=0xFFFFFFFF`) if needed.
     */
    fun collectStorageHandles(
        storageIds: List<Int>,
        getHandles: (storageId: Int, parentHandle: Int) -> List<Int>,
        getObjectInfo: (handle: Int) -> CameraMediaItem?,
    ): List<Int> {
        val allHandles = mutableListOf<Int>()
        for (storageId in storageIds) {
            val flatHandles = getHandles(storageId, 0x00000000)
            if (flatHandles.isNotEmpty()) {
                allHandles.addAll(flatHandles)
                continue
            }

            val queue = ArrayDeque<Int>()
            queue.addLast(0xFFFFFFFF.toInt())
            val seenFolders = HashSet<Int>()
            while (queue.isNotEmpty()) {
                val parent = queue.removeFirst()
                if (!seenFolders.add(parent)) continue
                for (child in getHandles(storageId, parent)) {
                    val info = getObjectInfo(child)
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

    fun parseUint32Array(data: ByteArray): List<Int> {
        if (data.size < 4) return emptyList()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int.coerceIn(0, (data.size - 4) / 4)
        return List(count) { buf.int }
    }

    fun parseDeviceInfo(data: ByteArray): PtpDeviceInfo? {
        if (data.size < 18) return null
        return runCatching {
            val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val stdVersion = buf.short.toInt() and 0xFFFF
            val vendorExtId = buf.int
            buf.short // vendorExtVersion
            var pos = 8
            val (_, afterVendorDesc) = readPtpString(data, pos)
            pos = afterVendorDesc + 2 // functionalMode (uint16)

            val (ops, afterOps) = readUint16Array(data, pos)
            val (_, afterEvents) = readUint16Array(data, afterOps)
            val (_, afterProps) = readUint16Array(data, afterEvents)
            val (_, afterCaptureFormats) = readUint16Array(data, afterProps)
            val (_, afterImageFormats) = readUint16Array(data, afterCaptureFormats)

            val (manufacturer, afterMfg) = readPtpString(data, afterImageFormats)
            val (model, afterModel) = readPtpString(data, afterMfg)
            val (devVer, _) = readPtpString(data, afterModel)

            PtpDeviceInfo(
                standardVersion = stdVersion,
                vendorExtensionId = vendorExtId,
                operationsSupported = ops.toHashSet(),
                manufacturer = manufacturer,
                model = model,
                deviceVersion = devVer,
            )
        }.getOrNull()
    }

    fun parseObjectInfo(handle: Int, data: ByteArray): CameraMediaItem? {
        if (data.size < 53) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val storageId = buf.int
        val format = buf.short.toInt() and 0xFFFF
        buf.short // protection
        val compressedSize = buf.int.toLong() and 0xFFFFFFFFL
        buf.short // thumbFormat
        buf.int // thumbSize
        buf.int // thumbW
        buf.int // thumbH
        val imgW = buf.int
        val imgH = buf.int
        buf.int // bitDepth
        val parentObject = buf.int
        buf.short // assocType
        buf.int // assocDesc
        buf.int // seqNum

        val (filename, nextPos) = readPtpString(data, 52)
        val (captureDate, _) = if (nextPos < data.size) readPtpString(data, nextPos) else "" to nextPos

        val ext = filename.substringAfterLast('.', "").lowercase()
        val kind = when {
            format == PtpConstants.FORMAT_EXIF_JPEG ||
                format == PtpConstants.FORMAT_HEIF ||
                format == PtpConstants.FORMAT_SONY_HEIF ||
                ext in setOf("jpg", "jpeg", "hif", "heif") ->
                CameraMediaKind.JPEG
            format == PtpConstants.FORMAT_SONY_RAW || ext in setOf("arw", "dng") ->
                CameraMediaKind.RAW
            format == PtpConstants.FORMAT_MP4 ||
                format == PtpConstants.FORMAT_MPEG ||
                ext in setOf("mp4", "mov", "mts", "m2ts") ->
                CameraMediaKind.VIDEO
            else -> CameraMediaKind.OTHER
        }

        return CameraMediaItem(
            objectHandle = handle,
            filename = filename.ifBlank { "IMG_$handle" },
            objectFormat = format,
            sizeBytes = compressedSize,
            width = imgW,
            height = imgH,
            captureDateRaw = captureDate,
            kind = kind,
            folder = "%08X/%08X".format(Locale.US, storageId, parentObject),
        )
    }

    private fun readUint16Array(data: ByteArray, offset: Int): Pair<List<Int>, Int> {
        if (offset + 4 > data.size) return emptyList<Int>() to data.size
        val count = ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val safeCount = count.coerceIn(0, (data.size - offset - 4) / 2)
        val list = ArrayList<Int>(safeCount)
        var pos = offset + 4
        repeat(safeCount) {
            list.add(ByteBuffer.wrap(data, pos, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF)
            pos += 2
        }
        return list to pos
    }

    private fun readPtpString(data: ByteArray, offset: Int): Pair<String, Int> {
        if (offset >= data.size) return "" to offset
        val numChars = data[offset].toInt() and 0xFF
        if (numChars == 0) return "" to (offset + 1)
        val byteLen = numChars * 2
        val start = offset + 1
        val end = minOf(start + byteLen, data.size)
        val raw = String(data, start, end - start, Charsets.UTF_16LE).trimEnd('\u0000')
        return raw to end
    }
}
