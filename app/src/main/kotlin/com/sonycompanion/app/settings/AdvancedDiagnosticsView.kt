package com.sonycompanion.app.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.DiagnosticsCategory
import com.sonycompanion.app.DiagnosticsUiState
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyToggleSwitch
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagEntry
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SettingsSectionHeader(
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
internal fun AdvancedDiagnosticsView(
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
        ActivityResultContracts.CreateDocument("text/plain"),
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
    fun formatChronoEntries(filter: (DiagEntry) -> Boolean): String {
        val list = diagnostics.entries.filter(filter)
        if (list.isEmpty()) return ""
        return list.joinToString("\n") { e ->
            "[${timeFmt.format(Date(e.timestampMs))}] [${e.channel.name}/${e.severity.tag}] ${e.tag}: ${e.message}"
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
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
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("SonyCompanion Diagnostics", report))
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSegmentedToggle(
                options = DiagnosticsCategory.entries.map { it.label }.toImmutableList(),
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
                    SettingsSectionHeader(icon = Icons.Default.Bluetooth, title = "BLE & GATT")
                    DiagTelemetryGrid(
                        rows = listOfNotNull(
                            "Link" to if (bleConnection.isConnected) "Connected (Bonded=${bleConnection.isBonded})" else bleConnection.statusMessage,
                            "Model / FW" to "${bleConnection.cameraModel ?: "-"} / ${bleConnection.cameraFirmware ?: "-"}",
                            "MTU / GATT" to "${bleConnection.negotiatedMtu ?: "-"} B / ${bleConnection.lastGattStatus ?: "-"}",
                            bleConnection.wifiModuleState?.let { "CC09 State" to "$it (0=Off 1=Boot 2=Ready)" },
                            bleConnection.lastCoordinatesText?.let { "Last GPS" to "$it (#${bleConnection.gpsWriteCount})" },
                            bleConnection.wifiHotspotSsid?.let { "Hotspot" to "$it (${bleConnection.wifiHotspotBssid ?: "-"})" },
                        ).toImmutableList(),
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

                    val bleStream = remember(diagnostics.entries) {
                        formatChronoEntries { it.channel == DiagChannel.BLE }
                    }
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
                    SettingsSectionHeader(icon = Icons.Default.Usb, title = "USB & OTG Probes")
                    DiagTelemetryGrid(
                        rows = listOf(
                            "USB Host" to if (connection.isUsbCameraConnected) (connection.usbCameraName ?: "Attached") else "Not attached",
                        ).toImmutableList(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(text = "Inspect USB", icon = Icons.Default.Usb, onClick = onInspectUsb)
                        AlphaButton(text = "Query USB PTP", onClick = onQueryUsbPtp)
                        AlphaButton(text = "Probe USB 0x9209", onClick = onProbePcRemote)
                        AlphaButton(text = "Probe USB SD", icon = Icons.Default.SdStorage, onClick = onProbeUsbSd)
                    }
                    val usbCombined = remember(diagnostics.entries, diagnostics.usbLog) {
                        listOf(formatChronoEntries { it.channel == DiagChannel.USB }, diagnostics.usbLog)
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
                    SettingsSectionHeader(icon = Icons.Default.Wifi, title = "Wi-Fi, PTP/IP & Cache")
                    DiagTelemetryGrid(
                        rows = listOf(
                            "Active Wi-Fi" to (connection.activeWifiSsid ?: "Disconnected"),
                            "Thumb Cache" to "%.1f / 64.0 MB".format(Locale.US, cacheMb),
                        ).toImmutableList(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AlphaButton(text = "Probe Wi-Fi 0x9209", icon = Icons.Default.Wifi, onClick = onProbeWifiProps)
                        AlphaButton(text = "Probe Wi-Fi SD", icon = Icons.Default.SdStorage, onClick = onProbeWifiSd)
                        AlphaButton(text = "Clear Thumb Cache", icon = Icons.Default.DeleteOutline, onClick = onClearThumbnailCache)
                    }
                    val ptpCombined = remember(diagnostics.entries, diagnostics.ptpLog) {
                        val events = formatChronoEntries {
                            it.channel == DiagChannel.PTP_IP || it.channel == DiagChannel.MEDIA || it.channel == DiagChannel.LIVE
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
private fun DiagTelemetryGrid(rows: ImmutableList<Pair<String, String>>) {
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
                Text(text = k, fontSize = 11.sp, color = SonyAlphaPalette.TextMuted)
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
