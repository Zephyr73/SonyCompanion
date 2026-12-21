package com.sonycompanion.core.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SonyExtPropDesc(
    val propCode: Int,
    val dataType: Int,
    val getSet: Int,
    val isEnabled: Int,
    val currentValue: Long?,
    val minValue: Long? = null,
    val maxValue: Long? = null,
    val stepValue: Long? = null,
    val enumCount: Int = 0,
    val enumValues: List<Long> = emptyList(),
    val arrayValues: List<Long> = emptyList(),
) {
    /**
     * Sony `0x9209` `isEnabled` follows `CrPropertyEnableFlag`:
     * `0 = False`, `1 = True`, `2 = DisplayOnly` (live readout only), `3 = SetOnly`.
     */
    val isWritable: Boolean
        get() = getSet != 0 &&
            (isEnabled == PtpConstants.PROP_ENABLE_TRUE || isEnabled == PtpConstants.PROP_ENABLE_SET_ONLY)
}

/**
 * Unpacks Sony's SDIO_GetAllExtDevicePropInfo (0x9209) descriptor stream (including Sony mode 3
 * secondary active enum lists) and encodes property values for SDIO_SetExtDevicePropValue (0x9205).
 */
object SonyExtPropParser {

    const val DTC_INT8 = 0x0001
    const val DTC_UINT8 = 0x0002
    const val DTC_INT16 = 0x0003
    const val DTC_UINT16 = 0x0004
    const val DTC_INT32 = 0x0005
    const val DTC_UINT32 = 0x0006
    const val DTC_INT64 = 0x0007
    const val DTC_UINT64 = 0x0008
    const val DTC_AINT16 = 0x4003
    const val DTC_AUINT16 = 0x4004
    const val DTC_STR = 0xFFFF

    fun parseAll(data: ByteArray): List<SonyExtPropDesc> {
        if (data.size <= 8) return emptyList()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(8) // skip 8-byte header (entry count + reserved 0)

        val result = mutableListOf<SonyExtPropDesc>()
        while (buf.remaining() >= 6) {
            val propCode = buf.short.toInt() and 0xFFFF
            val dataType = buf.short.toInt() and 0xFFFF
            val getSet = buf.get().toInt() and 0xFF
            val isEnabled = buf.get().toInt() and 0xFF

            val defaultRead = readPropValue(buf, dataType) ?: break
            val currentRead = if (dataType == DTC_STR && buf.remaining() == 0) {
                defaultRead
            } else {
                readPropValue(buf, dataType) ?: break
            }
            val currentVal = currentRead.scalar
            val currentArray = currentRead.array

            if (buf.remaining() < 1) {
                result.add(
                    SonyExtPropDesc(
                        propCode = propCode,
                        dataType = dataType,
                        getSet = getSet,
                        isEnabled = isEnabled,
                        currentValue = currentVal,
                        arrayValues = currentArray,
                    ),
                )
                break
            }
            val formFlag = buf.get().toInt() and 0xFF
            var minVal: Long? = null
            var maxVal: Long? = null
            var stepVal: Long? = null
            var enumCount = 0
            var enumValues: List<Long> = emptyList()

            when (formFlag) {
                1 -> { // Range
                    minVal = readPropValue(buf, dataType)?.scalar
                    maxVal = readPropValue(buf, dataType)?.scalar
                    stepVal = readPropValue(buf, dataType)?.scalar
                }
                2 -> { // Enumeration
                    enumValues = readEnumList(buf, dataType)
                    enumCount = enumValues.size
                    // Newer Sony cameras (mode 3) append a secondary enabled enum list
                    // whose leading uint16 count (< 0x200) precedes the next property code (0x5xxx/0xDxxx).
                    if (buf.remaining() >= 2) {
                        val peekPos = buf.position()
                        val nextU16 = buf.short.toInt() and 0xFFFF
                        buf.position(peekPos)
                        if (nextU16 < 0x0200) {
                            val secondary = readEnumList(buf, dataType)
                            if (secondary.isNotEmpty()) {
                                enumValues = secondary
                                enumCount = secondary.size
                            }
                        }
                    }
                }
            }

            result.add(
                SonyExtPropDesc(
                    propCode = propCode,
                    dataType = dataType,
                    getSet = getSet,
                    isEnabled = isEnabled,
                    currentValue = currentVal,
                    minValue = minVal,
                    maxValue = maxVal,
                    stepValue = stepVal,
                    enumCount = enumCount,
                    enumValues = enumValues,
                    arrayValues = currentArray,
                ),
            )
        }
        return result
    }

