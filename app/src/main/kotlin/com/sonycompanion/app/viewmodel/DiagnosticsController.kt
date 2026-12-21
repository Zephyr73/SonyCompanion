package com.sonycompanion.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbManager
import com.sonycompanion.app.BuildConfig
import com.sonycompanion.app.DiagnosticsCategory
import com.sonycompanion.app.DiagnosticsUiState
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.core.ble.SonyBleScanner
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.runCatchingCancellable
import com.sonycompanion.core.ptp.SonyPictureProfileApplier
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Manages BLE scanning, channel-filtered USB/Wi-Fi/PTP diagnostics probes,
 * chronological ring-buffer events, cache stats, and privacy-safe report exports.
 */
internal class DiagnosticsController(
    private val host: CameraSessionHost,
    private val bleScanner: SonyBleScanner,
) {
    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    private var bleScanJob: Job? = null

    init {
        host.scope.launch {
            host.diagnosticsRecorder.entries.collect { entries ->
                _state.update { it.copy(entries = entries.toImmutableList()) }
            }
        }
        refreshCacheStats()
    }

    fun refreshCacheStats() {
        host.scope.launch(host.dispatchers.io) {
            val bytes = host.bitmapStore.thumbnailCache.totalDiskBytes()
            _state.update { it.copy(thumbnailCacheBytes = bytes) }
        }
    }

    fun clearThumbnailCache() {
        host.scope.launch(host.dispatchers.io) {
            host.bitmapStore.clearAll()
            val bytes = host.bitmapStore.thumbnailCache.totalDiskBytes()
            _state.update { it.copy(thumbnailCacheBytes = bytes) }
            host.diagnosticsRecorder.record(DiagChannel.MEDIA, DiagSeverity.INFO, "Cache", "Cleared thumbnail memory & disk cache")
            showStatusBanner("Thumbnail cache cleared.")
        }
    }

    fun showStatusBanner(message: String) {
        _state.update { it.copy(statusBanner = message) }
    }

    fun clearBanner() {
        _state.update { it.copy(statusBanner = null) }
    }

    fun appendBleLog(body: String, title: String? = null) {
        host.diagnosticsRecorder.record(DiagChannel.BLE, DiagSeverity.INFO, title ?: "BLE", body)
        _state.update { it.copy(bleLog = appendToLog(it.bleLog, title, body)) }
    }

    fun appendUsbLog(body: String, title: String? = null) {
        host.diagnosticsRecorder.record(DiagChannel.USB, DiagSeverity.INFO, title ?: "USB", body)
        _state.update { it.copy(usbLog = appendToLog(it.usbLog, title, body)) }
    }

    fun appendPtpLog(body: String, title: String? = null) {
        host.diagnosticsRecorder.record(DiagChannel.PTP_IP, DiagSeverity.INFO, title ?: "PTP", body)
        _state.update { it.copy(ptpLog = appendToLog(it.ptpLog, title, body)) }
    }

    fun clearDiagnosticsLogs() {
        host.bleConnector.clearSessionLog()
        host.diagnosticsRecorder.clear()
        _state.update { it.copy(bleLog = "", usbLog = "", ptpLog = "") }
    }

    fun startBleScan() {
        bleScanJob?.cancel()
        _state.update {
            it.copy(isScanningBle = true, bleDevices = persistentListOf())
        }
        appendBleLog("Scanning for Sony BLE (0x012D)…", title = "BLE Scan")
        var loggedDeviceAddresses = emptySet<String>()
        bleScanJob = host.scope.launch {
            runCatching {
                bleScanner.scanSonyCameras().collect { list ->
                    _state.update { it.copy(bleDevices = list.toImmutableList()) }
                    val newOnes = list.filter { it.address !in loggedDeviceAddresses }
                    if (newOnes.isNotEmpty()) {
                        loggedDeviceAddresses = loggedDeviceAddresses + newOnes.map { it.address }
                        newOnes.forEach { dev ->
                            appendBleLog(
                                "Discovered ${dev.name} (${dev.address}, ${dev.rssi} dBm) " +
                                    "[${dev.advFlags.summary.ifBlank { "no flags" }}] raw=${dev.manufacturerDataHex}",
                            )
                        }
                    }
                }
            }.onFailure { err ->
                _state.update { it.copy(isScanningBle = false) }
                if (err !is CancellationException) {
                    appendBleLog("BLE scan error: ${err.message}")
                }
            }
        }
    }

    fun stopBleScan() {
        bleScanJob?.cancel()
        bleScanJob = null
        if (_state.value.isScanningBle) {
            _state.update { it.copy(isScanningBle = false) }
            appendBleLog("BLE scan stopped.")
        }
    }

    fun inspectUsb() {
        host.refreshUsbDeviceState()
        val report = host.usbProbe.inspectConnectedDevices()
        appendUsbLog(report.diagnosticLog, title = "Inspect USB")

        val sonyDev = host.usbProbe.findFirstSonyDevice() ?: return
        val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            host.requestUsbPermission(usbManager, sonyDev)
        }
    }

    fun queryUsbPtpDeviceInfo() {
        runUsbDiagnosticProbe(
            title = "Query USB PTP",
            startMessage = "Sending PTP GetDeviceInfo (0x1001)…",
            onRetryAfterPermission = ::queryUsbPtpDeviceInfo,
        ) { sonyDev ->
            host.usbProbe.queryPtpDeviceInfo(sonyDev).getOrElse { err -> "PTP probe error: ${err.message}" }
        }
    }

    fun probePcRemoteProperties() {
        runUsbDiagnosticProbe(
            title = "Probe USB 0x9209",
            startMessage = "Probing PC Remote properties (0x9201 -> 0x9209)…",
            onRetryAfterPermission = ::probePcRemoteProperties,
        ) { sonyDev ->
            val text = host.usbSession.probePcRemoteProperties(sonyDev).getOrElse { err -> "PC Remote probe error: ${err.message}" }
            recordProbeDebugDump(filename = "last_usb_0x9209.txt", tag = "USB_0x9209", text = text)
            text
        }
    }

    fun probeUsbContentsProtocolForDiagnostics() {
        runUsbDiagnosticProbe(
            title = "Probe USB SD",
            startMessage = "Probing USB SD card / PTP opcodes…",
            onRetryAfterPermission = ::probeUsbContentsProtocolForDiagnostics,
        ) { sonyDev ->
            val res = host.usbSession.probeContentsProtocol(sonyDev)
            val text = res.getOrElse { err -> "USB SD probe error: ${err.message}" }
            recordProbeDebugDump(filename = "last_usb_probe.txt", tag = "USB_PROBE", text = text)
            text
        }
    }

    fun probeCreativeLookOverWifiForDiagnostics() {
        host.scope.launch {
            host.prepareExclusivePtpSession()
            appendPtpLog("Connecting over Wi-Fi to probe camera properties (0x9209)…", title = "Probe Wi-Fi 0x9209")
            val config = runCatchingCancellable { host.resolveWifiPtpConfig(host.awaitTransferSettings()) }.getOrElse { err ->
                appendPtpLog("Wi-Fi probe error: ${err.message}")
                return@launch
            }
            val res = host.ptpIpSession.withRemoteTransport(config) { transport ->
                SonyPictureProfileApplier.probe(transport)
            }
            val text = res.getOrElse { err -> "Wi-Fi probe (${config.host}) failed: ${err.message}" }
            recordProbeDebugDump(filename = "last_wifi_0x9209.txt", tag = "WIFI_0x9209", text = text)
            appendPtpLog(text)
        }
    }

    fun probeWifiContentsProtocolForDiagnostics() {
        host.scope.launch {
            host.prepareExclusivePtpSession()
            appendPtpLog("Probing Wi-Fi SD card / PTP opcodes…", title = "Probe Wi-Fi SD")
            val config = runCatchingCancellable { host.resolveWifiPtpConfig(host.awaitTransferSettings()) }.getOrElse { err ->
                val msg = "Wi-Fi SD probe error: ${err.message}"
                if (BuildConfig.DEBUG) android.util.Log.w("SonyProbe", msg)
                appendPtpLog(msg)
                return@launch
            }
            val res = host.ptpIpSession.probeContentsProtocol(config)
            val text = res.getOrElse { err -> "Wi-Fi SD probe (${config.host}) failed: ${err.message}" }
            recordProbeDebugDump(filename = "last_wifi_probe.txt", tag = "WIFI_PROBE", text = text)
            appendPtpLog(text)
        }
    }

    private suspend fun recordProbeDebugDump(
        filename: String,
        tag: String,
        text: String,
    ) {
        if (!BuildConfig.DEBUG) return
        android.util.Log.i("SonyProbe", "$tag:\n$text")
        withContext(host.dispatchers.io) {
            runCatching { File(host.app.filesDir, filename).writeText(text) }
        }
    }

    /**
     * Builds a channel-scoped diagnostics report. Never leaks BLE GPS coordinates into USB-only exports,
     * and redacts MAC addresses, GPS coordinates, Direct SSIDs, and LAN host tails when [redactSensitive] is true.
     */
    fun buildDiagnosticsReport(
        category: DiagnosticsCategory = DiagnosticsCategory.ALL,
        redactSensitive: Boolean = true,
    ): String {
        val ble = host.bleConnector.state.value
        val conn = host.getConnectionSnapshot()
        val diag = _state.value
        val s = host.getTransferSettings()

        val includeBle = category == DiagnosticsCategory.ALL || category == DiagnosticsCategory.BLE
        val includeUsb = category == DiagnosticsCategory.ALL || category == DiagnosticsCategory.USB
        val includePtp = category == DiagnosticsCategory.ALL || category == DiagnosticsCategory.WIFI_PTP

        val raw = buildString {
            appendLine("=== SonyCompanion Diagnostics (${category.label}) ===")
            appendLine("Redacted: $redactSensitive | Saved Camera: ${conn.savedCameraName ?: "<none>"}")

            if (includeBle) {
                appendLine("BLE Address: ${conn.savedCameraAddress ?: "-"} | Auto-Connect: ${conn.autoConnectEnabled} | GPS Sync: ${conn.gpsSyncEnabled}")
                appendLine("BLE Connected: ${ble.isConnected} | Bonded: ${ble.isBonded} | MTU: ${ble.negotiatedMtu ?: "-"} | Last GATT: ${ble.lastGattStatus ?: "-"}")
                appendLine("Model: ${ble.cameraModel ?: "-"} | Firmware: ${ble.cameraFirmware ?: "-"}")
                appendLine("Wi-Fi Module State (CC09): ${ble.wifiModuleState ?: "-"} | Hotspot SSID: ${ble.wifiHotspotSsid ?: "-"} | BSSID: ${ble.wifiHotspotBssid ?: "-"}")
                appendLine("GPS Writes: ${ble.gpsWriteCount} | Last Coords: ${ble.lastCoordinatesText ?: "-"}")
                appendLine("BLE Status: ${ble.statusMessage}")
            }

            if (includeUsb) {
                appendLine("USB Attached: ${conn.isUsbCameraConnected} (${conn.usbCameraName ?: "-"})")
            }

            if (includePtp) {
                appendLine("Wi-Fi Config: host=${s.wifiHostIp}, ssid=${s.wifiSsid.ifBlank { "<blank>" }}, ssh=${s.useAccessAuthenSsh}")
                val mb = diag.thumbnailCacheBytes / (1024.0 * 1024.0)
                appendLine("Thumbnail Disk Cache: %.1f / 64.0 MB".format(Locale.US, mb))
            }

            val channelFilter: DiagChannel? = when (category) {
                DiagnosticsCategory.BLE -> DiagChannel.BLE
                DiagnosticsCategory.USB -> DiagChannel.USB
                DiagnosticsCategory.WIFI_PTP -> DiagChannel.PTP_IP
                DiagnosticsCategory.ALL -> null
            }
            val chronological = host.diagnosticsRecorder.formatEntries(channel = channelFilter, redactSensitive = false)
            if (chronological.isNotBlank()) {
                appendLine("\n--- Chronological Event Stream ---")
                appendLine(chronological)
            }

            if (includeBle && ble.discoveredServicesSummary.isNotBlank()) {
                appendLine("\n--- BLE GATT Services ---")
                appendLine(ble.discoveredServicesSummary)
            }
            if (includeUsb && diag.usbLog.isNotBlank()) {
                appendLine("\n--- USB Probe Output ---")
                appendLine(diag.usbLog)
            }
            if (includePtp && diag.ptpLog.isNotBlank()) {
                appendLine("\n--- Wi-Fi / PTP Probe Output ---")
                appendLine(diag.ptpLog)
            }
        }.trim()

        return if (redactSensitive) DiagnosticsRecorder.redact(raw) else raw
    }

    private fun runUsbDiagnosticProbe(
        title: String,
        startMessage: String,
        onRetryAfterPermission: () -> Unit,
        block: suspend (android.hardware.usb.UsbDevice) -> String,
    ) {
        host.closeMediaSessionIfOpen()
        host.refreshUsbDeviceState()
        val sonyDev = host.usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            appendUsbLog("No Sony USB device attached.", title = title)
            return
        }
        val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            host.requestUsbPermission(
                usbManager = usbManager,
                device = sonyDev,
                onGranted = onRetryAfterPermission,
                onDenied = { appendUsbLog("USB permission denied by user.", title = title) },
            )
            return
        }
        host.scope.launch {
            host.prepareExclusivePtpSession()
            appendUsbLog(startMessage, title = title)
            appendUsbLog(block(sonyDev))
        }
    }

    private fun appendToLog(existing: String, title: String?, body: String): String {
        val ts = logTimeFormatter.format(Instant.now())
        val entry = buildString {
            if (title != null) appendLine("[$ts] $title")
            append(body.trimEnd())
        }
        val combined = if (existing.isBlank()) entry else "$existing\n\n$entry"
        return if (combined.length > MAX_DIAG_LOG_CHARS) {
            "…(trimmed)…\n" + combined.takeLast(MAX_DIAG_LOG_CHARS)
        } else {
            combined
        }
    }

    companion object {
        private const val MAX_DIAG_LOG_CHARS = 40_000
        private val logTimeFormatter: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
    }
}
