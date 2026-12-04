package com.sonycompanion.core.model

/**
 * Subsystem channels for structured SonyCompanion diagnostics.
 */
enum class DiagChannel(val label: String) {
    BLE("BLE"),
    USB("USB"),
    PTP_IP("Wi-Fi / PTP"),
    MEDIA("Media"),
    LIVE("Live"),
}

/**
 * Severity / protocol level for diagnostic events.
 */
enum class DiagSeverity(val tag: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERR"),
    PROTO("PROTO"),
}

/**
 * Immutable chronological diagnostic log entry.
 */
data class DiagEntry(
    val timestampMs: Long,
    val channel: DiagChannel,
    val severity: DiagSeverity,
    val tag: String,
    val message: String,
)

/**
 * Lightweight sink allowing `:core:ble` and `:core:ptp` to emit structured protocol diagnostics
 * without depending on Android UI or ViewModels.
 */
fun interface DiagnosticsSink {
    fun record(
        channel: DiagChannel,
        severity: DiagSeverity,
        tag: String,
        message: String,
    )

    companion object {
        val NoOp: DiagnosticsSink = DiagnosticsSink { _, _, _, _ -> }
    }
}
