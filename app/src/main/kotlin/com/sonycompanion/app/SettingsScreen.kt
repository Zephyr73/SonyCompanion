package com.sonycompanion.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import com.sonycompanion.app.ui.rememberPermissionFlow
import kotlin.coroutines.cancellation.CancellationException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonycompanion.app.di.SafTextIo
import com.sonycompanion.app.settings.AdvancedDiagnosticsView
import com.sonycompanion.app.settings.DiagnosticsActions
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.ble.SonyBleScanner
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.runCatchingCancellable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val EmptyDiagEntriesFlow: StateFlow<ImmutableList<DiagEntry>> = MutableStateFlow(persistentListOf())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAndDiagnosticsScreen(
    modifier: Modifier = Modifier,
    presetCount: Int,
    profileCount: Int = 0,
    connection: ConnectionUiState,
    diagnostics: DiagnosticsUiState,
    diagnosticsActions: DiagnosticsActions,
    bleConnection: BleConnectionState,
    updateState: AppUpdateUiState,
    transferSettings: TransferSettings = TransferSettings(),
    hasActiveMediaSession: Boolean = false,
    liveViewStatusLabel: String = "DISCONNECTED",
    diagnosticEntriesFlow: StateFlow<ImmutableList<DiagEntry>> = EmptyDiagEntriesFlow,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onRecheckInstallPermission: () -> Unit,
    onSaveUpdateToDownloads: () -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onForgetCamera: () -> Unit,
    onExportPresetsJson: suspend () -> String,
    onImportPresetsJson: (String) -> Unit,
    onOpenSetupGuide: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var inAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showForgetConfirm by rememberSaveable { mutableStateOf(false) }
    var pendingBlePermAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val bleConnectPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyList()
        }
    }
    val bleConnectPermFlow = rememberPermissionFlow(
        permissions = bleConnectPermissions,
        title = "Permission Required",
        rationaleMessage = "Nearby Devices permission is required to communicate with your paired Sony camera.",
        onGranted = {
            val action = pendingBlePermAction
            pendingBlePermAction = null
            action?.invoke()
        },
        onDeniedFeedback = { pendingBlePermAction = null },
    )

    fun runWithBleConnectPerm(action: () -> Unit) {
        if (AppPermissions.hasBleConnectPermission(context) || bleConnectPermissions.isEmpty()) {
            action()
        } else {
            pendingBlePermAction = action
            bleConnectPermFlow.launch()
        }
    }

    val bleScanPermFlow = rememberPermissionFlow(
        permissions = remember { SonyBleScanner.requiredRuntimePermissions() },
        title = "Nearby Devices Permission",
        rationaleMessage = "Nearby Devices permission is required to scan for nearby Sony cameras from Diagnostics.",
        onGranted = { diagnosticsActions.onStartBleScan() },
    )

    val gatedDiagnosticsActions = remember(diagnosticsActions, bleConnectPermFlow, bleScanPermFlow) {
        diagnosticsActions.copy(
            onStartBleScan = { bleScanPermFlow.launch() },
            onInspectBondedBle = { runWithBleConnectPerm(diagnosticsActions.onInspectBondedBle) },
            onWakeWifiViaBle = { runWithBleConnectPerm(diagnosticsActions.onWakeWifiViaBle) },
        )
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
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatchingCancellable {
                    val payload = onExportPresetsJson()
                    SafTextIo.writeUtf8(context, uri, payload)
                }.onSuccess {
                    diagnosticsActions.onShowBanner("Exported $presetCount look(s) and $profileCount profile(s).")
                }.onFailure { err ->
                    diagnosticsActions.onShowBanner("Export failed: ${err.message}")
                }
            }
        }
    }

    val importPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatchingCancellable {
                    SafTextIo.readUtf8(context, uri)
                }.onSuccess { raw ->
                    onImportPresetsJson(raw)
                }.onFailure { err ->
                    diagnosticsActions.onShowBanner("Import failed: ${err.message}")
                }
            }
        }
    }

    PredictiveBackHandler(enabled = inAdvancedDiagnostics) { progress ->
        try {
            progress.collect { }
            inAdvancedDiagnostics = false
        } catch (_: CancellationException) {
            // System predictive back cancelled by user
        }
    }

    Crossfade(
        targetState = inAdvancedDiagnostics,
        animationSpec = tween(160),
        modifier = modifier,
        label = "settingsDiagnosticsCrossfade",
    ) { showDiag ->
        if (showDiag) {
            val diagEntries by diagnosticEntriesFlow.collectAsStateWithLifecycle()
            AdvancedDiagnosticsView(
                modifier = Modifier.fillMaxSize(),
                bleConnection = bleConnection,
                connection = connection,
                diagnostics = diagnostics,
                transferSettings = transferSettings,
                hasActiveMediaSession = hasActiveMediaSession,
                liveViewStatusLabel = liveViewStatusLabel,
                entries = diagEntries,
                actions = gatedDiagnosticsActions,
                onBack = { inAdvancedDiagnostics = false },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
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
                            onClick = {
                                importPresetsLauncher.launch(
                                    arrayOf("application/json", "text/plain", "application/octet-stream"),
                                )
                            },
                        )
                    }
                }
                AlphaDivider()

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
                                val totalBackupCount = presetCount + profileCount
                                if (totalBackupCount > 0) {
                                    AlphaButton(
                                        text = "Export Backup ($totalBackupCount)",
                                        icon = Icons.Default.UploadFile,
                                        onClick = { exportPresetsLauncher.launch("sonycompanion-presets-backup.json") },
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
                                "BLE, USB, Wi-Fi/PTP, SSH keys, probes & logs",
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

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenSetupGuide)
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AlphaSectionLabel("Help")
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
                                "App & Camera Guide",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = SonyAlphaPalette.TextPrimary,
                            )
                            Text(
                                "Setup steps for BLE, Wi-Fi/SSH, Live View, Transfer & Looks",
                                fontSize = 12.sp,
                                color = SonyAlphaPalette.TextMuted,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open App & Camera Guide",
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