    fun encodeValue(dataType: Int, value: Long): ByteArray {
        return when (dataType) {
            DTC_INT8, DTC_UINT8 -> byteArrayOf(value.toByte())
            DTC_INT16, DTC_UINT16 -> ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(value.toShort()).array()
            DTC_INT32, DTC_UINT32 -> ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(value.toInt()).array()
            DTC_INT64, DTC_UINT64 -> ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(value).array()
            else -> if ((dataType and 0x4000) != 0) {
                val elem = encodeValue(dataType and 0x0FFF, value)
                ByteBuffer.allocate(4 + elem.size).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(1)
                    .put(elem)
                    .array()
            } else {
                ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()
            }
        }
    }

    private data class ReadPropResult(
        val scalar: Long,
        val array: List<Long> = emptyList(),
    )

    private fun readEnumList(buf: ByteBuffer, dataType: Int): List<Long> {
        if (buf.remaining() < 2) return emptyList()
        val count = buf.short.toInt() and 0xFFFF
        if (count > MAX_SEQUENCE_COUNT) return emptyList()
        val values = ArrayList<Long>(minOf(count, buf.remaining()))
        repeat(count) {
            val v = readPropValue(buf, dataType) ?: return values
            values.add(v.scalar)
        }
        return values
    }

    private fun readPropValue(buf: ByteBuffer, dataType: Int): ReadPropResult? {
        return when (dataType) {
            DTC_INT8 -> if (buf.remaining() >= 1) ReadPropResult(buf.get().toLong()) else null
            DTC_UINT8 -> if (buf.remaining() >= 1) ReadPropResult((buf.get().toInt() and 0xFF).toLong()) else null
            DTC_INT16 -> if (buf.remaining() >= 2) ReadPropResult(buf.short.toLong()) else null
            DTC_UINT16 -> if (buf.remaining() >= 2) ReadPropResult((buf.short.toInt() and 0xFFFF).toLong()) else null
            DTC_INT32 -> if (buf.remaining() >= 4) ReadPropResult(buf.int.toLong()) else null
            DTC_UINT32 -> if (buf.remaining() >= 4) ReadPropResult(buf.int.toLong() and 0xFFFFFFFFL) else null
            DTC_INT64, DTC_UINT64 -> if (buf.remaining() >= 8) ReadPropResult(buf.long) else null
            DTC_STR -> {
                if (buf.remaining() < 1) return null
                val chars = buf.get().toInt() and 0xFF
                val bytes = chars * 2
                if (buf.remaining() < bytes) return null
                buf.position(buf.position() + bytes)
                ReadPropResult(0L)
            }
            else -> {
                if ((dataType and 0x4000) != 0) {
                    if (buf.remaining() < 4) return null
                    val count = buf.int
                    if (count !in 0..MAX_SEQUENCE_COUNT) return null
                    val elemType = dataType and 0x0FFF
                    val elements = ArrayList<Long>(minOf(count, buf.remaining()))
                    repeat(count) {
                        val v = readPropValue(buf, elemType) ?: return null
                        elements.add(v.scalar)
                    }
                    ReadPropResult(elements.firstOrNull() ?: 0L, elements)
                } else {
                    null
                }
            }
        }
    }

    private const val MAX_SEQUENCE_COUNT = 8192
}
