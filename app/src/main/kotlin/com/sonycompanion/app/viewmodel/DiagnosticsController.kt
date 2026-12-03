package com.sonycompanion.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbManager
import com.sonycompanion.app.DiagnosticsCategory
import com.sonycompanion.app.DiagnosticsUiState
import com.sonycompanion.core.ble.SonyBleScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages BLE scanning, channel-filtered USB/Wi-Fi/PTP diagnostics probes, log formatting, and banners.
 */
internal class DiagnosticsController(
    private val host: CameraSessionHost,
    private val bleScanner: SonyBleScanner,
) {
    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    private var bleScanJob: Job? = null

    fun showStatusBanner(message: String) {
        _state.update { it.copy(statusBanner = message) }
    }

    fun clearBanner() {
        _state.update { it.copy(statusBanner = null) }
    }

    fun appendBleLog(body: String, title: String? = null) {
        _state.update { it.copy(bleLog = appendToLog(it.bleLog, title, body)) }
    }

    fun appendUsbLog(body: String, title: String? = null) {
        _state.update { it.copy(usbLog = appendToLog(it.usbLog, title, body)) }
    }

    fun appendPtpLog(body: String, title: String? = null) {
        _state.update { it.copy(ptpLog = appendToLog(it.ptpLog, title, body)) }
    }

    fun clearDiagnosticsLogs() {
        host.bleConnector.clearSessionLog()
        _state.update { it.copy(bleLog = "", usbLog = "", ptpLog = "") }
    }

    fun startBleScan() {
        bleScanJob?.cancel()
        _state.update {
            it.copy(isScanningBle = true, bleDevices = emptyList())
        }
        appendBleLog("Scanning for Sony BLE (0x012D)…", title = "BLE Scan")
        var loggedDeviceAddresses = emptySet<String>()
        bleScanJob = host.scope.launch {
            runCatching {
                bleScanner.scanSonyCameras().collect { list ->
                    _state.update { it.copy(bleDevices = list) }
                    val newOnes = list.filter { it.address !in loggedDeviceAddresses }
                    if (newOnes.isNotEmpty()) {
                        loggedDeviceAddresses = loggedDeviceAddresses + newOnes.map { it.address }
                        newOnes.forEach { dev ->
                            appendBleLog("Discovered ${dev.name} (${dev.address}, ${dev.rssi} dBm) [${dev.advFlags.summary.ifBlank { "no flags" }}]")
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
            host.usbSession.probePcRemoteProperties(sonyDev).getOrElse { err -> "PC Remote probe error: ${err.message}" }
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
            android.util.Log.i("SonyProbe", "USB_PROBE:\n$text")
            runCatching { File(host.app.filesDir, "last_usb_probe.txt").writeText(text) }
            text
        }
    }

    fun probeCreativeLookOverWifiForDiagnostics() {
        host.closeMediaSessionIfOpen()
        host.scope.launch {
            host.ensureRemoteSessionClosed()
            appendPtpLog("Connecting over Wi-Fi to probe camera properties (0x9209)…", title = "Probe Wi-Fi 0x9209")
            val config = runCatching { host.resolveWifiPtpConfig(host.getTransferSettings()) }.getOrElse { err ->
                appendPtpLog("Wi-Fi probe error: ${err.message}")
                return@launch
            }
            val res = host.ptpIpSession.probeCreativeLookProperties(config)
            appendPtpLog(res.getOrElse { err -> "Wi-Fi probe (${config.host}) failed: ${err.message}" })
        }
    }

    fun probeWifiContentsProtocolForDiagnostics() {
        host.closeMediaSessionIfOpen()
        host.scope.launch {
            host.ensureRemoteSessionClosed()
            appendPtpLog("Probing Wi-Fi SD card / PTP opcodes…", title = "Probe Wi-Fi SD")
            val config = runCatching { host.resolveWifiPtpConfig(host.getTransferSettings()) }.getOrElse { err ->
                val msg = "Wi-Fi SD probe error: ${err.message}"
                android.util.Log.w("SonyProbe", msg)
                appendPtpLog(msg)
                return@launch
            }
            val res = host.ptpIpSession.probeContentsProtocol(config)
            val text = res.getOrElse { err -> "Wi-Fi SD probe (${config.host}) failed: ${err.message}" }
            android.util.Log.i("SonyProbe", "WIFI_PROBE:\n$text")
            runCatching { File(host.app.filesDir, "last_wifi_probe.txt").writeText(text) }
            appendPtpLog(text)
        }
    }

    fun buildDiagnosticsReport(category: DiagnosticsCategory = DiagnosticsCategory.ALL): String {
        val ble = host.bleConnector.state.value
        val conn = host.getConnectionSnapshot()
        val diag = _state.value
        val s = host.getTransferSettings()
        return buildString {
            appendLine("=== SonyCompanion Diagnostics (${category.label}) ===")
            appendLine("Saved Camera: ${conn.savedCameraName ?: "<none>"} (${conn.savedCameraAddress ?: "-"})")
            appendLine("Auto-Connect: ${conn.autoConnectEnabled} | GPS Sync: ${conn.gpsSyncEnabled}")
            appendLine("BLE Connected: ${ble.isConnected} | Bonded: ${ble.isBonded} | Location Ready: ${ble.isLocationReady}")
            appendLine("Model: ${ble.cameraModel ?: "-"} | Firmware: ${ble.cameraFirmware ?: "-"}")
            appendLine("USB Attached: ${conn.isUsbCameraConnected} (${conn.usbCameraName ?: "-"})")
            appendLine("Wi-Fi Module State (CC09): ${ble.wifiModuleState ?: "-"} | Hotspot SSID: ${ble.wifiHotspotSsid ?: "-"} | BSSID: ${ble.wifiHotspotBssid ?: "-"}")
            appendLine("BLE Status: ${ble.statusMessage}")
            appendLine("GPS Writes: ${ble.gpsWriteCount} | Last Coords: ${ble.lastCoordinatesText ?: "-"}")
            appendLine("Wi-Fi Config: host=${s.wifiHostIp}, ssid=${s.wifiSsid.ifBlank { "<blank>" }}, ssh=${s.useAccessAuthenSsh}")

            val includeBle = category == DiagnosticsCategory.ALL || category == DiagnosticsCategory.BLE
            val includeUsb = category == DiagnosticsCategory.ALL || category == DiagnosticsCategory.USB
            val includePtp = category == DiagnosticsCategory.ALL || category == DiagnosticsCategory.WIFI_PTP

            if (includeBle) {
                if (diag.bleLog.isNotBlank()) {
                    appendLine("\n--- BLE Scan & Events ---")
                    appendLine(diag.bleLog)
                }
                if (ble.wakeDiagLog.isNotBlank()) {
                    appendLine("\n--- BLE Session & Wi-Fi Wake Trace ---")
                    appendLine(ble.wakeDiagLog)
                }
                if (ble.discoveredServicesSummary.isNotBlank()) {
                    appendLine("\n--- BLE GATT Services ---")
                    appendLine(ble.discoveredServicesSummary)
                }
            }
            if (includeUsb && diag.usbLog.isNotBlank()) {
                appendLine("\n--- USB Session Log ---")
                appendLine(diag.usbLog)
            }
            if (includePtp && diag.ptpLog.isNotBlank()) {
                appendLine("\n--- Wi-Fi / PTP Session Log ---")
                appendLine(diag.ptpLog)
            }
        }.trim()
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
            host.requestUsbPermission(usbManager, sonyDev, onRetryAfterPermission)
            return
        }
        host.scope.launch {
            host.ensureRemoteSessionClosed()
            appendUsbLog(startMessage, title = title)
            appendUsbLog(block(sonyDev))
        }
    }

    private fun appendToLog(existing: String, title: String?, body: String): String {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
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
    }
}
