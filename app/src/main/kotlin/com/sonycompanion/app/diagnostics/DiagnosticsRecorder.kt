package com.sonycompanion.app.diagnostics

import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Thread-safe bounded chronological ring buffer for protocol and transport diagnostics.
 * Supports channel filtering, severity tagging, and privacy redaction on export.
 */
class DiagnosticsRecorder(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) : DiagnosticsSink {

    private val lock = Any()
    private val buffer = ArrayDeque<DiagEntry>(maxEntries)
    private val _entries = MutableStateFlow<List<DiagEntry>>(emptyList())
    val entries: StateFlow<List<DiagEntry>> = _entries.asStateFlow()

    override fun record(
        channel: DiagChannel,
        severity: DiagSeverity,
        tag: String,
        message: String,
    ) {
        val entry = DiagEntry(
            timestampMs = System.currentTimeMillis(),
            channel = channel,
            severity = severity,
            tag = tag,
            message = message.trimEnd(),
        )
        val snapshot: List<DiagEntry>
        synchronized(lock) {
            if (buffer.size >= maxEntries) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            snapshot = buffer.toList()
        }
        _entries.value = snapshot
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
        _entries.value = emptyList()
    }

    fun snapshot(channel: DiagChannel? = null): List<DiagEntry> =
        snapshot(channel?.let { setOf(it) })

    fun snapshot(channels: Set<DiagChannel>?): List<DiagEntry> = synchronized(lock) {
        if (channels == null) buffer.toList() else buffer.filter { it.channel in channels }
    }

    fun formatEntries(
        channel: DiagChannel? = null,
        redactSensitive: Boolean = false,
    ): String = formatEntryList(snapshot(channel), redactSensitive)

    fun formatEntries(
        channels: Set<DiagChannel>?,
        redactSensitive: Boolean = false,
    ): String = formatEntryList(snapshot(channels), redactSensitive)

    companion object {
        const val DEFAULT_MAX_ENTRIES = 500
        private val ENTRY_TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US).withZone(ZoneId.systemDefault())

        fun formatEntryList(
            list: List<DiagEntry>,
            redactSensitive: Boolean = false,
        ): String {
            if (list.isEmpty()) return ""
            return list.joinToString("\n") { e ->
                val ts = ENTRY_TIME_FORMATTER.format(Instant.ofEpochMilli(e.timestampMs))
                val body = if (redactSensitive) redact(e.message) else e.message
                "[$ts] [${e.channel.name}/${e.severity.tag}] ${e.tag}: $body"
            }
        }

        private val MAC_REGEX = Regex("""\b([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b""")
        private val COORD_REGEX = Regex("""-?\d{1,3}[.,]\d{4,},\s*-?\d{1,3}[.,]\d{4,}""")
        private val DIRECT_SSID_REGEX = Regex("""DIRECT-[A-Za-z0-9_-]+(?::[A-Za-z0-9_-]+)?""")
        private val DIRECT_SSID_HEX_REGEX =
            Regex("""(?:\b[0-9A-Fa-f]{2}\s+){0,3}44\s+49\s+52\s+45\s+43\s+54\s+2[Dd](?:\s+[0-9A-Fa-f]{2})+""")
        private val LAN_IP_REGEX = Regex("""\b(?!192\.168\.122\.1\b|127\.0\.0\.1\b)(\d{1,3}\.\d{1,3}\.\d{1,3}\.)\d{1,3}\b""")
        private val SSH_USER_KV_REGEX = Regex("""\buser=(?!<empty>|<redacted>)([^\s)]+)""")
        private val SSH_USER_FAILED_REGEX = Regex("""\b(failed for ')[^']+(')""")

        fun redact(text: String): String = text
            .replace(MAC_REGEX, "XX:XX:XX:XX:XX:XX")
            .replace(COORD_REGEX, "<lat, lon redacted>")
            .replace(DIRECT_SSID_REGEX, "DIRECT-<redacted>")
            .replace(DIRECT_SSID_HEX_REGEX, "<DIRECT hex redacted>")
            .replace(LAN_IP_REGEX) { m -> "${m.groupValues[1]}xxx" }
            .replace(SSH_USER_KV_REGEX, "user=<redacted>")
            .replace(SSH_USER_FAILED_REGEX) { m -> "${m.groupValues[1]}<redacted>${m.groupValues[2]}" }
    }
}
