package com.sonycompanion.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sonycompanion.app.camera.BluetoothLinkSection
import com.sonycompanion.app.camera.LocationSyncSection
import com.sonycompanion.app.camera.UsbLinkSection
import com.sonycompanion.app.camera.WifiDirectSection
import com.sonycompanion.app.ui.rememberPermissionFlow
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.SonyBleScanner
import kotlinx.collections.immutable.ImmutableList

@SuppressLint("MissingPermission")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraHomeScreen(
    modifier: Modifier = Modifier,
    connection: ConnectionUiState,
    bleConnection: BleConnectionState,
    transferSettings: TransferSettings,
    isScanningBle: Boolean,
    discoveredDevices: ImmutableList<DiscoveredSonyBleDevice>,
    onStartBleScan: () -> Unit,
    onStopBleScan: () -> Unit,
    onReconnectSaved: () -> Unit,
    onPairOrConnectDevice: (DiscoveredSonyBleDevice) -> Unit,
    onDisconnectBle: () -> Unit,
    onToggleGpsSync: (Boolean) -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onConnectConfiguredWifi: () -> Unit,
    onDisconnectWifi: () -> Unit,
    onConnectWifiQr: (ParsedWifiQr) -> Unit,
    onOpenWifiSettings: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var qrFeedback by rememberSaveable { mutableStateOf<String?>(null) }
    var showBtUnavailableDialog by rememberSaveable { mutableStateOf(false) }
    var pendingConnectAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingBtEnableAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var permRefreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permRefreshTick++
        }
        val locationModeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == LocationManager.MODE_CHANGED_ACTION) {
                    permRefreshTick++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        ContextCompat.registerReceiver(
            context,
            locationModeReceiver,
            IntentFilter(LocationManager.MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { context.unregisterReceiver(locationModeReceiver) }
        }
    }

    val hasBleConnect = remember(context, permRefreshTick) { AppPermissions.hasBleConnectPermission(context) }
    val hasFineLocation = remember(context, permRefreshTick) { AppPermissions.hasFineLocationPermission(context) }
    val hasAnyLocation = remember(context, permRefreshTick) { AppPermissions.hasAnyLocationPermission(context) }
    val hasNotifications = remember(context, permRefreshTick) { AppPermissions.hasNotificationPermission(context) }
    val locationServicesOn = remember(context, permRefreshTick) { AppPermissions.isLocationServicesEnabled(context) }

    val btEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val action = pendingBtEnableAction
        pendingBtEnableAction = null
        if (AppPermissions.isBluetoothEnabled(context)) {
            action?.invoke()
        }
    }

    fun runWithBtEnabled(action: () -> Unit) {
        if (AppPermissions.isBluetoothEnabled(context)) {
            action()
        } else {
            pendingBtEnableAction = action
            runCatching { btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                .onFailure {
                    pendingBtEnableAction = null
                    showBtUnavailableDialog = true
                }
        }
    }

    val bleScanPermFlow = rememberPermissionFlow(
        permissions = remember { SonyBleScanner.requiredRuntimePermissions() },
        title = "Nearby Devices Permission",
        rationaleMessage = "Nearby Devices permission is required to scan for nearby Sony cameras.",
        onGranted = {
            permRefreshTick++
            runWithBtEnabled(onStartBleScan)
        },
        onDeniedFeedback = { permRefreshTick++ },
    )

    val bleConnectPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyList()
        }
    }
    val bleConnectPermFlow = rememberPermissionFlow(
        permissions = bleConnectPermissions,
        title = "Nearby Devices Permission",
        rationaleMessage = "Nearby Devices permission is required to communicate with your paired camera.",
        onGranted = {
            permRefreshTick++
            val action = pendingConnectAction
            pendingConnectAction = null
            action?.let(::runWithBtEnabled)
        },
        onDeniedFeedback = {
            permRefreshTick++
            pendingConnectAction = null
        },
    )

    val gpsPermFlow = rememberPermissionFlow(
        permissions = remember { AppPermissions.LOCATION_PERMISSIONS.toList() },
        title = "Location Permission Required",
        rationaleMessage = "Location permission is required before GPS coordinates can be sent to your camera.",
        requireAll = false,
        onGranted = {
            permRefreshTick++
            onToggleGpsSync(true)
        },
        onDeniedFeedback = { permRefreshTick++ },
    )

    val notificationPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }
    }
    val notificationPermFlow = rememberPermissionFlow(
        permissions = notificationPermissions,
        title = "Notification Permission",
        rationaleMessage = "Notifications permission lets SonyCompanion show live GPS sync status and a quick Disconnect button.",
        onGranted = { permRefreshTick++ },
        onDeniedFeedback = { permRefreshTick++ },
    )

    fun launchBleScanWithPerms() {
        if (AppPermissions.hasBleScanPermissions(context)) {
            runWithBtEnabled(onStartBleScan)
        } else {
            bleScanPermFlow.launch()
        }
    }

    fun runWithBleConnectPerm(action: () -> Unit) {
        if (AppPermissions.hasBleConnectPermission(context)) {
            runWithBtEnabled(action)
        } else {
            pendingConnectAction = action
            bleConnectPermFlow.launch()
        }
    }

    val isBleActive = bleConnection.connectedAddress != null

    LaunchedEffect(
        isBleActive,
        bleConnection.isBonded,
        connection.gpsSyncEnabled,
        hasAnyLocation,
        hasFineLocation,
        locationServicesOn,
    ) {
        if (isBleActive && bleConnection.isBonded && connection.gpsSyncEnabled && hasAnyLocation) {
            LocationSyncService.setGpsEnabled(context, true)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        // Section 1: Bluetooth Camera Link
        item(key = "bluetooth_section", contentType = "connection_section") {
            BluetoothLinkSection(
                connection = connection,
                bleConnection = bleConnection,
                isBleActive = isBleActive,
                isScanningBle = isScanningBle,
                hasBleConnect = hasBleConnect,
                hasNotifications = hasNotifications,
                discoveredDevices = discoveredDevices,
                onDisconnectBle = onDisconnectBle,
                onReconnectSaved = onReconnectSaved,
                onStopBleScan = onStopBleScan,
                onPairOrConnectDevice = onPairOrConnectDevice,
                onLaunchBleScan = ::launchBleScanWithPerms,
                onRunWithBleConnect = ::runWithBleConnectPerm,
                onRequestNotifications = { notificationPermFlow.launch() },
            )
            AlphaDivider()
        }

        // Section 2: Location Sync
        item(key = "location_section", contentType = "connection_section") {
            LocationSyncSection(
                context = context,
                connection = connection,
                bleConnection = bleConnection,
                hasAnyLocation = hasAnyLocation,
                hasFineLocation = hasFineLocation,
                locationServicesOn = locationServicesOn,
                onToggleGpsSync = onToggleGpsSync,
                onRequestGpsPermission = { gpsPermFlow.launch() },
            )
            AlphaDivider()
        }

        // Section 3: USB-C Remote (shown only when a Sony USB camera is attached)
        if (connection.isUsbCameraConnected) {
            item(key = "usb_section", contentType = "connection_section") {
                UsbLinkSection(usbCameraName = connection.usbCameraName)
                AlphaDivider()
            }
        }

        // Section 4: Wi-Fi Direct & Remote (single centralized Wi-Fi hub)
        item(key = "wifi_section", contentType = "connection_section") {
            WifiDirectSection(
                connection = connection,
                bleConnection = bleConnection,
                transferSettings = transferSettings,
                qrFeedback = qrFeedback,
                onQrFeedbackChange = { qrFeedback = it },
                onRunWithBleConnect = ::runWithBleConnectPerm,
                onWakeWifiViaBle = onWakeWifiViaBle,
                onConnectConfiguredWifi = onConnectConfiguredWifi,
                onDisconnectWifi = onDisconnectWifi,
                onConnectWifiQr = onConnectWifiQr,
                onOpenWifiSettings = onOpenWifiSettings,
            )
            AlphaDivider()
        }
    }

    if (showBtUnavailableDialog) {
        AlphaModal(
            title = "Bluetooth Unavailable",
            onDismiss = { showBtUnavailableDialog = false },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaButton(
                        text = "OK",
                        primary = true,
                        onClick = { showBtUnavailableDialog = false },
                    )
                }
            },
        ) {
            Text(
                text = "Bluetooth is turned off or unavailable on this device.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
