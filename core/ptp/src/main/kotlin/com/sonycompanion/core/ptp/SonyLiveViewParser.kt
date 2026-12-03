package com.sonycompanion.core.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parsed Live View frame returned by Sony `GetObject(0xFFFFC002)`.
 */
data class SonyLiveViewFrame(
    val sequenceNumber: Long,
    val jpegBytes: ByteArray,
    val timestampMs: Long,
    val headerSize: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SonyLiveViewFrame) return false
        return sequenceNumber == other.sequenceNumber &&
            timestampMs == other.timestampMs &&
            headerSize == other.headerSize &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = sequenceNumber.hashCode()
        result = 31 * result + jpegBytes.contentHashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + headerSize
        return result
    }
}

/**
 * Parses Sony `0xFFFFC002` Live View payloads across BIONZ X (PTP v2) and BIONZ XR (PTP v3, e.g. a6700).
 */
object SonyLiveViewParser {

    /**
     * Extracts the JPEG payload from a Sony `GetObject(0xFFFFC002)` response buffer.
     *
     * Supports:
     * 1. Sony's standard 8-byte+ header (`[uint32 jpegOffset][uint32 jpegSize][optional metadata][JPEG]`).
     * 2. Raw JPEG payloads starting directly with `0xFF 0xD8`.
     * 3. Fallback SOI (`0xFF 0xD8`) .. EOI (`0xFF 0xD9`) scan for unfamiliar header layouts.
     */
    fun extractJpeg(payload: ByteArray): Pair<ByteArray, Int>? {
        if (payload.size < 4) return null

        // Case 1: Raw JPEG directly at offset 0.
        if (isJpegAt(payload, 0)) {
            return payload to 0
        }

        // Case 2: Standard Sony Live View header (uint32 LE jpegOffset, uint32 LE jpegSize).
        if (payload.size >= 12) {
            val buf = ByteBuffer.wrap(payload, 0, 8).order(ByteOrder.LITTLE_ENDIAN)
            val jpegOffsetLong = buf.int.toLong() and 0xFFFF_FFFFL
            val jpegSizeLong = buf.int.toLong() and 0xFFFF_FFFFL
            if (jpegOffsetLong in 8L..payload.size.toLong() - 2L && jpegSizeLong >= 4L) {
                val offset = jpegOffsetLong.toInt()
                val endLong = jpegOffsetLong + jpegSizeLong
                if (endLong <= payload.size.toLong() && isJpegAt(payload, offset)) {
                    val jpeg = payload.copyOfRange(offset, endLong.toInt())
                    return jpeg to offset
                }
            }
        }

        // Case 3: Fallback scan for JPEG SOI (FF D8 FF) and trailing EOI (FF D9).
        val soi = findJpegSoi(payload)
        if (soi >= 0) {
            val eoi = findJpegEoi(payload, soi + 2)
            val end = if (eoi >= 0) eoi + 2 else payload.size
            if (end - soi >= 4) {
                return payload.copyOfRange(soi, end) to soi
            }
        }

        return null
    }

    private fun isJpegAt(data: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + 2 >= data.size) return false
        return data[offset] == 0xFF.toByte() &&
            data[offset + 1] == 0xD8.toByte() &&
            data[offset + 2] == 0xFF.toByte()
    }

    private fun findJpegSoi(data: ByteArray): Int {
        for (i in 0 until data.size - 2) {
            if (data[i] == 0xFF.toByte() &&
                data[i + 1] == 0xD8.toByte() &&
                data[i + 2] == 0xFF.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun findJpegEoi(data: ByteArray, startIndex: Int): Int {
        for (i in data.size - 2 downTo startIndex) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD9.toByte()) {
                return i
            }
        }
        return -1
    }
}
