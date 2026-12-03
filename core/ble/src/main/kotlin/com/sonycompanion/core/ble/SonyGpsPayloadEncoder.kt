package com.sonycompanion.core.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Encodes GPS coordinates and UTC/timezone metadata into Sony's 0xDD11 BLE payload.
 */
object SonyGpsPayloadEncoder {

    fun encode(
        latitude: Double,
        longitude: Double,
        epochMs: Long,
        includeTimezoneAndDst: Boolean,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): ByteArray {
        val totalSize = if (includeTimezoneAndDst) 95 else 89
        val payloadLen = totalSize - 2

        val utc = Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.UTC)
        val latScaled = (latitude * 10_000_000.0).roundToInt()
        val lonScaled = (longitude * 10_000_000.0).roundToInt()

        val buffer = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
        buffer.putShort(payloadLen.toShort()) // [0:1] length excluding these 2 bytes
        buffer.put(0x08.toByte())             // [2:4] fixed header 0x0802FC
        buffer.put(0x02.toByte())
        buffer.put(0xFC.toByte())
        buffer.put(if (includeTimezoneAndDst) 0x03.toByte() else 0x00.toByte()) // [5] TZ/DST flag
        buffer.put(0x00.toByte())             // [6:10] fixed 0x0000101010
        buffer.put(0x00.toByte())
        buffer.put(0x10.toByte())
        buffer.put(0x10.toByte())
        buffer.put(0x10.toByte())
        buffer.putInt(latScaled)              // [11:14] latitude * 1e7
        buffer.putInt(lonScaled)              // [15:18] longitude * 1e7
        buffer.putShort(utc.year.toShort())   // [19:20] UTC year
        buffer.put(utc.monthValue.toByte())   // [21] UTC month (1-12)
        buffer.put(utc.dayOfMonth.toByte())   // [22] UTC day (1-31)
        buffer.put(utc.hour.toByte())         // [23] UTC hour (0-23)
        buffer.put(utc.minute.toByte())       // [24] UTC minute
        buffer.put(utc.second.toByte())       // [25] UTC second

        // Pad remaining bytes before optional 4-byte TZ/DST trailer (63 bytes for 89B, 65 bytes for 95B).
        val zeroEndExclusive = totalSize - if (includeTimezoneAndDst) 4 else 0
        while (buffer.position() < zeroEndExclusive) {
            buffer.put(0x00.toByte())
        }

        if (includeTimezoneAndDst) {
            val rawOffsetMinutes = timeZone.rawOffset / 60_000
            val dstMinutes = if (timeZone.inDaylightTime(java.util.Date(epochMs))) {
                timeZone.dstSavings / 60_000
            } else {
                0
            }
            buffer.putShort(rawOffsetMinutes.toShort()) // [91:92]
            buffer.putShort(dstMinutes.toShort())       // [93:94]
        }

        return buffer.array()
    }
}
