package com.sonycompanion.core.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.sonycompanion.core.ble.BleCredentialParser.toHexPreview
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

data class WifiHotspotCredentials(
    val ssid: String,
    val password: String,
    val bssid: String? = null,
)

data class BleConnectionState(
    val connectedAddress: String? = null,
    val connectedName: String? = null,
    val bondState: Int = BluetoothDevice.BOND_NONE,
    val isConnected: Boolean = false,
    val isServicesReady: Boolean = false,
    val isLocationReady: Boolean = false,
    val lastGpsWriteEpochMs: Long? = null,
    val gpsWriteCount: Int = 0,
    val lastCoordinatesText: String? = null,
    val wifiHotspotSsid: String? = null,
    val wifiHotspotPassword: String? = null,
    val wifiHotspotBssid: String? = null,
    val cameraModel: String? = null,
    val cameraFirmware: String? = null,
    val wifiModuleState: Int? = null,
    val isWakingWifi: Boolean = false,
    val wakeStatusText: String = "",
    val wakeDiagLog: String = "",
    val discoveredServicesSummary: String = "",
    val negotiatedMtu: Int? = null,
    val lastGattStatus: String? = null,
    val statusMessage: String = "Idle",
) {
    val isBonded: Boolean get() = bondState == BluetoothDevice.BOND_BONDED
}

/**
 * Handles Sony Alpha BLE pairing, 8000DD00 GPS Linkage, and 8000CC00 Wi-Fi Hotspot Wake/Handover.
 */
