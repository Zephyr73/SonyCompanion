package com.sonycompanion.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.model.DiagChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAndDiagnosticsScreen(
    modifier: Modifier = Modifier,
    presetCount: Int,
    profileCount: Int = 0,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    bleConnection: BleConnectionState,
    updateState: AppUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onRecheckInstallPermission: () -> Unit,
    onSaveUpdateToDownloads: () -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onForgetCamera: () -> Unit,
    onExportPresetsJson: suspend () -> String,
    onImportPresetsJson: (String) -> Unit,
    onInspectUsb: () -> Unit,
    onQueryUsbPtp: () -> Unit,
    onProbePcRemote: () -> Unit,
    onProbeWifiProps: () -> Unit,
    onProbeWifiSd: () -> Unit,
    onProbeUsbSd: () -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onBuildDiagnosticsReport: (DiagnosticsCategory, Boolean) -> String,
    onClearDiagnostics: () -> Unit,
    onClearThumbnailCache: () -> Unit,
    onRefreshDiagCacheStats: () -> Unit,
    onShowBanner: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var inAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showForgetConfirm by remember { mutableStateOf(false) }
    var pendingBlePermAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val bleConnectPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingBlePermAction
        pendingBlePermAction = null
        if (granted) {
            action?.invoke()
        } else {
            onShowBanner("Nearby Devices permission is required for Bluetooth camera links.")
        }
    }

    fun runWithBleConnectPerm(action: () -> Unit) {
        if (AppPermissions.hasBleConnectPermission(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            action()
        } else {
            pendingBlePermAction = action
            bleConnectPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    DisposableEffect(lifecycleOwner, updateState.needsInstallPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && updateState.needsInstallPermission) {
                onRecheckInstallPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val exportPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val payload = onExportPresetsJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open destination file")
                }.onSuccess {
                    onShowBanner("Exported $presetCount look(s) and $profileCount profile(s).")
                }.onFailure { err ->
                    onShowBanner("Export failed: ${err.message}")
                }
            }
        }
    }

    val importPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("Unable to open selected JSON file")
                    }
                }.onSuccess { raw ->
                    onImportPresetsJson(raw)
                }.onFailure { err ->
                    onShowBanner("Import failed: ${err.message}")
                }
            }
        }
    }

    BackHandler(enabled = inAdvancedDiagnostics) {
        inAdvancedDiagnostics = false
    }

    Crossfade(
        targetState = inAdvancedDiagnostics,
        animationSpec = tween(160),
        modifier = modifier,
        label = "settingsDiagnosticsCrossfade",
    ) { showDiag ->
        if (showDiag) {
            AdvancedDiagnosticsView(
                modifier = Modifier.fillMaxSize(),
                bleConnection = bleConnection,
                connection = connection,
                diagnostics = diagnostics,
                onBack = { inAdvancedDiagnostics = false },
                onInspectUsb = onInspectUsb,
                onQueryUsbPtp = onQueryUsbPtp,
                onProbePcRemote = onProbePcRemote,
                onProbeWifiProps = onProbeWifiProps,
                onProbeWifiSd = onProbeWifiSd,
                onProbeUsbSd = onProbeUsbSd,
                onWakeWifiViaBle = { runWithBleConnectPerm(onWakeWifiViaBle) },
                onBuildDiagnosticsReport = onBuildDiagnosticsReport,
                onClearDiagnostics = onClearDiagnostics,
                onClearThumbnailCache = onClearThumbnailCache,
                onRefreshDiagCacheStats = onRefreshDiagCacheStats,
                onShowBanner = onShowBanner,
            )
        } else {
            Column(
                modifier = Modifier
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
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("Auto-connect saved camera", fontSize = 15.sp, color = SonyAlphaPalette.TextPrimary)
                            Text(
                                "Reconnects over Bluetooth automatically on launch",
                                fontSize = 12.sp,
                                color = SonyAlphaPalette.TextMuted,
                            )
                        }
                        SonyToggleSwitch(
                            checked = connection.autoConnectEnabled,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    runWithBleConnectPerm { onToggleAutoConnect(true) }
                                } else {
                                    onToggleAutoConnect(false)
                                }
                            },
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
                            AlphaTextLink(
                                text = "Forget",
                                onClick = { showForgetConfirm = true },
                            )
                        }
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
                    AlphaSectionLabel("Looks & Profiles Library")
                    Text(
                        text = "$presetCount look(s) and $profileCount picture profile(s) saved locally on this device.",
                        fontSize = 13.sp,
                        color = SonyAlphaPalette.TextMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(
                            text = "Export JSON",
                            modifier = Modifier.weight(1f),
                            onClick = { exportPresetsLauncher.launch("sonycompanion-looks-backup.json") },
                        )
                        AlphaButton(
                            text = "Import JSON",
                            modifier = Modifier.weight(1f),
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
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.TextPrimary,
                    )
                    Text(
                        text = "Direct phone-to-camera operation. Credentials remain encrypted on this device.",
                        fontSize = 12.sp,
                        color = SonyAlphaPalette.TextMuted,
                    )
                    if (updateState.statusText.isNotBlank()) {
                        Text(
                            text = updateState.statusText,
                            fontSize = 12.sp,
                            color = if (updateState.availableRelease != null) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                        )
                    }
                    AnimatedVisibility(visible = updateState.isChecking || updateState.isDownloading) {
                        val progress = if (updateState.isDownloading) {
                            updateState.downloadPercent?.let { it / 100f }
                        } else {
                            null
                        }
                        AlphaProgressBar(progress = progress)
                    }
                    val release = updateState.availableRelease
                    if (release != null && release.releaseNotes.isNotBlank()) {
                        Text(
                            text = release.releaseNotes,
                            fontSize = 12.sp,
                            color = SonyAlphaPalette.TextMuted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SonyAlphaPalette.PanelDark)
                                .border(1.dp, SonyAlphaPalette.SubtleDivider)
                                .padding(10.dp),
                        )
                    }
                    if (!updateState.signatureMismatchHint.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SonyAlphaPalette.AlphaOrangeSoft)
                                .border(1.dp, SonyAlphaPalette.AlphaOrange)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = updateState.signatureMismatchHint,
                                fontSize = 12.sp,
                                color = SonyAlphaPalette.TextPrimary,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (presetCount > 0) {
                                    AlphaButton(
                                        text = "Export Looks ($presetCount)",
                                        icon = Icons.Default.UploadFile,
                                        onClick = { exportPresetsLauncher.launch("sonycompanion-looks-backup.json") },
                                    )
                                }
                                AlphaButton(
                                    text = "Save APK to Downloads",
                                    icon = Icons.Default.Download,
                                    primary = true,
                                    onClick = onSaveUpdateToDownloads,
                                )
                                AlphaButton(
                                    text = "Uninstall Current",
                                    icon = Icons.Default.DeleteOutline,
                                    onClick = {
                                        context.startActivity(AppUpdater.buildUninstallCurrentIntent(context))
                                    },
                                )
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(
                            text = if (updateState.isChecking) "Checking…" else "Check for Updates",
                            enabled = !updateState.isChecking && !updateState.isDownloading,
                            onClick = onCheckForUpdates,
                        )
                        if (release != null) {
                            val installLabel = when {
                                updateState.isDownloading -> "Downloading…"
                                updateState.downloadedApkPath != null -> "Install ${release.tagName}"
                                else -> "Download & Install ${release.tagName}"
                            }
                            AlphaButton(
                                text = installLabel,
                                icon = Icons.Default.Download,
                                primary = !updateState.needsInstallPermission,
                                enabled = !updateState.isDownloading,
                                onClick = onDownloadUpdate,
                            )
                        }
                        if (updateState.needsInstallPermission) {
                            AlphaButton(
                                text = "Allow App Installs",
                                icon = Icons.Default.Security,
                                primary = true,
                                onClick = {
                                    context.startActivity(AppUpdater.buildUnknownSourcesSettingsIntent(context))
                                },
                            )
                        }
                    }
                }
                AlphaDivider()

                // Section 4: Diagnostics
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { inAdvancedDiagnostics = true }
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AlphaSectionLabel("Diagnostics")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                "Advanced Diagnostics",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = SonyAlphaPalette.TextPrimary,
                            )
                            Text(
                                "Channel telemetry, protocol probes, and redacted logs",
                                fontSize = 12.sp,
                                color = SonyAlphaPalette.TextMuted,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open Advanced Diagnostics",
                            tint = SonyAlphaPalette.TextMuted,
                        )
                    }
                }
                AlphaDivider()
            }
        }
    }

    if (showForgetConfirm) {
        AlphaModal(
            title = "Forget Saved Camera?",
            onDismiss = { showForgetConfirm = false },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaTextLink(text = "Cancel", onClick = { showForgetConfirm = false })
                    Spacer(modifier = Modifier.width(8.dp))
                    AlphaButton(
                        text = "Forget",
                        primary = true,
                        onClick = {
                            showForgetConfirm = false
                            onForgetCamera()
                        },
                    )
                }
            },
        ) {
            Text(
                text = "Remove ${connection.savedCameraName ?: "saved camera"} and clear stored SSH host keys? You will need to pair again over Bluetooth.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun SettingsSectionHeader(
    icon: ImageVector,
    title: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = SonyAlphaPalette.TextMuted,
        )
        AlphaSectionLabel(title)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedDiagnosticsView(
    modifier: Modifier = Modifier,
    bleConnection: BleConnectionState,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    onBack: () -> Unit,
    onInspectUsb: () -> Unit,
    onQueryUsbPtp: () -> Unit,
    onProbePcRemote: () -> Unit,
    onProbeWifiProps: () -> Unit,
    onProbeWifiSd: () -> Unit,
    onProbeUsbSd: () -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onBuildDiagnosticsReport: (DiagnosticsCategory, Boolean) -> String,
    onClearDiagnostics: () -> Unit,
    onClearThumbnailCache: () -> Unit,
    onRefreshDiagCacheStats: () -> Unit,
    onShowBanner: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf(DiagnosticsCategory.BLE) }
    var showGattServices by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var redactSensitive by remember { mutableStateOf(true) }
    var pendingExportCategory by remember { mutableStateOf(DiagnosticsCategory.ALL) }

    LaunchedEffect(Unit) {
        onRefreshDiagCacheStats()
    }

    val exportDiagLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val report = onBuildDiagnosticsReport(pendingExportCategory, redactSensitive)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(report.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open destination file")
                    }
                }.onSuccess {
                    onShowBanner("Exported ${pendingExportCategory.label} diagnostics log.")
                }.onFailure { err ->
                    onShowBanner("Log export failed: ${err.message}")
                }
            }
        }
    }

    fun launchExport(category: DiagnosticsCategory) {
        pendingExportCategory = category
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val suffix = when (category) {
            DiagnosticsCategory.BLE -> "ble"
            DiagnosticsCategory.USB -> "usb"
            DiagnosticsCategory.WIFI_PTP -> "wifi"
            DiagnosticsCategory.ALL -> "all"
        }
        exportDiagLauncher.launch("sonycompanion-$suffix-$stamp.txt")
    }

    val timeFmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    fun formatChronoEntries(filter: DiagChannel?): String {
        val list = if (filter == null) diagnostics.entries else diagnostics.entries.filter { it.channel == filter }
        if (list.isEmpty()) return ""
        return list.joinToString("\n") { e ->
            "[${timeFmt.format(Date(e.timestampMs))}] [${e.channel.name}/${e.severity.tag}] ${e.tag}: ${e.message}"
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Fixed top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaTextLink(
                text = "Back",
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                accent = true,
                onClick = onBack,
            )
            AlphaSectionLabel("Diagnostics")
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaIconButton(
                    icon = Icons.Default.ContentCopy,
                    contentDescription = "Copy Log",
                    tint = SonyAlphaPalette.TextMuted,
                    onClick = {
                        val report = onBuildDiagnosticsReport(selectedCategory, redactSensitive)
                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("SonyCompanion Diagnostics", report))
                        onShowBanner("Copied ${selectedCategory.label} diagnostics (${if (redactSensitive) "redacted" else "raw"}).")
                    },
                )
                AlphaIconButton(
                    icon = Icons.Default.DeleteOutline,
                    contentDescription = "Clear Logs",
                    tint = SonyAlphaPalette.TextMuted,
                    onClick = {
                        onClearDiagnostics()
                        onShowBanner("Session diagnostics logs cleared.")
                    },
                )
                AlphaButton(
                    text = "Export",
                    icon = Icons.Default.IosShare,
                    onClick = { showExportDialog = true },
                )
            }
        }
        AlphaDivider()

        // Category selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSegmentedToggle(
                options = DiagnosticsCategory.entries.map { it.label },
                selectedIndex = DiagnosticsCategory.entries.indexOf(selectedCategory),
                onSelect = { idx -> selectedCategory = DiagnosticsCategory.entries[idx] },
            )
        }
        AlphaDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            val showBle = selectedCategory == DiagnosticsCategory.BLE || selectedCategory == DiagnosticsCategory.ALL
            val showUsb = selectedCategory == DiagnosticsCategory.USB || selectedCategory == DiagnosticsCategory.ALL
            val showWifi = selectedCategory == DiagnosticsCategory.WIFI_PTP || selectedCategory == DiagnosticsCategory.ALL

            if (showBle) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSectionHeader(
                        icon = Icons.Default.Bluetooth,
                        title = "BLE & GATT",
                    )
                    DiagTelemetryGrid(
                        rows = listOfNotNull(
                            "Link" to if (bleConnection.isConnected) "Connected (Bonded=${bleConnection.isBonded})" else bleConnection.statusMessage,
                            "Model / FW" to "${bleConnection.cameraModel ?: "-"} / ${bleConnection.cameraFirmware ?: "-"}",
                            "MTU / GATT" to "${bleConnection.negotiatedMtu ?: "-"} B / ${bleConnection.lastGattStatus ?: "-"}",
                            bleConnection.wifiModuleState?.let { "CC09 State" to "$it (0=Off 1=Boot 2=Ready)" },
                            bleConnection.lastCoordinatesText?.let { "Last GPS" to "$it (#${bleConnection.gpsWriteCount})" },
                            bleConnection.wifiHotspotSsid?.let { "Hotspot" to "$it (${bleConnection.wifiHotspotBssid ?: "-"})" },
                        ),
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(
                            text = "Run BLE Wake Probe",
                            icon = Icons.Default.Bluetooth,
                            primary = true,
                            onClick = onWakeWifiViaBle,
                        )
                    }

                    val bleStream = remember(diagnostics.entries) { formatChronoEntries(DiagChannel.BLE) }
                    LogOutputCard(
                        emptyText = "No BLE protocol events recorded in this session.",
                        logText = bleStream,
                    )

                    if (bleConnection.discoveredServicesSummary.isNotBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SonyAlphaPalette.HairlineBorder)
                                .background(SonyAlphaPalette.PanelDark),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showGattServices = !showGattServices }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Discovered GATT Services",
                                    fontSize = 12.sp,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = SonyAlphaPalette.TextPrimary,
                                )
                                Icon(
                                    imageVector = if (showGattServices) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (showGattServices) "Collapse GATT services" else "Expand GATT services",
                                    tint = SonyAlphaPalette.TextMuted,
                                )
                            }
                            AnimatedVisibility(
                                visible = showGattServices,
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically(),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = bleConnection.discoveredServicesSummary,
                                        fontSize = 11.sp,
                                        fontFamily = JetBrainsMonoFamily,
                                        color = SonyAlphaPalette.TextMuted,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp)
                                            .padding(bottom = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                AlphaDivider()
            }

            if (showUsb) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSectionHeader(
                        icon = Icons.Default.Usb,
                        title = "USB & OTG Probes",
                    )
                    DiagTelemetryGrid(
                        rows = listOf(
                            "USB Host" to if (connection.isUsbCameraConnected) (connection.usbCameraName ?: "Attached") else "Not attached",
                        ),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(text = "Inspect USB", icon = Icons.Default.Usb, onClick = onInspectUsb)
                        AlphaButton(text = "Query USB PTP", onClick = onQueryUsbPtp)
                        AlphaButton(text = "Dump USB 0x9209", onClick = onProbePcRemote)
                        AlphaButton(text = "Probe USB SD", icon = Icons.Default.SdStorage, onClick = onProbeUsbSd)
                    }
                    val usbCombined = remember(diagnostics.entries, diagnostics.usbLog) {
                        listOf(formatChronoEntries(DiagChannel.USB), diagnostics.usbLog)
                            .filter { it.isNotBlank() }
                            .joinToString("\n\n")
                    }
                    LogOutputCard(
                        emptyText = "No USB diagnostics recorded in this session.",
                        logText = usbCombined,
                    )
                }
                AlphaDivider()
            }

            if (showWifi) {
                val cacheMb = diagnostics.thumbnailCacheBytes / (1024.0 * 1024.0)
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSectionHeader(
                        icon = Icons.Default.Wifi,
                        title = "Wi-Fi, PTP/IP & Cache",
                    )
                    DiagTelemetryGrid(
                        rows = listOf(
                            "Active Wi-Fi" to (connection.activeWifiSsid ?: "Disconnected"),
                            "Thumb Cache" to "%.1f / 64.0 MB".format(Locale.US, cacheMb),
                        ),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(text = "Dump Wi-Fi 0x9209", icon = Icons.Default.Wifi, onClick = onProbeWifiProps)
                        AlphaButton(text = "Probe Wi-Fi SD", icon = Icons.Default.SdStorage, onClick = onProbeWifiSd)
                        AlphaButton(text = "Clear Thumb Cache", icon = Icons.Default.DeleteOutline, onClick = onClearThumbnailCache)
                    }
                    val ptpCombined = remember(diagnostics.entries, diagnostics.ptpLog) {
                        val events = diagnostics.entries
                            .filter { it.channel == DiagChannel.PTP_IP || it.channel == DiagChannel.MEDIA || it.channel == DiagChannel.LIVE }
                            .joinToString("\n") { e ->
                                "[${timeFmt.format(Date(e.timestampMs))}] [${e.channel.name}/${e.severity.tag}] ${e.tag}: ${e.message}"
                            }
                        listOf(events, diagnostics.ptpLog)
                            .filter { it.isNotBlank() }
                            .joinToString("\n\n")
                    }
                    LogOutputCard(
                        emptyText = "No Wi-Fi / PTP / Live / Media diagnostics recorded in this session.",
                        logText = ptpCombined,
                    )
                }
                AlphaDivider()
            }
        }
    }

    if (showExportDialog) {
        AlphaModal(
            title = "Export Diagnostics Log",
            onDismiss = { showExportDialog = false },
            footer = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AlphaTextLink(text = "Cancel", onClick = { showExportDialog = false })
                }
            },
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Redact sensitive data",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        Text(
                            text = "Masks MAC addresses, GPS coordinates, Direct SSIDs, and LAN IPs.",
                            fontSize = 11.sp,
                            color = SonyAlphaPalette.TextMuted,
                        )
                    }
                    SonyToggleSwitch(
                        checked = redactSensitive,
                        onCheckedChange = { redactSensitive = it },
                    )
                }
                AlphaDivider()
                if (selectedCategory != DiagnosticsCategory.ALL) {
                    AlphaButton(
                        text = "Export ${selectedCategory.label} Log Only",
                        icon = Icons.Default.IosShare,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            showExportDialog = false
                            launchExport(selectedCategory)
                        },
                    )
                }
                AlphaButton(
                    text = "Export Full Session Log (All)",
                    icon = Icons.Default.IosShare,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showExportDialog = false
                        launchExport(DiagnosticsCategory.ALL)
                    },
                )
            }
        }
    }
}

