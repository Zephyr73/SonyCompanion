package com.sonycompanion.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sonycompanion.app.di.AppContainer
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.viewmodel.CameraSessionHost
import com.sonycompanion.app.viewmodel.DiagnosticsController
import com.sonycompanion.app.viewmodel.LiveViewController
import com.sonycompanion.app.viewmodel.LooksController
import com.sonycompanion.app.viewmodel.TransferController
import com.sonycompanion.app.viewmodel.UpdateController
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.WifiHotspotCredentials
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Coordinates camera connectivity (BLE, Wi-Fi Direct/Shared Wi-Fi, USB-C OTG) and delegates
 * domain workflows to focused controllers while enforcing Sony's single-PTP-session invariant.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appInstance = application as SonyCompanionApp
    private val container: AppContainer = appInstance.container
    private val preferencesStore = container.preferencesStore
    private val sshKnownHostsFile = File(application.filesDir, "ssh_known_hosts")
    private val lookDao = container.database.creativeLookDao()
    private val pictureProfileDao = container.database.pictureProfileDao()
    private val bleScanner = container.bleScanner
    private val bleConnector = container.bleConnector
    private val usbProbe = container.usbProbe
    private val usbSession = container.usbSession
    private val ptpIpSession = container.ptpIpSession

    val bitmapStore: MediaBitmapStore = container.bitmapStore

    private var pendingUsbAction: (() -> Unit)? = null
    private var pendingUsbDeniedAction: (() -> Unit)? = null
    private var activeWifiCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var activeWifiNetwork: Network? = null
    private var lastResolvedWifiHost: String? = null
    private var lastWifiDirectCreds: Pair<String, String>? = null

    private val _connection = MutableStateFlow(preferencesStore.loadConnectionState())
    val connection: StateFlow<ConnectionUiState> = _connection.asStateFlow()

    val bleConnection: StateFlow<BleConnectionState> = bleConnector.state

    private val host: CameraSessionHost = object : CameraSessionHost {
        override val app: SonyCompanionApp get() = appInstance
        override val scope: CoroutineScope get() = viewModelScope
        override val preferencesStore get() = this@MainViewModel.preferencesStore
        override val diagnosticsRecorder get() = container.diagnosticsRecorder
        override val bitmapStore get() = this@MainViewModel.bitmapStore
        override val bleConnector get() = this@MainViewModel.bleConnector
        override val usbProbe get() = this@MainViewModel.usbProbe
        override val usbSession get() = this@MainViewModel.usbSession
        override val ptpIpSession get() = this@MainViewModel.ptpIpSession

        override val activeWifiNetwork: Network? get() = this@MainViewModel.activeWifiNetwork
        override val hasActiveWifi: Boolean
            get() = this@MainViewModel.activeWifiNetwork != null || _connection.value.activeWifiSsid != null
        override val isUsbCameraConnected: Boolean get() = _connection.value.isUsbCameraConnected
        override val hasActiveMediaSession: Boolean get() = transferController.hasActiveSession

        override fun closeMediaSessionIfOpen() = transferController.closeSessionIfOpen()
        override suspend fun closeMediaSessionAndWait() = transferController.closeSessionAndWait()
        override suspend fun ensureRemoteSessionClosed() = liveViewController.ensureSessionClosed()
        override fun refreshUsbDeviceState() = this@MainViewModel.refreshUsbDeviceState()
        override fun requestUsbPermission(
            usbManager: UsbManager,
            device: UsbDevice,
            onGranted: (() -> Unit)?,
            onDenied: (() -> Unit)?,
        ) = this@MainViewModel.requestUsbPermission(usbManager, device, onGranted, onDenied)

        override suspend fun resolveWifiPtpConfig(settings: TransferSettings, onProgress: (String) -> Unit): WifiPtpConfig =
            this@MainViewModel.resolveWifiPtpConfig(settings, onProgress)

        override fun invalidateResolvedWifiHost() {
            lastResolvedWifiHost = null
        }

        override fun getTransferSettings(): TransferSettings = transferController.state.value.settings
        override suspend fun awaitTransferSettings(): TransferSettings = transferController.awaitLoadedSettings()
        override fun updateTransferSettings(updated: TransferSettings) = transferController.updateSettings(updated)
        override fun getConnectionSnapshot(): ConnectionUiState = _connection.value
        override fun releaseWifiNetwork() = this@MainViewModel.releaseWifiNetwork()
        override fun stopAllCameraConnections(disconnectBle: Boolean) =
            this@MainViewModel.stopAllCameraConnections(disconnectBle)

        override fun showStatusBanner(message: String) = diagnosticsController.showStatusBanner(message)
        override fun appendBleLog(body: String, title: String?) = diagnosticsController.appendBleLog(body, title)
        override fun appendUsbLog(body: String, title: String?) = diagnosticsController.appendUsbLog(body, title)
        override fun appendPtpLog(body: String, title: String?) = diagnosticsController.appendPtpLog(body, title)
    }

    private val diagnosticsController = DiagnosticsController(host, bleScanner)
    private val updateController = UpdateController(host)
    private val looksController = LooksController(host, lookDao, pictureProfileDao)
    private val transferController = TransferController(host)
    private val liveViewController = LiveViewController(host)

    val presets: StateFlow<ImmutableList<CreativeLookPreset>> = looksController.presets
    val pictureProfiles: StateFlow<List<PictureProfilePreset>> = looksController.pictureProfiles
    val transfer: StateFlow<TransferUiState> = transferController.state
    val looks: StateFlow<CreativeLooksUiState> = looksController.state
    val diagnostics: StateFlow<DiagnosticsUiState> = diagnosticsController.state
    val updateState: StateFlow<AppUpdateUiState> = updateController.state
    val liveView: StateFlow<LiveViewUiState> = liveViewController.state
    val liveViewFrame: StateFlow<LiveViewFrameBitmap> = liveViewController.liveViewFrame

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    if (dev != null && dev.vendorId != PtpConstants.SONY_USB_VENDOR_ID) {
                        return
                    }
                    val onGranted = pendingUsbAction
                    val onDenied = pendingUsbDeniedAction
                    pendingUsbAction = null
                    pendingUsbDeniedAction = null
                    if (granted) {
                        onGranted?.invoke()
                    } else if (onDenied != null) {
                        onDenied.invoke()
                    } else {
                        diagnosticsController.showStatusBanner("USB permission denied.")
                    }
                    diagnosticsController.appendUsbLog(
                        if (granted) "USB permission granted." else "USB permission denied by user.",
                    )
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    refreshUsbDeviceState()
                    if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                        transferController.onUsbDetached()
                    }
                }
            }
        }
    }

    init {
        looksController.seedStarterPresetsIfNeeded()

        // Stop all Wi-Fi / Live View / Transfer sessions immediately when BLE drops (e.g., camera powered off).
        viewModelScope.launch {
            var wasBleConnected = false
            bleConnector.state
                .map { it.isConnected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (connected) {
                        wasBleConnected = true
                    } else if (wasBleConnected) {
                        wasBleConnected = false
                        stopAllCameraConnections(disconnectBle = false)
                    }
                }
        }

        // Automatically pre-fill camera Wi-Fi Hotspot credentials read via BLE (CC06/CC07)
        // without overwriting an explicit Shared Wi-Fi / Phone Hotspot ("auto") configuration.
        viewModelScope.launch {
            bleConnector.state
                .map { it.wifiHotspotSsid to it.wifiHotspotPassword }
                .distinctUntilChanged()
                .collect { (ssid, pw) ->
                    if (!ssid.isNullOrBlank() || !pw.isNullOrBlank()) {
                        transferController.updateSettingsPreservingSelection { curSettings ->
                            val isSharedAuto = curSettings.wifiHostIp.equals("auto", ignoreCase = true) &&
                                curSettings.wifiSsid.isBlank()
                            if (isSharedAuto) {
                                curSettings
                            } else {
                                curSettings.copy(
                                    wifiSsid = ssid ?: curSettings.wifiSsid,
                                    wifiPassword = pw ?: curSettings.wifiPassword,
                                    wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
                                )
                            }
                        }
                    }
                }
        }

        val filter = IntentFilter(ACTION_USB_PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            application.registerReceiver(usbPermissionReceiver, filter)
        }

        refreshUsbDeviceState()
        tryAutoConnectKnownCamera()
        transferController.refreshImportedFilenames()
    }

    override fun onCleared() {
        ptpIpSession.abortActiveSession()
        transferController.shutdown()
        liveViewController.shutdown()
        releaseWifiNetwork()
        runCatching { getApplication<Application>().unregisterReceiver(usbPermissionReceiver) }
        super.onCleared()
    }

    // --- USB & Connection Management ---

    fun refreshUsbDeviceState() {
        val sonyDev = usbProbe.findFirstSonyDevice()
        _connection.update {
            it.copy(
                isUsbCameraConnected = sonyDev != null,
                usbCameraName = sonyDev?.productName ?: sonyDev?.deviceName,
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun pairDiscoveredDevice(device: DiscoveredSonyBleDevice) {
        stopBleScan()
        saveKnownCamera(device.address, device.name)
        val isAlreadyBonded = runCatching {
            device.device.bondState == BluetoothDevice.BOND_BONDED
        }.getOrDefault(false)
        bleConnector.pairAndConnect(device.device, device.name, autoConnect = isAlreadyBonded)
        LocationSyncService.start(appInstance, device.address, device.name, _connection.value.gpsSyncEnabled)
    }

    fun reconnectSavedCamera() {
        val (addr, name) = resolveSavedOrBondedCamera() ?: return
        saveKnownCamera(addr, name)
        bleConnector.connectByAddress(addr, name, autoConnect = true)
        LocationSyncService.start(appInstance, addr, name, _connection.value.gpsSyncEnabled)
    }

    fun disconnectBle() {
        LocationSyncService.stop(appInstance)
    }

    fun disconnectWifiDirect() {
        val network = activeWifiNetwork

        viewModelScope.launch {
            host.prepareExclusivePtpSession()
            val settings = transferController.awaitLoadedSettings()
            val targetHost = lastResolvedWifiHost ?: settings.wifiHostIp.trim()
                .takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
                ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
            _connection.update { it.copy(wifiStatusText = "Turning off camera Wi-Fi…") }
            val completed = withTimeoutOrNull(2_000L) {
                if (network != null) {
                    val cfg = WifiPtpConfig(
                        host = targetHost,
                        useAccessAuthenSsh = settings.useAccessAuthenSsh,
                        sshUsername = settings.sshUsername.trim(),
                        sshPassword = settings.sshPassword,
                        socketFactory = network.socketFactory,
                        knownHostsFile = sshKnownHostsFile,
                    )
                    runCatching { ptpIpSession.turnOffCameraWifi(cfg) }
                }
                if (hasBleConnectPermission() && bleConnector.state.value.isConnected && bleConnector.state.value.isBonded) {
                    runCatching { bleConnector.turnOffCameraWifi() }
                }
                true
            }
            if (completed == null) {
                ptpIpSession.abortActiveSession()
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
        preferencesStore.setGpsSyncEnabled(enabled)
        _connection.update { it.copy(gpsSyncEnabled = enabled) }
        if (bleConnector.state.value.connectedAddress != null) {
            LocationSyncService.setGpsEnabled(appInstance, enabled)
        }
    }

    fun setAutoConnectEnabled(enabled: Boolean) {
        preferencesStore.setAutoConnectEnabled(enabled)
        _connection.update { it.copy(autoConnectEnabled = enabled) }
        if (enabled && bleConnector.state.value.connectedAddress == null) {
            tryAutoConnectKnownCamera()
        }
    }

    fun forgetSavedCamera() {
        disconnectBle()
        runCatching { sshKnownHostsFile.delete() }
        preferencesStore.clearSavedCamera()
        _connection.update { it.copy(savedCameraAddress = null, savedCameraName = null) }
    }

    @SuppressLint("MissingPermission")
    fun tryAutoConnectKnownCamera() {
        val known = resolveSavedOrBondedCamera() ?: return
        _connection.update { it.copy(savedCameraAddress = known.first, savedCameraName = known.second) }
        if (_connection.value.autoConnectEnabled &&
            hasBleConnectPermission() &&
            bleConnector.state.value.connectedAddress == null
        ) {
            val btAdapter = (appInstance.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            if (btAdapter?.isEnabled == true) {
                bleConnector.connectByAddress(known.first, known.second, autoConnect = true)
                LocationSyncService.start(appInstance, known.first, known.second, _connection.value.gpsSyncEnabled)
            }
        }
    }

    fun connectWifiFromQr(parsed: ParsedWifiQr) {
        val updated = transferController.state.value.settings.copy(
            wifiSsid = parsed.ssid,
            wifiPassword = parsed.password,
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        transferController.updateSettings(updated)
        viewModelScope.launch {
            _connection.update { it.copy(isWakingWifi = true, wifiStatusText = "Joining ${parsed.ssid}…") }
            val network = requestWifiDirectNetwork(parsed.ssid, parsed.password)
            if (network != null) {
                lastWifiDirectCreds = parsed.ssid to parsed.password
                lastResolvedWifiHost = PtpConstants.DEFAULT_CAMERA_DIRECT_IP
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
     * Turns on the saved camera's Wi-Fi Direct hotspot over BLE (8000CC00/CC08 -> 0x01),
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
                            it.copy(isWakingWifi = false, wifiStatusText = "Pair your camera via Bluetooth first.")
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

                wakeAndJoinWifiLocked { step ->
                    _connection.update { it.copy(wifiStatusText = step) }
                }.onSuccess { (creds, resolvedHost) ->
                    _connection.update {
                        it.copy(
                            isWakingWifi = false,
                            activeWifiSsid = creds.ssid,
                            wifiStatusText = "Ready on ${creds.ssid} ($resolvedHost)",
                        )
                    }
                }.onFailure { err ->
                    _connection.update {
                        it.copy(isWakingWifi = false, wifiStatusText = err.message ?: "Bluetooth Wi-Fi wake failed.")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _connection.update {
                    it.copy(isWakingWifi = false, wifiStatusText = t.message ?: "Bluetooth Wi-Fi wake failed.")
                }
            }
        }
    }

    fun connectConfiguredWifi() {
        if (_connection.value.isWakingWifi) return
        val settings = transferController.state.value.settings
        viewModelScope.launch {
            _connection.update {
                it.copy(
                    isWakingWifi = true,
                    wifiStatusText = if (settings.wifiSsid.isNotBlank()) {
                        "Joining ${settings.wifiSsid}…"
                    } else {
                        "Searching for Sony camera on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                    },
                )
            }
            runCatching {
                resolveWifiPtpConfig(settings) { step ->
                    _connection.update { it.copy(wifiStatusText = step) }
                }
            }.onSuccess { cfg ->
                diagnosticsController.appendPtpLog("Wi-Fi connected & verified at ${cfg.host}", title = "Wi-Fi Connect")
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        activeWifiSsid = settings.wifiSsid.ifBlank { "Shared Wi-Fi (${cfg.host})" },
                        wifiStatusText = "Connected (${cfg.host})",
                    )
                }
            }.onFailure { err ->
                val msg = err.message ?: "Wi-Fi connection failed."
                diagnosticsController.appendPtpLog("Wi-Fi connect failed: $msg", title = "Wi-Fi Connect")
                _connection.update {
                    it.copy(isWakingWifi = false, wifiStatusText = msg)
                }
            }
        }
    }

    private fun stopAllCameraConnections(disconnectBle: Boolean = false) {
        liveViewController.cancelJobs()
        transferController.closeSession()
        releaseWifiNetwork()
        viewModelScope.launch {
            liveViewController.ensureSessionClosed()
        }
        if (disconnectBle) {
            bleConnector.disconnect()
            LocationSyncService.stop(appInstance)
        }
    }

    private suspend fun wakeAndJoinWifiLocked(
        onProgress: (String) -> Unit,
    ): Result<Pair<WifiHotspotCredentials, String>> {
        onProgress("Waking camera Wi-Fi hotspot via Bluetooth…")
        val creds = bleConnector.wakeCameraWifi().getOrElse { return Result.failure(it) }

        val updated = transferController.state.value.settings.copy(
            wifiSsid = creds.ssid,
            wifiPassword = creds.password,
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        transferController.updateSettings(updated)

        onProgress("Joining ${creds.ssid}…")
        val network = requestWifiDirectNetwork(creds.ssid, creds.password)
            ?: return Result.failure(
                IllegalStateException("Camera hotspot '${creds.ssid}' woke up, but Android declined or timed out joining it."),
            )
        lastWifiDirectCreds = creds.ssid to creds.password

        onProgress("Verifying camera PTP/IP (${PtpConstants.DEFAULT_CAMERA_DIRECT_IP})…")
        val resolvedHost = ptpIpSession.discoverCameraHost(socketFactory = network.socketFactory)
            ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        lastResolvedWifiHost = resolvedHost
        return Result.success(creds to resolvedHost)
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
                    val woken = wakeAndJoinWifiLocked(onProgress).getOrElse { err ->
                        error(err.message ?: "Failed to wake camera Wi-Fi over Bluetooth.")
                    }
                    currentSettings = transferController.state.value.settings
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

        if (resolvedHost == null && currentSettings.wifiSsid.isBlank() && bleReady) {
            val woken = wakeAndJoinWifiLocked(onProgress).getOrElse { err ->
                error(err.message ?: "No camera found on Wi-Fi and BLE Wi-Fi wake failed.")
            }
            currentSettings = transferController.state.value.settings
            network = activeWifiNetwork
            resolvedHost = woken.second
        }

        if (resolvedHost == null) {
            error(
                "No Sony camera found on Wi-Fi (checked 192.168.122.1, SSDP, and local subnet). " +
                    "Connect on the Connect tab via Bluetooth wake, QR code, or Shared Wi-Fi.",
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

    private suspend fun requestWifiDirectNetwork(ssid: String, password: String): Network? {
        releaseWifiNetwork()
        val cm = appInstance.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        return withTimeoutOrNull(20_000L) {
            suspendCancellableCoroutine { cont ->
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (cont.isActive) {
                            activeWifiNetwork = network
                            cont.resume(network)
                        }
                    }

                    override fun onLost(network: Network) {
                        viewModelScope.launch {
                            if (activeWifiNetwork === network) {
                                stopAllCameraConnections()
                            }
                        }
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                activeWifiCallback = callback
                cm.requestNetwork(request, callback)
                cont.invokeOnCancellation {
                    if (activeWifiCallback === callback) {
                        activeWifiCallback = null
                        activeWifiNetwork = null
                    }
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
    }

    private fun releaseWifiNetwork() {
        val cm = appInstance.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        activeWifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        activeWifiCallback = null
        activeWifiNetwork = null
        lastWifiDirectCreds = null
        lastResolvedWifiHost = null
        _connection.update { it.copy(activeWifiSsid = null) }
    }

    @SuppressLint("MissingPermission")
    private fun resolveSavedOrBondedCamera(): Pair<String, String>? {
        val snapshot = preferencesStore.loadConnectionState()
        val savedAddr = snapshot.savedCameraAddress
        val savedName = snapshot.savedCameraName
        if (!savedAddr.isNullOrBlank()) {
            return savedAddr to (savedName ?: "Sony Camera")
        }
        if (!hasBleConnectPermission()) return null
        val btAdapter = (appInstance.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return null
        val bonded = runCatching { btAdapter.bondedDevices }.getOrNull().orEmpty()
        val sonyCam = bonded.firstOrNull { dev ->
            val n = dev.name.orEmpty().uppercase()
            n.startsWith("ILCE-") || n.startsWith("ILME-") || n.startsWith("ZV-") ||
                n.startsWith("DSC-") || n.startsWith("NEX-") || n.startsWith("SLT-") ||
                n.contains("SONY")
        } ?: return null
        saveKnownCamera(sonyCam.address, sonyCam.name ?: "Sony Camera")
        return sonyCam.address to (sonyCam.name ?: "Sony Camera")
    }

    private fun saveKnownCamera(address: String, name: String) {
        preferencesStore.saveKnownCamera(address, name)
        _connection.update { it.copy(savedCameraAddress = address, savedCameraName = name) }
    }

    private fun hasBleConnectPermission(): Boolean = AppPermissions.hasBleConnectPermission(appInstance)

    private fun requestUsbPermission(
        usbManager: UsbManager,
        device: UsbDevice,
        onGranted: (() -> Unit)? = null,
        onDenied: (() -> Unit)? = null,
    ) {
        pendingUsbAction = onGranted
        pendingUsbDeniedAction = onDenied
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(appInstance.packageName)
        val pending = PendingIntent.getBroadcast(
            appInstance,
            0,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        usbManager.requestPermission(device, pending)
    }

    // --- Delegated Feature APIs ---

    fun clearDiagnosticsLogs() = diagnosticsController.clearDiagnosticsLogs()
    fun showStatusBanner(message: String) = diagnosticsController.showStatusBanner(message)
    fun clearBanner() = diagnosticsController.clearBanner()
    fun clearThumbnailCache() = diagnosticsController.clearThumbnailCache()
    fun refreshDiagnosticsCacheStats() = diagnosticsController.refreshCacheStats()
    fun buildDiagnosticsReport(
        category: DiagnosticsCategory = DiagnosticsCategory.ALL,
        redactSensitive: Boolean = true,
    ): String = diagnosticsController.buildDiagnosticsReport(category, redactSensitive)
    fun startBleScan() = diagnosticsController.startBleScan()
    fun stopBleScan() = diagnosticsController.stopBleScan()
    fun inspectUsb() = diagnosticsController.inspectUsb()
    fun queryUsbPtpDeviceInfo() = diagnosticsController.queryUsbPtpDeviceInfo()
    fun probePcRemoteProperties() = diagnosticsController.probePcRemoteProperties()
    fun probeCreativeLookOverWifiForDiagnostics() = diagnosticsController.probeCreativeLookOverWifiForDiagnostics()
    fun probeWifiContentsProtocolForDiagnostics() = diagnosticsController.probeWifiContentsProtocolForDiagnostics()
    fun probeUsbContentsProtocolForDiagnostics() = diagnosticsController.probeUsbContentsProtocolForDiagnostics()

    fun setLooksSection(section: LooksSection) = looksController.setActiveSection(section)
    fun savePreset(preset: CreativeLookPreset) = looksController.savePreset(preset)
    fun toggleFavorite(preset: CreativeLookPreset) = looksController.toggleFavorite(preset)
    fun deletePreset(id: String) = looksController.deletePreset(id)
    fun duplicatePreset(preset: CreativeLookPreset) = looksController.duplicatePreset(preset)
    fun savePictureProfile(profile: PictureProfilePreset) = looksController.savePictureProfile(profile)
    fun togglePictureProfileFavorite(profile: PictureProfilePreset) = looksController.togglePictureProfileFavorite(profile)
    fun deletePictureProfile(id: String) = looksController.deletePictureProfile(id)
    fun duplicatePictureProfile(profile: PictureProfilePreset) = looksController.duplicatePictureProfile(profile)
    fun setLookApplyTarget(target: LookApplyTarget) = looksController.setLookApplyTarget(target)
    fun clearLookStatus() = looksController.clearLookStatus()
    fun clearProfileBlocker() = looksController.clearProfileBlocker()
    fun probeCreativeLookOnCamera() = looksController.probeCreativeLookOnCamera()
    fun applyCreativeLookPreset(preset: CreativeLookPreset) = looksController.applyCreativeLookPreset(preset)
    fun revertCameraLook() = looksController.revertCameraLook()
    fun resetCreativeLookToDefaults() = looksController.resetCreativeLookToDefaults()
    fun importCreativeLookFromCamera(onLoaded: (CreativeLookPreset) -> Unit) =
        looksController.importCreativeLookFromCamera(onLoaded)
    fun applyPictureProfilePreset(profile: PictureProfilePreset) = looksController.applyPictureProfilePreset(profile)
    fun revertCameraProfile() = looksController.revertCameraProfile()
    fun resetPictureProfileToOff() = looksController.resetPictureProfileToOff()
    fun importPictureProfileFromCamera(onLoaded: (PictureProfilePreset) -> Unit) =
        looksController.importPictureProfileFromCamera(onLoaded)
    suspend fun exportBackupJson(): String = looksController.exportBackupJson()
    fun importBackupJson(rawJson: String) = looksController.importBackupJson(rawJson)

    fun checkForUpdates() = updateController.checkForUpdates()
    fun downloadAndInstallUpdate() = updateController.downloadAndInstallUpdate()
    fun recheckInstallPermissionAndRetry() = updateController.recheckInstallPermissionAndRetry()
    fun savePendingUpdateToDownloads() = updateController.savePendingUpdateToDownloads()

    fun setGroupBy(mode: MediaGroupBy) = transferController.setGroupBy(mode)
    fun updateTransferSettings(updated: TransferSettings) = transferController.updateSettings(updated)
    fun scanSdCardViaUsb() = transferController.scanSdCardViaUsb()
    fun scanSdCardViaWifi(settings: TransferSettings) = transferController.scanSdCardViaWifi(settings)
    fun toggleMediaSelection(handle: Int) = transferController.toggleMediaSelection(handle)
    fun toggleGroupSelection(groupHandles: List<Int>) = transferController.toggleGroupSelection(groupHandles)
    fun clearSelection() = transferController.clearSelection()
    fun toggleSortOrder() = transferController.toggleSortOrder()
    fun onVisibleMediaHandlesChanged(visibleHandles: List<Int>) = transferController.onVisibleMediaHandlesChanged(visibleHandles)
    fun openMediaViewer(handle: Int) = transferController.openMediaViewer(handle)
    fun closeMediaViewer() = transferController.closeMediaViewer()
    fun loadViewerDetails(handle: Int) = transferController.loadViewerDetails(handle)
    fun downloadSingleItem(item: CameraMediaItem) = transferController.downloadSingleItem(item)
    fun downloadSelectedMedia() = transferController.downloadSelectedMedia()

    fun connectLiveViewOverWifi() = liveViewController.connectOverWifi()
    fun connectLiveViewOverUsb() = liveViewController.connectOverUsb()
    fun disconnectLiveView() = liveViewController.disconnect()
    fun setLiveTabActive(active: Boolean) = liveViewController.setLiveTabActive(active)
    fun onAppBackgrounded() = liveViewController.onAppBackgrounded()
    fun onAppForegrounded() = liveViewController.onAppForegrounded()
    fun toggleLiveViewGrid() = liveViewController.toggleGrid()
    fun selectRemotePropPicker(propCode: Int?) = liveViewController.selectPropPicker(propCode)
    fun setRemotePropValue(propCode: Int, dataType: Int, value: Long) =
        liveViewController.setPropValue(propCode, dataType, value)
    fun setPhotoVideoMode(toVideo: Boolean) = liveViewController.setPhotoVideoMode(toVideo)
    fun triggerHalfPressFocus() = liveViewController.triggerHalfPressFocus()
    fun triggerShutter() = liveViewController.triggerShutter()
    fun toggleMovieRecording() = liveViewController.toggleMovieRecording()
    fun tapToFocus(normalizedX: Float, normalizedY: Float) = liveViewController.tapToFocus(normalizedX, normalizedY)

    companion object {
        private const val ACTION_USB_PERMISSION = "com.sonycompanion.app.USB_PERMISSION"

        fun factory(application: SonyCompanionApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(application) as T
            }
    }
}
