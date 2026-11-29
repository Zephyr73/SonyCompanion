package com.sonycompanion.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.WifiHotspotCredentials
import com.sonycompanion.core.database.CreativeLookPresetEntity
import com.sonycompanion.core.database.PresetBackupCodec
import com.sonycompanion.core.database.StarterPresets
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaStoreSaver
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.UsbMtpClient
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

enum class TransferMethod {
    USB,
    WIFI,
}

enum class MediaGroupBy(val label: String) {
    DAY("Day"),
    MONTH("Month"),
    YEAR("Year"),
}

enum class ImportFormatPreference(val label: String) {
    JPEG_ONLY("JPEG only"),
    RAW_ONLY("RAW only"),
    JPEG_AND_RAW("JPEG + RAW"),
}

data class TransferSettings(
    val importFormat: ImportFormatPreference = ImportFormatPreference.JPEG_AND_RAW,
    val includeVideos: Boolean = true,
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val wifiHostIp: String = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
    val useAccessAuthenSsh: Boolean = true,
    val sshUsername: String = "",
    val sshPassword: String = "",
)

data class TransferUiState(
    val activeMethod: TransferMethod? = null,
    val isScanning: Boolean = false,
    val isDownloading: Boolean = false,
    val items: List<CameraMediaItem> = emptyList(),
    val selectedHandles: Set<Int> = emptySet(),
    val groupBy: MediaGroupBy = MediaGroupBy.DAY,
    val settings: TransferSettings = TransferSettings(),
    val statusText: String = "Tap Scan SD Card to choose USB or Wi-Fi transfer.",
    val downloadProgressText: String = "",
)

enum class LookApplyTarget(val label: String) {
    WIFI("Wi-Fi / Hotspot"),
    USB("USB-C (PC Remote)"),
}

data class CreativeLooksUiState(
    val isBusy: Boolean = false,
    val applyTarget: LookApplyTarget = LookApplyTarget.WIFI,
    val lastAppliedPresetId: String? = null,
    val baselineCameraLook: CreativeLookPreset? = null,
    val statusText: String = "",
    val probeText: String = "",
)

data class ConnectionUiState(
    val savedCameraAddress: String? = null,
    val savedCameraName: String? = null,
    val autoConnectEnabled: Boolean = true,
    val gpsSyncEnabled: Boolean = true,
    val isWakingWifi: Boolean = false,
    val activeWifiSsid: String? = null,
    val wifiStatusText: String = "",
)

data class DiagnosticsUiState(
    val isScanningBle: Boolean = false,
    val bleDevices: List<DiscoveredSonyBleDevice> = emptyList(),
    val bleLog: String = "Tap 'Scan Sony BLE' with A6700 Bluetooth Pairing open.",
    val usbLog: String = "Plug A6700 via USB-C OTG cable and tap 'Inspect USB'.",
    val ptpLog: String = "",
    val statusBanner: String? = null,
)

