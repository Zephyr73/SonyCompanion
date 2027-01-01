package com.sonycompanion.app.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaProgressBar
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.BuildConfig
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.DiagnosticsCategory
import com.sonycompanion.app.DiagnosticsUiState
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyToggleSwitch
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.di.SafTextIo
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.runCatchingCancellable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val EXPORT_STAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US).withZone(ZoneId.systemDefault())

@Composable
internal fun SettingsSectionHeader(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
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
    bleConnection: BleConnectionState,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    actions: DiagnosticsActions,
    modifier: Modifier = Modifier,
    transferSettings: TransferSettings = TransferSettings(),
    hasActiveMediaSession: Boolean = false,
    liveViewStatusLabel: String = "DISCONNECTED",
    entries: ImmutableList<DiagEntry> = persistentListOf(),
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCategory by rememberSaveable { mutableStateOf(DiagnosticsCategory.ALL) }
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var redactSensitive by rememberSaveable { mutableStateOf(true) }
    var pendingExportCategory by rememberSaveable { mutableStateOf(DiagnosticsCategory.ALL) }
    val isProbeBusy = diagnostics.activeProbeLabel != null

    LaunchedEffect(Unit) {
        actions.onRefreshStats()
    }

    val exportDiagLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatchingCancellable {
                    val report = actions.onBuildDiagnosticsReport(pendingExportCategory, redactSensitive)
                    SafTextIo.writeUtf8(context, uri, report)
                }.onSuccess {
                    actions.onShowBanner("Exported ${pendingExportCategory.label} diagnostics log.")
                }.onFailure { err ->
                    actions.onShowBanner("Log export failed: ${err.message}")
                }
            }
        }
    }

    fun copyToClipboard(label: String, text: String, redact: Boolean = redactSensitive) {
        val payload = if (redact) DiagnosticsRecorder.redact(text) else text
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, payload))
        actions.onShowBanner("Copied $label.")
    }

    fun copyInlineToClipboard(label: String, text: String) {
        val mode = if (redactSensitive) "redacted" else "raw"
        copyToClipboard("$label ($mode)", text, redact = redactSensitive)
    }

    fun launchExport(category: DiagnosticsCategory) {
        pendingExportCategory = category
        val stamp = EXPORT_STAMP_FORMATTER.format(Instant.now())
        val suffix = when (category) {
            DiagnosticsCategory.BLE -> "ble"
            DiagnosticsCategory.USB -> "usb"
            DiagnosticsCategory.WIFI_PTP -> "wifi"
            DiagnosticsCategory.ALL -> "all"
        }
        exportDiagLauncher.launch("sonycompanion-$suffix-$stamp.txt")
    }

    val bleEntries = remember(entries) {
        entries.filter { it.channel == DiagChannel.BLE }.toImmutableList()
    }
    val usbEntries = remember(entries) {
        entries.filter { it.channel == DiagChannel.USB }.toImmutableList()
    }
    val wifiEntries = remember(entries) {
        entries.filter {
            it.channel == DiagChannel.PTP_IP ||
                it.channel == DiagChannel.MEDIA ||
                it.channel == DiagChannel.LIVE
        }.toImmutableList()
    }
    val cacheMb = diagnostics.thumbnailCacheBytes / (1024.0 * 1024.0)

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .padding(horizontal = 10.dp, vertical = 10.dp),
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
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaIconButton(
                    icon = Icons.Default.ContentCopy,
                    contentDescription = "Copy Log",
                    tint = SonyAlphaPalette.TextMuted,
                    onClick = {
                        val report = actions.onBuildDiagnosticsReport(selectedCategory, redactSensitive)
                        val mode = if (redactSensitive) "redacted" else "raw"
                        copyToClipboard("${selectedCategory.label} diagnostics ($mode)", report, redact = false)
                    },
                )
                AlphaIconButton(
                    icon = Icons.Default.DeleteOutline,
                    contentDescription = "Clear Logs",
                    tint = SonyAlphaPalette.TextMuted,
                    onClick = {
                        actions.onClearDiagnostics()
                        actions.onShowBanner("Session diagnostics logs cleared.")
                    },
                )
                AlphaIconButton(
                    icon = Icons.Default.IosShare,
                    contentDescription = "Export Log",
                    tint = SonyAlphaPalette.AlphaOrange,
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
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSegmentedToggle(
                options = DiagnosticsCategory.entries.map { it.label }.toImmutableList(),
                selectedIndex = DiagnosticsCategory.entries.indexOf(selectedCategory),
                compact = true,
                onSelect = { idx -> selectedCategory = DiagnosticsCategory.entries[idx] },
            )
        }

        AnimatedVisibility(visible = isProbeBusy) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelElevated),
            ) {
                AlphaProgressBar()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Running probe: ${diagnostics.activeProbeLabel.orEmpty()}…",
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.AlphaOrange,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    AlphaTextLink(
                        text = "Cancel",
                        accent = true,
                        onClick = actions.onCancelActiveProbe,
                    )
                }
            }
        }
        AlphaDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            when (selectedCategory) {
                DiagnosticsCategory.ALL -> AllDiagnosticsSection(
                    bleConnection = bleConnection,
                    connection = connection,
                    diagnostics = diagnostics,
                    entries = entries,
                    hasActiveMediaSession = hasActiveMediaSession,
                    liveViewStatusLabel = liveViewStatusLabel,
                    cacheMb = cacheMb,
                    isProbeBusy = isProbeBusy,
                    redactSensitive = redactSensitive,
                    actions = actions,
                    onCopyText = ::copyInlineToClipboard,
                )
                DiagnosticsCategory.BLE -> BleDiagnosticsSection(
                    bleConnection = bleConnection,
                    connection = connection,
                    diagnostics = diagnostics,
                    bleEntries = bleEntries,
                    totalBufferCount = entries.size,
                    redactSensitive = redactSensitive,
                    actions = actions,
                    onCopyText = ::copyInlineToClipboard,
                )
                DiagnosticsCategory.USB -> UsbDiagnosticsSection(
                    connection = connection,
                    diagnostics = diagnostics,
                    usbEntries = usbEntries,
                    totalBufferCount = entries.size,
                    hasActiveMediaSession = hasActiveMediaSession,
                    liveViewStatusLabel = liveViewStatusLabel,
                    isProbeBusy = isProbeBusy,
                    redactSensitive = redactSensitive,
                    actions = actions,
                    onCopyText = ::copyInlineToClipboard,
                )
                DiagnosticsCategory.WIFI_PTP -> WifiDiagnosticsSection(
                    connection = connection,
                    diagnostics = diagnostics,
                    transferSettings = transferSettings,
                    wifiEntries = wifiEntries,
                    totalBufferCount = entries.size,
                    hasActiveMediaSession = hasActiveMediaSession,
                    liveViewStatusLabel = liveViewStatusLabel,
                    cacheMb = cacheMb,
                    isProbeBusy = isProbeBusy,
                    redactSensitive = redactSensitive,
                    actions = actions,
                    onCopyText = ::copyInlineToClipboard,
                )
            }
        }
    }

    if (showExportDialog) {
        DiagnosticsExportModal(
            selectedCategory = selectedCategory,
            redactSensitive = redactSensitive,
            onToggleRedact = { redactSensitive = it },
            onDismiss = { showExportDialog = false },
            onExport = { cat ->
                showExportDialog = false
                launchExport(cat)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AllDiagnosticsSection(
    bleConnection: BleConnectionState,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    entries: ImmutableList<DiagEntry>,
    hasActiveMediaSession: Boolean,
    liveViewStatusLabel: String,
    cacheMb: Double,
    isProbeBusy: Boolean,
    redactSensitive: Boolean,
    actions: DiagnosticsActions,
    onCopyText: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(icon = Icons.Default.DeveloperBoard, title = "Build, Device & Runtime")
        val buildType = if (BuildConfig.DEBUG) "DEBUG" else "RELEASE"
        DiagTelemetryGrid(
            rows = buildList {
                add("App Build" to "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · $buildType")
                add("Package" to BuildConfig.APPLICATION_ID)
                add("Device" to "${Build.MANUFACTURER} ${Build.MODEL}")
                add("Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                add("BLE Link" to if (bleConnection.isConnected) "Connected (Bonded=${bleConnection.isBonded})" else "Disconnected")
                add("USB Host" to if (connection.isUsbCameraConnected) (connection.usbCameraName ?: "Attached") else "Not attached")
                add("Wi-Fi Net" to (connection.activeWifiSsid ?: "Disconnected"))
                add("PTP Transport" to (connection.activeWifiTransportLabel ?: "Not connected"))
                add("Sessions" to "Media=${if (hasActiveMediaSession) "OPEN" else "Idle"} · Live=$liveViewStatusLabel")
                add("SSH Keys" to "${diagnostics.sshKnownHosts.size} pinned")
                add("Thumb Cache" to "%.1f / 64.0 MB".format(Locale.US, cacheMb))
                add("Ring Buffer" to "${entries.size} / ${DiagnosticsRecorder.DEFAULT_MAX_ENTRIES}")
                if (BuildConfig.DEBUG) {
                    val dumpCount = diagnostics.debugDumpFiles.size
                    add(
                        "Debug Dumps" to when (dumpCount) {
                            0 -> "None yet"
                            1 -> "1 file"
                            else -> "$dumpCount files"
                        },
                    )
                }
            }.toImmutableList(),
        )

        if (BuildConfig.DEBUG && diagnostics.debugDumpFiles.isNotEmpty()) {
            DiagExpandableLogViewer(
                title = "filesDir Debug Dumps (${diagnostics.debugDumpFiles.size})",
                log = diagnostics.debugDumpFiles.joinToString("\n"),
                placeholder = "No dump files saved.",
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AlphaButton(
                text = "Refresh Stats",
                icon = Icons.Default.Refresh,
                onClick = actions.onRefreshStats,
            )
            AlphaButton(
                text = "Reset Sessions",
                enabled = !isProbeBusy,
                onClick = actions.onResetActiveSessions,
            )
            AlphaButton(
                text = "Clear SSH Keys",
                onClick = actions.onClearSshKnownHosts,
            )
            AlphaButton(
                text = "Clear Thumb Cache",
                icon = Icons.Default.DeleteOutline,
                onClick = actions.onClearThumbnailCache,
            )
        }

        AlphaDivider()

        DiagEventStreamSection(
            title = "Unified Event Stream",
            entries = entries,
            totalBufferCount = entries.size,
            emptyText = "No diagnostics events recorded in this session.",
            onCopyText = { text -> onCopyText("Unified event stream", text) },
            redactSensitive = redactSensitive,
        )

        if (bleConnection.discoveredServicesSummary.isNotBlank()) {
            DiagExpandableLogViewer(
                title = "BLE GATT Services",
                log = bleConnection.discoveredServicesSummary,
                placeholder = "No GATT services discovered.",
                onCopy = { onCopyText("BLE GATT Services", bleConnection.discoveredServicesSummary) },
            )
        }
        DiagExpandableLogViewer(
            title = "USB Probe Output",
            log = diagnostics.usbLog,
            placeholder = "No USB probes run yet.",
            onCopy = { onCopyText("USB Probe Output", diagnostics.usbLog) },
        )
        DiagExpandableLogViewer(
            title = "Wi-Fi / PTP Probe Output",
            log = diagnostics.ptpLog,
            placeholder = "No Wi-Fi / PTP probes run yet.",
            onCopy = { onCopyText("Wi-Fi / PTP Probe Output", diagnostics.ptpLog) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BleDiagnosticsSection(
    bleConnection: BleConnectionState,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    bleEntries: ImmutableList<DiagEntry>,
    totalBufferCount: Int,
    redactSensitive: Boolean,
    actions: DiagnosticsActions,
    onCopyText: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(icon = Icons.Default.Bluetooth, title = "BLE & GATT")
        DiagTelemetryGrid(
            rows = listOfNotNull(
                "Link" to if (bleConnection.isConnected) "Connected (Bonded=${bleConnection.isBonded})" else bleConnection.statusMessage,
                "Saved Target" to (connection.savedCameraName ?: "<none>"),
                "Target MAC" to (connection.savedCameraAddress ?: "-"),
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
                text = if (diagnostics.isScanningBle) "Stop Scan" else "Scan BLE",
                icon = Icons.Default.Bluetooth,
                primary = diagnostics.isScanningBle,
                onClick = if (diagnostics.isScanningBle) actions.onStopBleScan else actions.onStartBleScan,
            )
            AlphaButton(
                text = "Inspect Bonded",
                onClick = actions.onInspectBondedBle,
            )
            AlphaButton(
                text = "Run BLE Wake Probe",
                primary = !diagnostics.isScanningBle,
                onClick = actions.onWakeWifiViaBle,
            )
        }

        if (diagnostics.bleDevices.isNotEmpty()) {
            DiagBleDiscoveredList(devices = diagnostics.bleDevices)
        }

        DiagEventStreamSection(
            title = "BLE Events",
            entries = bleEntries,
            totalBufferCount = totalBufferCount,
            emptyText = "No BLE protocol events recorded in this session.",
            onCopyText = { text -> onCopyText("BLE events", text) },
            redactSensitive = redactSensitive,
        )

        if (bleConnection.discoveredServicesSummary.isNotBlank()) {
            DiagExpandableLogViewer(
                title = "Discovered GATT Services",
                log = bleConnection.discoveredServicesSummary,
                placeholder = "No GATT services discovered.",
                onCopy = { onCopyText("BLE GATT Services", bleConnection.discoveredServicesSummary) },
            )
        }
        if (diagnostics.bleLog.isNotBlank()) {
            DiagExpandableLogViewer(
                title = "BLE Probe Output",
                log = diagnostics.bleLog,
                placeholder = "No BLE probe logs.",
                onCopy = { onCopyText("BLE Probe Output", diagnostics.bleLog) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsbDiagnosticsSection(
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    usbEntries: ImmutableList<DiagEntry>,
    totalBufferCount: Int,
    hasActiveMediaSession: Boolean,
    liveViewStatusLabel: String,
    isProbeBusy: Boolean,
    redactSensitive: Boolean,
    actions: DiagnosticsActions,
    onCopyText: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(icon = Icons.Default.Usb, title = "USB & OTG Probes")
        DiagTelemetryGrid(
            rows = listOf(
                "USB Host" to if (connection.isUsbCameraConnected) (connection.usbCameraName ?: "Attached") else "Not attached",
                "Media Session" to if (hasActiveMediaSession) "OPEN" else "Idle",
                "Live View" to liveViewStatusLabel,
            ).toImmutableList(),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AlphaButton(text = "Inspect USB", icon = Icons.Default.Usb, enabled = !isProbeBusy, onClick = actions.onInspectUsb)
            AlphaButton(text = "Query USB PTP", enabled = !isProbeBusy, onClick = actions.onQueryUsbPtp)
            AlphaButton(text = "USB Readiness", enabled = !isProbeBusy, onClick = actions.onProbeUsbReadiness)
            AlphaButton(text = "Dump USB 0x9209", enabled = !isProbeBusy, onClick = actions.onProbePcRemote)
            AlphaButton(text = "Probe USB SD", icon = Icons.Default.SdStorage, enabled = !isProbeBusy, onClick = actions.onProbeUsbSd)
        }
        DiagEventStreamSection(
            title = "USB Events",
            entries = usbEntries,
            totalBufferCount = totalBufferCount,
            emptyText = "No USB diagnostics recorded in this session.",
            onCopyText = { text -> onCopyText("USB events", text) },
            redactSensitive = redactSensitive,
        )
        DiagExpandableLogViewer(
            title = "USB Probe Output",
            log = diagnostics.usbLog,
            placeholder = "No USB probe output yet.",
            initiallyExpanded = true,
            onCopy = { onCopyText("USB Probe Output", diagnostics.usbLog) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WifiDiagnosticsSection(
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    transferSettings: TransferSettings,
    wifiEntries: ImmutableList<DiagEntry>,
    totalBufferCount: Int,
    hasActiveMediaSession: Boolean,
    liveViewStatusLabel: String,
    cacheMb: Double,
    isProbeBusy: Boolean,
    redactSensitive: Boolean,
    actions: DiagnosticsActions,
    onCopyText: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(icon = Icons.Default.Wifi, title = "Wi-Fi, PTP/IP, SSH & Cache")
        val sshMode = if (transferSettings.useAccessAuthenSsh) {
            val userTag = if (transferSettings.sshUsername.isNotBlank()) "user set" else "no user"
            "Enabled ($userTag)"
        } else {
            "Off"
        }
        DiagTelemetryGrid(
            rows = listOf(
                "Active Wi-Fi" to (connection.activeWifiSsid ?: "Disconnected"),
                "Host IP Config" to transferSettings.wifiHostIp.ifBlank { "auto" },
                "PTP Transport" to (connection.activeWifiTransportLabel ?: "Not connected"),
                "SSH Auth" to sshMode,
                "SSH Pinned" to if (diagnostics.sshKnownHosts.isEmpty()) {
                    "0 hosts"
                } else {
                    "${diagnostics.sshKnownHosts.size}: ${diagnostics.sshKnownHosts.joinToString(", ")}"
                },
                "Sessions" to "Media=${if (hasActiveMediaSession) "OPEN" else "Idle"} · Live=$liveViewStatusLabel",
                "Thumb Cache" to "%.1f / 64.0 MB".format(Locale.US, cacheMb),
            ).toImmutableList(),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AlphaButton(text = "Test Wi-Fi Host", icon = Icons.Default.Wifi, enabled = !isProbeBusy, onClick = actions.onTestWifiHost)
            AlphaButton(text = "Wi-Fi Readiness", enabled = !isProbeBusy, onClick = actions.onProbeWifiReadiness)
            AlphaButton(text = "Dump Wi-Fi 0x9209", enabled = !isProbeBusy, onClick = actions.onProbeWifiProps)
            AlphaButton(text = "Probe Wi-Fi SD", icon = Icons.Default.SdStorage, enabled = !isProbeBusy, onClick = actions.onProbeWifiSd)
            AlphaButton(text = "Clear SSH Keys", onClick = actions.onClearSshKnownHosts)
            AlphaButton(text = "Clear Thumb Cache", icon = Icons.Default.DeleteOutline, onClick = actions.onClearThumbnailCache)
            AlphaButton(text = "Reset Sessions", enabled = !isProbeBusy, onClick = actions.onResetActiveSessions)
        }
        DiagEventStreamSection(
            title = "Wi-Fi / Media / Live Events",
            entries = wifiEntries,
            totalBufferCount = totalBufferCount,
            emptyText = "No Wi-Fi / PTP / Live / Media diagnostics recorded in this session.",
            onCopyText = { text -> onCopyText("Wi-Fi / Media / Live events", text) },
            redactSensitive = redactSensitive,
        )
        DiagExpandableLogViewer(
            title = "Wi-Fi / PTP Probe Output",
            log = diagnostics.ptpLog,
            placeholder = "No Wi-Fi / PTP probe output yet.",
            initiallyExpanded = true,
            onCopy = { onCopyText("Wi-Fi / PTP Probe Output", diagnostics.ptpLog) },
        )
    }
}

@Composable
private fun DiagnosticsExportModal(
    selectedCategory: DiagnosticsCategory,
    redactSensitive: Boolean,
    onToggleRedact: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onExport: (DiagnosticsCategory) -> Unit,
) {
    AlphaModal(
        title = "Export Diagnostics Log",
        onDismiss = onDismiss,
        footer = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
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
                    onCheckedChange = onToggleRedact,
                )
            }
            AlphaDivider()
            if (selectedCategory != DiagnosticsCategory.ALL) {
                AlphaButton(
                    text = "Export ${selectedCategory.label} Log Only",
                    icon = Icons.Default.IosShare,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onExport(selectedCategory) },
                )
            }
            AlphaButton(
                text = "Export Full Session Log (All)",
                icon = Icons.Default.IosShare,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onExport(DiagnosticsCategory.ALL) },
            )
        }
    }
}
