package com.sonycompanion.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sonycompanion.core.model.CreativeLookPreset

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SonyCompanionTheme {
                SonyCompanionRoot()
            }
        }
    }
}

private enum class AppTab(val label: String) {
    CAMERA("Camera"),
    TRANSFER("Transfer"),
    LOOKS("Looks"),
    SETTINGS("Settings"),
}

@Composable
fun SonyCompanionRoot(vm: MainViewModel = viewModel()) {
    var selectedTab by remember { mutableStateOf(AppTab.CAMERA) }
    var editingPreset by remember { mutableStateOf<CreativeLookPreset?>(null) }
    var showWifiSettings by remember { mutableStateOf(false) }
    var showSetupGuide by remember { mutableStateOf(false) }

    val presets by vm.presets.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val bleConnection by vm.bleConnection.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val transfer by vm.transfer.collectAsStateWithLifecycle()
    val looks by vm.looks.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(diagnostics.statusBanner) {
        val msg = diagnostics.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearBanner()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SonyAlphaPalette.ObsidianBg),
    ) {
        // Minimal top camera bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.ObsidianBg)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "α",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = SonyAlphaPalette.AlphaOrange,
                    )
                    Text(
                        text = when (selectedTab) {
                            AppTab.CAMERA -> "SONY COMPANION"
                            AppTab.TRANSFER -> "TRANSFER"
                            AppTab.LOOKS -> "CREATIVE LOOKS"
                            AppTab.SETTINGS -> "SETTINGS"
                        },
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        color = SonyAlphaPalette.TextPrimary,
                    )
                }
                AlphaTextLink(
                    text = "GUIDE",
                    onClick = { showSetupGuide = true },
                )
            }
            AlphaDivider()
        }

        // Main screen body
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (selectedTab) {
                AppTab.CAMERA -> CameraHomeScreen(
                    modifier = Modifier.fillMaxSize(),
                    connection = connection,
                    bleConnection = bleConnection,
                    transferSettings = transfer.settings,
                    isScanningBle = diagnostics.isScanningBle,
                    discoveredDevices = diagnostics.bleDevices,
                    onStartBleScan = vm::startBleScan,
                    onStopBleScan = vm::stopBleScan,
                    onReconnectSaved = vm::reconnectSavedCamera,
                    onPairOrConnectDevice = vm::pairDiscoveredDevice,
                    onDisconnectBle = vm::disconnectBle,
                    onToggleGpsSync = vm::setGpsSyncEnabled,
                    onWakeWifiViaBle = vm::wakeAndJoinWifiViaBluetooth,
                    onDisconnectWifi = vm::disconnectWifiDirect,
                    onConnectWifiQr = vm::connectWifiFromQr,
                    onOpenWifiSettings = { showWifiSettings = true },
                    onOpenGuide = { showSetupGuide = true },
                )

                AppTab.TRANSFER -> TransferScreen(
                    modifier = Modifier.fillMaxSize(),
                    state = transfer,
                    onScanViaUsb = vm::scanSdCardViaUsb,
                    onScanViaWifi = vm::scanSdCardViaWifi,
                    onGroupByChange = vm::setGroupBy,
                    onUpdateSettings = vm::updateTransferSettings,
                    onToggleSelect = vm::toggleMediaSelection,
                    onToggleGroupSelect = vm::toggleGroupSelection,
                    onDownloadSelected = vm::downloadSelectedMedia,
                )

                AppTab.LOOKS -> CreativeLooksScreen(
                    modifier = Modifier.fillMaxSize(),
                    presets = presets,
                    looksState = looks,
                    connection = connection,
                    onSelectApplyTarget = vm::setLookApplyTarget,
                    onConfigureWifi = { showWifiSettings = true },
                    onWakeWifiViaBle = vm::wakeAndJoinWifiViaBluetooth,
                    onDisconnectWifi = vm::disconnectWifiDirect,
                    onImportFromCamera = {
                        vm.importCreativeLookFromCamera { imported ->
                            editingPreset = imported
                        }
                    },
                    onApply = vm::applyCreativeLookPreset,
                    onRevert = vm::revertCameraLook,
                    onResetDefaults = vm::resetCreativeLookToDefaults,
                    onDismissStatus = vm::clearLookStatus,
                    onEdit = { editingPreset = it },
                    onDuplicate = vm::duplicatePreset,
                    onToggleFavorite = vm::toggleFavorite,
                    onDelete = { vm.deletePreset(it.id) },
                )

                AppTab.SETTINGS -> SettingsAndDiagnosticsScreen(
                    modifier = Modifier.fillMaxSize(),
                    presetCount = presets.size,
                    connection = connection,
                    diagnostics = diagnostics,
                    bleConnection = bleConnection,
                    updateState = updateState,
                    onCheckForUpdates = vm::checkForUpdates,
                    onDownloadUpdate = vm::downloadAndInstallUpdate,
                    onToggleAutoConnect = vm::setAutoConnectEnabled,
                    onForgetCamera = vm::forgetSavedCamera,
                    onOpenGuide = { showSetupGuide = true },
                    onExportPresetsJson = vm::exportBackupJson,
                    onImportPresetsJson = vm::importBackupJson,
                    onInspectUsb = vm::inspectUsb,
                    onQueryUsbPtp = vm::queryUsbPtpDeviceInfo,
                    onProbePcRemote = vm::probePcRemoteProperties,
                    onProbeWifiProps = vm::probeCreativeLookOverWifiForDiagnostics,
                    onWakeWifiViaBle = vm::wakeAndJoinWifiViaBluetooth,
                    onBuildDiagnosticsReport = vm::buildDiagnosticsReport,
                )
            }

            if (selectedTab == AppTab.LOOKS) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                        .size(48.dp)
                        .background(SonyAlphaPalette.AlphaOrange)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .clickable { editingPreset = CreativeLookPreset(name = "New Look") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "New Creative Look",
                        tint = Color.White,
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // Sharp Sony bottom navigation bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .navigationBarsPadding(),
        ) {
            AlphaDivider()
            Row(modifier = Modifier.fillMaxWidth()) {
                AppTab.entries.forEach { tab ->
                    val selected = selectedTab == tab
                    val icon = when (tab) {
                        AppTab.CAMERA -> Icons.Default.Bluetooth
                        AppTab.TRANSFER -> Icons.Default.PhotoLibrary
                        AppTab.LOOKS -> Icons.Default.Palette
                        AppTab.SETTINGS -> Icons.Default.Settings
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedTab = tab }
                            .background(if (selected) SonyAlphaPalette.PanelElevated else SonyAlphaPalette.PanelDark),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(if (selected) SonyAlphaPalette.AlphaOrange else Color.Transparent),
                        )
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.label,
                                modifier = Modifier.size(19.dp),
                                tint = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                            )
                            Text(
                                text = tab.label.uppercase(),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (selected) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
                            )
                        }
                    }
                }
            }
        }
    }

    editingPreset?.let { preset ->
        CreativeLookEditorDialog(
            initial = preset,
            onDismiss = { editingPreset = null },
            onSave = { updated ->
                vm.savePreset(updated)
                editingPreset = null
            },
            onSaveAndApply = { updated ->
                vm.savePreset(updated)
                editingPreset = null
                vm.applyCreativeLookPreset(updated)
            },
        )
    }

    if (showWifiSettings) {
        WifiTransferPromptDialog(
            initial = transfer.settings,
            confirmLabel = "Save",
            onDismiss = { showWifiSettings = false },
            onConnect = { updated ->
                showWifiSettings = false
                vm.updateTransferSettings(updated)
            },
        )
    }

    if (showSetupGuide) {
        CameraSetupGuideDialog(onDismiss = { showSetupGuide = false })
    }
}
