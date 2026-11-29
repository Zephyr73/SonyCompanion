package com.sonycompanion.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.ble.BleConnectionState
import kotlinx.coroutines.launch

@Composable
fun SettingsAndDiagnosticsScreen(
    modifier: Modifier = Modifier,
    presetCount: Int,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    bleConnection: BleConnectionState,
    updateState: AppUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onForgetCamera: () -> Unit,
    onOpenGuide: () -> Unit,
    onExportPresetsJson: suspend () -> String,
    onImportPresetsJson: (String) -> Unit,
    onInspectUsb: () -> Unit,
    onQueryUsbPtp: () -> Unit,
    onProbePcRemote: () -> Unit,
    onProbeWifiProps: () -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onBuildDiagnosticsReport: () -> String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var inAdvancedDiagnostics by remember { mutableStateOf(false) }

    val exportPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val payload = onExportPresetsJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    val importPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (raw != null) onImportPresetsJson(raw)
        }
    }

    if (inAdvancedDiagnostics) {
        AdvancedDiagnosticsView(
            modifier = modifier,
            bleConnection = bleConnection,
            diagnostics = diagnostics,
            onBack = { inAdvancedDiagnostics = false },
            onInspectUsb = onInspectUsb,
            onQueryUsbPtp = onQueryUsbPtp,
            onProbePcRemote = onProbePcRemote,
            onProbeWifiProps = onProbeWifiProps,
            onWakeWifiViaBle = onWakeWifiViaBle,
            onBuildDiagnosticsReport = onBuildDiagnosticsReport,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        // Section 1: Camera & Connection
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AlphaSectionLabel("Camera & Connection")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Auto-connect saved camera", fontSize = 15.sp, color = SonyAlphaPalette.TextPrimary)
                    Text(
                        "Reconnects over Bluetooth automatically on launch",
                        fontSize = 12.sp,
                        color = SonyAlphaPalette.TextMuted,
                    )
                }
                SonyToggleSwitch(
                    checked = connection.autoConnectEnabled,
                    onCheckedChange = onToggleAutoConnect,
                )
            }

            if (connection.savedCameraName != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Saved camera", fontSize = 15.sp, color = SonyAlphaPalette.TextPrimary)
                        Text(connection.savedCameraName, fontSize = 12.sp, color = SonyAlphaPalette.TextMuted)
                    }
                    AlphaTextLink(text = "Forget", onClick = onForgetCamera)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenGuide),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Setup & Battery Guide", fontSize = 15.sp, color = SonyAlphaPalette.TextPrimary)
                    Text("Access Authen., PC Remote & power tips", fontSize = 12.sp, color = SonyAlphaPalette.TextMuted)
                }
                AlphaTextLink(text = "Open", onClick = onOpenGuide)
            }
        }
        AlphaDivider()

        // Section 2: Creative Looks Backup
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaSectionLabel("Creative Looks Backup")
            Text(
                text = "$presetCount preset(s) saved locally on this device.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlphaButton(
                    text = "Export JSON",
                    onClick = { exportPresetsLauncher.launch("sonycompanion-looks-backup.json") },
                )
                AlphaButton(
                    text = "Import JSON",
                    onClick = { importPresetsLauncher.launch(arrayOf("application/json", "text/plain")) },
                )
            }
        }
        AlphaDivider()

        // Section 3: App & Updates
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlphaSectionLabel("App & Updates")
            Text(
                text = "Version v${updateState.currentVersion}",
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
                color = SonyAlphaPalette.TextPrimary,
            )
            if (updateState.statusText.isNotBlank()) {
                Text(
                    text = updateState.statusText,
                    fontSize = 12.sp,
                    color = if (updateState.availableRelease != null) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                )
            }
            if (updateState.isChecking || updateState.isDownloading) {
                AlphaProgressBar()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlphaButton(
                    text = if (updateState.isChecking) "Checking…" else "Check for Updates",
                    enabled = !updateState.isChecking && !updateState.isDownloading,
                    onClick = onCheckForUpdates,
                )
                val release = updateState.availableRelease
                if (release != null) {
                    AlphaButton(
                        text = if (updateState.isDownloading) "Downloading…" else "Install ${release.tagName}",
                        primary = true,
                        enabled = !updateState.isDownloading,
                        onClick = onDownloadUpdate,
                    )
                }
            }
        }
        AlphaDivider()

        // Section 4: Privacy
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AlphaSectionLabel("Privacy")
            Text(
                text = "Zero cloud servers or telemetry — everything stays between your phone and A6700.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
        AlphaDivider()

        // Section 4: Advanced & Diagnostics entry row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { inAdvancedDiagnostics = true }
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Advanced & Diagnostics",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = SonyAlphaPalette.TextPrimary,
                )
                Text(
                    "BLE GATT trace, USB/PTP probes, and log export",
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
            Text("›", fontSize = 18.sp, color = SonyAlphaPalette.TextMuted)
        }
        AlphaDivider()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedDiagnosticsView(
    modifier: Modifier = Modifier,
    bleConnection: BleConnectionState,
    diagnostics: DiagnosticsUiState,
    onBack: () -> Unit,
    onInspectUsb: () -> Unit,
    onQueryUsbPtp: () -> Unit,
    onProbePcRemote: () -> Unit,
    onProbeWifiProps: () -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onBuildDiagnosticsReport: () -> String,
) {
    val context = LocalContext.current
    val exportDiagLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val report = onBuildDiagnosticsReport()
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(report.toByteArray(Charsets.UTF_8))
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaTextLink(text = "‹ Back", accent = true, onClick = onBack)
            AlphaButton(
                text = "Export Log",
                onClick = { exportDiagLauncher.launch("sonycompanion-diagnostics.txt") },
            )
        }
        AlphaDivider()

        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlphaSectionLabel("Probes")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AlphaButton(text = "Test BLE Wake", primary = true, onClick = onWakeWifiViaBle)
                AlphaButton(text = "Probe Wi-Fi 0x9209", onClick = onProbeWifiProps)
                AlphaButton(text = "Probe USB 0x9209", onClick = onProbePcRemote)
                AlphaButton(text = "Inspect USB", onClick = onInspectUsb)
                AlphaButton(text = "Query USB PTP", onClick = onQueryUsbPtp)
            }
        }
        AlphaDivider()

        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AlphaSectionLabel("BLE & GATT")
            Text("Status: ${bleConnection.statusMessage}", fontSize = 12.sp, color = SonyAlphaPalette.TextPrimary)
            if (!bleConnection.cameraModel.isNullOrBlank() || !bleConnection.cameraFirmware.isNullOrBlank()) {
                Text(
                    "Camera: ${bleConnection.cameraModel ?: "-"} | FW ${bleConnection.cameraFirmware ?: "-"}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
            if (bleConnection.wifiModuleState != null) {
                Text(
                    "CC09 Wi-Fi State: ${bleConnection.wifiModuleState} (0=Off, 1=Boot, 2=Ready)",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
            if (!bleConnection.lastCoordinatesText.isNullOrBlank()) {
                Text(
                    "Last GPS: ${bleConnection.lastCoordinatesText}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
            if (!bleConnection.wifiHotspotSsid.isNullOrBlank()) {
                Text(
                    "Hotspot: ${bleConnection.wifiHotspotSsid} (${bleConnection.wifiHotspotBssid ?: "no BSSID"})",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
            if (bleConnection.wakeDiagLog.isNotBlank()) {
                Text(
                    text = bleConnection.wakeDiagLog,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelDark)
                        .padding(10.dp),
                )
            }
            if (bleConnection.discoveredServicesSummary.isNotBlank()) {
                Text(
                    text = bleConnection.discoveredServicesSummary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelDark)
                        .padding(10.dp),
                )
            }
        }
        AlphaDivider()

        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AlphaSectionLabel("USB & PTP Output")
            Text(
                diagnostics.usbLog,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = SonyAlphaPalette.TextMuted,
            )
            if (diagnostics.ptpLog.isNotBlank()) {
                Spacer(modifier = Modifier.padding(top = 4.dp))
                Text(
                    diagnostics.ptpLog,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }
    }
}

@Composable
fun CameraSetupGuideDialog(onDismiss: () -> Unit) {
    AlphaModal(
        title = "A6700 Setup & Battery Guide",
        onDismiss = onDismiss,
        footer = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                AlphaButton(text = "Got It", primary = true, onClick = onDismiss)
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaSectionLabel("1. Battery Life: Keep ON vs OFF")
            Text(
                "• Bluetooth Function = ON: low-power BLE runs background GPS geotagging cleanly.\n" +
                    "• PC Remote & Wi-Fi Connect = OFF during normal shooting to preserve battery.\n" +
                    "• Add 'PC Remote' to your A6700 My Menu (Star tab) for quick access.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("2. Access Authen. (Password or Passwordless)")
            Text(
                "• Sony enables Access Authen. by default to encrypt PC Remote over SSH (port 22).\n" +
                    "• Option A: Enter User & Password from Network > Network Option > Access Authen. Info (case-sensitive).\n" +
                    "• Option B: Set Access Authen. = Off on the A6700 to connect without passwords.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("3. Connecting Wirelessly")
            Text(
                "• Via Bluetooth: Pair once on the Camera tab, then tap 'Wake via Bluetooth'.\n" +
                    "• Via QR: Turn PC Remote [ON] > Wi-Fi Direct on A6700 and tap 'Scan QR'.\n" +
                    "• Shared Wi-Fi / Hotspot: Connect A6700 via Wi-Fi Connect + PC Remote [ON] to keep phone internet online.\n" +
                    "• Force-close Creators' App before connecting and exclude SonyCompanion in Tailscale/VPN.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("4. Undo & Reset ST")
            Text(
                "• Before applying a look, the app snapshots your camera's active Creative Look.\n" +
                    "• Tap 'Undo' in Looks to revert back, or 'Reset ST' to reset to neutral Standard (ST).",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}