@Composable
private fun DiagTelemetryGrid(rows: List<Pair<String, String>>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.SubtleDivider)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        rows.forEach { (k, v) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = k,
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
                Text(
                    text = v,
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextPrimary,
                )
            }
        }
    }
}

@Composable
private fun LogOutputCard(
    emptyText: String,
    logText: String,
) {
    SelectionContainer {
        Text(
            text = logText.ifBlank { emptyText },
            fontSize = 11.sp,
            fontFamily = JetBrainsMonoFamily,
            color = if (logText.isBlank()) SonyAlphaPalette.TextMuted.copy(alpha = 0.7f) else SonyAlphaPalette.TextMuted,
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .border(1.dp, SonyAlphaPalette.SubtleDivider)
                .padding(10.dp),
        )
    }
}

@Composable
fun CameraSetupGuideDialog(onDismiss: () -> Unit) {
    AlphaModal(
        title = "SonyCompanion Guide",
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaSectionLabel("1. Bluetooth Pairing & GPS")
            Text(
                "• On your camera, enable Menu → Network → Bluetooth → Bluetooth Function = On and Location Info. Link = On.\n" +
                    "• Open Menu → Network → Bluetooth → Pairing on the camera, then tap 'Pair Camera' on the Connect tab.\n" +
                    "• Keep Bluetooth On for background GPS geotagging, and leave PC Remote & Wi-Fi Connect Off while shooting to save battery.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("2. Connecting Over Wi-Fi")
            Text(
                "• Wake via Bluetooth: After pairing, tap 'Wake via Bluetooth' on the Connect tab to start the camera hotspot automatically. (If prompted on first use, open Menu → Network → Cnct./PC Remote once on the camera.)\n" +
                    "• QR Code: Turn PC Remote = On, open Wi-Fi Direct Info. on the camera, and tap 'Scan QR' on the Connect tab.\n" +
                    "• Shared Wi-Fi / Hotspot: Connect your camera to your phone hotspot or router via Menu → Network → Wi-Fi → Wi-Fi Connect, set PC Remote = On, set IP to 'auto' in the Wi-Fi Settings icon, then tap 'Connect Shared Wi-Fi'.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("3. Access Authentication (SSH Port 22)")
            Text(
                "• Modern Sony cameras turn Access Authen. On by default to encrypt PC Remote connections.\n" +
                    "• Either tap the Wi-Fi Settings icon on the Connect tab and enter the exact case-sensitive Username & Password from Menu → Network → Network Option → Access Authen. Info, or set Access Authen. = Off on the camera.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("4. Live View & Remote Shooting")
            Text(
                "• Once connected over Wi-Fi or USB-C (PC Remote), switching to the Live tab starts the viewfinder feed automatically and stops it as soon as you leave the tab or background the app.\n" +
                    "• Tap anywhere on the live image to Touch AF, tap 'AF' to half-press focus, or rotate your phone horizontally for the monitor layout.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("5. Media Transfer & USB-C")
            Text(
                "• On the Transfer tab, tap 'Scan SD' and choose USB-C Cable or Wi-Fi (after connecting Wi-Fi on the Connect tab).\n" +
                    "• For USB-C OTG transfers, connect a data-capable USB-C cable and set Menu → Setup → USB → USB Connection Mode to Mass Storage (MTP) or PC Remote.\n" +
                    "• Use the Transfer settings icon to filter JPEG, RAW, JPEG + RAW, and MP4 videos.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("6. Creative Looks")
            Text(
                "• Choose WI-FI (connect on the Connect tab first) or USB (camera in PC Remote mode) at the top of the Looks tab.\n" +
                    "• Before applying a preset, SonyCompanion snapshots your camera's active look so 'Undo' restores it. 'Reset' restores Standard (ST) with tonal sliders at 0 and Auto White Balance.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("7. Troubleshooting")
            Text(
                "• Force-close Sony Creators' App or Imaging Edge Mobile before connecting so it does not hold the Bluetooth or Wi-Fi link.\n" +
                    "• Exclude SonyCompanion from VPN or split-tunnel apps (such as Tailscale) if local Wi-Fi camera discovery fails.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}
