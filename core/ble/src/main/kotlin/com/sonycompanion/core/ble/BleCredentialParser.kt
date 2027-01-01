package com.sonycompanion.core.ble

/**
 * Pure Kotlin binary decoders for Sony Alpha 8000CC00 Wi-Fi handover credentials, BSSID, and CC09 TLV payloads.
 */
internal object BleCredentialParser {

    fun parseSonyCredentialString(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val has3BytePrefix = bytes.size > 3 &&
            ((bytes[0].toInt() and 0xFF) < 0x20 || (bytes[1].toInt() and 0xFF) < 0x20)
        val slice = if (has3BytePrefix) bytes.copyOfRange(3, bytes.size) else bytes
        val nullIdx = slice.indexOf(0.toByte())
        val trimmed = if (nullIdx >= 0) slice.copyOf(nullIdx) else slice
        return trimmed.toString(Charsets.UTF_8).trim()
    }

    fun parseBssid(bytes: ByteArray): String? {
        if (bytes.size == 6 && bytes.any { (it.toInt() and 0xFF) < 0x20 }) {
            return bytes.joinToString(":") { "%02X".format(it) }
        }
        val text = bytes.toString(Charsets.UTF_8).trimEnd('\u0000').trim()
        return text.takeIf { it.length >= 11 }
    }

    /**
     * Parses Sony CC09 camera status TLV tuples for Tag 0x0001 (Wi-Fi status):
     * 0 = Terminated, 1 = Launching, 2 = Launched, 3 = Terminating.
     */
    fun extractCc09WifiStatus(bytes: ByteArray): Int? {
        if (bytes.size < 4) return null
        var i = if ((bytes[0].toInt() and 0xFF) == bytes.size || (bytes[0].toInt() and 0xFF) == bytes.size - 1) 1 else 0
        while (i + 3 < bytes.size) {
            val tag = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            val len = bytes[i + 2].toInt() and 0xFF
            if (len in 1..4 && i + 3 + len <= bytes.size) {
                if (tag == 0x0001) {
                    return bytes[i + 3].toInt() and 0xFF
                }
                i += 3 + len
            } else {
                break
            }
        }
        return null
    }

    fun formatGattStatus(status: Int?): String =
        if (status == null) "timeout" else "0x%02X(%d)".format(status, status)

    fun formatCredentialReadSummary(
        attempt: Int,
        ssidStatus: Int?,
        ssidBytes: ByteArray?,
        pwStatus: Int?,
        pwBytes: ByteArray?,
    ): String =
        "Read# ${attempt + 1}: CC06=${formatGattStatus(ssidStatus)}(${ssidBytes?.size ?: 0}B), " +
            "CC07=${formatGattStatus(pwStatus)}(${pwBytes?.size ?: 0}B)"

    fun ByteArray.toHexPreview(limit: Int = 24): String {
        val head = take(limit).joinToString(" ") { "%02X".format(it) }
        return if (size > limit) "$head …(+${size - limit})" else head
    }
}
