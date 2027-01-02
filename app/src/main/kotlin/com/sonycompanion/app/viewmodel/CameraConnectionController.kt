package com.sonycompanion.app.viewmodel

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.sonycompanion.app.AppPermissions
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.LocationSyncService
import com.sonycompanion.app.ParsedWifiQr
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.WifiHotspotCredentials
import com.sonycompanion.core.model.runCatchingCancellable
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Owns camera link state and lifecycle across BLE pairing/GPS, Wi-Fi Direct/Shared Wi-Fi,
 * SSH Access Authentication config resolution, and USB-C OTG device permissions.
 */
internal class CameraConnectionController(
    private val host: CameraSessionHost,
) {
    private val sshKnownHostsFile: File by lazy { SshKnownHostsStore.file(host.app) }

    private val usbRequestLock = Any()
    private val pendingUsbRequests = mutableMapOf<String, Pair<(() -> Unit)?, (() -> Unit)?>>()

    private val wifiStateLock = Any()
    private var activeWifiCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var _activeWifiNetwork: Network? = null
    private var lastResolvedWifiHost: String? = null
    private var lastWifiDirectCreds: Pair<String, String>? = null

    private val _connection = MutableStateFlow(ConnectionUiState())
    val connection: StateFlow<ConnectionUiState> = _connection.asStateFlow()

    val activeWifiNetwork: Network? get() = _activeWifiNetwork
    val hasActiveWifi: Boolean get() = _activeWifiNetwork != null || _connection.value.activeWifiSsid != null
    val isUsbCameraConnected: Boolean get() = _connection.value.isUsbCameraConnected

    @VisibleForTesting
    internal fun setActiveWifiNetworkForTest(network: Network?) {
        _activeWifiNetwork = network
    }

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val dev = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            if (dev != null && dev.vendorId != PtpConstants.SONY_USB_VENDOR_ID) {
                return
            }
            val callbacks = synchronized(usbRequestLock) {
                if (dev != null) {
                    pendingUsbRequests.remove(dev.deviceName)
                } else {
                    val firstKey = pendingUsbRequests.keys.firstOrNull()
                    firstKey?.let { pendingUsbRequests.remove(it) }
                }
            }
            val (onGranted, onDenied) = callbacks ?: (null to null)
            if (granted) {
                onGranted?.invoke()
            } else if (onDenied != null) {
                onDenied.invoke()
            } else {
                host.showStatusBanner("USB permission denied.")
            }
            host.appendUsbLog(
                if (granted) "USB permission granted." else "USB permission denied by user.",
            )
        }
    }

    private val usbSystemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    refreshUsbDeviceState()
                    if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                        host.onUsbDetached()
                    }
                }
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            host.app,
            usbPermissionReceiver,
            IntentFilter(ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val usbSystemFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            host.app,
            usbSystemReceiver,
            usbSystemFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )

        // Stop all Wi-Fi / Live View / Transfer sessions immediately when BLE drops (e.g., camera powered off).
        host.scope.launch {
            var wasBleConnected = false
            host.bleConnector.state
                .map { it.isConnected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (connected) {
                        wasBleConnected = true
                    } else if (wasBleConnected) {
                        wasBleConnected = false
                        host.stopAllCameraConnections(disconnectBle = false)
                    }
                }
        }

        // Automatically pre-fill camera Wi-Fi Hotspot credentials read via BLE (CC06/CC07)
        // without overwriting an explicit Shared Wi-Fi / Phone Hotspot ("auto") configuration.
        host.scope.launch {
            host.bleConnector.state
                .map { it.wifiHotspotSsid to it.wifiHotspotPassword }
                .distinctUntilChanged()
                .collect { (ssid, pw) ->
                    if (!ssid.isNullOrBlank() || !pw.isNullOrBlank()) {
                        host.updateTransferSettingsPreservingSelection { curSettings ->
                            mergeBleHotspotCredentials(curSettings, ssid, pw)
                        }
                    }
                }
        }

        // Save newly bonded camera and start LocationSyncService only once bonding completes.
        host.scope.launch {
            host.bleConnector.state
                .map { Triple(it.connectedAddress, it.connectedName, it.isBonded) }
                .distinctUntilChanged()
                .collect { (addr, name, bonded) ->
                    if (bonded && addr != null) {
                        val camName = name ?: "Sony Camera"
                        val cur = _connection.value
                        if (cur.savedCameraAddress != addr || cur.savedCameraName != camName) saveKnownCamera(addr, camName)
                        LocationSyncService.start(host.app, addr, camName, cur.gpsSyncEnabled)
                    }
                }
        }

        // Observe actual PTP/IP transport mode (SSH Port 22 vs Direct Port 15740) for Connect/Diagnostics UI.
        host.scope.launch {
            host.ptpIpSession.lastTransportMode.collect { mode ->
                _connection.update { it.copy(activeWifiTransportLabel = mode?.label) }
            }
        }

        // Load SharedPreferences and inspect bonded/USB hardware off the Main thread.
        host.scope.launch {
            val loaded = withContext(host.dispatchers.io) { host.preferencesStore.loadConnectionState() }
            _connection.update { cur ->
                cur.copy(
                    savedCameraAddress = cur.savedCameraAddress ?: loaded.savedCameraAddress,
                    savedCameraName = cur.savedCameraName ?: loaded.savedCameraName,
                    autoConnectEnabled = loaded.autoConnectEnabled,
                    gpsSyncEnabled = loaded.gpsSyncEnabled,
                )
            }
            refreshUsbDeviceState()
            tryAutoConnectKnownCamera()
        }
    }

    fun shutdown() {
        releaseWifiNetwork()
        runCatching { host.app.unregisterReceiver(usbPermissionReceiver) }
        runCatching { host.app.unregisterReceiver(usbSystemReceiver) }
    }

    fun invalidateResolvedWifiHost() {
        synchronized(wifiStateLock) {
            lastResolvedWifiHost = null
        }
    }

    fun refreshUsbDeviceState() {
        val sonyDev = host.usbProbe.findFirstSonyDevice()
        _connection.update {
            it.copy(
                isUsbCameraConnected = sonyDev != null,
                usbCameraName = sonyDev?.productName ?: sonyDev?.deviceName,
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun pairDiscoveredDevice(device: DiscoveredSonyBleDevice) {
        host.stopBleScan()
        val isAlreadyBonded = runCatching { device.device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        if (isAlreadyBonded) saveKnownCamera(device.address, device.name)
        host.bleConnector.pairAndConnect(device.device, device.name, autoConnect = isAlreadyBonded)
        if (isAlreadyBonded) LocationSyncService.start(host.app, device.address, device.name, _connection.value.gpsSyncEnabled)
    }

    fun reconnectSavedCamera() {
        host.scope.launch {
            val (addr, name) = withContext(host.dispatchers.io) { resolveSavedOrBondedCamera() } ?: return@launch
            saveKnownCamera(addr, name)
            host.bleConnector.connectByAddress(addr, name, autoConnect = true)
            LocationSyncService.start(host.app, addr, name, _connection.value.gpsSyncEnabled)
        }
    }

    fun disconnectBle() {
        host.bleConnector.disconnect()
        LocationSyncService.stop(host.app)
    }

    fun disconnectWifiDirect() {
        val network = _activeWifiNetwork
        host.scope.launch {
            host.prepareExclusivePtpSession()
            val settings = host.awaitTransferSettings()
            val cachedHost = synchronized(wifiStateLock) { lastResolvedWifiHost }
            val targetHost = cachedHost ?: settings.wifiHostIp.trim()
                .takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
                ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
            _connection.update { it.copy(wifiStatusText = "Turning off camera Wi-Fi…") }
            val turnOffJob = launch {
                if (network != null) {
                    val knownHosts = withContext(host.dispatchers.io) { sshKnownHostsFile }
                    val cfg = WifiPtpConfig(
                        host = targetHost,
                        useAccessAuthenSsh = settings.useAccessAuthenSsh,
                        sshUsername = settings.sshUsername.trim(),
                        sshPassword = settings.sshPassword,
                        socketFactory = network.socketFactory,
                        knownHostsFile = knownHosts,
                    )
                    runCatchingCancellable { host.ptpIpSession.turnOffCameraWifi(cfg) }
                }
                if (AppPermissions.hasBleConnectPermission(host.app) &&
                    host.bleConnector.state.value.isConnected &&
                    host.bleConnector.state.value.isBonded
                ) {
                    runCatchingCancellable { host.bleConnector.turnOffCameraWifi() }
                }
            }
            val completed = withTimeoutOrNull(2_000L) {
                turnOffJob.join()
                true
            }
            if (completed == null) {
                host.ptpIpSession.abortActiveSession()
                turnOffJob.cancel()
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
        host.preferencesStore.setGpsSyncEnabled(enabled)
        _connection.update { it.copy(gpsSyncEnabled = enabled) }
        if (host.bleConnector.state.value.connectedAddress != null) {
            LocationSyncService.setGpsEnabled(host.app, enabled)
        }
    }

    fun setAutoConnectEnabled(enabled: Boolean) {
        host.preferencesStore.setAutoConnectEnabled(enabled)
        _connection.update { it.copy(autoConnectEnabled = enabled) }
        if (enabled && host.bleConnector.state.value.connectedAddress == null) {
            host.scope.launch { tryAutoConnectKnownCamera() }
        }
    }

    fun forgetSavedCamera() {
        disconnectBle()
        host.scope.launch(host.dispatchers.io) {
            runCatching { sshKnownHostsFile.delete() }
            host.preferencesStore.clearSavedCamera()
        }
        _connection.update { it.copy(savedCameraAddress = null, savedCameraName = null) }
    }

    @SuppressLint("MissingPermission")
    suspend fun tryAutoConnectKnownCamera() {
        val known = withContext(host.dispatchers.io) { resolveSavedOrBondedCamera() } ?: return
        _connection.update { it.copy(savedCameraAddress = known.first, savedCameraName = known.second) }
        if (_connection.value.autoConnectEnabled &&
            AppPermissions.hasBleConnectPermission(host.app) &&
            host.bleConnector.state.value.connectedAddress == null
        ) {
            val isBtEnabled = withContext(host.dispatchers.io) {
                val btAdapter = (host.app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                btAdapter?.isEnabled == true
            }
            if (isBtEnabled) {
                host.bleConnector.connectByAddress(known.first, known.second, autoConnect = true)
                LocationSyncService.start(host.app, known.first, known.second, _connection.value.gpsSyncEnabled)
            }
        }
    }

    fun connectWifiFromQr(parsed: ParsedWifiQr) {
        val updated = host.getTransferSettings().copy(
            wifiSsid = parsed.ssid,
            wifiPassword = parsed.password,
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        host.updateTransferSettings(updated)
        host.scope.launch {
            _connection.update { it.copy(isWakingWifi = true, wifiStatusText = "Joining ${parsed.ssid}…") }
            val network = requestWifiDirectNetwork(parsed.ssid, parsed.password)
            if (network != null) {
                synchronized(wifiStateLock) {
                    lastWifiDirectCreds = parsed.ssid to parsed.password
                    lastResolvedWifiHost = PtpConstants.DEFAULT_CAMERA_DIRECT_IP
                }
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

    fun wakeAndJoinWifiViaBluetooth() {
        if (_connection.value.isWakingWifi) return
        host.scope.launch {
            _connection.update { it.copy(isWakingWifi = true, wifiStatusText = "Checking Bluetooth link…") }
            runCatchingCancellable {
                val bleState = host.bleConnector.state.value
                if (!bleState.isConnected || !bleState.isBonded || !bleState.isServicesReady) {
                    val needsReconnect = !bleState.isConnected || !bleState.isBonded
                    val waitMsg = if (needsReconnect) {
                        val saved = withContext(host.dispatchers.io) { resolveSavedOrBondedCamera() }
                        if (saved == null) {
                            _connection.update {
                                it.copy(isWakingWifi = false, wifiStatusText = "Pair your camera via Bluetooth first.")
                            }
                            return@launch
                        }
                        saveKnownCamera(saved.first, saved.second)
                        host.bleConnector.connectByAddress(saved.first, saved.second, autoConnect = true)
                        LocationSyncService.start(host.app, saved.first, saved.second, _connection.value.gpsSyncEnabled)
                        "Reconnecting Bluetooth to ${saved.second}…"
                    } else {
                        "Waiting for Bluetooth services…"
                    }
                    _connection.update { it.copy(wifiStatusText = waitMsg) }
                    val ready = withTimeoutOrNull(7_000L) {
                        host.bleConnector.state.first { it.isConnected && it.isBonded && it.isServicesReady }
                    }
                    if (ready == null) {
                        _connection.update {
                            it.copy(
                                isWakingWifi = false,
                                wifiStatusText = if (needsReconnect) {
                                    "Camera did not respond over Bluetooth. Turn camera ON (or enable Cnct. while Power OFF)."
                                } else {
                                    "Bluetooth services did not finish initializing. Try again in a moment."
                                },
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
            }.onFailure { err ->
                _connection.update {
                    it.copy(isWakingWifi = false, wifiStatusText = err.message ?: "Bluetooth Wi-Fi wake failed.")
                }
            }
        }
    }

    fun connectConfiguredWifi() {
        if (_connection.value.isWakingWifi) return
        val settings = host.getTransferSettings()
        host.scope.launch {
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
            runCatchingCancellable {
                resolveWifiPtpConfig(settings) { step ->
                    _connection.update { it.copy(wifiStatusText = step) }
                }
            }.onSuccess { cfg ->
                host.appendPtpLog("Wi-Fi connected & verified at ${cfg.host}", title = "Wi-Fi Connect")
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        activeWifiSsid = settings.wifiSsid.ifBlank { "Shared Wi-Fi (${cfg.host})" },
                        wifiStatusText = "Connected (${cfg.host})",
                    )
                }
            }.onFailure { err ->
                val msg = err.message ?: "Wi-Fi connection failed."
                host.appendPtpLog("Wi-Fi connect failed: $msg", title = "Wi-Fi Connect")
                _connection.update {
                    it.copy(isWakingWifi = false, wifiStatusText = msg)
                }
            }
        }
    }

    private suspend fun wakeAndJoinWifiLocked(
        onProgress: (String) -> Unit,
    ): Result<Pair<WifiHotspotCredentials, String>> {
        onProgress("Waking camera Wi-Fi hotspot via Bluetooth…")
        val creds = host.bleConnector.wakeCameraWifi().getOrElse { return Result.failure(it) }

        val currentSettings = host.getTransferSettings()
        val effectivePassword = CameraConnectionHelpers.resolveWakeWifiPassword(creds, currentSettings)
            ?: return Result.failure(
                IllegalStateException(
                    "Camera hotspot '${creds.ssid}' woke up without a Wi-Fi password. Open PC Remote or scan the Wi-Fi Direct QR once.",
                ),
            )
        val updated = currentSettings.copy(
            wifiSsid = creds.ssid,
            wifiPassword = effectivePassword,
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        host.updateTransferSettings(updated)

        onProgress("Joining ${creds.ssid}…")
        val network = requestWifiDirectNetwork(creds.ssid, effectivePassword)
            ?: return Result.failure(
                IllegalStateException("Camera hotspot '${creds.ssid}' woke up, but Android declined or timed out joining it."),
            )
        synchronized(wifiStateLock) {
            lastWifiDirectCreds = creds.ssid to effectivePassword
        }

        onProgress("Verifying camera PTP/IP (${PtpConstants.DEFAULT_CAMERA_DIRECT_IP})…")
        val resolvedHost = host.ptpIpSession.discoverCameraHost(socketFactory = network.socketFactory)
            ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        synchronized(wifiStateLock) {
            lastResolvedWifiHost = resolvedHost
        }
        return Result.success(creds to resolvedHost)
    }

    suspend fun resolveWifiPtpConfig(
        settings: TransferSettings,
        onProgress: (String) -> Unit = {},
    ): WifiPtpConfig {
        val bleReady = host.bleConnector.state.value.isConnected && host.bleConnector.state.value.isBonded
        var currentSettings = settings
        val creds = currentSettings.wifiSsid to currentSettings.wifiPassword
        var network: Network? = if (currentSettings.wifiSsid.isNotBlank()) {
            val (existing, savedCreds) = synchronized(wifiStateLock) {
                _activeWifiNetwork to lastWifiDirectCreds
            }
            if (existing != null && savedCreds == creds) {
                existing
            } else {
                onProgress("Joining Wi-Fi '${currentSettings.wifiSsid}'…")
                val joined = requestWifiDirectNetwork(currentSettings.wifiSsid, currentSettings.wifiPassword)
                if (joined != null) {
                    synchronized(wifiStateLock) {
                        lastWifiDirectCreds = creds
                    }
                    _connection.update { it.copy(activeWifiSsid = currentSettings.wifiSsid) }
                    joined
                } else if (bleReady) {
                    val woken = wakeAndJoinWifiLocked(onProgress).getOrElse { err ->
                        error(err.message ?: "Failed to wake camera Wi-Fi over Bluetooth.")
                    }
                    currentSettings = host.getTransferSettings()
                    synchronized(wifiStateLock) {
                        lastResolvedWifiHost = woken.second
                    }
                    _activeWifiNetwork
                } else {
                    error("Failed to join Wi-Fi '${currentSettings.wifiSsid}'. Open Wi-Fi Direct on camera or connect Bluetooth to auto-wake.")
                }
            }
        } else {
            _activeWifiNetwork
        }

        val requestedIp = currentSettings.wifiHostIp.trim()
        val cachedHost = synchronized(wifiStateLock) { lastResolvedWifiHost }
        var resolvedHost = if (cachedHost != null && host.ptpIpSession.isHostReachable(cachedHost, network?.socketFactory)) {
            cachedHost
        } else {
            val shouldAutoDiscover = requestedIp.isBlank() ||
                requestedIp.equals("auto", ignoreCase = true) ||
                (currentSettings.wifiSsid.isBlank() && requestedIp == PtpConstants.DEFAULT_CAMERA_DIRECT_IP)
            if (shouldAutoDiscover) {
                host.ptpIpSession.discoverCameraHost(socketFactory = network?.socketFactory)
            } else {
                requestedIp
            }
        }

        if (resolvedHost == null && currentSettings.wifiSsid.isBlank() && bleReady) {
            val woken = wakeAndJoinWifiLocked(onProgress).getOrElse { err ->
                error(err.message ?: "No camera found on Wi-Fi and BLE Wi-Fi wake failed.")
            }
            currentSettings = host.getTransferSettings()
            network = _activeWifiNetwork
            resolvedHost = woken.second
        }

        if (resolvedHost == null) {
            error(
                "No Sony camera found on Wi-Fi (checked 192.168.122.1, SSDP, and local subnet). " +
                    "Connect on the Connect tab via Bluetooth wake, QR code, or Shared Wi-Fi.",
            )
        }
        synchronized(wifiStateLock) { lastResolvedWifiHost = resolvedHost }
        if (_connection.value.activeWifiSsid == null) {
            _connection.update { it.copy(activeWifiSsid = currentSettings.wifiSsid.ifBlank { "Camera ($resolvedHost)" }) }
        }

        val knownHosts = withContext(host.dispatchers.io) { sshKnownHostsFile }
        return WifiPtpConfig(
            host = resolvedHost,
            useAccessAuthenSsh = currentSettings.useAccessAuthenSsh,
            sshUsername = currentSettings.sshUsername.trim(),
            sshPassword = currentSettings.sshPassword,
            socketFactory = network?.socketFactory,
            knownHostsFile = knownHosts,
        )
    }

    private suspend fun requestWifiDirectNetwork(ssid: String, password: String): Network? {
        releaseWifiNetwork()
        return CameraConnectionHelpers.requestWifiDirectNetwork(
            context = host.app,
            ssid = ssid,
            password = password,
            onRegisterCallback = { cb -> synchronized(wifiStateLock) { activeWifiCallback = cb } },
            onNetworkAvailable = { net -> synchronized(wifiStateLock) { _activeWifiNetwork = net } },
            onNetworkLost = { net -> host.scope.launch { if (_activeWifiNetwork === net) host.stopAllCameraConnections() } },
            onClearCallback = { callback ->
                synchronized(wifiStateLock) {
                    if (activeWifiCallback === callback) {
                        activeWifiCallback = null
                        _activeWifiNetwork = null
                    }
                }
            },
        )
    }

    fun releaseWifiNetwork() {
        val cm = host.app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = synchronized(wifiStateLock) {
            val cb = activeWifiCallback
            activeWifiCallback = null
            _activeWifiNetwork = null
            lastWifiDirectCreds = null
            lastResolvedWifiHost = null
            cb
        }
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        host.ptpIpSession.clearLastTransportMode()
        _connection.update {
            it.copy(
                activeWifiSsid = null,
                activeWifiTransportLabel = null,
                wifiStatusText = if (it.isWakingWifi) it.wifiStatusText else "",
            )
        }
    }

    private fun resolveSavedOrBondedCamera(): Pair<String, String>? {
        val snapshot = host.preferencesStore.loadConnectionState()
        val savedAddr = snapshot.savedCameraAddress
        if (!savedAddr.isNullOrBlank()) return savedAddr to (snapshot.savedCameraName ?: "Sony Camera")
        return CameraConnectionHelpers.findBondedSonyCamera(host.app)?.also { saveKnownCamera(it.first, it.second) }
    }

    private fun saveKnownCamera(address: String, name: String) {
        host.preferencesStore.saveKnownCamera(address, name)
        _connection.update { it.copy(savedCameraAddress = address, savedCameraName = name) }
    }

    fun requestUsbPermission(
        usbManager: UsbManager,
        device: UsbDevice,
        onGranted: (() -> Unit)? = null,
        onDenied: (() -> Unit)? = null,
    ) {
        synchronized(usbRequestLock) {
            pendingUsbRequests[device.deviceName] = onGranted to onDenied
        }
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(host.app.packageName)
        val pending = PendingIntent.getBroadcast(
            host.app,
            device.deviceId,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        usbManager.requestPermission(device, pending)
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.sonycompanion.app.USB_PERMISSION"

        internal fun mergeBleHotspotCredentials(
            current: TransferSettings,
            ssid: String?,
            password: String?,
        ): TransferSettings = CameraConnectionHelpers.mergeBleHotspotCredentials(current, ssid, password)

        internal fun isSupportedSonyCameraName(name: String?): Boolean =
            CameraConnectionHelpers.isSupportedSonyCameraName(name)
    }
}
