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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.sonycompanion.core.ptp.MediaExifMetadata
import com.sonycompanion.core.ptp.MediaStoreSaver
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.SonyExtPropDesc
import com.sonycompanion.core.ptp.SonyPropOption
import com.sonycompanion.core.ptp.SonyRemotePropCodec
import com.sonycompanion.core.ptp.SonyRemoteSession
import com.sonycompanion.core.ptp.SonyRemoteStatus
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    val thumbnails: Map<Int, ByteArray> = emptyMap(),
    val selectedHandles: Set<Int> = emptySet(),
    val importedFilenames: Set<String> = emptySet(),
    val groupBy: MediaGroupBy = MediaGroupBy.DAY,
    val sortDescending: Boolean = true,
    val settings: TransferSettings = TransferSettings(),
    val statusText: String = "Tap Scan SD Card to choose USB or Wi-Fi transfer.",
    val downloadProgressText: String = "",
    val viewerHandle: Int? = null,
    val viewerPreviews: Map<Int, ByteArray> = emptyMap(),
    val viewerMetadata: Map<Int, MediaExifMetadata> = emptyMap(),
    val isViewerLoading: Boolean = false,
    val viewerError: String? = null,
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
    val isUsbCameraConnected: Boolean = false,
    val usbCameraName: String? = null,
)

enum class DiagnosticsCategory(val label: String) {
    BLE("BLE"),
    USB("USB"),
    WIFI_PTP("Wi-Fi / PTP"),
    ALL("All"),
}

data class DiagnosticsUiState(
    val isScanningBle: Boolean = false,
    val bleDevices: List<DiscoveredSonyBleDevice> = emptyList(),
    val bleLog: String = "",
    val usbLog: String = "",
    val ptpLog: String = "",
    val statusBanner: String? = null,
)

data class AppUpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadPercent: Int? = null,
    val availableRelease: ReleaseInfo? = null,
    val downloadedApkPath: String? = null,
    val needsInstallPermission: Boolean = false,
    val signatureMismatchHint: String? = null,
    val statusText: String = "",
)

data class RemotePropHudItem(
    val propCode: Int,
    val label: String,
    val displayValue: String,
    val isEditable: Boolean,
    val dataType: Int,
    val currentValue: Long,
    val options: List<SonyPropOption>,
)

