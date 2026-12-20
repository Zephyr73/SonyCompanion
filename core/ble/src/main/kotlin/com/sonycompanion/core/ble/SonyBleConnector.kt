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
import android.util.Log
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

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
) {

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter = bluetoothManager?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gattMutex = Mutex()

    @Volatile
    private var activeGatt: BluetoothGatt? = null
    private var bondWatchJob: Job? = null
    private var reconnectJob: Job? = null
    private var mtuTimeoutJob: Job? = null
    @Volatile
    private var bondConfirmedForSession = false
    @Volatile
    private var requireTimezoneAndDst: Boolean = true
    private val isGpsWriteInFlight = AtomicBoolean(false)
    private val sessionLogLines = mutableListOf<String>()
    private val logTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    private var inFlightOp: InFlightGattOp? = null

    private val _state = MutableStateFlow(BleConnectionState())
    val state: StateFlow<BleConnectionState> = _state.asStateFlow()

    private sealed interface InFlightGattOp {
        val uuid: UUID

        data class Read(
            override val uuid: UUID,
            val deferred: CompletableDeferred<Pair<Int, ByteArray?>>,
        ) : InFlightGattOp

        data class Write(
            override val uuid: UUID,
            val deferred: CompletableDeferred<Int>,
        ) : InFlightGattOp

        data class DescriptorWrite(
            override val uuid: UUID,
            val deferred: CompletableDeferred<Int>,
        ) : InFlightGattOp
    }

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
            val label = when (bondState) {
                BluetoothDevice.BOND_BONDING -> "Confirm pairing on phone & camera (Network → Bluetooth → Pairing)…"
                BluetoothDevice.BOND_BONDED -> "Paired! Initializing services…"
                else -> "Pairing cancelled or removed"
            }
            _state.update { it.copy(bondState = bondState, statusMessage = label) }

            if (bondState == BluetoothDevice.BOND_BONDED) {
                onBondConfirmed(device)
            }
        }
    }

    init {
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // ACTION_BOND_STATE_CHANGED is a system Bluetooth broadcast; RECEIVER_EXPORTED is required on API 33+.
            context.registerReceiver(bondReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(bondReceiver, filter)
        }
    }

    fun release() {
        bondWatchJob?.cancel()
        reconnectJob?.cancel()
        mtuTimeoutJob?.cancel()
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
        bondConfirmedForSession = initialBondState == BluetoothDevice.BOND_BONDED
        _state.update {
            it.copy(
                connectedAddress = device.address,
                connectedName = displayName ?: device.name ?: "Sony Camera",
                bondState = initialBondState,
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

                val deadline = System.currentTimeMillis() + attemptTimeoutMs
                while (isActive && System.currentTimeMillis() < deadline) {
                    if (_state.value.isConnected) return@launch
                    if (_state.value.connectedAddress != device.address) return@launch
                    delay(200L)
                }

                // Close timed-out attempt before retrying.
                runCatching {
                    activeGatt?.disconnect()
                    activeGatt?.close()
                }
                activeGatt = null
                if (attempt < maxAttempts) {
                    delay(1_200L)
                }
            }

            if (isActive && _state.value.connectedAddress == device.address && !_state.value.isConnected) {
                appendWakeLog("Reconnect timed out; camera offline")
                _state.update {
                    BleConnectionState(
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
            repeat(120) {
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
                    appendWakeLog("Bonding cancelled or rejected")
                    return@launch
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    private fun onBondConfirmed(device: BluetoothDevice) {
        if (bondConfirmedForSession) return
        bondConfirmedForSession = true
        bondWatchJob?.cancel()
        _state.update {
            it.copy(
                bondState = BluetoothDevice.BOND_BONDED,
                statusMessage = "Paired! Initializing camera services…",
            )
        }
        val gatt = activeGatt
        if (gatt != null && _state.value.isConnected) {
            gatt.discoverServices()
        } else {
            connectGattInternal(device, autoConnect = false)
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

    @SuppressLint("MissingPermission")
    fun sendLocationUpdate(latitude: Double, longitude: Double, epochMs: Long): Boolean {
        val gatt = activeGatt ?: return false
        if (!_state.value.isLocationReady) return false
        val svc = gatt.getService(SonyBleConstants.LOCATION_SERVICE_UUID) ?: return false
        val writeChar = svc.getCharacteristic(SonyBleConstants.LOCATION_WRITE_CHAR_UUID) ?: return false
        if (!isGpsWriteInFlight.compareAndSet(false, true)) return false

        val payload = SonyGpsPayloadEncoder.encode(
            latitude = latitude,
            longitude = longitude,
            epochMs = epochMs,
            includeTimezoneAndDst = requireTimezoneAndDst,
        )

        val coordText = "%.5f, %.5f".format(latitude, longitude)
        _state.update {
            it.copy(
                lastCoordinatesText = coordText,
                statusMessage = "Writing GPS ($coordText) to camera…",
            )
        }
        scope.launch {
            try {
                val status = writeCharacteristicAwait(gatt, writeChar, payload)
                if (activeGatt !== gatt || _state.value.connectedAddress == null) return@launch
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    _state.update {
                        it.copy(
                            lastGpsWriteEpochMs = System.currentTimeMillis(),
                            gpsWriteCount = it.gpsWriteCount + 1,
                            statusMessage = "GPS packet ACKed (${it.lastCoordinatesText ?: ""})",
                        )
                    }
                } else if (status != null) {
                    _state.update {
                        it.copy(
                            lastGattStatus = formatGattStatus(status),
                            statusMessage = "GPS write failed (GATT 0x${status.toString(16)})",
                        )
                    }
                }
            } finally {
                isGpsWriteInFlight.set(false)
            }
        }
        return true
    }

    /**
     * Wakes the camera's Wi-Fi Direct Access Point via BLE (8000CC00 / CC08 -> {0x01}),
     * monitors CC09 status notifications, and reads SSID (CC06), Password (CC07), and BSSID (CC0C).
     */
    @SuppressLint("MissingPermission")
    suspend fun wakeCameraWifi(timeoutMs: Long = 16_000L): Result<WifiHotspotCredentials> {
        if (!hasConnectPermission()) {
            return Result.failure(SecurityException("Bluetooth Connect permission required."))
        }
        val gatt = activeGatt
            ?: return Result.failure(IllegalStateException("Camera is not connected over Bluetooth."))
        if (!_state.value.isConnected || !_state.value.isBonded) {
            return Result.failure(IllegalStateException("Wait for Bluetooth pairing & connection to finish first."))
        }
        val ccSvc = gatt.getService(SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID)
            ?: return Result.failure(IllegalStateException("Camera Control BLE service (8000CC00) not available."))

        val wifiOnChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_ON_CHAR_UUID)
        val ssidChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_SSID_CHAR_UUID)
        val pwChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_PASSWORD_CHAR_UUID)
        val bssidChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_BSSID_CHAR_UUID)
        val statusChar = ccSvc.getCharacteristic(SonyBleConstants.CAMERA_STATUS_CHAR_UUID)
        val pushChar = ccSvc.getCharacteristic(SonyBleConstants.CAMERA_CONTROL_PUSH_NOTIFY_CHAR_UUID)

        if (ssidChar == null || pwChar == null) {
            return Result.failure(IllegalStateException("Camera did not expose CC06/CC07 Wi-Fi credentials characteristics."))
        }

        _state.update { it.copy(isWakingWifi = true, wakeStatusText = "Subscribing to camera status…") }
        appendWakeLog("Starting BLE Wi-Fi wake sequence")

        return try {
            if (statusChar != null) {
                val notifyRes = enableNotificationsAwait(gatt, statusChar)
                appendWakeLog("CC09 notify CCCD: $notifyRes")
                readAndParseStatusChar(gatt, statusChar)
            }
            if (pushChar != null) {
                val pushRes = enableNotificationsAwait(gatt, pushChar)
                appendWakeLog("CC03 notify CCCD: $pushRes")
            }

            if (wifiOnChar != null) {
                val currentWifiState = _state.value.wifiModuleState
                if (currentWifiState == 2) {
                    appendWakeLog("CC09 already reports Wi-Fi Launched (2); skipping CC08 write")
                } else {
                    _state.update { it.copy(wakeStatusText = "Sending BLE Wi-Fi wake command…") }
                    val writeStatus = writeCharacteristicAwait(gatt, wifiOnChar, byteArrayOf(0x01))
                    appendWakeLog("Write CC08=[01] -> status=${formatGattStatus(writeStatus)}")
                    if (writeStatus != BluetoothGatt.GATT_SUCCESS) {
                        val hint = if (writeStatus == 0x9D) {
                            "Check camera screen / Bluetooth settings (0x9D)"
                        } else {
                            "GATT ${formatGattStatus(writeStatus)}"
                        }
                        return Result.failure(IllegalStateException("Camera rejected BLE Wi-Fi wake ($hint)"))
                    }
                }
            } else {
                appendWakeLog("CC08 missing; trying direct CC06/CC07 read")
            }

            // Wait for camera AP to boot: check CC09 state (Launched = 2) with bounded polling.
            _state.update { it.copy(wakeStatusText = "Waiting for camera Wi-Fi hotspot to start…") }
            val deadline = System.currentTimeMillis() + (timeoutMs - 3_500L).coerceAtLeast(4_000L)
            var waitedOnce = false
            while (System.currentTimeMillis() < deadline) {
                if (_state.value.wifiModuleState == 2) break
                delay(900L)
                waitedOnce = true
                if (statusChar != null) {
                    readAndParseStatusChar(gatt, statusChar)
                    if (_state.value.wifiModuleState == 2) break
                }
                // After ~2.0s try reading SSID early in case camera already populated CC06 without CC09=2
                if (waitedOnce) {
                    val (sStatus, sBytes) = readCharacteristicAwait(gatt, ssidChar)
                    if (sStatus == BluetoothGatt.GATT_SUCCESS && sBytes != null) {
                        val probeSsid = parseSonyCredentialString(sBytes)
                        if (probeSsid.isNotBlank()) {
                            appendWakeLog("CC06 early hit: '$probeSsid'")
                            break
                        }
                    }
                }
            }

            // Read SSID, Password, and optional BSSID with retry if AP is still initializing.
            _state.update { it.copy(wakeStatusText = "Reading Wi-Fi name & password…") }
            var ssid = ""
            var password = ""
            var lastSsidStatus: Int? = null
            var lastPwStatus: Int? = null

            repeat(3) { attempt ->
                val (sSt, sBytes) = readCharacteristicAwait(gatt, ssidChar)
                val (pSt, pBytes) = readCharacteristicAwait(gatt, pwChar)
                lastSsidStatus = sSt
                lastPwStatus = pSt
                appendWakeLog(
                    "Read# ${attempt + 1}: CC06=${formatGattStatus(sSt)}(${sBytes?.size ?: 0}B=${sBytes?.toHexPreview() ?: "-"}), " +
                        "CC07=${formatGattStatus(pSt)}(${pBytes?.size ?: 0}B)",
                )
                if (sSt == BluetoothGatt.GATT_SUCCESS && sBytes != null) {
                    ssid = parseSonyCredentialString(sBytes)
                }
                if (pSt == BluetoothGatt.GATT_SUCCESS && pBytes != null) {
                    password = parseSonyCredentialString(pBytes)
                }
                if (ssid.isNotBlank() && password.isNotBlank()) return@repeat
                delay(800L)
            }

            var bssid: String? = null
            if (bssidChar != null) {
                val (bSt, bBytes) = readCharacteristicAwait(gatt, bssidChar)
                if (bSt == BluetoothGatt.GATT_SUCCESS && bBytes != null) {
                    bssid = parseBssid(bBytes)
                    appendWakeLog("CC0C BSSID=${bssid ?: bBytes.toHexPreview()}")
                }
            }

            if (ssid.isBlank()) {
                val errHint = when {
                    lastSsidStatus == 0x9D || lastPwStatus == 0x9D ->
                        "Camera hasn't approved Wi-Fi handoff yet (ATT 0x9D). Open PC Remote / Smartphone Connection once on your camera."
                    lastSsidStatus != BluetoothGatt.GATT_SUCCESS && lastSsidStatus != null ->
                        "Reading SSID failed (${formatGattStatus(lastSsidStatus)})."
                    else ->
                        "Camera returned an empty Wi-Fi SSID after wake. Turn PC Remote ON or scan the Wi-Fi Direct QR once."
                }
                return Result.failure(IllegalStateException(errHint))
            }

            val creds = WifiHotspotCredentials(
                ssid = ssid,
                password = password,
                bssid = bssid,
            )
            _state.update {
                it.copy(
                    wifiHotspotSsid = ssid,
                    wifiHotspotPassword = password.ifBlank { it.wifiHotspotPassword },
                    wifiHotspotBssid = bssid ?: it.wifiHotspotBssid,
                    wakeStatusText = "Camera hotspot ready: $ssid",
                )
            }
            Result.success(creds)
        } finally {
            _state.update { it.copy(isWakingWifi = false) }
        }
    }

    /**
     * Commands the camera to turn off its Wi-Fi module via BLE (0000CC08 -> {0x00}).
     */
    @SuppressLint("MissingPermission")
    suspend fun turnOffCameraWifi(): Boolean {
        if (!hasConnectPermission()) return false
        val gatt = activeGatt ?: return false
        if (!_state.value.isConnected || !_state.value.isBonded) return false
        val ccSvc = gatt.getService(SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID) ?: return false
        val wifiOnChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_ON_CHAR_UUID) ?: return false

        val status = writeCharacteristicAwait(gatt, wifiOnChar, byteArrayOf(0x00), timeoutMs = 2_000L)
        appendWakeLog("Write CC08=[00] (Wi-Fi OFF) -> status=${formatGattStatus(status)}")
        if (status == BluetoothGatt.GATT_SUCCESS) {
            _state.update { it.copy(wifiModuleState = 0) }
            return true
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun connectGattInternal(device: BluetoothDevice, autoConnect: Boolean) {
        mtuTimeoutJob?.cancel()
        failInFlightOp(BluetoothGatt.GATT_FAILURE)
        activeGatt?.close()
        var servicesDiscoveryStarted = false
        fun ensureDiscoverServices(gatt: BluetoothGatt) {
            if (servicesDiscoveryStarted) return
            servicesDiscoveryStarted = true
            gatt.discoverServices()
        }
        activeGatt = device.connectGatt(
            context,
            autoConnect,
            object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        servicesDiscoveryStarted = false
                        appendWakeLog("GATT connected (${gatt.device.address}, status=$status)")
                        val currentBond = runCatching { gatt.device.bondState }.getOrDefault(_state.value.bondState)
                        _state.update {
                            it.copy(
                                isConnected = true,
                                bondState = currentBond,
                                isLocationReady = false,
                                lastGattStatus = formatGattStatus(status),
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
                        if (gatt !== activeGatt) return
                        mtuTimeoutJob?.cancel()
                        failInFlightOp(status)
                        val disconnectedDevice = gatt.device
                        val addr = _state.value.connectedAddress
                        val wasBonded = _state.value.isBonded
                        runCatching { gatt.close() }
                        activeGatt = null
                        appendWakeLog("GATT disconnected (status=$status)", severity = if (status == 0) DiagSeverity.INFO else DiagSeverity.WARN)
                        val terminatedByCamera = status == 19 // GATT_CONN_TERMINATE_PEER_USER (camera powered off)
                        _state.update {
                            it.copy(
                                isConnected = false,
                                connectedAddress = if (terminatedByCamera) null else it.connectedAddress,
                                isLocationReady = false,
                                wifiModuleState = null,
                                isWakingWifi = false,
                                lastGattStatus = formatGattStatus(status),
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
                    appendWakeLog("MTU changed: mtu=$mtu status=${formatGattStatus(status)}")
                    _state.update { it.copy(negotiatedMtu = mtu, lastGattStatus = formatGattStatus(status)) }
                    ensureDiscoverServices(gatt)
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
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

                    val locService = gatt.getService(SonyBleConstants.LOCATION_SERVICE_UUID)
                    if (locService == null) {
                        _state.update {
                            it.copy(
                                discoveredServicesSummary = sb.toString().trim(),
                                statusMessage = "Connected, but 8000DD00 Location Service not found.",
                            )
                        }
                        return
                    }

                    val currentBond = runCatching { gatt.device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
                    if (currentBond != BluetoothDevice.BOND_BONDED) {
                        _state.update {
                            it.copy(
                                bondState = currentBond,
                                discoveredServicesSummary = sb.toString().trim(),
                                statusMessage = "Open Menu → Network → Bluetooth → Pairing on camera to confirm…",
                            )
                        }
                        return
                    }

                    _state.update {
                        it.copy(
                            bondState = gatt.device.bondState,
                            discoveredServicesSummary = sb.toString().trim(),
                            statusMessage = "Initializing Location & Camera Control services…",
                        )
                    }
                    scope.launch {
                        initializeLocationService(gatt, locService)
                        readCameraControlBasics(gatt)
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
                    completeReadOp(characteristic.uuid, status, bytes)
                }

                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int,
                ) {
                    completeReadOp(characteristic.uuid, status, value)
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    completeWriteOp(characteristic.uuid, status)
                }

                override fun onDescriptorWrite(
                    gatt: BluetoothGatt,
                    descriptor: BluetoothGattDescriptor,
                    status: Int,
                ) {
                    completeDescriptorOp(descriptor.characteristic.uuid, status)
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

    @SuppressLint("MissingPermission")
    private suspend fun initializeLocationService(
        gatt: BluetoothGatt,
        locService: android.bluetooth.BluetoothGattService,
    ) {
        val configChar = locService.getCharacteristic(SonyBleConstants.LOCATION_CONFIG_CHAR_UUID)
        val lockChar = locService.getCharacteristic(SonyBleConstants.LOCATION_LOCK_CHAR_UUID)
        val enableChar = locService.getCharacteristic(SonyBleConstants.LOCATION_ENABLE_CHAR_UUID)

        if (configChar != null) {
            val (st, bytes) = readCharacteristicAwait(gatt, configChar)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null && bytes.size >= 5) {
                requireTimezoneAndDst = (bytes[4].toInt() and 0x02) != 0
            }
        }
        if (lockChar != null) {
            writeCharacteristicAwait(gatt, lockChar, byteArrayOf(0x01))
        }
        if (enableChar != null) {
            val st = writeCharacteristicAwait(gatt, enableChar, byteArrayOf(0x01))
            if (st == BluetoothGatt.GATT_SUCCESS) {
                _state.update {
                    it.copy(
                        isLocationReady = true,
                        statusMessage = "BLE Location ready — waiting for phone GPS fix…",
                    )
                }
            }
        } else {
            _state.update {
                it.copy(
                    isLocationReady = true,
                    statusMessage = "BLE Location ready — waiting for phone GPS fix…",
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun readCameraControlBasics(gatt: BluetoothGatt) {
        val ccSvc = gatt.getService(SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID) ?: return

        ccSvc.getCharacteristic(SonyBleConstants.MODEL_NAME_CHAR_UUID)?.let { ch ->
            val (st, bytes) = readCharacteristicAwait(gatt, ch)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val model = parseSonyCredentialString(bytes)
                if (model.isNotBlank()) {
                    _state.update { it.copy(cameraModel = model) }
                }
            }
        }
        ccSvc.getCharacteristic(SonyBleConstants.FIRMWARE_VERSION_CHAR_UUID)?.let { ch ->
            val (st, bytes) = readCharacteristicAwait(gatt, ch)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val fw = parseSonyCredentialString(bytes)
                if (fw.isNotBlank()) {
                    _state.update { it.copy(cameraFirmware = fw) }
                }
            }
        }
        ccSvc.getCharacteristic(SonyBleConstants.CAMERA_STATUS_CHAR_UUID)?.let { ch ->
            enableNotificationsAwait(gatt, ch)
            readAndParseStatusChar(gatt, ch)
        }
        ccSvc.getCharacteristic(SonyBleConstants.WIFI_SSID_CHAR_UUID)?.let { ch ->
            val (st, bytes) = readCharacteristicAwait(gatt, ch)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val ssid = parseSonyCredentialString(bytes)
                if (ssid.isNotBlank()) _state.update { it.copy(wifiHotspotSsid = ssid) }
            }
        }
        ccSvc.getCharacteristic(SonyBleConstants.WIFI_PASSWORD_CHAR_UUID)?.let { ch ->
            val (st, bytes) = readCharacteristicAwait(gatt, ch)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val pw = parseSonyCredentialString(bytes)
                if (pw.isNotBlank()) _state.update { it.copy(wifiHotspotPassword = pw) }
            }
        }
    }

    private suspend fun readAndParseStatusChar(
        gatt: BluetoothGatt,
        statusChar: BluetoothGattCharacteristic,
    ) {
        val (st, bytes) = readCharacteristicAwait(gatt, statusChar)
        if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
            appendWakeLog("CC09 read (${bytes.size}B): ${bytes.toHexPreview()}")
            parseCc09Status(bytes)
        }
    }

    private fun handleCharacteristicNotification(uuid: UUID, value: ByteArray) {
        when (uuid) {
            SonyBleConstants.CAMERA_STATUS_CHAR_UUID -> {
                appendWakeLog("CC09 notify (${value.size}B): ${value.toHexPreview()}")
                parseCc09Status(value)
            }
            SonyBleConstants.CAMERA_CONTROL_PUSH_NOTIFY_CHAR_UUID -> {
                appendWakeLog("CC03 notify (${value.size}B): ${value.toHexPreview()}")
            }
        }
    }

    private fun parseCc09Status(bytes: ByteArray) {
        val wifiState = extractCc09WifiStatus(bytes) ?: return
        _state.update { it.copy(wifiModuleState = wifiState) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun readCharacteristicAwait(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        timeoutMs: Long = 4_000L,
    ): Pair<Int?, ByteArray?> = gattMutex.withLock {
        val deferred = CompletableDeferred<Pair<Int, ByteArray?>>()
        inFlightOp = InFlightGattOp.Read(ch.uuid, deferred)
        val started = runCatching { gatt.readCharacteristic(ch) }.getOrDefault(false)
        if (!started) {
            inFlightOp = null
            return@withLock null to null
        }
        try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: (null to null)
        } finally {
            if ((inFlightOp as? InFlightGattOp.Read)?.deferred === deferred) {
                inFlightOp = null
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeCharacteristicAwait(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        value: ByteArray,
        timeoutMs: Long = 4_000L,
    ): Int? = gattMutex.withLock {
        val deferred = CompletableDeferred<Int>()
        inFlightOp = InFlightGattOp.Write(ch.uuid, deferred)
        val started = runCatching { writeCharCompat(gatt, ch, value) }.getOrDefault(false)
        if (!started) {
            inFlightOp = null
            return@withLock null
        }
        try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            if ((inFlightOp as? InFlightGattOp.Write)?.deferred === deferred) {
                inFlightOp = null
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun enableNotificationsAwait(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        timeoutMs: Long = 3_500L,
    ): Boolean = gattMutex.withLock {
        val cccd = ch.getDescriptor(SonyBleConstants.CCCD_UUID) ?: return@withLock false
        val notifyEnabled = runCatching { gatt.setCharacteristicNotification(ch, true) }.getOrDefault(false)
        if (!notifyEnabled) return@withLock false

        val deferred = CompletableDeferred<Int>()
        inFlightOp = InFlightGattOp.DescriptorWrite(ch.uuid, deferred)
        val started = runCatching {
            writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }.getOrDefault(false)
        if (!started) {
            inFlightOp = null
            return@withLock false
        }
        return@withLock try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } == BluetoothGatt.GATT_SUCCESS
        } finally {
            if ((inFlightOp as? InFlightGattOp.DescriptorWrite)?.deferred === deferred) {
                inFlightOp = null
            }
        }
    }

    private fun completeReadOp(uuid: UUID, status: Int, bytes: ByteArray?) {
        val op = inFlightOp as? InFlightGattOp.Read ?: return
        if (op.uuid == uuid) {
            inFlightOp = null
            op.deferred.complete(status to bytes)
        }
    }

    private fun completeWriteOp(uuid: UUID, status: Int) {
        val op = inFlightOp as? InFlightGattOp.Write ?: return
        if (op.uuid == uuid) {
            inFlightOp = null
            op.deferred.complete(status)
        }
    }

    private fun completeDescriptorOp(uuid: UUID, status: Int) {
        val op = inFlightOp as? InFlightGattOp.DescriptorWrite ?: return
        if (op.uuid == uuid) {
            inFlightOp = null
            op.deferred.complete(status)
        }
    }

    private fun failInFlightOp(status: Int) {
        when (val op = inFlightOp) {
            is InFlightGattOp.Read -> op.deferred.complete(status to null)
            is InFlightGattOp.Write -> op.deferred.complete(status)
            is InFlightGattOp.DescriptorWrite -> op.deferred.complete(status)
            null -> Unit
        }
        inFlightOp = null
    }

    @SuppressLint("MissingPermission")
    private fun writeCharCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = value
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    fun clearSessionLog() {
        synchronized(sessionLogLines) {
            sessionLogLines.clear()
        }
        _state.update { it.copy(wakeDiagLog = "") }
    }

    private fun appendWakeLog(line: String, severity: DiagSeverity = DiagSeverity.PROTO) {
        Log.d("SonyBleConnector", line)
        diagnosticsSink.record(DiagChannel.BLE, severity, "GATT", line)
        val ts = synchronized(logTimeFormat) { logTimeFormat.format(Date()) }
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

    @SuppressLint("MissingPermission")
    fun disconnect() {
        bondWatchJob?.cancel()
        reconnectJob?.cancel()
        mtuTimeoutJob?.cancel()
        bondConfirmedForSession = false
        failInFlightOp(BluetoothGatt.GATT_FAILURE)
        activeGatt?.disconnect()
        activeGatt?.close()
        activeGatt = null
        appendWakeLog("BLE disconnected by user/app", severity = DiagSeverity.INFO)
        _state.update {
            BleConnectionState(
                statusMessage = "Disconnected",
                wakeDiagLog = it.wakeDiagLog,
                discoveredServicesSummary = it.discoveredServicesSummary,
            )
        }
    }

    companion object {
        /**
         * Sony CC06/CC07/CC0A characteristics return `[header(3B), ASCII...]` (e.g. `[01, 00, len, ...]`
         * or `[len, 00, 00, ...]`). Falls back to decoding from index 0 if bytes already start with printable ASCII.
         */
        fun parseSonyCredentialString(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            val has3BytePrefix = bytes.size > 3 &&
                ((bytes[0].toInt() and 0xFF) < 0x20 || (bytes[1].toInt() and 0xFF) < 0x20)
            val slice = if (has3BytePrefix) bytes.copyOfRange(3, bytes.size) else bytes
            val nullIdx = slice.indexOf(0.toByte())
            val trimmed = if (nullIdx >= 0) slice.copyOf(nullIdx) else slice
            return trimmed.toString(Charsets.UTF_8)
                .trim { it <= ' ' }
        }

        fun parseBssid(bytes: ByteArray): String? {
            if (bytes.size == 6 && bytes.any { (it.toInt() and 0xFF) < 0x20 }) {
                return bytes.joinToString(":") { "%02X".format(it) }
            }
            val text = bytes.toString(Charsets.UTF_8).trimEnd('\u0000').trim()
            return text.takeIf { it.length >= 11 }
        }

        /**
         * Parses Sony CC09 camera status TLV tuples for Tag 0x0001 (Wi-Fi status):
         * 0 = Terminated, 1 = Launching, 2 = Launched, 3 = Terminating.
         */
        fun extractCc09WifiStatus(bytes: ByteArray): Int? {
            if (bytes.size < 4) return null
            var i = if ((bytes[0].toInt() and 0xFF) == bytes.size || (bytes[0].toInt() and 0xFF) == bytes.size - 1) 1 else 0
            while (i + 3 < bytes.size) {
                val tag = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                val len = bytes[i + 2].toInt() and 0xFF
                if (len in 1..4 && i + 3 + len <= bytes.size) {
                    if (tag == 0x0001) {
                        return bytes[i + 3].toInt() and 0xFF
                    }
                    i += 3 + len
                } else {
                    break
                }
            }
            return null
        }

        private const val MAX_LOG_LINES = 300

        private fun formatGattStatus(status: Int?): String {
            return if (status == null) "timeout" else "0x%02X(%d)".format(status, status)
        }

        private fun ByteArray.toHexPreview(limit: Int = 24): String {
            val head = take(limit).joinToString(" ") { "%02X".format(it) }
            return if (size > limit) "$head …(+${size - limit})" else head
        }
    }
}
