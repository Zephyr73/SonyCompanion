package com.sonycompanion.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.runtime.getValue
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
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.SonyBleScanner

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
    var qrFeedback by remember { mutableStateOf<String?>(null) }
    var permissionWarningMessage by remember { mutableStateOf<String?>(null) }
    var pendingConnectAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun hasBleScanPermissions(): Boolean =
        SonyBleScanner.requiredRuntimePermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }

    fun hasBleConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    val blePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val scanGranted = SonyBleScanner.requiredRuntimePermissions().all { perm ->
            results[perm] == true ||
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (scanGranted) {
            onStartBleScan()
        } else {
            permissionWarningMessage = "Bluetooth permission is required to scan for nearby Sony cameras."
        }
    }

    val bleConnectPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val connectPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            results[Manifest.permission.BLUETOOTH_CONNECT] == true || hasBleConnectPermission()
        } else {
            true
        }
        val action = pendingConnectAction
        pendingConnectAction = null
        if (connectPerm) {
            action?.invoke()
        } else {
            permissionWarningMessage = "Bluetooth Connect permission is required to communicate with your paired camera."
        }
    }

    val gpsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleGpsSync(true)
        } else {
            permissionWarningMessage = "Fine Location permission is required before GPS coordinates can be sent to your camera."
        }
    }

    fun launchBleScanWithPerms() {
        val perms = buildList {
            addAll(SonyBleScanner.requiredRuntimePermissions())
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.distinct()
        if (hasBleScanPermissions()) {
            onStartBleScan()
        } else {
            blePermLauncher.launch(perms.toTypedArray())
        }
    }

    fun runWithBleConnectPerm(action: () -> Unit) {
        if (hasBleConnectPermission()) {
            action()
        } else {
            pendingConnectAction = action
            val perms = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(Manifest.permission.BLUETOOTH_CONNECT)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            bleConnectPermLauncher.launch(perms.toTypedArray())
        }
    }

    fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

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
                                    onClick = { onPairOrConnectDevice(dev) },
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
                            bleConnection.isLocationReady -> "SYNCING"
                            else -> "STANDBY"
                        },
                        accentColor = if (connection.gpsSyncEnabled && bleConnection.isLocationReady) {
                            SonyAlphaPalette.ReadyGreen
                        } else {
                            SonyAlphaPalette.TextMuted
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
                                bleConnection.isLocationReady && bleConnection.gpsWriteCount > 0 ->
                                    "${bleConnection.gpsWriteCount} location updates sent"
                                bleConnection.isLocationReady -> "Waiting for phone GPS fix…"
                                bleConnection.isConnected -> "Preparing location channel…"
                                else -> "Starts automatically on connect"
                            },
                            fontSize = 12.sp,
                            color = SonyAlphaPalette.TextMuted,
                        )
                    }
                    SonyToggleSwitch(
                        checked = connection.gpsSyncEnabled,
                        onCheckedChange = { enable ->
                            if (enable && !hasFineLocationPermission()) {
                                gpsPermLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            } else {
                                onToggleGpsSync(enable)
                            }
                        },
                    )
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

    permissionWarningMessage?.let { msg ->
        AlphaModal(
            title = "Permission Required",
            onDismiss = { permissionWarningMessage = null },
            footer = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AlphaButton(
                        text = "OK",
                        primary = true,
                        onClick = { permissionWarningMessage = null },
                    )
                }
            },
        ) {
            Text(
                text = msg,
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
