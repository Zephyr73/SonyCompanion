package com.sonycompanion.core.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shared parser for ISO 15740 PTP ObjectInfo and uint32 array payloads across USB and PTP/IP.
 */
object PtpObjectParser {

    fun parseUint32Array(data: ByteArray): List<Int> {
        if (data.size < 4) return emptyList()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int.coerceAtMost((data.size - 4) / 4)
        return List(count) { buf.int }
    }

    fun parseObjectInfo(handle: Int, data: ByteArray): CameraMediaItem? {
        if (data.size < 53) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.int // storageId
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
        buf.int // parent
        buf.short // assocType
        buf.int // assocDesc
        buf.int // seqNum

        val (filename, nextPos) = readPtpString(data, 52)
        val (captureDate, _) = if (nextPos < data.size) readPtpString(data, nextPos) else "" to nextPos

        val ext = filename.substringAfterLast('.', "").lowercase()
        val kind = when {
            format == PtpConstants.FORMAT_EXIF_JPEG || format == PtpConstants.FORMAT_HEIF || ext in setOf("jpg", "jpeg", "hif", "heif") ->
                CameraMediaKind.JPEG
            ext == "arw" -> CameraMediaKind.RAW
            format == PtpConstants.FORMAT_MP4 || format == PtpConstants.FORMAT_MPEG || ext in setOf("mp4", "mov") ->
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
        )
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