data class LiveViewUiState(
    val status: SonyRemoteStatus = SonyRemoteStatus.DISCONNECTED,
    val isBusy: Boolean = false,
    val isActionBusy: Boolean = false,
    val isStreaming: Boolean = false,
    val cameraModel: String = "",
    val transportLabel: String = "",
    val sdioVersionLabel: String = "",
    val fps: Float = 0f,
    val latencyMs: Long = 0L,
    val propCount: Int = 0,
    val showGrid: Boolean = true,
    val statusText: String = "Connect via Wi-Fi or USB-C (PC Remote) to start Live View.",
    val errorText: String? = null,
    val currentFrame: Bitmap? = null,
    val frameSequence: Long = 0L,
    val isVideoMode: Boolean = false,
    val canSwitchMode: Boolean = false,
    val modeLabel: String = "",
    val isRecording: Boolean = false,
    val batteryPercent: Int? = null,
    val aperture: RemotePropHudItem? = null,
    val shutterSpeed: RemotePropHudItem? = null,
    val iso: RemotePropHudItem? = null,
    val exposureComp: RemotePropHudItem? = null,
    val focusMode: RemotePropHudItem? = null,
    val focusArea: RemotePropHudItem? = null,
    val whiteBalance: RemotePropHudItem? = null,
    val touchFocusPoint: Pair<Float, Float>? = null,
    val touchFocusLocked: Boolean? = null,
    val activePickerPropCode: Int? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SonyCompanionApp
    private val prefs = application.getSharedPreferences("sony_companion_prefs", Context.MODE_PRIVATE)
    private val sshKnownHostsFile = File(application.filesDir, "ssh_known_hosts")
    private val db = app.database
    private val lookDao = db.creativeLookDao()
    private val bleScanner = com.sonycompanion.core.ble.SonyBleScanner(application)
    private val bleConnector = app.bleConnector
    private val usbProbe = UsbPtpProbe(application)
    private val usbSession = UsbPtpSession(application)
    private val ptpIpSession = PtpIpSession()
    private val thumbnailCache = com.sonycompanion.core.ptp.MediaThumbnailCache(application)
    private val mediaActor = com.sonycompanion.core.ptp.MediaSessionActor(thumbnailCache)
    private val remoteSession = SonyRemoteSession()

    private var pendingUsbAction: (() -> Unit)? = null

    private var bleScanJob: Job? = null
    private var scanMediaJob: Job? = null
    private var viewerLoadJob: Job? = null
    private var liveViewConnectJob: Job? = null
    private var touchFocusClearJob: Job? = null
    private var isLiveTabVisible: Boolean = false
    private var liveViewManuallyPausedOnTab: Boolean = false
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

    private val _liveView = MutableStateFlow(LiveViewUiState())
    val liveView: StateFlow<LiveViewUiState> = _liveView.asStateFlow()

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) {
                        val action = pendingUsbAction
                        pendingUsbAction = null
                        action?.invoke()
                    } else {
                        pendingUsbAction = null
                    }
                    appendUsbLog(
                        if (granted) "USB permission granted." else "USB permission denied by user."
                    )
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    refreshUsbDeviceState()
                    if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED &&
                        usbProbe.findFirstSonyDevice() == null &&
                        _transfer.value.activeMethod == TransferMethod.USB
                    ) {
                        mediaActor.closeSession()
                        _transfer.update {
                            if (it.isScanning || it.isDownloading) {
                                it.copy(
                                    isScanning = false,
                                    isDownloading = false,
                                    statusText = "USB camera disconnected.",
                                    downloadProgressText = "",
                                )
                            } else {
                                it
                            }
                        }
                    }
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            val existing = lookDao.getAll()
            val hasLegacyStarters = existing.any { it.id in StarterPresets.legacyStarterIds }
            val starterVersion = prefs.getInt("starter_presets_version", 1)
            if (existing.isEmpty() || hasLegacyStarters || starterVersion < 2) {
                StarterPresets.legacyStarterIds.forEach { lookDao.deleteById(it) }
                lookDao.upsertAll(StarterPresets.defaults().map { CreativeLookPresetEntity.fromModel(it) })
                prefs.edit().putInt("starter_presets_version", 2).apply()
            }
        }

        // Stop all Wi-Fi / Live View / Transfer sessions if BLE disconnects (e.g., camera powered off).
        viewModelScope.launch {
            var wasBleConnected = false
            bleConnector.state
                .map { it.isConnected || it.connectedAddress != null }
                .distinctUntilChanged()
                .collect { active ->
                    if (active) {
                        wasBleConnected = true
                    } else if (wasBleConnected) {
                        wasBleConnected = false
                        stopAllCameraConnections(disconnectBle = true)
                    }
                }
        }

        // Automatically pre-fill the camera's built-in Wi-Fi Hotspot SSID/password when read via bonded BLE (0xCC06/0xCC07),
        // without overwriting an explicit Shared Wi-Fi / Phone Hotspot ('auto') configuration.
        viewModelScope.launch {
            bleConnector.state
                .map { it.wifiHotspotSsid to it.wifiHotspotPassword }
                .distinctUntilChanged()
                .collect { (ssid, pw) ->
                    if (!ssid.isNullOrBlank() || !pw.isNullOrBlank()) {
                        _transfer.update { current ->
                            val curSettings = current.settings
                            val isSharedAuto = curSettings.wifiHostIp.equals("auto", ignoreCase = true) &&
                                curSettings.wifiSsid.isBlank()
                            if (isSharedAuto) return@update current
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

        viewModelScope.launch {
            AppUpdater.installOutcomes.collect { outcome ->
                when (outcome) {
                    UpdateInstallOutcome.PendingUserConfirmation -> {
                        _updateState.update {
                            it.copy(statusText = "Confirm update in Android's installer dialog…")
                        }
                    }
                    UpdateInstallOutcome.Success -> {
                        _updateState.update {
                            it.copy(statusText = "Update installed successfully!")
                        }
                    }
                    is UpdateInstallOutcome.Failure -> {
                        _updateState.update {
                            it.copy(
                                signatureMismatchHint = if (outcome.isConflict) outcome.message else it.signatureMismatchHint,
                                statusText = outcome.message,
                            )
                        }
                    }
                }
            }
        }

        // Observe SonyRemoteSession state and decode Live View JPEG frames off the UI thread.
        viewModelScope.launch {
            var prevRemoteStatus = SonyRemoteStatus.DISCONNECTED
            remoteSession.state.collect { remote ->
                if ((prevRemoteStatus == SonyRemoteStatus.CONNECTED || prevRemoteStatus == SonyRemoteStatus.STREAMING) &&
                    remote.status == SonyRemoteStatus.ERROR
                ) {
                    stopAllCameraConnections(disconnectBle = false)
                }
                prevRemoteStatus = remote.status
                val sdioLabel = remote.capabilities?.sdioProtocolVersion?.let {
                    if (it >= PtpConstants.SDIO_PROTOCOL_V3) "SDIO v3" else "SDIO v2"
                }.orEmpty()
                val props = remote.extProps
                val modeDesc = props[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM] ?: props[PtpConstants.DPC_SONY_EXPOSURE_MODE]
                val modeCur = modeDesc?.currentValue
                val cameraVideoMode = modeCur?.let { SonyRemotePropCodec.isMovieMode(it) }
                val canSwitch = SonyRemotePropCodec.findModeSwitchTarget(modeDesc, toVideo = true) != null &&
                    SonyRemotePropCodec.findModeSwitchTarget(modeDesc, toVideo = false) != null
                val recState = props[PtpConstants.DPC_SONY_RECORDING_STATE]?.currentValue
                val battery = props[PtpConstants.DPC_SONY_BATTERY_LEVEL]?.currentValue?.toInt()?.takeIf { it in 0..100 }
                val focusInd = props[PtpConstants.DPC_SONY_FOCUS_INDICATION]?.currentValue
                val apertureDesc = listOfNotNull(
                    props[PtpConstants.DPC_SONY_F_NUMBER],
                    props[PtpConstants.DPC_F_NUMBER],
                ).let { cands -> cands.firstOrNull { it.isWritable } ?: cands.firstOrNull() }
                val apertureItem = buildHudItem(apertureDesc, "F", SonyRemotePropCodec::formatAperture, modeCur)
                val shutterItem = buildHudItem(props[PtpConstants.DPC_SONY_SHUTTER_SPEED], "SS", SonyRemotePropCodec::formatShutterSpeed, modeCur)
                val isoItem = buildHudItem(props[PtpConstants.DPC_SONY_ISO], "ISO", SonyRemotePropCodec::formatIso, modeCur)
                val evItem = buildHudItem(props[PtpConstants.DPC_SONY_EXPOSURE_COMP], "EV", SonyRemotePropCodec::formatExposureComp, modeCur)
                val focusModeItem = buildHudItem(props[PtpConstants.DPC_SONY_FOCUS_MODE], "AF", SonyRemotePropCodec::formatFocusMode, modeCur)
                val focusAreaItem = buildHudItem(props[PtpConstants.DPC_SONY_FOCUS_AREA], "AREA", SonyRemotePropCodec::formatFocusArea, modeCur)
                val wbItem = buildHudItem(props[PtpConstants.DPC_WHITE_BALANCE], "WB", SonyRemotePropCodec::formatWhiteBalance, modeCur)
                val editablePropCodes = listOfNotNull(
                    apertureItem,
                    shutterItem,
                    isoItem,
                    evItem,
                    focusModeItem,
                    focusAreaItem,
                    wbItem,
                ).filter { it.isEditable }.map { it.propCode }.toSet()

                _liveView.update { cur ->
                    val nextIsDisconnected = remote.status == SonyRemoteStatus.DISCONNECTED
                    val nextPickerCode = cur.activePickerPropCode?.takeIf {
                        !nextIsDisconnected && it in editablePropCodes
                    }
                    val nextFocusLocked = when {
                        nextIsDisconnected || cur.touchFocusPoint == null -> null
                        focusInd == 2L || focusInd == 5L || focusInd == 6L -> true
                        focusInd == 1L -> false
                        else -> cur.touchFocusLocked
                    }
                    cur.copy(
                        status = remote.status,
                        isStreaming = remote.isLiveViewActive,
                        cameraModel = remote.capabilities?.cameraModel.orEmpty(),
                        transportLabel = remote.capabilities?.transportLabel.orEmpty(),
                        sdioVersionLabel = sdioLabel,
                        fps = remote.fps,
                        latencyMs = remote.latencyMs,
                        propCount = props.size,
                        statusText = remote.statusMessage,
                        errorText = remote.lastError,
                        currentFrame = if (nextIsDisconnected) null else cur.currentFrame,
                        isVideoMode = if (nextIsDisconnected) false else (cameraVideoMode ?: cur.isVideoMode),
                        canSwitchMode = canSwitch,
                        modeLabel = modeCur?.let { SonyRemotePropCodec.formatExposureMode(it) }.orEmpty(),
                        isRecording = if (nextIsDisconnected) false else ((recState != null && recState != 0L) || (recState == null && cur.isRecording)),
                        batteryPercent = battery,
                        aperture = apertureItem,
                        shutterSpeed = shutterItem,
                        iso = isoItem,
                        exposureComp = evItem,
                        focusMode = focusModeItem,
                        focusArea = focusAreaItem,
                        whiteBalance = wbItem,
                        touchFocusPoint = if (nextIsDisconnected) null else cur.touchFocusPoint,
                        touchFocusLocked = nextFocusLocked,
                        activePickerPropCode = nextPickerCode,
                    )
                }
            }
        }

        viewModelScope.launch(Dispatchers.Default) {
            remoteSession.liveViewFrames.collect { frame ->
                if (frame == null) return@collect
                val bmp = runCatching {
                    BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size)
                }.getOrNull() ?: return@collect
                _liveView.update {
                    it.copy(
                        currentFrame = bmp,
                        frameSequence = frame.sequenceNumber,
                    )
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
        refreshImportedFilenames()
    }

    fun refreshUsbDeviceState() {
        val sonyDev = usbProbe.findFirstSonyDevice()
        _connection.update {
            it.copy(
                isUsbCameraConnected = sonyDev != null,
                usbCameraName = sonyDev?.productName ?: sonyDev?.deviceName,
            )
        }
    }

    fun refreshImportedFilenames() {
        viewModelScope.launch {
            val names = runCatching { MediaStoreSaver.queryImportedFilenames(app) }.getOrDefault(emptySet())
            _transfer.update { it.copy(importedFilenames = names) }
        }
    }

    override fun onCleared() {
        mediaActor.closeSession()
        kotlinx.coroutines.runBlocking(NonCancellable) {
            runCatching { remoteSession.disconnect() }
        }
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
        closeMediaSessionIfOpen()
        val network = activeWifiNetwork
        val host = lastResolvedWifiHost ?: _transfer.value.settings.wifiHostIp.trim()
            .takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
            ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP
        val settings = _transfer.value.settings

        viewModelScope.launch {
            ensureRemoteSessionClosed()
            _connection.update { it.copy(wifiStatusText = "Turning off camera Wi-Fi…") }
            val completed = withTimeoutOrNull(2_000L) {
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
            return savedAddr to (savedName ?: "Sony Camera")
        }
        if (!hasBleConnectPermission()) return null
        val btAdapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return null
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

    private val logTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun appendToLog(existing: String, title: String?, body: String): String {
        val ts = synchronized(logTimeFormat) { logTimeFormat.format(Date()) }
        val entry = if (title != null) {
            "[$ts] ── $title ──\n$body"
        } else {
            "[$ts] $body"
        }
        val combined = if (existing.isBlank()) entry else "$existing\n\n$entry"
        if (combined.length <= MAX_DIAG_LOG_CHARS) return combined
        val overflow = combined.length - MAX_DIAG_LOG_CHARS
        val cutIdx = combined.indexOf("\n\n", startIndex = overflow).takeIf { it >= 0 } ?: overflow
        return combined.substring(cutIdx).trimStart()
    }

    fun clearDiagnosticsLogs() {
        bleConnector.clearSessionLog()
        _diagnostics.update { it.copy(bleLog = "", usbLog = "", ptpLog = "") }
    }

    private fun appendBleLog(body: String, title: String? = null) {
        _diagnostics.update { it.copy(bleLog = appendToLog(it.bleLog, title, body)) }
    }

    private fun appendUsbLog(body: String, title: String? = null) {
        _diagnostics.update { it.copy(usbLog = appendToLog(it.usbLog, title, body)) }
    }

    private fun appendPtpLog(body: String, title: String? = null) {
        _diagnostics.update { it.copy(ptpLog = appendToLog(it.ptpLog, title, body)) }
    }

    fun showStatusBanner(message: String) {
        _diagnostics.update { it.copy(statusBanner = message) }
    }

    fun buildDiagnosticsReport(category: DiagnosticsCategory = DiagnosticsCategory.ALL): String {
        val ble = bleConnector.state.value
        val conn = _connection.value
        val diag = _diagnostics.value
        val s = _transfer.value.settings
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

    /**
     * Connects or verifies the camera over configured Wi-Fi (Shared Wi-Fi / Phone Hotspot / Manual IP / Saved Hotspot)
     * directly from the Camera tab.
     */
    fun connectConfiguredWifi() {
        if (_connection.value.isWakingWifi) return
        val settings = _transfer.value.settings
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
            val cfgRes = runCatching {
                resolveWifiPtpConfig(settings) { step ->
                    _connection.update { it.copy(wifiStatusText = step) }
                }
            }
            cfgRes.onSuccess { cfg ->
                appendPtpLog("Wi-Fi connected & verified at ${cfg.host}", title = "Wi-Fi Connect")
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        activeWifiSsid = settings.wifiSsid.ifBlank { "Shared Wi-Fi (${cfg.host})" },
                        wifiStatusText = "Connected (${cfg.host})",
                    )
                }
            }.onFailure { err ->
                val msg = err.message ?: "Wi-Fi connection failed."
                appendPtpLog("Wi-Fi connect failed: $msg", title = "Wi-Fi Connect")
                _connection.update {
                    it.copy(
                        isWakingWifi = false,
                        wifiStatusText = msg,
                    )
                }
            }
        }
    }

    private fun closeMediaSessionIfOpen() {
        if (mediaActor.hasActiveSession) {
            mediaActor.closeSession()
        }
    }

    private suspend fun ensureRemoteSessionClosed() {
        liveViewConnectJob?.cancel()
        liveViewConnectJob = null
        if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
            runCatching { remoteSession.disconnect() }
        }
    }

    fun probeCreativeLookOverWifiForDiagnostics() {
        closeMediaSessionIfOpen()
        viewModelScope.launch {
            ensureRemoteSessionClosed()
            appendPtpLog("Connecting over Wi-Fi to probe camera properties (0x9209)…", title = "Probe Wi-Fi 0x9209")
            val config = runCatching { resolveWifiPtpConfig(_transfer.value.settings) }.getOrElse { err ->
                appendPtpLog("Wi-Fi probe error: ${err.message}")
                return@launch
            }
            val res = ptpIpSession.probeCreativeLookProperties(config)
            appendPtpLog(res.getOrElse { err -> "Wi-Fi probe (${config.host}) failed: ${err.message}" })
        }
    }

    fun probeWifiContentsProtocolForDiagnostics() {
        closeMediaSessionIfOpen()
        viewModelScope.launch {
            ensureRemoteSessionClosed()
            appendPtpLog("Probing Wi-Fi SD card / PTP opcodes…", title = "Probe Wi-Fi SD")
            val config = runCatching { resolveWifiPtpConfig(_transfer.value.settings) }.getOrElse { err ->
                val msg = "Wi-Fi SD probe error: ${err.message}"
                android.util.Log.w("SonyProbe", msg)
                appendPtpLog(msg)
                return@launch
            }
            val res = ptpIpSession.probeContentsProtocol(config)
            val text = res.getOrElse { err -> "Wi-Fi SD probe (${config.host}) failed: ${err.message}" }
            android.util.Log.i("SonyProbe", "WIFI_PROBE:\n$text")
            runCatching { File(app.filesDir, "last_wifi_probe.txt").writeText(text) }
            appendPtpLog(text)
        }
    }

    fun probeUsbContentsProtocolForDiagnostics() {
        closeMediaSessionIfOpen()
        refreshUsbDeviceState()
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            appendUsbLog("No Sony USB device attached.", title = "Probe USB SD")
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev) { probeUsbContentsProtocolForDiagnostics() }
            return
        }
        viewModelScope.launch {
            ensureRemoteSessionClosed()
            appendUsbLog("Probing USB SD card / PTP opcodes…", title = "Probe USB SD")
            val res = usbSession.probeContentsProtocol(sonyDev)
            val text = res.getOrElse { err -> "USB SD probe error: ${err.message}" }
            android.util.Log.i("SonyProbe", "USB_PROBE:\n$text")
            runCatching { File(app.filesDir, "last_usb_probe.txt").writeText(text) }
            appendUsbLog(text)
        }
    }

    fun probeCreativeLookOnCamera() {
        closeMediaSessionIfOpen()
        val target = _looks.value.applyTarget
        if (target == LookApplyTarget.USB) {
            refreshUsbDeviceState()
            val sonyDev = usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _looks.update { it.copy(statusText = "No Sony USB device found. Connect your camera via USB-C in PC Remote mode.") }
                return
            }
            val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(sonyDev)) {
                _looks.update { it.copy(statusText = "Waiting for USB permission…") }
                requestUsbPermission(usbManager, sonyDev) { probeCreativeLookOnCamera() }
                return
            }
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = "Probing camera Creative Look properties over USB…") }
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
                _looks.update { it.copy(isBusy = true, statusText = "Connecting over Wi-Fi to probe camera Creative Look properties…") }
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
        closeMediaSessionIfOpen()
        val target = _looks.value.applyTarget
        if (target == LookApplyTarget.USB) {
            refreshUsbDeviceState()
            val sonyDev = usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _looks.update { it.copy(statusText = "No Sony USB device found. Connect your camera via USB-C in PC Remote mode.") }
                return
            }
            val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(sonyDev)) {
                _looks.update { it.copy(statusText = "Waiting for USB permission…") }
                requestUsbPermission(usbManager, sonyDev) { importCreativeLookFromCamera(onLoaded) }
                return
            }
            viewModelScope.launch {
                _looks.update { it.copy(isBusy = true, statusText = "Reading active Creative Look from camera over USB…") }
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
                _looks.update { it.copy(isBusy = true, statusText = "Reading active Creative Look from camera over Wi-Fi…") }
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
        closeMediaSessionIfOpen()
        val target = _looks.value.applyTarget
        if (target == LookApplyTarget.USB) {
            refreshUsbDeviceState()
            val sonyDev = usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _looks.update { it.copy(statusText = "No Sony USB device found. Connect your camera via USB-C in PC Remote mode.") }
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
                "No Sony camera found on Wi-Fi (checked 192.168.122.1, SSDP, and local subnet). " +
                    "Connect on the Camera tab via Bluetooth wake, QR code, or Shared Wi-Fi.",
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
        val model = bleConnector.state.value.cameraModel
            ?: _connection.value.savedCameraName
            ?: "Sony Camera"
        return PresetBackupCodec.encode(current, cameraModel = model)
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
            _updateState.update {
                it.copy(
                    isChecking = true,
                    needsInstallPermission = false,
                    signatureMismatchHint = null,
                    statusText = "Checking GitHub Releases…",
                )
            }
            AppUpdater.checkLatestRelease()
                .onSuccess { release ->
                    val current = BuildConfig.VERSION_NAME
                    if (AppUpdater.isNewerVersion(release.versionName, current)) {
                        _updateState.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = release,
                                downloadedApkPath = null,
                                statusText = "Update available: ${release.tagName}",
                            )
                        }
                    } else {
                        _updateState.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = null,
                                downloadedApkPath = null,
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
        val state = _updateState.value
        val release = state.availableRelease ?: return
        if (state.isDownloading) return

        val existingFile = state.downloadedApkPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L }
        if (existingFile != null) {
            viewModelScope.launch {
                launchVerifiedUpdateInstall(existingFile, release)
            }
            return
        }

        viewModelScope.launch {
            _updateState.update {
                it.copy(
                    isDownloading = true,
                    downloadPercent = 0,
                    needsInstallPermission = false,
                    signatureMismatchHint = null,
                    statusText = "Downloading ${release.apkName}…",
                )
            }
            AppUpdater.downloadApk(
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
            ).onSuccess { apkFile ->
                _updateState.update {
                    it.copy(
                        isDownloading = false,
                        downloadPercent = 100,
                        downloadedApkPath = apkFile.absolutePath,
                    )
                }
                launchVerifiedUpdateInstall(apkFile, release)
            }.onFailure { err ->
                _updateState.update {
                    it.copy(
                        isDownloading = false,
                        downloadPercent = null,
                        statusText = "Download failed: ${err.message}",
                    )
                }
            }
        }
    }

    fun recheckInstallPermissionAndRetry() {
        val state = _updateState.value
        val release = state.availableRelease ?: return
        val apkFile = state.downloadedApkPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L } ?: return
        if (!AppUpdater.canRequestPackageInstalls(app)) return
        viewModelScope.launch {
            launchVerifiedUpdateInstall(apkFile, release)
        }
    }

    fun savePendingUpdateToDownloads() {
        val state = _updateState.value
        val release = state.availableRelease ?: return
        val apkFile = state.downloadedApkPath?.let { File(it) }?.takeIf { it.isFile && it.length() > 0L } ?: return
        viewModelScope.launch {
            AppUpdater.saveApkToDownloads(app, apkFile, release.apkName)
                .onSuccess {
                    showStatusBanner("Saved ${release.apkName} to Downloads.")
                }
                .onFailure { err ->
                    showStatusBanner("Could not save APK: ${err.message}")
                }
        }
    }

    private suspend fun launchVerifiedUpdateInstall(apkFile: File, release: ReleaseInfo) {
        when (val compat = AppUpdater.inspectApkCompatibility(app, apkFile)) {
            is ApkInstallCompatibility.SignatureMismatch -> {
                val hint = "Signing key mismatch: this installed build uses a different certificate than ${release.tagName} " +
                    "(common when switching from an unsigned/local debug build to a signed GitHub Release). " +
                    "Export Creative Looks JSON, save this APK to Downloads, uninstall SonyCompanion once, then open the saved APK to install. " +
                    "Future releases will update in-place."
                _updateState.update {
                    it.copy(
                        needsInstallPermission = false,
                        signatureMismatchHint = hint,
                        statusText = "Signature mismatch (${compat.installedCertSha256.take(8)}… vs ${compat.updateCertSha256.take(8)}…)",
                    )
                }
                return
            }

            is ApkInstallCompatibility.VersionDowngrade -> {
                _updateState.update {
                    it.copy(
                        needsInstallPermission = false,
                        signatureMismatchHint = null,
                        statusText = "Update version (${compat.updateVersionCode}) is older than installed (${compat.installedVersionCode}).",
                    )
                }
                return
            }

            is ApkInstallCompatibility.InvalidPackage -> {
                _updateState.update {
                    it.copy(
                        needsInstallPermission = false,
                        signatureMismatchHint = null,
                        statusText = compat.reason,
                    )
                }
                return
            }

            ApkInstallCompatibility.Compatible -> Unit
        }

        if (!AppUpdater.canRequestPackageInstalls(app)) {
            _updateState.update {
                it.copy(
                    needsInstallPermission = true,
                    signatureMismatchHint = null,
                    statusText = "Allow 'Install unknown apps' for SonyCompanion, then tap Install.",
                )
            }
            return
        }

        _updateState.update {
            it.copy(
                needsInstallPermission = false,
                signatureMismatchHint = null,
                statusText = "Preparing installer for ${release.tagName}…",
            )
        }
        AppUpdater.installApkWithPackageInstaller(app, apkFile)
            .onFailure { err ->
                // Fallback to ACTION_VIEW if a device OEM restricts PackageInstaller session API
                AppUpdater.launchLegacyFileProviderInstaller(app, apkFile)
                    .onFailure { fallbackErr ->
                        _updateState.update {
                            it.copy(statusText = "Installer error: ${err.message ?: fallbackErr.message}")
                        }
                    }
            }
    }

    fun startBleScan() {
        bleScanJob?.cancel()
        _diagnostics.update {
            it.copy(isScanningBle = true, bleDevices = emptyList())
        }
        appendBleLog("Scanning for Sony BLE (0x012D)…", title = "BLE Scan")
        var loggedDeviceAddresses = emptySet<String>()
        bleScanJob = viewModelScope.launch {
            runCatching {
                bleScanner.scanSonyCameras().collect { list ->
                    _diagnostics.update { it.copy(bleDevices = list) }
                    val newOnes = list.filter { it.address !in loggedDeviceAddresses }
                    if (newOnes.isNotEmpty()) {
                        loggedDeviceAddresses = loggedDeviceAddresses + newOnes.map { it.address }
                        newOnes.forEach { dev ->
                            appendBleLog("Discovered ${dev.name} (${dev.address}, ${dev.rssi} dBm) [${dev.advFlags.summary.ifBlank { "no flags" }}]")
                        }
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) {
                    _diagnostics.update { it.copy(isScanningBle = false) }
                } else {
                    _diagnostics.update { it.copy(isScanningBle = false) }
                    appendBleLog("BLE scan error: ${err.message}")
                }
            }
        }
    }

    fun stopBleScan() {
        bleScanJob?.cancel()
        bleScanJob = null
        if (_diagnostics.value.isScanningBle) {
            _diagnostics.update { it.copy(isScanningBle = false) }
            appendBleLog("BLE scan stopped.")
        }
    }

    fun inspectUsb() {
        refreshUsbDeviceState()
        val report = usbProbe.inspectConnectedDevices()
        appendUsbLog(report.diagnosticLog, title = "Inspect USB")

        val sonyDev = usbProbe.findFirstSonyDevice() ?: return
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev)
        }
    }

    fun queryUsbPtpDeviceInfo() {
        closeMediaSessionIfOpen()
        refreshUsbDeviceState()
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            appendUsbLog("No Sony USB device attached.", title = "Query USB PTP")
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev) { queryUsbPtpDeviceInfo() }
            return
        }
        viewModelScope.launch {
            appendUsbLog("Sending PTP GetDeviceInfo (0x1001)…", title = "Query USB PTP")
            val result = usbProbe.queryPtpDeviceInfo(sonyDev)
            appendUsbLog(result.getOrElse { err -> "PTP probe error: ${err.message}" })
        }
    }

    fun probePcRemoteProperties() {
        closeMediaSessionIfOpen()
        refreshUsbDeviceState()
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            appendUsbLog("No Sony USB device attached.", title = "Probe USB 0x9209")
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            requestUsbPermission(usbManager, sonyDev) { probePcRemoteProperties() }
            return
        }
        viewModelScope.launch {
            appendUsbLog("Probing PC Remote properties (0x9201 -> 0x9209)…", title = "Probe USB 0x9209")
            val result = usbSession.probePcRemoteProperties(sonyDev)
            appendUsbLog(result.getOrElse { err -> "PC Remote probe error: ${err.message}" })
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
        refreshUsbDeviceState()
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            _transfer.update {
                it.copy(statusText = "No Sony USB device found. Connect your camera via USB-C (MTP or PC Remote mode).")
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
            ensureRemoteSessionClosed()
            _transfer.update {
                it.copy(
                    activeMethod = TransferMethod.USB,
                    isScanning = true,
                    items = emptyList(),
                    thumbnails = emptyMap(),
                    selectedHandles = emptySet(),
                    viewerHandle = null,
                    viewerPreviews = emptyMap(),
                    viewerMetadata = emptyMap(),
                    statusText = "Scanning SD card over USB-C…",
                )
            }
            val imported = runCatching { MediaStoreSaver.queryImportedFilenames(app) }.getOrDefault(emptySet())
            _transfer.update { it.copy(importedFilenames = imported) }

            runCatching {
                mediaActor.startSession(
                    openEndpoint = { usbSession.openMediaEndpoint(sonyDev) },
                    onCatalogUpdate = { partial, scanned, total ->
                        _transfer.update {
                            it.copy(
                                items = partial,
                                statusText = "USB: Scanning $scanned/$total (${partial.size} media)…",
                            )
                        }
                    },
                    onCatalogComplete = { list ->
                        _transfer.update {
                            it.copy(
                                isScanning = false,
                                items = list,
                                statusText = if (list.isEmpty()) {
                                    "0 media files found on SD card."
                                } else {
                                    formatFoundSummary("USB", list)
                                },
                            )
                        }
                    },
                    onCatalogError = { err ->
                        _transfer.update {
                            it.copy(isScanning = false, statusText = "USB scan failed: ${err.message}")
                        }
                    },
                    onThumbnailLoaded = { handle, bytes ->
                        _transfer.update {
                            it.copy(thumbnails = it.thumbnails + (handle to bytes))
                        }
                    },
                )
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
            ensureRemoteSessionClosed()
            _transfer.update {
                it.copy(
                    activeMethod = TransferMethod.WIFI,
                    isScanning = true,
                    items = emptyList(),
                    thumbnails = emptyMap(),
                    selectedHandles = emptySet(),
                    viewerHandle = null,
                    viewerPreviews = emptyMap(),
                    viewerMetadata = emptyMap(),
                    statusText = if (settings.wifiSsid.isNotBlank()) {
                        "Joining Wi-Fi '${settings.wifiSsid}'…"
                    } else {
                        "Searching for Sony camera on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                    },
                )
            }
            val imported = runCatching { MediaStoreSaver.queryImportedFilenames(app) }.getOrDefault(emptySet())
            _transfer.update { it.copy(importedFilenames = imported) }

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
            runCatching {
                mediaActor.startSession(
                    openEndpoint = { ptpIpSession.openMediaEndpoint(config) },
                    onCatalogUpdate = { partial, scanned, total ->
                        _transfer.update {
                            it.copy(
                                items = partial,
                                statusText = "Wi-Fi ($resolvedHost): Scanning $scanned/$total (${partial.size} media)…",
                            )
                        }
                    },
                    onCatalogComplete = { list ->
                        _transfer.update {
                            it.copy(
                                isScanning = false,
                                items = list,
                                statusText = if (list.isEmpty()) {
                                    "0 media files found on SD card."
                                } else {
                                    formatFoundSummary("Wi-Fi ($resolvedHost)", list)
                                },
                            )
                        }
                    },
                    onCatalogError = { err ->
                        _transfer.update {
                            it.copy(
                                isScanning = false,
                                statusText = "Wi-Fi scan failed ($resolvedHost): ${err.message}",
                            )
                        }
                    },
                    onThumbnailLoaded = { handle, bytes ->
                        _transfer.update {
                            it.copy(thumbnails = it.thumbnails + (handle to bytes))
                        }
                    },
                )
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

    fun clearSelection() {
        _transfer.update { it.copy(selectedHandles = emptySet()) }
    }

    fun toggleSortOrder() {
        _transfer.update { it.copy(sortDescending = !it.sortDescending) }
    }

    fun onVisibleMediaHandlesChanged(visibleHandles: List<Int>) {
        if (visibleHandles.isEmpty()) return
        val items = _transfer.value.items
        if (items.isEmpty()) return
        val byHandle = items.associateBy { it.objectHandle }
        val visibleItems = visibleHandles.mapNotNull { byHandle[it] }
        if (visibleItems.isNotEmpty()) {
            mediaActor.updateVisibleItems(visibleItems)
        }
    }

    fun openMediaViewer(handle: Int) {
        _transfer.update { it.copy(viewerHandle = handle, viewerError = null) }
        loadViewerDetails(handle)
    }

    fun closeMediaViewer() {
        viewerLoadJob?.cancel()
        _transfer.update { it.copy(viewerHandle = null, isViewerLoading = false, viewerError = null) }
    }

    fun loadViewerDetails(handle: Int) {
        val state = _transfer.value
        val item = state.items.firstOrNull { it.objectHandle == handle } ?: return
        if (handle in state.viewerMetadata && (item.kind != CameraMediaKind.JPEG || handle in state.viewerPreviews)) {
            _transfer.update { it.copy(viewerError = null) }
            return
        }

        viewerLoadJob?.cancel()
        viewerLoadJob = viewModelScope.launch {
            _transfer.update { it.copy(isViewerLoading = true, viewerError = null) }
            if (!ensureMediaSessionReady()) {
                _transfer.update {
                    it.copy(
                        isViewerLoading = false,
                        viewerError = "Camera session closed. Reconnect or scan SD card again.",
                    )
                }
                return@launch
            }
            val res = mediaActor.fetchViewerData(
                item = item,
                fetchFullJpeg = true,
                onQuickPreview = { quickBytes ->
                    _transfer.update { cur ->
                        cur.copy(viewerPreviews = cur.viewerPreviews + (handle to quickBytes))
                    }
                },
            )
            res.onSuccess { (previewBytes, meta) ->
                _transfer.update { cur ->
                    val updatedPreviews = if (previewBytes != null) {
                        cur.viewerPreviews + (handle to previewBytes)
                    } else {
                        cur.viewerPreviews
                    }
                    cur.copy(
                        isViewerLoading = false,
                        viewerError = if (previewBytes == null) "No preview returned by camera" else null,
                        viewerPreviews = updatedPreviews,
                        viewerMetadata = cur.viewerMetadata + (handle to meta),
                    )
                }
            }.onFailure { err ->
                _transfer.update {
                    it.copy(
                        isViewerLoading = false,
                        viewerError = err.message ?: "Failed to load preview",
                    )
                }
            }
        }
    }

    fun downloadSingleItem(item: CameraMediaItem) {
        downloadItems(listOf(item), clearSelectionAfter = false)
    }

    fun downloadSelectedMedia() {
        val state = _transfer.value
        val toDownload = state.items.filter { it.objectHandle in state.selectedHandles }
        downloadItems(toDownload, clearSelectionAfter = true)
    }

    private fun downloadItems(toDownload: List<CameraMediaItem>, clearSelectionAfter: Boolean) {
        val stateSnapshot = _transfer.value
        if (stateSnapshot.activeMethod == null || toDownload.isEmpty() || stateSnapshot.isDownloading) return

        viewModelScope.launch {
            _transfer.update { it.copy(isDownloading = true, downloadProgressText = "Starting transfer…") }

            if (!ensureMediaSessionReady()) {
                _transfer.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgressText = "Camera session closed. Reconnect or scan SD card again.",
                    )
                }
                return@launch
            }

            val (savedCount, lastError) = mediaActor.downloadObjects(
                items = toDownload,
                onItemStart = { idx, item ->
                    _transfer.update {
                        it.copy(downloadProgressText = "Importing ${idx + 1}/${toDownload.size}: ${item.filename}")
                    }
                },
                saveItem = { item, writer ->
                    MediaStoreSaver.saveWithStreamBlocking(app, item, writer).map { Unit }
                },
            )

            val refreshedImported = runCatching { MediaStoreSaver.queryImportedFilenames(app) }
                .getOrDefault(_transfer.value.importedFilenames)
            val destLabel = when {
                toDownload.all { it.kind == CameraMediaKind.VIDEO } -> "Movies/Imports"
                toDownload.any { it.kind == CameraMediaKind.VIDEO } -> "Pictures & Movies/Imports"
                else -> "Pictures/Imports"
            }

            _transfer.update {
                it.copy(
                    isDownloading = false,
                    selectedHandles = if (clearSelectionAfter) emptySet() else it.selectedHandles,
                    importedFilenames = refreshedImported,
                    downloadProgressText = if (savedCount == toDownload.size) {
                        "Saved $savedCount/${toDownload.size} to $destLabel."
                    } else {
                        "Saved $savedCount/${toDownload.size}. Error: ${lastError ?: "Unknown failure"}"
                    },
                )
            }
        }
    }

    private suspend fun ensureMediaSessionReady(): Boolean {
        if (mediaActor.hasActiveSession) return true
        val method = _transfer.value.activeMethod ?: return false
        return runCatching {
            when (method) {
                TransferMethod.USB -> {
                    refreshUsbDeviceState()
                    val sonyDev = usbProbe.findFirstSonyDevice() ?: error("No Sony USB device attached")
                    val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
                    if (!usbManager.hasPermission(sonyDev)) error("USB permission not granted")
                    mediaActor.reattachEndpoint { usbSession.openMediaEndpoint(sonyDev) }
                }
                TransferMethod.WIFI -> {
                    val cfg = resolveWifiPtpConfig(_transfer.value.settings)
                    mediaActor.reattachEndpoint { ptpIpSession.openMediaEndpoint(cfg) }
                }
            }
            true
        }.getOrElse { false }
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
                            stopAllCameraConnections()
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

    fun connectLiveViewOverWifi() {
        liveViewManuallyPausedOnTab = false
        closeMediaSessionIfOpen()
        liveViewConnectJob?.cancel()
        liveViewConnectJob = viewModelScope.launch {
            val settings = _transfer.value.settings
            _liveView.update {
                it.copy(
                    isBusy = true,
                    errorText = null,
                    statusText = if (settings.wifiSsid.isNotBlank()) {
                        "Joining Wi-Fi '${settings.wifiSsid}'…"
                    } else {
                        "Connecting to Sony camera on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                    },
                )
            }

            val config = runCatching {
                resolveWifiPtpConfig(settings) { step ->
                    _liveView.update { it.copy(statusText = step) }
                }
            }.getOrElse { err ->
                _liveView.update {
                    it.copy(
                        isBusy = false,
                        errorText = err.message ?: "Wi-Fi connection failed.",
                        statusText = err.message ?: "Wi-Fi connection failed.",
                    )
                }
                return@launch
            }

            val connectResult = remoteSession.connect { ptpIpSession.openRemoteEndpoint(config) }
            if (connectResult.isSuccess) {
                remoteSession.startLiveView()
            }
            _liveView.update { it.copy(isBusy = false) }
        }
    }

    fun connectLiveViewOverUsb() {
        liveViewManuallyPausedOnTab = false
        closeMediaSessionIfOpen()
        refreshUsbDeviceState()
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            _liveView.update {
                it.copy(
                    errorText = "No Sony USB device found. Connect your camera via USB-C in PC Remote mode.",
                    statusText = "No Sony USB device found.",
                )
            }
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            _liveView.update { it.copy(statusText = "Waiting for USB permission…", errorText = null) }
            requestUsbPermission(usbManager, sonyDev) { connectLiveViewOverUsb() }
            return
        }

        liveViewConnectJob?.cancel()
        liveViewConnectJob = viewModelScope.launch {
            _liveView.update {
                it.copy(
                    isBusy = true,
                    errorText = null,
                    statusText = "Opening USB-C PC Remote session…",
                )
            }
            val connectResult = remoteSession.connect { usbSession.openRemoteEndpoint(sonyDev) }
            if (connectResult.isSuccess) {
                remoteSession.startLiveView()
            }
            _liveView.update { it.copy(isBusy = false) }
        }
    }

    fun toggleLiveViewStream() {
        viewModelScope.launch {
            if (_liveView.value.isStreaming) {
                remoteSession.stopLiveView()
            } else {
                remoteSession.startLiveView()
            }
        }
    }

    fun disconnectLiveView() {
        liveViewManuallyPausedOnTab = true
        liveViewConnectJob?.cancel()
        viewModelScope.launch {
            remoteSession.disconnect()
            if (activeWifiNetwork != null && !mediaActor.hasActiveSession) {
                releaseWifiNetwork()
            }
        }
    }

    fun setLiveTabActive(active: Boolean) {
        isLiveTabVisible = active
        if (active) {
            maybeAutoConnectLiveView()
        } else {
            liveViewManuallyPausedOnTab = false
            liveViewConnectJob?.cancel()
            liveViewConnectJob = null
            viewModelScope.launch {
                if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                    runCatching { remoteSession.disconnect() }
                }
            }
        }
    }

    fun onAppBackgrounded() {
        liveViewConnectJob?.cancel()
        liveViewConnectJob = null
        viewModelScope.launch {
            if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                runCatching { remoteSession.disconnect() }
            }
        }
    }

    fun onAppForegrounded() {
        if (isLiveTabVisible) {
            maybeAutoConnectLiveView()
        }
    }

    private fun maybeAutoConnectLiveView() {
        if (liveViewManuallyPausedOnTab) return
        if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) return
        if (_liveView.value.isBusy) return
        val hasWifi = activeWifiNetwork != null || _connection.value.activeWifiSsid != null
        when {
            hasWifi -> connectLiveViewOverWifi()
            _connection.value.isUsbCameraConnected -> {
                val sonyDev = usbProbe.findFirstSonyDevice() ?: return
                val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
                if (usbManager.hasPermission(sonyDev)) {
                    connectLiveViewOverUsb()
                }
            }
        }
    }

    private fun stopAllCameraConnections(disconnectBle: Boolean = false) {
        liveViewConnectJob?.cancel()
        liveViewConnectJob = null
        scanMediaJob?.cancel()
        scanMediaJob = null
        closeMediaSessionIfOpen()
        releaseWifiNetwork()
        viewModelScope.launch {
            if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                runCatching { remoteSession.disconnect() }
            }
        }
        if (disconnectBle) {
            bleConnector.disconnect()
            LocationSyncService.stop(app)
        }
    }

    fun toggleLiveViewGrid() {
        _liveView.update { it.copy(showGrid = !it.showGrid) }
    }

    fun selectRemotePropPicker(propCode: Int?) {
        _liveView.update { cur ->
            val next = if (cur.activePickerPropCode == propCode) null else propCode
            cur.copy(activePickerPropCode = next)
        }
    }

    fun setRemotePropValue(propCode: Int, dataType: Int, value: Long) {
        viewModelScope.launch {
            _liveView.update { it.copy(isActionBusy = true, errorText = null) }
            val result = remoteSession.setProperty(propCode, dataType, value)
            result.onSuccess { rc ->
                if (rc != PtpConstants.RESP_OK) {
                    _liveView.update {
                        it.copy(errorText = "Camera rejected setting (0x%04X)".format(rc))
                    }
                }
            }.onFailure { err ->
                _liveView.update { it.copy(errorText = err.message ?: "Failed to update setting") }
            }
            _liveView.update { it.copy(isActionBusy = false) }
        }
    }

    fun setPhotoVideoMode(toVideo: Boolean) {
        val props = remoteSession.state.value.extProps
        val modeDesc = props[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM] ?: props[PtpConstants.DPC_SONY_EXPOSURE_MODE]
        val target = SonyRemotePropCodec.findModeSwitchTarget(modeDesc, toVideo)
        if (modeDesc != null && target != null) {
            setRemotePropValue(modeDesc.propCode, modeDesc.dataType, target)
        } else {
            _liveView.update {
                it.copy(errorText = "Photo/Video mode is locked by the camera's physical dial.")
            }
        }
    }

    fun triggerHalfPressFocus() {
        viewModelScope.launch {
            _liveView.update { it.copy(errorText = null) }
            remoteSession.triggerHalfPressFocus()
                .onSuccess { rc ->
                    if (rc != PtpConstants.RESP_OK) {
                        _liveView.update {
                            it.copy(errorText = "AF rejected (0x${rc.toString(16).uppercase()})")
                        }
                    }
                }
                .onFailure { err ->
                    _liveView.update { it.copy(errorText = err.message ?: "AF failed") }
                }
        }
    }

    fun triggerShutter() {
        viewModelScope.launch {
            _liveView.update { it.copy(isActionBusy = true, errorText = null) }
            remoteSession.triggerShutter().onFailure { err ->
                _liveView.update { it.copy(errorText = err.message ?: "Shutter trigger failed") }
            }
            _liveView.update { it.copy(isActionBusy = false) }
        }
    }

    fun toggleMovieRecording() {
        viewModelScope.launch {
            _liveView.update { it.copy(isActionBusy = true, errorText = null) }
            val result = remoteSession.toggleMovieRecording()
            result.onSuccess { rc ->
                if (rc == PtpConstants.RESP_OK && remoteSession.state.value.extProps[PtpConstants.DPC_SONY_RECORDING_STATE] == null) {
                    _liveView.update { it.copy(isRecording = !it.isRecording) }
                }
            }.onFailure { err ->
                _liveView.update { it.copy(errorText = err.message ?: "Movie record toggle failed") }
            }
            _liveView.update { it.copy(isActionBusy = false) }
        }
    }

    fun tapToFocus(normalizedX: Float, normalizedY: Float) {
        val nx = normalizedX.coerceIn(0f, 1f)
        val ny = normalizedY.coerceIn(0f, 1f)
        touchFocusClearJob?.cancel()
        _liveView.update { it.copy(touchFocusPoint = nx to ny, touchFocusLocked = false, errorText = null) }
        viewModelScope.launch {
            remoteSession.sendTouchFocus(nx, ny)
                .onSuccess { rc ->
                    if (rc != PtpConstants.RESP_OK) {
                        _liveView.update {
                            it.copy(
                                touchFocusPoint = null,
                                touchFocusLocked = null,
                                errorText = "Touch AF rejected (0x${rc.toString(16).uppercase()}) — check Focus Area / dial mode",
                            )
                        }
                    } else {
                        touchFocusClearJob?.cancel()
                        touchFocusClearJob = viewModelScope.launch {
                            kotlinx.coroutines.delay(2_500L)
                            _liveView.update { it.copy(touchFocusPoint = null, touchFocusLocked = null) }
                        }
                    }
                }
                .onFailure { err ->
                    _liveView.update {
                        it.copy(
                            touchFocusPoint = null,
                            touchFocusLocked = null,
                            errorText = err.message ?: "Touch focus failed",
                        )
                    }
                }
        }
    }

    private fun buildHudItem(
        desc: SonyExtPropDesc?,
        label: String,
        formatter: (Long) -> String,
        exposureModeRaw: Long? = null,
    ): RemotePropHudItem? {
        desc ?: return null
        val cur = desc.currentValue ?: return null
        val options = SonyRemotePropCodec.extractOptions(desc, formatter)
        val modeAllowsEdit = SonyRemotePropCodec.isPropertyEditableForExposureMode(desc.propCode, exposureModeRaw)
        return RemotePropHudItem(
            propCode = desc.propCode,
            label = label,
            displayValue = formatter(cur),
            isEditable = desc.isWritable && modeAllowsEdit && options.size > 1,
            dataType = desc.dataType,
            currentValue = cur,
            options = options,
        )
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.sonycompanion.app.USB_PERMISSION"
        private const val MAX_DIAG_LOG_CHARS = 40_000
    }
}
