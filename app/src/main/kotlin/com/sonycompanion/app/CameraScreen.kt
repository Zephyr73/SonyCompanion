package com.sonycompanion.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
    onDisconnectWifi: () -> Unit,
    onConnectWifiQr: (ParsedWifiQr) -> Unit,
    onOpenWifiSettings: () -> Unit,
    onOpenGuide: () -> Unit,
) {
    val context = LocalContext.current
    var qrFeedback by remember { mutableStateOf<String?>(null) }

    val blePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) onStartBleScan()
    }

    fun launchBleScanWithPerms() {
        val perms = buildList {
            addAll(SonyBleScanner.requiredRuntimePermissions())
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.distinct()
        blePermLauncher.launch(perms.toTypedArray())
    }

    val isBleActive = bleConnection.connectedAddress != null
    val btDotColor = when {
        bleConnection.isConnected && bleConnection.isBonded -> SonyAlphaPalette.ReadyGreen
        isBleActive || isScanningBle -> SonyAlphaPalette.BusyAmber
        else -> SonyAlphaPalette.TextMuted
    }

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
                AlphaSectionLabel("Bluetooth")

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = bleConnection.connectedName
                                ?: connection.savedCameraName
                                ?: "No Camera Paired",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(btDotColor),
                            )
                            Text(
                                text = when {
                                    bleConnection.isConnected && bleConnection.isBonded -> "Connected"
                                    bleConnection.isConnected -> "Confirm pairing on camera…"
                                    isBleActive && !bleConnection.isBonded -> "Pairing… confirm on camera"
                                    isBleActive -> "Connecting…"
                                    isScanningBle -> "Scanning nearby…"
                                    connection.savedCameraAddress != null -> "Saved device"
                                    else -> "Not paired"
                                },
                                fontSize = 12.sp,
                                color = SonyAlphaPalette.TextMuted,
                            )
                        }
                    }

                    if (isBleActive) {
                        AlphaButton(text = "Disconnect", onClick = onDisconnectBle)
                    } else if (connection.savedCameraAddress != null) {
                        AlphaButton(text = "Connect", primary = true, onClick = onReconnectSaved)
                    } else {
                        AlphaButton(
                            text = if (isScanningBle) "Stop Scan" else "Pair Camera",
                            primary = !isScanningBle,
                            onClick = { if (isScanningBle) onStopBleScan() else launchBleScanWithPerms() },
                        )
                    }
                }

                if (isScanningBle) {
                    AlphaProgressBar()
                }

                if (isScanningBle || (isBleActive && !bleConnection.isBonded)) {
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
                        modifier = Modifier.padding(top = 0.dp),
                    )
                }

                if (!isBleActive && discoveredDevices.isNotEmpty()) {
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
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(dev.name, fontSize = 14.sp, color = SonyAlphaPalette.TextPrimary)
                                    val sub = buildList {
                                        add(if (alreadyBonded) "Paired" else "${dev.rssi} dBm")
                                        if (dev.advFlags.summary.isNotBlank()) add(dev.advFlags.summary)
                                    }.joinToString(" • ")
                                    Text(sub, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = SonyAlphaPalette.TextMuted)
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AlphaSectionLabel("Location")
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
                                "Syncing live (${bleConnection.gpsWriteCount} updates)"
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
                    onCheckedChange = onToggleGpsSync,
                )
            }
            AlphaDivider()
        }

        // Section 3: Wi-Fi Direct & Remote
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AlphaSectionLabel("Wi-Fi Direct & Remote")

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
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
                                "Active for Looks and Transfer"
                            } else {
                                "Needed for Transfer and Creative Looks"
                            },
                            fontSize = 12.sp,
                            color = if (connection.activeWifiSsid != null) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(
                                if (connection.activeWifiSsid != null) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
                            ),
                    )
                }

                if (connection.isWakingWifi) {
                    AlphaProgressBar()
                }

                val canBleWake = connection.savedCameraAddress != null || (bleConnection.isConnected && bleConnection.isBonded)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (connection.activeWifiSsid != null) {
                        AlphaButton(text = "Disconnect Wi-Fi", onClick = onDisconnectWifi)
                    } else if (canBleWake) {
                        AlphaButton(
                            text = if (connection.isWakingWifi) "Waking Wi-Fi…" else "Wake via Bluetooth",
                            primary = true,
                            enabled = !connection.isWakingWifi,
                            onClick = {
                                qrFeedback = null
                                onWakeWifiViaBle()
                            },
                        )
                    }

                    AlphaButton(
                        text = "Scan QR",
                        onClick = {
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
                                        qrFeedback = "Unsupported QR code. Open Wi-Fi Direct QR on camera."
                                    }
                                }
                                .addOnFailureListener { e ->
                                    qrFeedback = "QR scan failed: ${e.message}"
                                }
                        },
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AlphaTextLink(text = "Wi-Fi Settings", onClick = onOpenWifiSettings)
                    AlphaTextLink(text = "Battery & Setup Guide", onClick = onOpenGuide)
                }
            }
            AlphaDivider()
        }
    }
}