data class AppUpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadPercent: Int? = null,
    val availableRelease: ReleaseInfo? = null,
    val statusText: String = "",
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SonyCompanionApp
    private val prefs = application.getSharedPreferences("sony_companion_prefs", Context.MODE_PRIVATE)
    private val sshKnownHostsFile = java.io.File(application.filesDir, "ssh_known_hosts")
    private val db = app.database
    private val lookDao = db.creativeLookDao()
    private val bleScanner = com.sonycompanion.core.ble.SonyBleScanner(application)
    private val bleConnector = app.bleConnector
    private val usbProbe = UsbPtpProbe(application)
    private val usbMtpClient = UsbMtpClient(application)
    private val usbSession = UsbPtpSession(application)
    private val ptpIpSession = PtpIpSession()

    private var pendingUsbAction: (() -> Unit)? = null

    private var bleScanJob: Job? = null
    private var scanMediaJob: Job? = null
    private var activeWifiCallback: ConnectivityManager.NetworkCallback? = null
    private var activeWifiNetwork: Network? = null
    private var lastResolvedWifiHost: String? = null
    private var lastWifiDirectCreds: Pair<String, String>? = null

    val presets: StateFlow<List<CreativeLookPreset>> = lookDao.observeAll()
        .map { entities -> entities.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val bleConnection: StateFlow<BleConnectionState> = bleConnector.state

    private val _transfer = MutableStateFlow(TransferUiState(settings = loadTransferSettings()))
    val transfer: StateFlow<TransferUiState> = _transfer.asStateFlow()

    private val _looks = MutableStateFlow(CreativeLooksUiState())
    val looks: StateFlow<CreativeLooksUiState> = _looks.asStateFlow()

    private val _connection = MutableStateFlow(loadConnectionState())
    val connection: StateFlow<ConnectionUiState> = _connection.asStateFlow()

    private val _diagnostics = MutableStateFlow(DiagnosticsUiState())
    val diagnostics: StateFlow<DiagnosticsUiState> = _diagnostics.asStateFlow()

    private val _updateState = MutableStateFlow(AppUpdateUiState())
    val updateState: StateFlow<AppUpdateUiState> = _updateState.asStateFlow()

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_USB_PERMISSION) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) {
                    val action = pendingUsbAction
                    pendingUsbAction = null
                    action?.invoke()
                } else {
                    pendingUsbAction = null
                }
                _diagnostics.update {
                    it.copy(
                        usbLog = if (granted) {
                            "${it.usbLog}\nUSB permission granted!"
                        } else {
                            "${it.usbLog}\nUSB permission denied by user."
                        }
                    )
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            val existing = lookDao.getAll()
            val hasLegacyStarters = existing.any { it.id in StarterPresets.legacyStarterIds }
            if (existing.isEmpty() || hasLegacyStarters) {
                StarterPresets.legacyStarterIds.forEach { lookDao.deleteById(it) }
                lookDao.upsertAll(StarterPresets.defaults().map { CreativeLookPresetEntity.fromModel(it) })
            }
        }

        // Automatically pre-fill A6700's built-in Wi-Fi Hotspot SSID/password when read via bonded BLE (0xCC06/0xCC07)
        viewModelScope.launch {
            bleConnector.state.collect { ble ->
                val ssid = ble.wifiHotspotSsid
                val pw = ble.wifiHotspotPassword
                if (!ssid.isNullOrBlank() || !pw.isNullOrBlank()) {
                    _transfer.update { current ->
                        val curSettings = current.settings
                        val updated = curSettings.copy(
                            wifiSsid = ssid ?: curSettings.wifiSsid,
                            wifiPassword = pw ?: curSettings.wifiPassword,
                            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
                        )
                        if (updated != curSettings) {
                            saveTransferSettings(updated)
                            current.copy(settings = updated)
                        } else {
                            current
                        }
                    }
                }
            }
        }

        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            application.registerReceiver(usbPermissionReceiver, filter)
        }

        tryAutoConnectKnownCamera()
    }

    override fun onCleared() {
        super.onCleared()
        releaseWifiNetwork()
        runCatching { getApplication<Application>().unregisterReceiver(usbPermissionReceiver) }
    }

    @SuppressLint("MissingPermission")
    fun pairDiscoveredDevice(device: DiscoveredSonyBleDevice) {
        stopBleScan()
        saveKnownCamera(device.address, device.name)
        _diagnostics.update { it.copy(bleDevices = emptyList()) }
        val isAlreadyBonded = runCatching { device.device.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        bleConnector.pairAndConnect(device.device, device.name, autoConnect = isAlreadyBonded)
        LocationSyncService.start(app, device.address, device.name, _connection.value.gpsSyncEnabled)
    }

    fun reconnectSavedCamera() {
        val (addr, name) = resolveSavedOrBondedCamera() ?: return
        saveKnownCamera(addr, name)
        bleConnector.connectByAddress(addr, name, autoConnect = true)
        LocationSyncService.start(app, addr, name, _connection.value.gpsSyncEnabled)
    }

    fun disconnectBle() {
        LocationSyncService.stop(app)
    }

    fun disconnectWifiDirect() {
        val network = activeWifiNetwork
        val host = lastResolvedWifiHost ?: _transfer.value.settings.wifiHostIp.trim()
            .takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
            ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        val settings = _transfer.value.settings

        viewModelScope.launch {
            _connection.update { it.copy(wifiStatusText = "Turning off camera Wi-Fi…") }
            withTimeoutOrNull(2_000L) {
                if (network != null) {
                    val cfg = WifiPtpConfig(
                        host = host,
                        useAccessAuthenSsh = settings.useAccessAuthenSsh,
                        sshUsername = settings.sshUsername.trim(),
                        sshPassword = settings.sshPassword,
                        socketFactory = network.socketFactory,
                        knownHostsFile = sshKnownHostsFile,
                    )
                    runCatching { ptpIpSession.turnOffCameraWifi(cfg) }
                }
                if (bleConnector.state.value.isConnected && bleConnector.state.value.isBonded) {
                    runCatching { bleConnector.turnOffCameraWifi() }
                }
            }
            releaseWifiNetwork()
            _connection.update {
                it.copy(
                    isWakingWifi = false,
                    activeWifiSsid = null,
                    wifiStatusText = "Camera Wi-Fi turned off & disconnected",
                )
            }
        }
    }

    fun setGpsSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("gps_sync_enabled", enabled).apply()
        _connection.update { it.copy(gpsSyncEnabled = enabled) }
        if (bleConnector.state.value.connectedAddress != null) {
            LocationSyncService.setGpsEnabled(app, enabled)
        }
    }

    fun setAutoConnectEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_connect_ble", enabled).apply()
        _connection.update { it.copy(autoConnectEnabled = enabled) }
        if (enabled && bleConnector.state.value.connectedAddress == null) {
            tryAutoConnectKnownCamera()
        }
    }

    fun forgetSavedCamera() {
        disconnectBle()
        runCatching { sshKnownHostsFile.delete() }
        prefs.edit()
            .remove("saved_camera_address")
            .remove("saved_camera_name")
            .apply()
        _connection.update { it.copy(savedCameraAddress = null, savedCameraName = null) }
    }

    @SuppressLint("MissingPermission")
    fun tryAutoConnectKnownCamera() {
        val known = resolveSavedOrBondedCamera()
        if (known != null) {
            _connection.update { it.copy(savedCameraAddress = known.first, savedCameraName = known.second) }
            if (_connection.value.autoConnectEnabled &&
                hasBleConnectPermission() &&
                bleConnector.state.value.connectedAddress == null
            ) {
                val btAdapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                if (btAdapter?.isEnabled == true) {
                    bleConnector.connectByAddress(known.first, known.second, autoConnect = true)
                    LocationSyncService.start(app, known.first, known.second, _connection.value.gpsSyncEnabled)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolveSavedOrBondedCamera(): Pair<String, String>? {
        val savedAddr = prefs.getString("saved_camera_address", null)
        val savedName = prefs.getString("saved_camera_name", null)
        if (!savedAddr.isNullOrBlank()) {
            return savedAddr to (savedName ?: "ILCE-6700")
        }
        if (!hasBleConnectPermission()) return null
        val btAdapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return null
        val bonded = runCatching { btAdapter.bondedDevices }.getOrNull().orEmpty()
        val sonyCam = bonded.firstOrNull { dev ->
            val n = dev.name.orEmpty().uppercase()
            n.startsWith("ILCE-") || n.startsWith("ZV-") || n.startsWith("DSC-") || n.contains("SONY")
        } ?: return null
        saveKnownCamera(sonyCam.address, sonyCam.name ?: "Sony Camera")
        return sonyCam.address to (sonyCam.name ?: "Sony Camera")
    }

    private fun saveKnownCamera(address: String, name: String) {
        prefs.edit()
            .putString("saved_camera_address", address)
            .putString("saved_camera_name", name)
            .apply()
        _connection.update { it.copy(savedCameraAddress = address, savedCameraName = name) }
    }

    private fun hasBleConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun loadConnectionState(): ConnectionUiState = ConnectionUiState(
        savedCameraAddress = prefs.getString("saved_camera_address", null),
        savedCameraName = prefs.getString("saved_camera_name", null),
        autoConnectEnabled = prefs.getBoolean("auto_connect_ble", true),
        gpsSyncEnabled = prefs.getBoolean("gps_sync_enabled", true),
    )

    fun buildDiagnosticsReport(): String {
        val ble = bleConnector.state.value
        val conn = _connection.value
        val diag = _diagnostics.value
        val s = _transfer.value.settings
        return buildString {
            appendLine("=== SonyCompanion Diagnostics ===")
            appendLine("Saved Camera: ${conn.savedCameraName ?: "<none>"} (${conn.savedCameraAddress ?: "-"})")
            appendLine("Auto-Connect: ${conn.autoConnectEnabled} | GPS Sync: ${conn.gpsSyncEnabled}")
            appendLine("BLE Connected: ${ble.isConnected} | Bonded: ${ble.isBonded} | Location Ready: ${ble.isLocationReady}")
            appendLine("Model: ${ble.cameraModel ?: "-"} | Firmware: ${ble.cameraFirmware ?: "-"}")
            appendLine("Wi-Fi Module State (CC09): ${ble.wifiModuleState ?: "-"} | Hotspot SSID: ${ble.wifiHotspotSsid ?: "-"} | BSSID: ${ble.wifiHotspotBssid ?: "-"}")
            appendLine("BLE Status: ${ble.statusMessage}")
            appendLine("GPS Writes: ${ble.gpsWriteCount} | Last Coords: ${ble.lastCoordinatesText ?: "-"}")
            appendLine("Wi-Fi Config: host=${s.wifiHostIp}, ssid=${s.wifiSsid.ifBlank { "<blank>" }}, ssh=${s.useAccessAuthenSsh}")
            if (ble.wakeDiagLog.isNotBlank()) {
                appendLine("\n--- BLE Wi-Fi Wake Trace ---")
                appendLine(ble.wakeDiagLog)
            }
            if (ble.discoveredServicesSummary.isNotBlank()) {
                appendLine("\n--- BLE GATT Services ---")
                appendLine(ble.discoveredServicesSummary)
            }
            if (diag.usbLog.isNotBlank()) {
                appendLine("\n--- USB Log ---")
                appendLine(diag.usbLog)
            }
            if (diag.ptpLog.isNotBlank()) {
                appendLine("\n--- PTP / Creative Look Probe ---")
                appendLine(diag.ptpLog)
            }
        }.trim()
    }

    fun savePreset(preset: CreativeLookPreset) {
        viewModelScope.launch {
            lookDao.upsert(CreativeLookPresetEntity.fromModel(preset.copy(updatedAtEpochMs = System.currentTimeMillis())))
        }
    }

    fun toggleFavorite(preset: CreativeLookPreset) {
        savePreset(preset.copy(isFavorite = !preset.isFavorite))
    }

    fun deletePreset(id: String) {
        viewModelScope.launch {
            lookDao.deleteById(id)
        }
    }

    fun duplicatePreset(preset: CreativeLookPreset) {
        val copy = preset.copy(
            id = java.util.UUID.randomUUID().toString(),
            name = "${preset.name} (Copy)",
            isStarter = false,
            updatedAtEpochMs = System.currentTimeMillis(),
        )
        savePreset(copy)
    }

    fun setLookApplyTarget(target: LookApplyTarget) {
        _looks.update { it.copy(applyTarget = target) }
    }

    fun clearLookStatus() {
        _looks.update { it.copy(statusText = "") }
    }

    fun connectWifiFromQr(parsed: ParsedWifiQr) {
        val current = _transfer.value.settings
        val updated = current.copy(
            wifiSsid = parsed.ssid,
            wifiPassword = parsed.password,
            wifiHostIp = com.sonycompanion.core.ptp.PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        updateTransferSettings(updated)
        viewModelScope.launch {
            _connection.update { it.copy(isWakingWifi = true, wifiStatusText = "Joining ${parsed.ssid}…") }
            val network = requestWifiDirectNetwork(parsed.ssid, parsed.password)
            if (network != null) {
                lastWifiDirectCreds = parsed.ssid to parsed.password
                lastResolvedWifiHost = com.sonycompanion.core.ptp.PtpConstants.DEFAULT_CAMERA_DIRECT_IP
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        activeWifiSsid = parsed.ssid,
                        wifiStatusText = "Connected to ${parsed.ssid}",
                    )
                }
            } else {
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        wifiStatusText = "Could not join ${parsed.ssid}. Confirm Wi-Fi Direct is open on camera.",
                    )
                }
            }
        }
    }

    /**
     * Turns on the saved A6700's Wi-Fi Direct hotspot over BLE (8000CC00/CC08 -> 0x01),
     * reads SSID & password (CC06/CC07), and joins via WifiNetworkSpecifier with zero manual input.
     */
    fun wakeAndJoinWifiViaBluetooth() {
        if (_connection.value.isWakingWifi) return
        viewModelScope.launch {
            _connection.update { it.copy(isWakingWifi = true, wifiStatusText = "Checking Bluetooth link…") }
            try {
                if (!bleConnector.state.value.isConnected || !bleConnector.state.value.isBonded) {
                    val saved = resolveSavedOrBondedCamera()
                    if (saved == null) {
                        _connection.update {
                            it.copy(
                                isWakingWifi = false,
                                wifiStatusText = "Pair your camera via Bluetooth first.",
                            )
                        }
                        return@launch
                    }
                    reconnectSavedCamera()
                    _connection.update { it.copy(wifiStatusText = "Reconnecting Bluetooth to ${saved.second}…") }
                    val ready = withTimeoutOrNull(7_000L) {
                        bleConnector.state.first { it.isConnected && it.isBonded }
                    }
                    if (ready == null) {
                        _connection.update {
                            it.copy(
                                isWakingWifi = false,
                                wifiStatusText = "Camera did not respond over Bluetooth. Turn camera ON (or enable Cnct. while Power OFF).",
                            )
                        }
                        return@launch
                    }
                }

                val credsResult = wakeAndJoinWifiLocked { step ->
                    _connection.update { it.copy(wifiStatusText = step) }
                }
                credsResult.onSuccess { (creds, resolvedHost) ->
                    _connection.update {
                        it.copy(
                            isWakingWifi = false,
                            activeWifiSsid = creds.ssid,
                            wifiStatusText = "Ready on ${creds.ssid} ($resolvedHost)",
                        )
                    }
                }.onFailure { err ->
                    _connection.update {
                        it.copy(
                            isWakingWifi = false,
                            wifiStatusText = err.message ?: "Bluetooth Wi-Fi wake failed.",
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        wifiStatusText = t.message ?: "Bluetooth Wi-Fi wake failed.",
                    )
                }
            }
        }
    }

    private suspend fun wakeAndJoinWifiLocked(
        onProgress: (String) -> Unit,
    ): Result<Pair<WifiHotspotCredentials, String>> {
        onProgress("Waking camera Wi-Fi hotspot via Bluetooth…")
        val wakeRes = bleConnector.wakeCameraWifi()
        val creds = wakeRes.getOrElse { return Result.failure(it) }

        val updated = _transfer.value.settings.copy(
            wifiSsid = creds.ssid,
            wifiPassword = creds.password,
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        updateTransferSettings(updated)

        onProgress("Joining ${creds.ssid}…")
        val network = requestWifiDirectNetwork(creds.ssid, creds.password)
            ?: return Result.failure(
                IllegalStateException("Camera hotspot '${creds.ssid}' woke up, but Android declined or timed out joining it."),
            )
        lastWifiDirectCreds = creds.ssid to creds.password

        onProgress("Verifying camera PTP/IP (${PtpConstants.DEFAULT_CAMERA_DIRECT_IP})…")
        val host = ptpIpSession.discoverCameraHost(socketFactory = network.socketFactory)
            ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        lastResolvedWifiHost = host
        return Result.success(creds to host)
    }

    fun probeCreativeLookOverWifiForDiagnostics() {
        viewModelScope.launch {
            _diagnostics.update { it.copy(ptpLog = "Connecting over Wi-Fi to probe A6700 properties (0x9209)…") }
            val config = runCatching { resolveWifiPtpConfig(_transfer.value.settings) }.getOrElse { err ->
                _diagnostics.update { it.copy(ptpLog = "Wi-Fi probe error: ${err.message}") }
                return@launch
            }
            val res = ptpIpSession.probeCreativeLookProperties(config)
            _diagnostics.update {
                it.copy(
                    ptpLog = res.getOrElse { err -> "Wi-Fi probe (${config.host}) failed: ${err.message}" },
                )
            }
        }
    }

    fun probeCreativeLookOnCamera() {
        val target = _looks.value.applyTarget
        if (target == LookApplyTarget.USB) {
            val sonyDev = usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _looks.update { it.copy(statusText = "No Sony USB device found. Connect A6700 via USB-C in PC Remote mode.") }
                return
            }
            val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(sonyDev)) {
                _looks.update { it.copy(statusText = "Waiting for USB permission…") }
                requestUsbPermission(usbManager, sonyDev) { probeCreativeLookOnCamera() }
                return
            }
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = "Probing A6700 Creative Look properties over USB…") }
                val res = usbSession.probeCreativeLookProperties(sonyDev)
                _looks.update {
                    it.copy(
                        isBusy = false,
                        probeText = res.getOrElse { err -> "USB probe failed: ${err.message}" },
                        statusText = if (res.isSuccess) "USB property probe complete." else "USB probe failed: ${res.exceptionOrNull()?.message}",
                    )
                }
            }
        } else {
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = "Connecting over Wi-Fi to probe A6700 Creative Look properties…") }
                val cfgRes = runCatching { resolveWifiPtpConfig(_transfer.value.settings) }
                val config = cfgRes.getOrElse { err ->
                    _looks.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi connection failed") }
                    return@launch
                }
                val res = ptpIpSession.probeCreativeLookProperties(config)
                _looks.update {
                    it.copy(
                        isBusy = false,
                        probeText = res.getOrElse { err -> "Wi-Fi probe (${config.host}) failed: ${err.message}" },
                        statusText = if (res.isSuccess) {
                            "Wi-Fi (${config.host}): Creative Look properties resolved."
                        } else {
                            "Wi-Fi probe (${config.host}) failed: ${res.exceptionOrNull()?.message}"
                        },
                    )
                }
            }
        }
    }

    fun applyCreativeLookPreset(preset: CreativeLookPreset) {
        val captureBaseline = _looks.value.baselineCameraLook == null
        executeLookWrite(
            statusMessage = "Applying '${preset.name}'…",
            usbOp = { dev -> usbSession.applyCreativeLookPreset(dev, preset, captureBaseline) },
            wifiOp = { cfg -> ptpIpSession.applyCreativeLookPreset(cfg, preset, captureBaseline) },
            onSuccess = { hostLabel, applied ->
                _looks.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = preset.id,
                        baselineCameraLook = current.baselineCameraLook ?: applied.previousCameraLook,
                        statusText = if (hostLabel != null) "$hostLabel: ${applied.summary}" else applied.summary,
                    )
                }
            },
        )
    }

    fun revertCameraLook() {
        val baseline = _looks.value.baselineCameraLook ?: return
        executeLookWrite(
            statusMessage = "Reverting camera to '${baseline.name}'…",
            usbOp = { dev -> usbSession.applyCreativeLookPreset(dev, baseline, capturePrevious = false) },
            wifiOp = { cfg -> ptpIpSession.applyCreativeLookPreset(cfg, baseline, capturePrevious = false) },
            onSuccess = { hostLabel, applied ->
                _looks.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = null,
                        baselineCameraLook = null,
                        statusText = (if (hostLabel != null) "$hostLabel: " else "") +
                            "Reverted to ${baseline.baseLook.code} (${applied.updatedCount} restored).",
                    )
                }
            },
        )
    }

    fun resetCreativeLookToDefaults() {
        executeLookWrite(
            statusMessage = "Resetting camera active look to Standard (ST / 0s)…",
            usbOp = { dev -> usbSession.resetCreativeLookToDefaults(dev) },
            wifiOp = { cfg -> ptpIpSession.resetCreativeLookToDefaults(cfg) },
            onSuccess = { hostLabel, applied ->
                _looks.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = null,
                        baselineCameraLook = null,
                        statusText = (if (hostLabel != null) "$hostLabel: " else "") +
                            "Reset camera look to default ST (${applied.updatedCount} updated).",
                    )
                }
            },
        )
    }

    fun importCreativeLookFromCamera(onLoaded: (CreativeLookPreset) -> Unit) {
        val target = _looks.value.applyTarget
        if (target == LookApplyTarget.USB) {
            val sonyDev = usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _looks.update { it.copy(statusText = "No Sony USB device found. Connect A6700 via USB-C in PC Remote mode.") }
                return
            }
            val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(sonyDev)) {
                _looks.update { it.copy(statusText = "Waiting for USB permission…") }
                requestUsbPermission(usbManager, sonyDev) { importCreativeLookFromCamera(onLoaded) }
                return
            }
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = "Reading active Creative Look from A6700 over USB…") }
                usbSession.readCurrentCreativeLook(sonyDev)
                    .onSuccess { imported ->
                        _looks.update {
                            it.copy(
                                isBusy = false,
                                statusText = "Loaded active camera look: ${imported.baseLook.code} (${imported.baseLook.label})",
                            )
                        }
                        onLoaded(imported)
                    }
                    .onFailure { err ->
                        _looks.update { it.copy(isBusy = false, statusText = "USB import failed: ${err.message}") }
                    }
            }
        } else {
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = "Reading active Creative Look from A6700 over Wi-Fi…") }
                val config = runCatching {
                    resolveWifiPtpConfig(_transfer.value.settings) { step ->
                        _looks.update { it.copy(statusText = step) }
                    }
                }.getOrElse { err ->
                    _looks.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi connection failed") }
                    return@launch
                }
                ptpIpSession.readCurrentCreativeLook(config)
                    .onSuccess { imported ->
                        _looks.update {
                            it.copy(
                                isBusy = false,
                                statusText = "Wi-Fi (${config.host}): Loaded active ${imported.baseLook.code} look.",
                            )
                        }
                        onLoaded(imported)
                    }
                    .onFailure { err ->
                        lastResolvedWifiHost = null
                        _looks.update { it.copy(isBusy = false, statusText = "Wi-Fi (${config.host}) import failed: ${err.message}") }
                    }
            }
        }
    }

    private fun executeLookWrite(
        statusMessage: String,
        usbOp: suspend (UsbDevice) -> Result<com.sonycompanion.core.ptp.ApplyPresetResult>,
        wifiOp: suspend (WifiPtpConfig) -> Result<com.sonycompanion.core.ptp.ApplyPresetResult>,
        onSuccess: (hostLabel: String?, result: com.sonycompanion.core.ptp.ApplyPresetResult) -> Unit,
    ) {
        val target = _looks.value.applyTarget
        if (target == LookApplyTarget.USB) {
            val sonyDev = usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _looks.update { it.copy(statusText = "No Sony USB device found. Connect A6700 via USB-C in PC Remote mode.") }
                return
            }
            val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(sonyDev)) {
                _looks.update { it.copy(statusText = "Waiting for USB permission…") }
                requestUsbPermission(usbManager, sonyDev) {
                    viewModelScope.launch {
                        _looks.update { it.copy(isBusy = true, statusText = statusMessage) }
                        usbOp(sonyDev)
                            .onSuccess { onSuccess("USB", it) }
                            .onFailure { err -> _looks.update { it.copy(isBusy = false, statusText = "USB error: ${err.message}") } }
                    }
                }
                return
            }
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = statusMessage) }
                usbOp(sonyDev)
                    .onSuccess { onSuccess("USB", it) }
                    .onFailure { err -> _looks.update { it.copy(isBusy = false, statusText = "USB error: ${err.message}") } }
            }
        } else {
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = statusMessage) }
                val config = runCatching {
                    resolveWifiPtpConfig(_transfer.value.settings) { step ->
                        _looks.update { it.copy(statusText = step) }
                    }
                }.getOrElse { err ->
                    _looks.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi discovery failed") }
                    return@launch
                }
                wifiOp(config)
                    .onSuccess { onSuccess("Wi-Fi (${config.host})", it) }
                    .onFailure { err ->
                        lastResolvedWifiHost = null
                        _looks.update { it.copy(isBusy = false, statusText = "Wi-Fi (${config.host}) failed: ${err.message}") }
                    }
            }
        }
    }

    private suspend fun resolveWifiPtpConfig(
        settings: TransferSettings,
        onProgress: (String) -> Unit = {},
    ): WifiPtpConfig {
        val bleReady = bleConnector.state.value.isConnected && bleConnector.state.value.isBonded
        var currentSettings = settings
        val creds = currentSettings.wifiSsid to currentSettings.wifiPassword
        var network: Network? = if (currentSettings.wifiSsid.isNotBlank()) {
            val existing = activeWifiNetwork
            if (existing != null && lastWifiDirectCreds == creds) {
                existing
            } else {
                onProgress("Joining Wi-Fi '${currentSettings.wifiSsid}'…")
                val joined = requestWifiDirectNetwork(currentSettings.wifiSsid, currentSettings.wifiPassword)
                if (joined != null) {
                    lastWifiDirectCreds = creds
                    _connection.update { it.copy(activeWifiSsid = currentSettings.wifiSsid) }
                    joined
                } else if (bleReady) {
                    // Saved hotspot may be asleep; wake via BLE and retry with fresh credentials.
                    val woken = wakeAndJoinWifiLocked(onProgress).getOrElse { err ->
                        error(err.message ?: "Failed to wake camera Wi-Fi over Bluetooth.")
                    }
                    currentSettings = _transfer.value.settings
                    lastResolvedWifiHost = woken.second
                    activeWifiNetwork
                } else {
                    error("Failed to join Wi-Fi '${currentSettings.wifiSsid}'. Open Wi-Fi Direct on camera or connect Bluetooth to auto-wake.")
                }
            }
        } else {
            activeWifiNetwork
        }

        val requestedIp = currentSettings.wifiHostIp.trim()
        val cachedHost = lastResolvedWifiHost
        var resolvedHost = if (cachedHost != null && ptpIpSession.isHostReachable(cachedHost, network?.socketFactory)) {
            cachedHost
        } else {
            val shouldAutoDiscover = requestedIp.isBlank() ||
                requestedIp.equals("auto", ignoreCase = true) ||
                (currentSettings.wifiSsid.isBlank() && requestedIp == PtpConstants.DEFAULT_CAMERA_DIRECT_IP)
            if (shouldAutoDiscover) {
                ptpIpSession.discoverCameraHost(socketFactory = network?.socketFactory)
            } else {
                requestedIp
            }
        }

        // If nothing is reachable on current LAN/hotspot and BLE is connected, auto-wake camera Wi-Fi.
        if (resolvedHost == null && currentSettings.wifiSsid.isBlank() && bleReady) {
            val woken = wakeAndJoinWifiLocked(onProgress).getOrElse { err ->
                error(err.message ?: "No camera found on Wi-Fi and BLE Wi-Fi wake failed.")
            }
            currentSettings = _transfer.value.settings
            network = activeWifiNetwork
            resolvedHost = woken.second
        }

        if (resolvedHost == null) {
            error(
                "No A6700 found on Wi-Fi (checked 192.168.122.1, SSDP, and local subnet). " +
                    "Tap 'Wake Wi-Fi via Bluetooth' on the Camera tab, scan QR, or connect camera to shared Wi-Fi.",
            )
        }
        lastResolvedWifiHost = resolvedHost
        if (_connection.value.activeWifiSsid == null) {
            _connection.update {
                it.copy(activeWifiSsid = currentSettings.wifiSsid.ifBlank { "Camera ($resolvedHost)" })
            }
        }

        return WifiPtpConfig(
            host = resolvedHost,
            useAccessAuthenSsh = currentSettings.useAccessAuthenSsh,
            sshUsername = currentSettings.sshUsername.trim(),
            sshPassword = currentSettings.sshPassword,
            socketFactory = network?.socketFactory,
            knownHostsFile = sshKnownHostsFile,
        )
    }

    suspend fun exportBackupJson(): String {
        val current = lookDao.getAll().map { it.toModel() }
        return PresetBackupCodec.encode(current)
    }

    fun importBackupJson(rawJson: String) {
        viewModelScope.launch {
            val result = PresetBackupCodec.decode(rawJson)
            result.onSuccess { bundle ->
                lookDao.upsertAll(bundle.presets.map { CreativeLookPresetEntity.fromModel(it) })
                _diagnostics.update {
                    it.copy(statusBanner = "Imported ${bundle.presets.size} Creative Look preset(s).")
                }
            }.onFailure { err ->
                _diagnostics.update {
                    it.copy(statusBanner = "Import failed: ${err.message}")
                }
            }
        }
    }

    fun clearBanner() {
        _diagnostics.update { it.copy(statusBanner = null) }
    }

    fun checkForUpdates() {
        if (_updateState.value.isChecking || _updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update { it.copy(isChecking = true, statusText = "Checking GitHub Releases…") }
            AppUpdater.checkLatestRelease()
                .onSuccess { release ->
                    val current = BuildConfig.VERSION_NAME
                    if (AppUpdater.isNewerVersion(release.versionName, current)) {
                        _updateState.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = release,
                                statusText = "Update available: ${release.tagName}",
                            )
                        }
                    } else {
                        _updateState.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = null,
                                statusText = "Up to date (v$current)",
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            statusText = "Update check failed: ${err.message}",
                        )
                    }
                }
        }
    }

    fun downloadAndInstallUpdate() {
        val release = _updateState.value.availableRelease ?: return
        if (_updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update {
                it.copy(isDownloading = true, downloadPercent = 0, statusText = "Downloading ${release.apkName}…")
            }
            AppUpdater.downloadAndInstall(
                context = app,
                release = release,
                onProgress = { pct ->
                    _updateState.update {
                        it.copy(
                            downloadPercent = pct,
                            statusText = if (pct != null) "Downloading ${release.tagName} ($pct%)…" else "Downloading ${release.tagName}…",
                        )
                    }
                },
            ).onSuccess {
                _updateState.update {
                    it.copy(isDownloading = false, downloadPercent = 100, statusText = "Ready to install ${release.tagName}")
                }
            }.onFailure { err ->
                _updateState.update {
                    it.copy(isDownloading = false, downloadPercent = null, statusText = "Download failed: ${err.message}")
                }
            }
        }
    }

    fun startBleScan() {
        bleScanJob?.cancel()
        _diagnostics.update {
            it.copy(isScanningBle = true, bleDevices = emptyList(), bleLog = "Scanning for Sony BLE (0x012D)…")
        }
        bleScanJob = viewModelScope.launch {
            runCatching {
                bleScanner.scanSonyCameras().collect { list ->
                    _diagnostics.update {
                        it.copy(
                            bleDevices = list,
                            bleLog = if (list.isEmpty()) "Scanning for Sony BLE (0x012D)…" else "Found ${list.size} Sony BLE device(s).",
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) {
                    _diagnostics.update { it.copy(isScanningBle = false) }
                } else {
                    _diagnostics.update {
                        it.copy(isScanningBle = false, bleLog = "BLE scan error: ${err.message}")
                    }
                }
            }
        }
    }

    fun stopBleScan() {
        bleScanJob?.cancel()
        bleScanJob = null
        _diagnostics.update { it.copy(isScanningBle = false) }
    }

    fun inspectUsb() {
        val report = usbProbe.inspectConnectedDevices()
        _diagnostics.update { it.copy(usbLog = report.diagnosticLog) }

        val sonyDev = usbProbe.findFirstSonyDevice() ?: return
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev)
        }
    }

    fun queryUsbPtpDeviceInfo() {
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            _diagnostics.update { it.copy(ptpLog = "No Sony USB device attached.") }
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev) { queryUsbPtpDeviceInfo() }
            return
        }
        viewModelScope.launch {
            _diagnostics.update { it.copy(ptpLog = "Sending PTP GetDeviceInfo (0x1001)…") }
            val result = usbProbe.queryPtpDeviceInfo(sonyDev)
            _diagnostics.update {
                it.copy(ptpLog = result.getOrElse { err -> "PTP probe error: ${err.message}" })
            }
        }
    }

    fun probePcRemoteProperties() {
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            _diagnostics.update { it.copy(ptpLog = "No Sony USB device attached.") }
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev) { probePcRemoteProperties() }
            return
        }
        viewModelScope.launch {
            _diagnostics.update { it.copy(ptpLog = "Probing PC Remote properties (0x9201 -> 0x9209)…") }
            val result = usbSession.probePcRemoteProperties(sonyDev)
            _diagnostics.update {
                it.copy(ptpLog = result.getOrElse { err -> "PC Remote probe error: ${err.message}" })
            }
        }
    }

    fun setGroupBy(mode: MediaGroupBy) {
        _transfer.update { it.copy(groupBy = mode) }
    }

    fun updateTransferSettings(updated: TransferSettings) {
        saveTransferSettings(updated)
        _transfer.update { it.copy(settings = updated, selectedHandles = emptySet()) }
    }

    fun scanSdCardViaUsb() {
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            _transfer.update {
                it.copy(statusText = "No Sony USB device found. Plug in A6700 via USB-C in 'Image Transfer (MTP)' mode.")
            }
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            _transfer.update { it.copy(statusText = "Waiting for USB permission…") }
            requestUsbPermission(usbManager, sonyDev) { scanSdCardViaUsb() }
            return
        }

        scanMediaJob?.cancel()
        scanMediaJob = viewModelScope.launch {
            _transfer.update {
                it.copy(
                    activeMethod = TransferMethod.USB,
                    isScanning = true,
                    items = emptyList(),
                    selectedHandles = emptySet(),
                    statusText = "Scanning all SD card files over USB-C (MTP)…",
                )
            }
            val result = usbMtpClient.listCameraMedia(sonyDev) { partial ->
                _transfer.update {
                    it.copy(
                        items = partial,
                        statusText = "USB: Loaded ${partial.size} file(s)…",
                    )
                }
            }
            result.onSuccess { list ->
                _transfer.update {
                    it.copy(
                        isScanning = false,
                        items = list,
                        statusText = if (list.isEmpty()) {
                            "0 media files found (make sure camera USB mode is 'Image Transfer (MTP)')."
                        } else {
                            formatFoundSummary("USB", list)
                        },
                    )
                }
            }.onFailure { err ->
                _transfer.update {
                    it.copy(isScanning = false, statusText = "USB scan failed: ${err.message}")
                }
            }
        }
    }

    fun scanSdCardViaWifi(settings: TransferSettings) {
        updateTransferSettings(settings)
        scanMediaJob?.cancel()
        scanMediaJob = viewModelScope.launch {
            _transfer.update {
                it.copy(
                    activeMethod = TransferMethod.WIFI,
                    isScanning = true,
                    items = emptyList(),
                    selectedHandles = emptySet(),
                    statusText = if (settings.wifiSsid.isNotBlank()) {
                        "Joining Wi-Fi '${settings.wifiSsid}'…"
                    } else {
                        "Searching for A6700 on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                    },
                )
            }

            val config = runCatching {
                resolveWifiPtpConfig(settings) { step ->
                    _transfer.update { it.copy(statusText = step) }
                }
            }.getOrElse { err ->
                _transfer.update {
                    it.copy(
                        isScanning = false,
                        statusText = err.message ?: "Wi-Fi connection failed.",
                    )
                }
                return@launch
            }
            val resolvedHost = config.host

            _transfer.update { it.copy(statusText = "Opening PTP/IP session on $resolvedHost…") }
            val result = ptpIpSession.listCameraMedia(config) { partial ->
                _transfer.update {
                    it.copy(
                        items = partial,
                        statusText = "Wi-Fi ($resolvedHost): Loaded ${partial.size} file(s)…",
                    )
                }
            }
            result.onSuccess { list ->
                _transfer.update {
                    it.copy(
                        isScanning = false,
                        items = list,
                        statusText = formatFoundSummary("Wi-Fi ($resolvedHost)", list),
                    )
                }
            }.onFailure { err ->
                _transfer.update {
                    it.copy(
                        isScanning = false,
                        statusText = "Wi-Fi scan failed ($resolvedHost): ${err.message}",
                    )
                }
            }
        }
    }

    private fun formatFoundSummary(prefix: String, list: List<CameraMediaItem>): String {
        val jpg = list.count { it.kind == CameraMediaKind.JPEG }
        val raw = list.count { it.kind == CameraMediaKind.RAW }
        val vid = list.count { it.kind == CameraMediaKind.VIDEO }
        return "$prefix: Found ${list.size} file(s) ($jpg JPG, $raw RAW, $vid Video)."
    }

    fun toggleMediaSelection(handle: Int) {
        _transfer.update { state ->
            val updated = if (handle in state.selectedHandles) {
                state.selectedHandles - handle
            } else {
                state.selectedHandles + handle
            }
            state.copy(selectedHandles = updated)
        }
    }

    fun toggleGroupSelection(groupHandles: List<Int>) {
        _transfer.update { state ->
            val allSelected = groupHandles.isNotEmpty() && groupHandles.all { it in state.selectedHandles }
            val updated = if (allSelected) {
                state.selectedHandles - groupHandles.toSet()
            } else {
                state.selectedHandles + groupHandles
            }
            state.copy(selectedHandles = updated)
        }
    }

    fun downloadSelectedMedia() {
        val state = _transfer.value
        val method = state.activeMethod ?: return
        val toDownload = state.items.filter { it.objectHandle in state.selectedHandles }
        if (toDownload.isEmpty()) return

        viewModelScope.launch {
            _transfer.update { it.copy(isDownloading = true, downloadProgressText = "Starting transfer…") }
            var savedCount = 0

            val sonyDev = if (method == TransferMethod.USB) usbProbe.findFirstSonyDevice() else null
            if (method == TransferMethod.USB && sonyDev == null) {
                _transfer.update {
                    it.copy(isDownloading = false, downloadProgressText = "USB device disconnected.")
                }
                return@launch
            }

            val wifiConfig = if (method == TransferMethod.WIFI) {
                val s = state.settings
                val host = lastResolvedWifiHost
                    ?: s.wifiHostIp.trim().takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
                    ?: ptpIpSession.discoverCameraHost(socketFactory = activeWifiNetwork?.socketFactory)
                    ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
                WifiPtpConfig(
                    host = host,
                    useAccessAuthenSsh = s.useAccessAuthenSsh,
                    sshUsername = s.sshUsername.trim(),
                    sshPassword = s.sshPassword,
                    socketFactory = activeWifiNetwork?.socketFactory,
                    knownHostsFile = sshKnownHostsFile,
                )
            } else null

            var lastError: String? = null
            toDownload.forEachIndexed { idx, item ->
                _transfer.update {
                    it.copy(downloadProgressText = "Downloading ${idx + 1}/${toDownload.size}: ${item.filename}")
                }
                val res = MediaStoreSaver.saveWithStream(app, item) { out ->
                    when (method) {
                        TransferMethod.USB -> usbMtpClient.downloadObject(sonyDev!!, item.objectHandle, out).getOrThrow()
                        TransferMethod.WIFI -> ptpIpSession.downloadObject(wifiConfig!!, item.objectHandle, out).getOrThrow()
                    }
                }
                if (res.isSuccess) {
                    savedCount++
                } else {
                    lastError = res.exceptionOrNull()?.message ?: "Save failed"
                }
            }

            _transfer.update {
                it.copy(
                    isDownloading = false,
                    selectedHandles = emptySet(),
                    downloadProgressText = if (savedCount == toDownload.size) {
                        "Saved $savedCount/${toDownload.size} file(s) to Pictures/Downloads."
                    } else {
                        "Saved $savedCount/${toDownload.size} file(s). Error: ${lastError ?: "Unknown failure"}"
                    },
                )
            }
        }
    }

    private suspend fun requestWifiDirectNetwork(ssid: String, password: String): Network? {
        releaseWifiNetwork()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val spec = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()

        return withTimeoutOrNull(20_000L) {
            suspendCancellableCoroutine { cont ->
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        activeWifiNetwork = network
                        if (cont.isActive) cont.resume(network)
                    }

                    override fun onLost(network: Network) {
                        if (activeWifiNetwork == network) {
                            activeWifiNetwork = null
                            _connection.update { it.copy(activeWifiSsid = null) }
                        }
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                activeWifiCallback = callback
                cm.requestNetwork(request, callback)
                cont.invokeOnCancellation {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
    }

    private fun releaseWifiNetwork() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        activeWifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        activeWifiCallback = null
        activeWifiNetwork = null
        lastWifiDirectCreds = null
        lastResolvedWifiHost = null
        _connection.update { it.copy(activeWifiSsid = null) }
    }

    private fun loadTransferSettings(): TransferSettings {
        val formatName = prefs.getString("import_format", ImportFormatPreference.JPEG_AND_RAW.name)
        val format = ImportFormatPreference.entries.firstOrNull { it.name == formatName }
            ?: ImportFormatPreference.JPEG_AND_RAW
        val rawWifiPw = prefs.getString("wifi_password", "") ?: ""
        val rawSshPw = prefs.getString("ssh_password", "") ?: ""
        val wifiPw = SecretPrefsCipher.decrypt(rawWifiPw)
        val sshPw = SecretPrefsCipher.decrypt(rawSshPw)
        // Upgrade any legacy plaintext passwords to encrypted storage immediately.
        if ((rawWifiPw.isNotEmpty() && !rawWifiPw.startsWith("v1:")) ||
            (rawSshPw.isNotEmpty() && !rawSshPw.startsWith("v1:"))
        ) {
            prefs.edit()
                .putString("wifi_password", SecretPrefsCipher.encrypt(wifiPw))
                .putString("ssh_password", SecretPrefsCipher.encrypt(sshPw))
                .apply()
        }
        return TransferSettings(
            importFormat = format,
            includeVideos = prefs.getBoolean("include_videos", true),
            wifiSsid = prefs.getString("wifi_ssid", "") ?: "",
            wifiPassword = wifiPw,
            wifiHostIp = prefs.getString("wifi_host_ip", PtpConstants.DEFAULT_CAMERA_DIRECT_IP)
                ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
            useAccessAuthenSsh = prefs.getBoolean("use_access_authen", true),
            sshUsername = prefs.getString("ssh_username", "") ?: "",
            sshPassword = sshPw,
        )
    }

    private fun saveTransferSettings(s: TransferSettings) {
        prefs.edit()
            .putString("import_format", s.importFormat.name)
            .putBoolean("include_videos", s.includeVideos)
            .putString("wifi_ssid", s.wifiSsid)
            .putString("wifi_password", SecretPrefsCipher.encrypt(s.wifiPassword))
            .putString("wifi_host_ip", s.wifiHostIp)
            .putBoolean("use_access_authen", s.useAccessAuthenSsh)
            .putString("ssh_username", s.sshUsername)
            .putString("ssh_password", SecretPrefsCipher.encrypt(s.sshPassword))
            .apply()
    }

    private fun requestUsbPermission(
        usbManager: UsbManager,
        device: UsbDevice,
        onGranted: (() -> Unit)? = null,
    ) {
        pendingUsbAction = onGranted
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(app.packageName)
        val pending = PendingIntent.getBroadcast(
            app,
            0,
            intent,
            PendingIntent.FLAG_MUTABLE,
        )
        usbManager.requestPermission(device, pending)
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.sonycompanion.app.USB_PERMISSION"
    }
}
