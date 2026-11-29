package com.sonycompanion.app

data class ParsedWifiQr(
    val ssid: String,
    val password: String,
)

/**
 * Parses both Sony's custom Wi-Fi QR format (`W01:S:<id>;P:<pw>;C:<model>;M:<mac>;`)
 * and standard Android Wi-Fi QR payloads (`WIFI:S:<ssid>;T:WPA;P:<pw>;;`).
 */
object SonyQrParser {

    fun parse(raw: String?): ParsedWifiQr? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        return when {
            text.startsWith("W01:", ignoreCase = true) -> parseSonyW01(text.substring(4))
            text.startsWith("WIFI:", ignoreCase = true) -> parseStandardWifi(text.substring(5))
            else -> null
        }
    }

    private fun parseSonyW01(body: String): ParsedWifiQr? {
        val fields = splitSemicolonKv(body)
        val rawS = fields["S"]?.takeIf { it.isNotBlank() } ?: return null
        val password = fields["P"].orEmpty()
        val model = fields["C"].orEmpty()

        val ssid = when {
            rawS.startsWith("DIRECT-", ignoreCase = true) -> rawS
            model.isNotBlank() && !rawS.contains(':') -> "DIRECT-$rawS:$model"
            else -> "DIRECT-$rawS"
        }
        return ParsedWifiQr(ssid = ssid, password = password)
    }

    private fun parseStandardWifi(body: String): ParsedWifiQr? {
        val fields = splitSemicolonKv(body)
        val ssid = fields["S"]?.takeIf { it.isNotBlank() } ?: return null
        val password = fields["P"].orEmpty()
        return ParsedWifiQr(ssid = ssid, password = password)
    }

    private fun splitSemicolonKv(body: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var escaped = false
        for (ch in body) {
            if (escaped) {
                cur.append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == ';') {
                parts.add(cur.toString())
                cur.clear()
            } else {
                cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) parts.add(cur.toString())

        for (part in parts) {
            val idx = part.indexOf(':')
            if (idx > 0) {
                val key = part.substring(0, idx).uppercase()
                val value = part.substring(idx + 1)
                map[key] = value
            }
        }
        return map
    }
}
