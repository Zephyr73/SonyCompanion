package com.sonycompanion.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.SonyBleScanner

private data class PermissionDialogState(
    val message: String,
    val openSettings: Boolean = false,
)

@SuppressLint("MissingPermission")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraHomeScreen(
    modifier: Modifier = Modifier,
    connection: ConnectionUiState,
    bleConnection: BleConnectionState,
    transferSettings: TransferSettings,
    isScanningBle: Boolean,
    discoveredDevices: List<DiscoveredSonyBleDevice>,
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
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var qrFeedback by remember { mutableStateOf<String?>(null) }
    var permissionDialog by remember { mutableStateOf<PermissionDialogState?>(null) }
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

    fun isPermanentlyDenied(perms: Collection<String>): Boolean =
        activity != null && perms.any { perm ->
            !activity.shouldShowRequestPermissionRationale(perm)
        }

    val btEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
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
                    permissionDialog = PermissionDialogState(
                        message = "Bluetooth is turned off or unavailable on this device.",
                        openSettings = false,
                    )
                }
        }
    }

    val blePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permRefreshTick++
        if (AppPermissions.hasBleScanPermissions(context)) {
            runWithBtEnabled(onStartBleScan)
        } else {
            val missing = SonyBleScanner.requiredRuntimePermissions().filter { perm ->
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
            }
            permissionDialog = PermissionDialogState(
                message = "Nearby Devices permission is required to scan for nearby Sony cameras.",
                openSettings = isPermanentlyDenied(missing),
            )
        }
    }

    val bleConnectPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permRefreshTick++
        val action = pendingConnectAction
        pendingConnectAction = null
        if (AppPermissions.hasBleConnectPermission(context)) {
            action?.let(::runWithBtEnabled)
        } else {
            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                emptyList()
            }
            permissionDialog = PermissionDialogState(
                message = "Nearby Devices permission is required to communicate with your paired camera.",
                openSettings = isPermanentlyDenied(perms),
            )
        }
    }

    val gpsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permRefreshTick++
        if (AppPermissions.hasAnyLocationPermission(context)) {
            onToggleGpsSync(true)
        } else {
            permissionDialog = PermissionDialogState(
                message = "Location permission is required before GPS coordinates can be sent to your camera.",
                openSettings = isPermanentlyDenied(AppPermissions.LOCATION_PERMISSIONS.toList()),
            )
        }
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permRefreshTick++
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionDialog = PermissionDialogState(
                message = "Notifications permission lets SonyCompanion show live GPS sync status and a quick Disconnect button.",
                openSettings = isPermanentlyDenied(listOf(Manifest.permission.POST_NOTIFICATIONS)),
            )
        }
    }

    fun launchBleScanWithPerms() {
        val required = SonyBleScanner.requiredRuntimePermissions()
        if (AppPermissions.hasBleScanPermissions(context)) {
            runWithBtEnabled(onStartBleScan)
        } else {
            blePermLauncher.launch(required.toTypedArray())
        }
    }

    fun runWithBleConnectPerm(action: () -> Unit) {
        if (AppPermissions.hasBleConnectPermission(context)) {
            runWithBtEnabled(action)
        } else {
            pendingConnectAction = action
            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                emptyArray()
            }
            bleConnectPermLauncher.launch(perms)
        }
    }

    val isBleActive = bleConnection.connectedAddress != null

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        // Section 1: Bluetooth Camera Link
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val (badgeLabel, badgeColor) = when {
                    bleConnection.isConnected && bleConnection.isBonded -> "CONNECTED" to SonyAlphaPalette.ReadyGreen
                    bleConnection.isConnected -> "PAIRING" to SonyAlphaPalette.BusyAmber
                    isBleActive -> "LINKING" to SonyAlphaPalette.BusyAmber
                    isScanningBle -> "SCANNING" to SonyAlphaPalette.BusyAmber
                    else -> "STANDBY" to SonyAlphaPalette.TextMuted
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaSectionLabel("Bluetooth")
                    AlphaStatusBadge(text = badgeLabel, accentColor = badgeColor)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = bleConnection.connectedName
                                ?: connection.savedCameraName
                                ?: "No Camera Paired",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        Text(
                            text = when {
                                bleConnection.isConnected && bleConnection.isBonded -> "BLE active"
                                bleConnection.isConnected -> "Confirm pairing on camera…"
                                isBleActive && !bleConnection.isBonded -> "Confirm on camera"
                                isBleActive -> bleConnection.statusMessage.ifBlank { "Connecting…" }
                                isScanningBle -> "Searching nearby…"
                                connection.savedCameraAddress != null && !hasBleConnect ->
                                    "Nearby Devices permission needed"
                                connection.savedCameraAddress != null &&
                                    bleConnection.statusMessage.equals("Camera offline", ignoreCase = true) ->
                                    "Camera offline. Turn camera on and tap Connect."
                                connection.savedCameraAddress != null -> "Saved device"
                                else -> "Not paired"
                            },
                            fontSize = 12.sp,
                            color = SonyAlphaPalette.TextMuted,
                        )
                    }

                    if (isBleActive) {
                        AlphaButton(
                            text = "Disconnect",
                            onClick = onDisconnectBle,
                        )
                    } else if (connection.savedCameraAddress != null) {
                        AlphaButton(
                            text = "Connect",
                            primary = true,
                            onClick = { runWithBleConnectPerm(onReconnectSaved) },
                        )
                    } else {
                        AlphaButton(
                            text = if (isScanningBle) "Stop Scan" else "Pair Camera",
                            primary = !isScanningBle,
                            onClick = { if (isScanningBle) onStopBleScan() else launchBleScanWithPerms() },
                        )
                    }
                }

                AnimatedVisibility(visible = isScanningBle) {
                    AlphaProgressBar()
                }

                AnimatedVisibility(
                    visible = isScanningBle || (isBleActive && !bleConnection.isBonded),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Text(
                        text = "On your camera, open Menu → Network → Bluetooth → Pairing so the pairing prompt can appear.",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = SonyAlphaPalette.TextPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SonyAlphaPalette.PanelDark)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !hasNotifications &&
                    (isBleActive || connection.savedCameraAddress != null)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SonyAlphaPalette.PanelDark)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Notifications off — background GPS status hidden.",
                            fontSize = 11.sp,
                            color = SonyAlphaPalette.TextMuted,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        AlphaTextLink(
                            text = "Enable",
                            accent = true,
                            onClick = { notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        )
                    }
                }

                if (!isBleActive && connection.savedCameraAddress != null) {
                    AlphaTextLink(
                        text = if (isScanningBle) "Stop scanning" else "Scan for another camera",
                        onClick = { if (isScanningBle) onStopBleScan() else launchBleScanWithPerms() },
                        modifier = Modifier.offset(x = (-8).dp),
                    )
                }

                AnimatedVisibility(
                    visible = !isBleActive && discoveredDevices.isNotEmpty(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        discoveredDevices.forEach { dev ->
                            val alreadyBonded = runCatching {
                                dev.device.bondState == BluetoothDevice.BOND_BONDED
                            }.getOrDefault(false)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(SonyAlphaPalette.PanelDark)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(dev.name, fontSize = 14.sp, color = SonyAlphaPalette.TextPrimary)
                                    val sub = buildList {
                                        add(if (alreadyBonded) "Paired" else "${dev.rssi} dBm")
                                        if (dev.advFlags.summary.isNotBlank()) add(dev.advFlags.summary)
                                    }.joinToString(" • ")
                                    Text(
                                        sub,
                                        fontSize = 11.sp,
                                        fontFamily = JetBrainsMonoFamily,
                                        color = SonyAlphaPalette.TextMuted,
                                    )
                                }
                                AlphaButton(
                                    text = if (alreadyBonded) "Connect" else "Pair",
                                    onClick = { runWithBleConnectPerm { onPairOrConnectDevice(dev) } },
                                )
                            }
                        }
                    }
                }
            }
            AlphaDivider()
        }

        // Section 2: Location Sync
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaSectionLabel("Location Sync")
                    AlphaStatusBadge(
                        text = when {
                            !connection.gpsSyncEnabled -> "PAUSED"
                            !hasAnyLocation -> "PERM NEEDED"
                            !locationServicesOn -> "GPS OFF"
                            bleConnection.isLocationReady && !hasFineLocation -> "APPROX"
                            bleConnection.isLocationReady -> "SYNCING"
                            else -> "STANDBY"
                        },
                        accentColor = when {
                            !connection.gpsSyncEnabled -> SonyAlphaPalette.TextMuted
                            !hasAnyLocation || !locationServicesOn -> SonyAlphaPalette.BusyAmber
                            bleConnection.isLocationReady && !hasFineLocation -> SonyAlphaPalette.BusyAmber
                            bleConnection.isLocationReady -> SonyAlphaPalette.ReadyGreen
                            else -> SonyAlphaPalette.TextMuted
                        },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "Send GPS to Camera",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        Text(
                            text = when {
                                !connection.gpsSyncEnabled -> "Paused — phone GPS will not be sent"
                                !hasAnyLocation -> "Location permission required to send GPS"
                                !locationServicesOn -> "Turn on phone Location services"
                                !hasFineLocation && bleConnection.isLocationReady ->
                                    "Approximate location active — enable Precise for exact geotags"
                                bleConnection.isLocationReady && bleConnection.gpsWriteCount > 0 ->
                                    "${bleConnection.gpsWriteCount} location updates sent"
                                bleConnection.isLocationReady -> "Waiting for phone GPS fix…"
                                bleConnection.isConnected -> "Preparing location channel…"
                                else -> "Starts automatically on connect"
                            },
                            fontSize = 12.sp,
                            color = if (connection.gpsSyncEnabled && (!hasAnyLocation || !locationServicesOn)) {
                                SonyAlphaPalette.BusyAmber
                            } else {
                                SonyAlphaPalette.TextMuted
                            },
                        )
                    }
                    SonyToggleSwitch(
                        checked = connection.gpsSyncEnabled,
                        onCheckedChange = { enable ->
                            if (enable && !hasAnyLocation) {
                                gpsPermLauncher.launch(AppPermissions.LOCATION_PERMISSIONS)
                            } else {
                                onToggleGpsSync(enable)
                            }
                        },
                    )
                }
                if (connection.gpsSyncEnabled && (!hasAnyLocation || !locationServicesOn || !hasFineLocation)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!hasAnyLocation) {
                            AlphaTextLink(
                                text = "Grant Location",
                                accent = true,
                                onClick = { gpsPermLauncher.launch(AppPermissions.LOCATION_PERMISSIONS) },
                                modifier = Modifier.offset(x = (-8).dp),
                            )
                        } else if (!locationServicesOn) {
                            AlphaTextLink(
                                text = "Open Location Settings",
                                accent = true,
                                onClick = { context.startActivity(AppPermissions.buildLocationSettingsIntent()) },
                                modifier = Modifier.offset(x = (-8).dp),
                            )
                        } else if (!hasFineLocation) {
                            AlphaTextLink(
                                text = "Enable Precise Location",
                                accent = true,
                                onClick = { context.startActivity(AppPermissions.buildAppSettingsIntent(context)) },
                                modifier = Modifier.offset(x = (-8).dp),
                            )
                        }
                    }
                }
            }
            AlphaDivider()
        }

        // Section 3: Wi-Fi Direct & Remote (single centralized Wi-Fi hub)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaSectionLabel("Wi-Fi Direct & Remote")
                    AlphaStatusBadge(
                        text = if (connection.activeWifiSsid != null) "ACTIVE" else "IDLE",
                        accentColor = if (connection.activeWifiSsid != null) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = when {
                                connection.activeWifiSsid != null -> connection.activeWifiSsid
                                transferSettings.wifiSsid.isNotBlank() -> transferSettings.wifiSsid
                                transferSettings.wifiHostIp.equals("auto", ignoreCase = true) -> "Shared Wi-Fi / Auto"
                                else -> "Camera Hotspot"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        val feedback = qrFeedback ?: connection.wifiStatusText.takeIf { it.isNotBlank() }
                        Text(
                            text = feedback ?: if (connection.activeWifiSsid != null) {
                                "Active for Transfer and Creative Looks"
                            } else {
                                "Connect here for Transfer and Creative Looks"
                            },
                            fontSize = 12.sp,
                            color = if (connection.activeWifiSsid != null) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
                        )
                    }
                    AlphaIconButton(
                        icon = Icons.Default.Tune,
                        contentDescription = "Wi-Fi & Access Settings",
                        onClick = onOpenWifiSettings,
                        tint = SonyAlphaPalette.TextMuted,
                    )
                }

                AnimatedVisibility(visible = connection.isWakingWifi) {
                    AlphaProgressBar()
                }

                val canBleWake = connection.savedCameraAddress != null || (bleConnection.isConnected && bleConnection.isBonded)
                val isSharedAuto = transferSettings.wifiHostIp.equals("auto", ignoreCase = true) &&
                    transferSettings.wifiSsid.isBlank()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (connection.activeWifiSsid != null) {
                        AlphaButton(
                            text = "Disconnect Wi-Fi",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onDisconnectWifi,
                        )
                    } else {
                        if (canBleWake) {
                            AlphaButton(
                                text = if (connection.isWakingWifi) "Waking Camera Wi-Fi…" else "Wake via Bluetooth",
                                primary = true,
                                enabled = !connection.isWakingWifi,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    qrFeedback = null
                                    runWithBleConnectPerm(onWakeWifiViaBle)
                                },
                            )
                        }

                        val launchQrScan = {
                            val options = GmsBarcodeScannerOptions.Builder()
                                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                                .enableAutoZoom()
                                .build()
                            GmsBarcodeScanning.getClient(context, options)
                                .startScan()
                                .addOnSuccessListener { barcode ->
                                    val parsed = SonyQrParser.parse(barcode.rawValue)
                                    if (parsed != null) {
                                        qrFeedback = "Connecting to ${parsed.ssid}…"
                                        onConnectWifiQr(parsed)
                                    } else {
                                        qrFeedback = "Unsupported QR code. Open Wi-Fi Direct Info on camera."
                                    }
                                }
                                .addOnFailureListener { e ->
                                    qrFeedback = "QR scan failed: ${e.message}"
                                }
                        }

                        val showConnectBtn = isSharedAuto || transferSettings.wifiSsid.isNotBlank() || !canBleWake
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AlphaButton(
                                text = "Scan QR",
                                icon = Icons.Default.QrCodeScanner,
                                enabled = !connection.isWakingWifi,
                                modifier = Modifier.weight(1f),
                                onClick = { launchQrScan() },
                            )
                            if (showConnectBtn) {
                                AlphaButton(
                                    text = if (isSharedAuto) "Shared Wi-Fi" else "Connect Wi-Fi",
                                    primary = !canBleWake,
                                    enabled = !connection.isWakingWifi,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        qrFeedback = null
                                        onConnectConfiguredWifi()
                                    },
                                )
                            }
                        }
                    }
                }
            }
            AlphaDivider()
        }
    }

    permissionDialog?.let { dialog ->
        AlphaModal(
            title = "Permission Required",
            onDismiss = { permissionDialog = null },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dialog.openSettings) {
                        AlphaTextLink(
                            text = "Cancel",
                            onClick = { permissionDialog = null },
                        )
                        AlphaButton(
                            text = "Open Settings",
                            primary = true,
                            onClick = {
                                permissionDialog = null
                                context.startActivity(AppPermissions.buildAppSettingsIntent(context))
                            },
                        )
                    } else {
                        AlphaButton(
                            text = "OK",
                            primary = true,
                            onClick = { permissionDialog = null },
                        )
                    }
                }
            },
        ) {
            Text(
                text = dialog.message,
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
