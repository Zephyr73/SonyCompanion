package com.sonycompanion.app.camera

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaProgressBar
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaStatusIndicator
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.AppPermissions
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.ParsedWifiQr
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyTelemetryStyle
import com.sonycompanion.app.SonyToggleSwitch
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.qr.rememberWifiQrScanner
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.collections.immutable.ImmutableList

@SuppressLint("MissingPermission")
@Composable
internal fun BluetoothLinkSection(
    connection: ConnectionUiState,
    bleConnection: BleConnectionState,
    isBleActive: Boolean,
    isScanningBle: Boolean,
    hasBleConnect: Boolean,
    hasNotifications: Boolean,
    discoveredDevices: ImmutableList<DiscoveredSonyBleDevice>,
    onDisconnectBle: () -> Unit,
    onReconnectSaved: () -> Unit,
    onStopBleScan: () -> Unit,
    onPairOrConnectDevice: (DiscoveredSonyBleDevice) -> Unit,
    onLaunchBleScan: () -> Unit,
    onRunWithBleConnect: (() -> Unit) -> Unit,
    onRequestNotifications: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val (statusLabel, statusColor) = when {
            bleConnection.isConnected && bleConnection.isBonded -> "Connected" to SonyAlphaPalette.ReadyGreen
            bleConnection.isConnected -> "Pairing" to SonyAlphaPalette.BusyAmber
            isBleActive -> "Linking" to SonyAlphaPalette.BusyAmber
            isScanningBle -> "Scanning" to SonyAlphaPalette.BusyAmber
            else -> "Standby" to SonyAlphaPalette.TextMuted
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSectionLabel("Camera")
            AlphaStatusIndicator(text = statusLabel, accentColor = statusColor)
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
                    fontSize = 20.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = SonyAlphaPalette.TextPrimary,
                )
                val bleSubline = when {
                    bleConnection.isConnected && bleConnection.isBonded -> "Bluetooth link active"
                    bleConnection.isConnected -> "Confirm pairing on camera…"
                    isBleActive && !bleConnection.isBonded -> "Confirm on camera"
                    isBleActive -> bleConnection.statusMessage.ifBlank { "Connecting…" }
                    isScanningBle -> "Searching nearby…"
                    connection.savedCameraAddress != null && !hasBleConnect ->
                        "Nearby Devices permission needed"
                    connection.savedCameraAddress != null &&
                        bleConnection.statusMessage.equals("Camera offline", ignoreCase = true) ->
                        "Camera offline — turn on and tap Connect"
                    connection.savedCameraAddress != null -> "Saved camera"
                    else -> null
                }
                if (bleSubline != null) {
                    Text(
                        text = bleSubline,
                        fontSize = 12.sp,
                        fontFamily = InterFontFamily,
                        color = SonyAlphaPalette.TextMuted,
                    )
                }
            }

            if (isBleActive) {
                AlphaButton(
                    text = if (bleConnection.isConnected) "Disconnect" else "Cancel",
                    onClick = onDisconnectBle,
                )
            } else if (connection.savedCameraAddress != null) {
                AlphaButton(
                    text = "Connect",
                    primary = true,
                    onClick = { onRunWithBleConnect(onReconnectSaved) },
                )
            } else {
                AlphaButton(
                    text = if (isScanningBle) "Stop Scan" else "Pair Camera",
                    primary = !isScanningBle,
                    onClick = { if (isScanningBle) onStopBleScan() else onLaunchBleScan() },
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
                    onClick = onRequestNotifications,
                )
            }
        }

        if (!isBleActive && connection.savedCameraAddress != null) {
            AlphaTextLink(
                text = if (isScanningBle) "Stop scanning" else "Pair another camera",
                horizontalPadding = 0.dp,
                onClick = { if (isScanningBle) onStopBleScan() else onLaunchBleScan() },
            )
        }

        AnimatedVisibility(
            visible = !isBleActive && discoveredDevices.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            DiscoveredBleDevicesList(
                discoveredDevices = discoveredDevices,
                onPairOrConnectDevice = { dev ->
                    onRunWithBleConnect { onPairOrConnectDevice(dev) }
                },
            )
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun DiscoveredBleDevicesList(
    discoveredDevices: ImmutableList<DiscoveredSonyBleDevice>,
    onPairOrConnectDevice: (DiscoveredSonyBleDevice) -> Unit,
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
                        style = SonyTelemetryStyle,
                        fontSize = 11.sp,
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

@Composable
internal fun LocationSyncSection(
    context: Context,
    connection: ConnectionUiState,
    bleConnection: BleConnectionState,
    hasAnyLocation: Boolean,
    hasFineLocation: Boolean,
    locationServicesOn: Boolean,
    onToggleGpsSync: (Boolean) -> Unit,
    onRequestGpsPermission: () -> Unit,
) {
    val gpsStatus = when {
        !connection.gpsSyncEnabled -> null
        !hasAnyLocation -> "Permission needed" to SonyAlphaPalette.BusyAmber
        !locationServicesOn -> "GPS off" to SonyAlphaPalette.BusyAmber
        bleConnection.isLocationReady && !hasFineLocation -> "Approx" to SonyAlphaPalette.BusyAmber
        bleConnection.isLocationReady -> "Syncing" to SonyAlphaPalette.ReadyGreen
        else -> null
    }
    val gpsSubline = when {
        !connection.gpsSyncEnabled -> null
        !hasAnyLocation -> "Location permission required"
        !locationServicesOn -> "Turn on phone Location services"
        !hasFineLocation && bleConnection.isLocationReady ->
            "Approximate only — enable Precise for exact geotags"
        bleConnection.isLocationReady && bleConnection.gpsWriteCount > 0 ->
            "${bleConnection.gpsWriteCount} ${if (bleConnection.gpsWriteCount == 1) "update" else "updates"} sent"
        bleConnection.isLocationReady -> "Waiting for GPS fix…"
        bleConnection.isConnected -> "Preparing location channel…"
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSectionLabel("GPS Geotagging")
            if (gpsStatus != null) {
                AlphaStatusIndicator(text = gpsStatus.first, accentColor = gpsStatus.second)
            }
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
                    text = "Send GPS to camera",
                    fontSize = 15.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    color = SonyAlphaPalette.TextPrimary,
                )
                if (gpsSubline != null) {
                    Text(
                        text = gpsSubline,
                        fontSize = 12.sp,
                        fontFamily = InterFontFamily,
                        color = if (!hasAnyLocation || !locationServicesOn) {
                            SonyAlphaPalette.BusyAmber
                        } else {
                            SonyAlphaPalette.TextMuted
                        },
                    )
                }
            }
            SonyToggleSwitch(
                checked = connection.gpsSyncEnabled && hasAnyLocation,
                onCheckedChange = { enable ->
                    if (enable && !hasAnyLocation) {
                        onRequestGpsPermission()
                    } else {
                        onToggleGpsSync(enable)
                    }
                },
            )
        }
        if (connection.gpsSyncEnabled && (!hasAnyLocation || !locationServicesOn || !hasFineLocation)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!hasAnyLocation) {
                    AlphaTextLink(
                        text = "Grant Location",
                        accent = true,
                        horizontalPadding = 0.dp,
                        onClick = onRequestGpsPermission,
                    )
                } else if (!locationServicesOn) {
                    AlphaTextLink(
                        text = "Open Location Settings",
                        accent = true,
                        horizontalPadding = 0.dp,
                        onClick = { context.startActivity(AppPermissions.buildLocationSettingsIntent()) },
                    )
                } else if (!hasFineLocation) {
                    AlphaTextLink(
                        text = "Enable Precise Location",
                        accent = true,
                        horizontalPadding = 0.dp,
                        onClick = { context.startActivity(AppPermissions.buildAppSettingsIntent(context)) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun UsbLinkSection(
    usbCameraName: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSectionLabel("USB-C Remote")
            AlphaStatusIndicator(text = "Connected", accentColor = SonyAlphaPalette.ReadyGreen)
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = usbCameraName ?: "Sony Camera",
                fontSize = 15.sp,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                color = SonyAlphaPalette.TextPrimary,
            )
            Text(
                text = "Ready for Live View, Transfer & Looks",
                fontSize = 12.sp,
                fontFamily = InterFontFamily,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@Composable
internal fun WifiDirectSection(
    connection: ConnectionUiState,
    bleConnection: BleConnectionState,
    transferSettings: TransferSettings,
    qrFeedback: String?,
    onQrFeedbackChange: (String?) -> Unit,
    onRunWithBleConnect: (() -> Unit) -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onConnectConfiguredWifi: () -> Unit,
    onDisconnectWifi: () -> Unit,
    onConnectWifiQr: (ParsedWifiQr) -> Unit,
    onOpenWifiSettings: () -> Unit,
) {
    val isWifiActive = connection.activeWifiSsid != null
    val canBleWake = connection.savedCameraAddress != null || (bleConnection.isConnected && bleConnection.isBonded)
    val trimmedHostIp = transferSettings.wifiHostIp.trim()
    val isSharedAuto = trimmedHostIp.equals("auto", ignoreCase = true) &&
        transferSettings.wifiSsid.isBlank()
    val isSharedStaticIp = transferSettings.wifiSsid.isBlank() &&
        trimmedHostIp.isNotEmpty() &&
        !trimmedHostIp.equals("auto", ignoreCase = true) &&
        !trimmedHostIp.equals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, ignoreCase = true)
    val wifiTitle = when {
        connection.activeWifiSsid != null -> connection.activeWifiSsid
        transferSettings.wifiSsid.isNotBlank() -> transferSettings.wifiSsid
        isSharedAuto -> "Shared Wi-Fi"
        isSharedStaticIp -> "Shared Wi-Fi ($trimmedHostIp)"
        else -> "Camera Hotspot"
    }
    val wifiFeedback = qrFeedback ?: connection.wifiStatusText.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSectionLabel("Wi-Fi Remote")
            AlphaStatusIndicator(
                text = if (isWifiActive) "Active" else "Idle",
                accentColor = if (isWifiActive) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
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
                    text = wifiTitle,
                    fontSize = 15.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    color = SonyAlphaPalette.TextPrimary,
                )
                val wifiSubline = wifiFeedback ?: if (isWifiActive) "Ready for Live View & Transfer" else null
                if (wifiSubline != null) {
                    Text(
                        text = wifiSubline,
                        fontSize = 12.sp,
                        fontFamily = InterFontFamily,
                        color = if (isWifiActive) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
                    )
                }
                val transportLabel = connection.activeWifiTransportLabel
                if (isWifiActive && !transportLabel.isNullOrBlank()) {
                    Text(
                        text = transportLabel,
                        style = SonyTelemetryStyle,
                        fontSize = 11.sp,
                        color = if (transportLabel.contains("SSH", ignoreCase = true)) {
                            SonyAlphaPalette.ReadyGreen
                        } else {
                            SonyAlphaPalette.TextMuted
                        },
                    )
                }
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

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isWifiActive) {
                AlphaButton(
                    text = "Disconnect Wi-Fi",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDisconnectWifi,
                )
            } else {
                if (canBleWake) {
                    val isBleReady = bleConnection.isConnected && bleConnection.isBonded
                    AlphaButton(
                        text = if (connection.isWakingWifi) "Waking Camera Wi-Fi…" else "Wake via Bluetooth",
                        primary = isBleReady,
                        enabled = !connection.isWakingWifi,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onQrFeedbackChange(null)
                            onRunWithBleConnect(onWakeWifiViaBle)
                        },
                    )
                }

                val qrScanner = rememberWifiQrScanner(
                    onQrParsed = { parsed ->
                        onQrFeedbackChange("Connecting to ${parsed.ssid}…")
                        onConnectWifiQr(parsed)
                    },
                    onFeedback = onQrFeedbackChange,
                )

                val showConnectBtn = isSharedAuto ||
                    isSharedStaticIp ||
                    transferSettings.wifiSsid.isNotBlank() ||
                    !canBleWake
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AlphaButton(
                        text = "Scan QR",
                        icon = Icons.Default.QrCodeScanner,
                        enabled = !connection.isWakingWifi,
                        modifier = Modifier.weight(1f),
                        onClick = { qrScanner.launchScan() },
                    )
                    if (showConnectBtn) {
                        AlphaButton(
                            text = if (isSharedAuto) "Shared Wi-Fi" else "Connect Wi-Fi",
                            primary = !canBleWake,
                            enabled = !connection.isWakingWifi,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                onQrFeedbackChange(null)
                                onConnectConfiguredWifi()
                            },
                        )
                    }
                }
            }
        }
    }
}