class SonyBleConnector(
    private val context: Context,
    private val diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
    private val dispatchers: AppDispatchers = AppDispatchers.default(),
) {

    private val bluetoothManager: BluetoothManager? by lazy {
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    }
    private val adapter by lazy { bluetoothManager?.adapter }
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val gattQueue = BleGattQueue()
    private val gattLifecycleLock = Any()

    @Volatile
    private var activeGatt: BluetoothGatt? = null
    @Volatile
    private var servicesDiscoveryStarted = false
    private var bondWatchJob: Job? = null
    private var reconnectJob: Job? = null
    private var mtuTimeoutJob: Job? = null
    private var serviceInitJob: Job? = null
    @Volatile
    private var bondConfirmedForSession = false
    private val sessionLogLines = mutableListOf<String>()
    private val logTimeFormatter: DateTimeFormatter by lazy {
        DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
            .withZone(ZoneId.systemDefault())
    }

    private val _state = MutableStateFlow(BleConnectionState())
    val state: StateFlow<BleConnectionState> = _state.asStateFlow()

    private val locationChannel = SonyBleLocationChannel(
        gattQueue = gattQueue,
        state = _state,
        scope = scope,
        activeGattProvider = { activeGatt },
    )
    private val wifiWakeController = SonyBleWifiWakeController(
        gattQueue = gattQueue,
        state = _state,
        hasConnectPermission = ::hasConnectPermission,
        activeGattProvider = { activeGatt },
        appendWakeLog = { appendWakeLog(it) },
    )

    private val bondReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            if (!hasConnectPermission()) return
            val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            } ?: return

            if (device.address != _state.value.connectedAddress) return
            val extraBondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            // Verify bond state directly from BluetoothDevice rather than trusting intent extras alone.
            val bondState = runCatching { device.bondState }.getOrDefault(extraBondState)
            when (bondState) {
                BluetoothDevice.BOND_BONDED -> {
                    _state.update {
                        it.copy(bondState = bondState, statusMessage = "Paired! Initializing services…")
                    }
                    onBondConfirmed(device)
                }
                BluetoothDevice.BOND_BONDING -> {
                    _state.update {
                        it.copy(
                            bondState = bondState,
                            statusMessage = "Confirm pairing on phone & camera (Network → Bluetooth → Pairing)…",
                        )
                    }
                }
                else -> {
                    handlePairingEnded("Bond cancelled or removed", "Pairing cancelled or removed")
                }
            }
        }
    }

    init {
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        // ACTION_BOND_STATE_CHANGED is a system Bluetooth broadcast; RECEIVER_EXPORTED is required on API 33+.
        ContextCompat.registerReceiver(
            context,
            bondReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    fun release() {
        bondWatchJob?.cancel()
        reconnectJob?.cancel()
        mtuTimeoutJob?.cancel()
        serviceInitJob?.cancel()
        runCatching { context.unregisterReceiver(bondReceiver) }
        disconnect()
        scope.cancel()
    }

    private fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun pairAndConnect(device: BluetoothDevice, displayName: String? = null, autoConnect: Boolean = false) {
        if (!hasConnectPermission()) {
            _state.update { it.copy(statusMessage = "Bluetooth Connect permission required.") }
            return
        }
        bondWatchJob?.cancel()
        reconnectJob?.cancel()
        val initialBondState = device.bondState
        synchronized(gattLifecycleLock) {
            bondConfirmedForSession = initialBondState == BluetoothDevice.BOND_BONDED
        }
        _state.update {
            it.copy(
                connectedAddress = device.address,
                connectedName = displayName ?: device.name ?: "Sony Camera",
                bondState = initialBondState,
                isServicesReady = false,
                isLocationReady = false,
                statusMessage = if (initialBondState == BluetoothDevice.BOND_BONDED) {
                    "Connecting to camera…"
                } else {
                    "Open Network → Bluetooth → Pairing on camera…"
                },
            )
        }

        if (initialBondState == BluetoothDevice.BOND_BONDED && autoConnect) {
            startBoundedReconnect(device)
        } else {
            connectGattInternal(device, autoConnect = false)
        }
        if (initialBondState == BluetoothDevice.BOND_NONE) {
            device.createBond()
        }
        if (initialBondState != BluetoothDevice.BOND_BONDED) {
            startBondWatch(device)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBoundedReconnect(
        device: BluetoothDevice,
        maxAttempts: Int = 3,
        attemptTimeoutMs: Long = 5_000L,
    ) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            for (attempt in 1..maxAttempts) {
                if (!isActive || _state.value.connectedAddress != device.address) return@launch
                _state.update {
                    it.copy(statusMessage = "Connecting (attempt $attempt/$maxAttempts)…")
                }
                connectGattInternal(device, autoConnect = false)

                val deadline = SystemClock.elapsedRealtime() + attemptTimeoutMs
                while (isActive && SystemClock.elapsedRealtime() < deadline) {
                    if (_state.value.isConnected) return@launch
                    if (_state.value.connectedAddress != device.address) return@launch
                    delay(200L)
                }

                // Close timed-out attempt before retrying.
                closeActiveGatt()
                if (attempt < maxAttempts) {
                    delay(1_200L)
                }
            }

            if (isActive && _state.value.connectedAddress == device.address && !_state.value.isConnected) {
                appendWakeLog("Reconnect timed out; camera offline")
                _state.update {
                    BleConnectionState(
                        isServicesReady = false,
                        statusMessage = "Camera offline",
                        wakeDiagLog = it.wakeDiagLog,
                        discoveredServicesSummary = it.discoveredServicesSummary,
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBondWatch(device: BluetoothDevice) {
        bondWatchJob?.cancel()
        bondWatchJob = scope.launch {
            var sawBonding = device.bondState == BluetoothDevice.BOND_BONDING
            repeat(120) { _ ->
                delay(400L)
                if (!isActive || _state.value.connectedAddress != device.address) return@launch
                val currentBond = runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
                if (currentBond == BluetoothDevice.BOND_BONDING) {
                    sawBonding = true
                }
                if (currentBond != _state.value.bondState) {
                    _state.update { it.copy(bondState = currentBond) }
                }
                if (currentBond == BluetoothDevice.BOND_BONDED) {
                    onBondConfirmed(device)
                    return@launch
                }
                if (sawBonding && currentBond == BluetoothDevice.BOND_NONE) {
                    handlePairingEnded("Bonding cancelled or rejected", "Pairing cancelled or rejected")
                    return@launch
                }
            }
            if (isActive && _state.value.connectedAddress == device.address && !_state.value.isBonded) {
                handlePairingEnded("Pairing timed out", "Pairing timed out")
            }
        }
    }

    private fun handlePairingEnded(reason: String, statusMessage: String) {
        bondWatchJob?.cancel()
        reconnectJob?.cancel()
        synchronized(gattLifecycleLock) {
            bondConfirmedForSession = false
        }
        closeActiveGatt()
        appendWakeLog(reason, severity = DiagSeverity.WARN)
        _state.update {
            BleConnectionState(
                statusMessage = statusMessage,
                wakeDiagLog = it.wakeDiagLog,
                discoveredServicesSummary = it.discoveredServicesSummary,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun onBondConfirmed(device: BluetoothDevice) {
        val gatt: BluetoothGatt?
        synchronized(gattLifecycleLock) {
            if (bondConfirmedForSession) return
            bondConfirmedForSession = true
            gatt = activeGatt
        }
        bondWatchJob?.cancel()
        _state.update {
            it.copy(
                bondState = BluetoothDevice.BOND_BONDED,
                statusMessage = "Paired! Initializing camera services…",
            )
        }
        if (gatt != null && _state.value.isConnected) {
            ensureDiscoverServices(gatt)
        } else {
            connectGattInternal(device, autoConnect = false)
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensureDiscoverServices(gatt: BluetoothGatt) {
        synchronized(gattLifecycleLock) {
            if (activeGatt !== gatt || servicesDiscoveryStarted) return
            servicesDiscoveryStarted = true
        }
        val started = runCatching { gatt.discoverServices() }.getOrDefault(false)
        if (!started) {
            synchronized(gattLifecycleLock) {
                if (activeGatt === gatt) {
                    servicesDiscoveryStarted = false
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeActiveGatt(target: BluetoothGatt? = null) {
        val toClose: BluetoothGatt?
        synchronized(gattLifecycleLock) {
            if (target != null && activeGatt !== target) return
            toClose = activeGatt
            activeGatt = null
            servicesDiscoveryStarted = false
        }
        mtuTimeoutJob?.cancel()
        serviceInitJob?.cancel()
        gattQueue.failInFlight(BluetoothGatt.GATT_FAILURE)
        if (toClose != null) {
            runCatching { toClose.disconnect() }
            runCatching { toClose.close() }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectByAddress(address: String, displayName: String? = null, autoConnect: Boolean = true): Boolean {
        if (!hasConnectPermission()) {
            _state.update { it.copy(statusMessage = "Bluetooth Connect permission required.") }
            return false
        }
        val dev = adapter?.getRemoteDevice(address) ?: return false
        pairAndConnect(dev, displayName, autoConnect = autoConnect)
        return true
    }

    fun sendLocationUpdate(latitude: Double, longitude: Double, epochMs: Long): Boolean =
        locationChannel.sendLocationUpdate(latitude, longitude, epochMs)

    /**
     * Wakes the camera's Wi-Fi Direct Access Point via BLE (8000CC00 / CC08 -> {0x01}),
     * monitors CC09 status notifications, and reads SSID (CC06), Password (CC07), and BSSID (CC0C).
     */
    suspend fun wakeCameraWifi(timeoutMs: Long = 16_000L): Result<WifiHotspotCredentials> =
        wifiWakeController.wakeCameraWifi(timeoutMs)

    /**
     * Commands the camera to turn off its Wi-Fi module via BLE (0000CC08 -> {0x00}).
     */
    suspend fun turnOffCameraWifi(): Boolean = wifiWakeController.turnOffCameraWifi()

    @SuppressLint("MissingPermission")
    private fun connectGattInternal(device: BluetoothDevice, autoConnect: Boolean) {
        closeActiveGatt()
        activeGatt = device.connectGatt(
            context,
            autoConnect,
            object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        synchronized(gattLifecycleLock) {
                            if (gatt !== activeGatt) return
                            servicesDiscoveryStarted = false
                        }
                        appendWakeLog("GATT connected (${gatt.device.address}, status=$status)")
                        val currentBond = runCatching { gatt.device.bondState }.getOrDefault(_state.value.bondState)
                        _state.update {
                            it.copy(
                                isConnected = true,
                                bondState = currentBond,
                                isServicesReady = false,
                                isLocationReady = false,
                                lastGattStatus = BleCredentialParser.formatGattStatus(status),
                                statusMessage = "GATT connected. Negotiating MTU…",
                            )
                        }
                        val mtuRequested = runCatching { gatt.requestMtu(185) }.getOrDefault(false)
                        if (!mtuRequested) {
                            ensureDiscoverServices(gatt)
                        } else {
                            mtuTimeoutJob?.cancel()
                            mtuTimeoutJob = scope.launch {
                                delay(1_500L)
                                if (activeGatt === gatt && !servicesDiscoveryStarted) {
                                    appendWakeLog("MTU timeout; starting service discovery")
                                    ensureDiscoverServices(gatt)
                                }
                            }
                        }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        synchronized(gattLifecycleLock) {
                            if (gatt !== activeGatt) return
                            activeGatt = null
                            servicesDiscoveryStarted = false
                        }
                        mtuTimeoutJob?.cancel()
                        serviceInitJob?.cancel()
                        gattQueue.failInFlight(status)
                        val disconnectedDevice = gatt.device
                        val addr = _state.value.connectedAddress
                        val wasBonded = _state.value.isBonded
                        runCatching { gatt.close() }
                        appendWakeLog("GATT disconnected (status=$status)", severity = if (status == 0) DiagSeverity.INFO else DiagSeverity.WARN)
                        val terminatedByCamera = status == 19 // GATT_CONN_TERMINATE_PEER_USER (camera powered off)
                        if (terminatedByCamera) {
                            bondWatchJob?.cancel()
                        }
                        val clearAddress = terminatedByCamera || (!wasBonded && bondWatchJob?.isActive != true)
                        _state.update {
                            it.copy(
                                isConnected = false,
                                connectedAddress = if (clearAddress) null else it.connectedAddress,
                                isServicesReady = false,
                                isLocationReady = false,
                                wifiModuleState = null,
                                isWakingWifi = false,
                                lastGattStatus = BleCredentialParser.formatGattStatus(status),
                                statusMessage = if (terminatedByCamera) {
                                    "Camera disconnected (powered off / link closed)"
                                } else {
                                    "Disconnected (status=$status)"
                                },
                            )
                        }
                        if (!terminatedByCamera && addr == disconnectedDevice.address && wasBonded && reconnectJob?.isActive != true) {
                            startBoundedReconnect(disconnectedDevice)
                        }
                    }
                }

                override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                    mtuTimeoutJob?.cancel()
                    appendWakeLog("MTU changed: mtu=$mtu status=${BleCredentialParser.formatGattStatus(status)}")
                    _state.update { it.copy(negotiatedMtu = mtu, lastGattStatus = BleCredentialParser.formatGattStatus(status)) }
                    ensureDiscoverServices(gatt)
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    synchronized(gattLifecycleLock) {
                        if (gatt !== activeGatt) return
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        synchronized(gattLifecycleLock) {
                            if (gatt === activeGatt) {
                                servicesDiscoveryStarted = false
                            }
                        }
                        _state.update { it.copy(statusMessage = "Service discovery failed ($status)") }
                        return
                    }
                    val sb = StringBuilder()
                    gatt.services.forEach { svc ->
                        sb.appendLine("Service: ${svc.uuid}")
                        svc.characteristics.forEach { ch ->
                            sb.appendLine("  Char: ${ch.uuid} (props=0x${ch.properties.toString(16)})")
                        }
                    }
                    val servicesSummary = sb.toString().trim()

                    val currentBond = runCatching { gatt.device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
                    if (currentBond != BluetoothDevice.BOND_BONDED) {
                        _state.update {
                            it.copy(
                                bondState = currentBond,
                                discoveredServicesSummary = servicesSummary,
                                statusMessage = "Open Menu → Network → Bluetooth → Pairing on camera to confirm…",
                            )
                        }
                        var shouldRediscover = false
                        synchronized(gattLifecycleLock) {
                            if (gatt !== activeGatt) return
                            if (bondConfirmedForSession) {
                                servicesDiscoveryStarted = true
                                shouldRediscover = true
                            } else {
                                servicesDiscoveryStarted = false
                            }
                        }
                        if (shouldRediscover) {
                            val started = runCatching { gatt.discoverServices() }.getOrDefault(false)
                            if (!started) {
                                synchronized(gattLifecycleLock) {
                                    if (activeGatt === gatt) {
                                        servicesDiscoveryStarted = false
                                    }
                                }
                            }
                        }
                        return
                    }

                    val locService = gatt.getService(SonyBleConstants.LOCATION_SERVICE_UUID)
                    if (locService == null) {
                        _state.update {
                            it.copy(
                                bondState = currentBond,
                                isServicesReady = true,
                                discoveredServicesSummary = servicesSummary,
                                statusMessage = "Connected, but 8000DD00 Location Service not found.",
                            )
                        }
                        return
                    }

                    _state.update {
                        it.copy(
                            bondState = currentBond,
                            isServicesReady = true,
                            discoveredServicesSummary = servicesSummary,
                            statusMessage = "Initializing Location & Camera Control services…",
                        )
                    }
                    serviceInitJob?.cancel()
                    serviceInitJob = scope.launch {
                        locationChannel.initialize(gatt, locService)
                        wifiWakeController.readCameraControlBasics(gatt)
                    }
                }

                @Deprecated("Deprecated in API 33")
                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value
                    gattQueue.completeRead(characteristic.uuid, status, bytes)
                }

                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int,
                ) {
                    gattQueue.completeRead(characteristic.uuid, status, value)
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    gattQueue.completeWrite(characteristic.uuid, status)
                }

                override fun onDescriptorWrite(
                    gatt: BluetoothGatt,
                    descriptor: BluetoothGattDescriptor,
                    status: Int,
                ) {
                    gattQueue.completeDescriptorWrite(descriptor.characteristic.uuid, status)
                }

                @Deprecated("Deprecated in API 33")
                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                ) {
                    @Suppress("DEPRECATION")
                    handleCharacteristicNotification(characteristic.uuid, characteristic.value ?: byteArrayOf())
                }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                ) {
                    handleCharacteristicNotification(characteristic.uuid, value)
                }
            },
            BluetoothDevice.TRANSPORT_LE,
        )
    }

    private fun handleCharacteristicNotification(uuid: UUID, value: ByteArray) {
        when (uuid) {
            SonyBleConstants.CAMERA_STATUS_CHAR_UUID -> {
                appendWakeLog("CC09 notify (${value.size}B): ${value.toHexPreview()}")
                val wifiState = BleCredentialParser.extractCc09WifiStatus(value) ?: return
                _state.update { it.copy(wifiModuleState = wifiState) }
            }
            SonyBleConstants.CAMERA_CONTROL_PUSH_NOTIFY_CHAR_UUID -> {
                appendWakeLog("CC03 notify (${value.size}B): ${value.toHexPreview()}")
            }
        }
    }

    fun clearSessionLog() {
        synchronized(sessionLogLines) {
            sessionLogLines.clear()
        }
        _state.update { it.copy(wakeDiagLog = "") }
    }

    private fun appendWakeLog(line: String, severity: DiagSeverity = DiagSeverity.PROTO) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, line)
        }
        diagnosticsSink.record(DiagChannel.BLE, severity, "GATT", line)
        val ts = logTimeFormatter.format(Instant.now())
        val entry = "[$ts] $line"
        val joined: String
        synchronized(sessionLogLines) {
            sessionLogLines.add(entry)
            while (sessionLogLines.size > MAX_LOG_LINES) {
                sessionLogLines.removeAt(0)
            }
            joined = sessionLogLines.joinToString("\n")
        }
        _state.update { it.copy(wakeDiagLog = joined) }
    }

    fun disconnect() {
        bondWatchJob?.cancel()
        reconnectJob?.cancel()
        synchronized(gattLifecycleLock) {
            bondConfirmedForSession = false
        }
        closeActiveGatt()
        appendWakeLog("BLE disconnected by user/app", severity = DiagSeverity.INFO)
        _state.update {
            BleConnectionState(
                isServicesReady = false,
                statusMessage = "Disconnected",
                wakeDiagLog = it.wakeDiagLog,
                discoveredServicesSummary = it.discoveredServicesSummary,
            )
        }
    }

    companion object {
        private const val TAG = "SonyBleConnector"
        private const val MAX_LOG_LINES = 300
    }
}
