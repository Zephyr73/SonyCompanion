package com.sonycompanion.app.viewmodel

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import com.sonycompanion.app.AppPermissions
import com.sonycompanion.app.BuildConfig
import com.sonycompanion.app.DiagnosticsCategory
import com.sonycompanion.app.DiagnosticsUiState
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.core.ble.SonyBleScanner
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.runCatchingCancellable
import com.sonycompanion.core.ptp.SonyCreativeLookApplier
import com.sonycompanion.core.ptp.SonyPictureProfileApplier
import com.sonycompanion.core.ptp.SonyRemoteTransport
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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

    val diagnosticEntries: StateFlow<ImmutableList<DiagEntry>> = host.diagnosticsRecorder.entries
        .map { it.toImmutableList() }
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000L), persistentListOf())

    private var bleScanJob: Job? = null
    private var activeProbeJob: Job? = null

    init {
        refreshCacheStats()
    }

    fun refreshCacheStats() {
        host.scope.launch(host.dispatchers.io) {
            val bytes = host.bitmapStore.thumbnailCache.totalDiskBytes()
            val sshHosts = SshKnownHostsStore.readHostSummaries(host.app).toImmutableList()
            val dumpFiles = if (BuildConfig.DEBUG) {
                host.app.filesDir.listFiles()
                    ?.filter { it.isFile && it.name.startsWith("last_") && it.name.endsWith(".txt") }
                    ?.sortedBy { it.name }
                    ?.map { "${it.name} (${(it.length() + 1023L) / 1024L} KB)" }
                    ?.toImmutableList()
                    ?: persistentListOf()
            } else {
                persistentListOf()
            }
            _state.update {
                it.copy(
                    thumbnailCacheBytes = bytes,
                    sshKnownHosts = sshHosts,
                    debugDumpFiles = dumpFiles,
                )
            }
        }
    }

    fun clearSshKnownHosts() {
        host.scope.launch(host.dispatchers.io) {
            val deleted = SshKnownHostsStore.clear(host.app)
            val sshHosts = SshKnownHostsStore.readHostSummaries(host.app).toImmutableList()
            _state.update { it.copy(sshKnownHosts = sshHosts) }
            val msg = if (deleted) {
                "Cleared pinned SSH host keys (ssh_known_hosts)."
            } else {
                "No pinned SSH host keys found."
            }
            host.diagnosticsRecorder.record(DiagChannel.PTP_IP, DiagSeverity.INFO, "SSH", msg)
            showStatusBanner(msg)
        }
    }

    fun resetActiveCameraSessions() {
        host.scope.launch {
            host.prepareExclusivePtpSession()
            host.invalidateResolvedWifiHost()
            val msg = "Active PTP/Media/Live sessions reset & Wi-Fi host cache cleared."
            host.diagnosticsRecorder.record(DiagChannel.PTP_IP, DiagSeverity.INFO, "Session", msg)
            appendPtpLog(msg, title = "Reset Sessions")
            showStatusBanner(msg)
            refreshCacheStats()
        }
    }

    @SuppressLint("MissingPermission")
    fun inspectBondedBleDevices() {
        if (!AppPermissions.hasBleConnectPermission(host.app)) {
            appendBleLog("BLUETOOTH_CONNECT permission is required to inspect bonded devices.", title = "Bonded BLE")
            return
        }
        val btAdapter = (host.app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (btAdapter == null) {
            appendBleLog("Bluetooth adapter unavailable on this device.", title = "Bonded BLE")
            return
        }
        val bonded = runCatching { btAdapter.bondedDevices.orEmpty() }.getOrElse { err ->
            appendBleLog("Failed to read bonded devices: ${err.message}", title = "Bonded BLE")
            return
        }
        val sonyPrefixes = listOf("ILCE-", "ILME-", "ZV-", "DSC-", "NEX-", "SLT-", "SONY")
        val sonyMatches = bonded.filter { dev ->
            val name = dev.name.orEmpty().uppercase(Locale.US)
            sonyPrefixes.any { prefix -> name.startsWith(prefix) }
        }
        val body = buildString {
            appendLine("Total bonded devices: ${bonded.size} | Sony matches: ${sonyMatches.size}")
            if (sonyMatches.isEmpty()) {
                append("No Sony-prefixed bonded Bluetooth devices found.")
            } else {
                sonyMatches.sortedBy { it.name.orEmpty() }.forEach { dev ->
                    val typeLabel = when (dev.type) {
                        BluetoothDevice.DEVICE_TYPE_LE -> "LE"
                        BluetoothDevice.DEVICE_TYPE_DUAL -> "DUAL"
                        BluetoothDevice.DEVICE_TYPE_CLASSIC -> "CLASSIC"
                        else -> "UNKNOWN"
                    }
                    appendLine("• ${dev.name ?: "<unnamed>"} (${dev.address}) type=$typeLabel bond=${dev.bondState}")
                }
            }
        }.trimEnd()
        appendBleLog(body, title = "Bonded BLE")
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
            runCatchingCancellable {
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
                appendBleLog("BLE scan error: ${err.message}")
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
        host.withUsbDevice(
            noDeviceMessage = "",
            onUnavailable = {},
            onPermissionDenied = {},
            onReady = {},
        )
    }

    fun queryUsbPtpDeviceInfo() {
        runUsbDiagnosticProbe(
            title = "Query USB PTP",
            startMessage = "Sending PTP GetDeviceInfo (0x1001)…",
        ) { sonyDev ->
            host.usbProbe.queryPtpDeviceInfo(sonyDev).getOrElse { err -> "PTP probe error: ${err.message}" }
        }
    }

    fun probePcRemoteProperties() {
        runUsbDiagnosticProbe(
            title = "Probe USB 0x9209",
            startMessage = "Probing PC Remote properties (0x9201 -> 0x9209)…",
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
        ) { sonyDev ->
            val res = host.usbSession.probeContentsProtocol(sonyDev)
            val text = res.getOrElse { err -> "USB SD probe error: ${err.message}" }
            recordProbeDebugDump(filename = "last_usb_probe.txt", tag = "USB_PROBE", text = text)
            text
        }
    }

    fun probeUsbReadinessAndLookMap() {
        runUsbDiagnosticProbe(
            title = "USB Readiness",
            startMessage = "Inspecting USB camera readiness & Creative Look map…",
        ) { sonyDev ->
            val res = host.usbSession.withRemoteTransport(sonyDev) { transport ->
                formatReadinessAndLookProbe(transport)
            }
            val text = res.getOrElse { err -> "USB readiness probe error: ${err.message}" }
            recordProbeDebugDump(filename = "last_usb_readiness.txt", tag = "USB_READINESS", text = text)
            text
        }
    }

    fun testWifiHostDiscovery() {
        launchDiagnosticProbe(label = "Test Wi-Fi Host") {
            val settings = host.awaitTransferSettings()
            val startMs = System.nanoTime()
            appendPtpLog(
                "Resolving camera host (configured='${settings.wifiHostIp.ifBlank { "auto" }}', ssid='${settings.wifiSsid.ifBlank { "<blank>" }}', ssh=${settings.useAccessAuthenSsh})…",
                title = "Test Wi-Fi Host",
            )
            val config = runCatchingCancellable { host.resolveWifiPtpConfig(settings) }.getOrElse { err ->
                val elapsed = (System.nanoTime() - startMs) / 1_000_000L
                appendPtpLog("Host resolution failed after ${elapsed} ms: ${err.message}")
                return@launchDiagnosticProbe
            }
            val discovered = runCatchingCancellable {
                host.ptpIpSession.discoverCameraHost(socketFactory = config.socketFactory)
            }.getOrNull()
            val elapsed = (System.nanoTime() - startMs) / 1_000_000L
            val summary = buildString {
                appendLine("Resolved Host: ${config.host} (${elapsed} ms)")
                appendLine("Discovery Probe: ${discovered ?: "<none responded on probe>"}")
                appendLine(formatSshAuthenSummary(config.useAccessAuthenSsh, config.sshUsername))
                append("Network SocketFactory: ${if (config.socketFactory != null) "Bound Wi-Fi Network" else "System Default"}")
            }
            appendPtpLog(summary)
        }
    }

    fun probeWifiReadinessAndLookMap() {
        launchDiagnosticProbe(label = "Wi-Fi Readiness") {
            host.prepareExclusivePtpSession()
            appendPtpLog("Connecting over Wi-Fi to inspect camera readiness & Creative Look map…", title = "Wi-Fi Readiness")
            val config = runCatchingCancellable { host.resolveWifiPtpConfig(host.awaitTransferSettings()) }.getOrElse { err ->
                appendPtpLog("Wi-Fi readiness error: ${err.message}")
                return@launchDiagnosticProbe
            }
            val res = host.ptpIpSession.withRemoteTransport(config) { transport ->
                formatReadinessAndLookProbe(transport)
            }
            val text = res.getOrElse { err -> "Wi-Fi readiness (${config.host}) failed: ${err.message}" }
            recordProbeDebugDump(filename = "last_wifi_readiness.txt", tag = "WIFI_READINESS", text = text)
            appendPtpLog(text)
        }
    }

    fun probeCreativeLookOverWifiForDiagnostics() {
        launchDiagnosticProbe(label = "Dump Wi-Fi 0x9209") {
            host.prepareExclusivePtpSession()
            appendPtpLog("Connecting over Wi-Fi to probe camera properties (0x9209)…", title = "Probe Wi-Fi 0x9209")
            val config = runCatchingCancellable { host.resolveWifiPtpConfig(host.awaitTransferSettings()) }.getOrElse { err ->
                appendPtpLog("Wi-Fi probe error: ${err.message}")
                return@launchDiagnosticProbe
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
        launchDiagnosticProbe(label = "Probe Wi-Fi SD") {
            host.prepareExclusivePtpSession()
            appendPtpLog("Probing Wi-Fi SD card / PTP opcodes…", title = "Probe Wi-Fi SD")
            val config = runCatchingCancellable { host.resolveWifiPtpConfig(host.awaitTransferSettings()) }.getOrElse { err ->
                val msg = "Wi-Fi SD probe error: ${err.message}"
                if (BuildConfig.DEBUG) android.util.Log.w("SonyProbe", msg)
                appendPtpLog(msg)
                return@launchDiagnosticProbe
            }
            val res = host.ptpIpSession.probeContentsProtocol(config)
            val text = res.getOrElse { err -> "Wi-Fi SD probe (${config.host}) failed: ${err.message}" }
            recordProbeDebugDump(filename = "last_wifi_probe.txt", tag = "WIFI_PROBE", text = text)
            appendPtpLog(text)
        }
    }

    private fun formatReadinessAndLookProbe(transport: SonyRemoteTransport): String {
        val readiness = SonyPictureProfileApplier.inspectReadiness(transport)
        val lookProbe = SonyCreativeLookApplier.probe(transport)
        return buildString {
            appendLine("=== Camera Readiness ===")
            appendLine("Mode: ${readiness.modeLabel} | Movie/S&Q: ${readiness.isMovieOrSnq}")
            appendLine("Active PP Slot: ${readiness.activeSlot?.code ?: "Unknown"} | PP Writable: ${readiness.ppWritable}")
            appendLine("Look Writable: ${readiness.lookWritable}")
            appendLine("Global Blocker: ${readiness.globalBlocker?.let { "${it.code}: ${it.title}" } ?: "None"}")
            appendLine("Look Blocker: ${readiness.lookBlocker?.let { "${it.code}: ${it.title}" } ?: "None"}")
            appendLine("Supported PP Slots: ${readiness.supportedSlots.joinToString(", ") { it.code }.ifBlank { "-" }}")
            appendLine()
            appendLine("=== Creative Look Map ===")
            append(lookProbe)
        }.trimEnd()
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
            val buildType = if (BuildConfig.DEBUG) "DEBUG" else "RELEASE"
            appendLine("App: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) [$buildType] ${BuildConfig.APPLICATION_ID}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Sessions: Media=${if (host.hasActiveMediaSession) "OPEN" else "Idle"} | LiveView=${host.liveViewStatusLabel} | Wi-FiNet=${if (host.hasActiveWifi) "Bound" else "None"}")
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
                appendLine("Last PTP Transport: ${conn.activeWifiTransportLabel ?: "-"}")
                appendLine("SSH Known Hosts: ${diag.sshKnownHosts.size}${if (diag.sshKnownHosts.isNotEmpty()) " [${diag.sshKnownHosts.joinToString(", ")}]" else ""}")
                val mb = diag.thumbnailCacheBytes / (1024.0 * 1024.0)
                appendLine("Thumbnail Disk Cache: %.1f / 64.0 MB".format(Locale.US, mb))
            }

            val channels: Set<DiagChannel>? = when (category) {
                DiagnosticsCategory.BLE -> setOf(DiagChannel.BLE)
                DiagnosticsCategory.USB -> setOf(DiagChannel.USB)
                DiagnosticsCategory.WIFI_PTP -> setOf(DiagChannel.PTP_IP, DiagChannel.MEDIA, DiagChannel.LIVE)
                DiagnosticsCategory.ALL -> null
            }
            val chronological = host.diagnosticsRecorder.formatEntries(channels = channels, redactSensitive = false)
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

    fun cancelActiveProbe() {
        val label = _state.value.activeProbeLabel ?: return
        activeProbeJob?.cancel()
        activeProbeJob = null
        host.ptpIpSession.abortActiveSession()
        _state.update { it.copy(activeProbeLabel = null) }
        val msg = "Cancelled probe: $label"
        host.diagnosticsRecorder.record(DiagChannel.PTP_IP, DiagSeverity.WARN, "Probe", msg)
        showStatusBanner("Cancelled $label.")
    }

    private fun launchDiagnosticProbe(
        label: String,
        block: suspend () -> Unit,
    ) {
        if (_state.value.activeProbeLabel != null) {
            showStatusBanner("Probe already running: ${_state.value.activeProbeLabel}")
            return
        }
        var jobRef: Job? = null
        jobRef = host.scope.launch {
            _state.update { it.copy(activeProbeLabel = label) }
            try {
                block()
            } finally {
                if (activeProbeJob === jobRef) {
                    activeProbeJob = null
                    _state.update { it.copy(activeProbeLabel = null) }
                }
                refreshCacheStats()
            }
        }
        activeProbeJob = jobRef
    }

    private fun runUsbDiagnosticProbe(
        title: String,
        startMessage: String,
        block: suspend (android.hardware.usb.UsbDevice) -> String,
    ) {
        if (_state.value.activeProbeLabel != null) {
            showStatusBanner("Probe already running: ${_state.value.activeProbeLabel}")
            return
        }
        host.closeMediaSessionIfOpen()
        host.withUsbDevice(
            noDeviceMessage = "No Sony USB device attached.",
            onUnavailable = { msg -> appendUsbLog(msg, title = title) },
            onPermissionDenied = { appendUsbLog("USB permission denied by user.", title = title) },
            onReady = { sonyDev ->
                launchDiagnosticProbe(label = title) {
                    host.prepareExclusivePtpSession()
                    appendUsbLog(startMessage, title = title)
                    appendUsbLog(block(sonyDev))
                }
            },
        )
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

        internal fun formatSshAuthenSummary(useSsh: Boolean, sshUsername: String): String {
            val userTag = if (sshUsername.isNotBlank()) "user set" else "no user"
            return "SSH Access Authen: ${if (useSsh) "Enabled" else "Off"} ($userTag)"
        }
    }
}
