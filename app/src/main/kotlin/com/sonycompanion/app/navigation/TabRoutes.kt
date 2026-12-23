package com.sonycompanion.app.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonycompanion.app.CameraHomeScreen
import com.sonycompanion.app.CreativeLooksScreen
import com.sonycompanion.app.LiveViewScreen
import com.sonycompanion.app.LooksSection
import com.sonycompanion.app.MainViewModel
import com.sonycompanion.app.SettingsAndDiagnosticsScreen
import com.sonycompanion.app.TransferScreen
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.settings.DiagnosticsActions
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun CameraTabRoute(
    vm: MainViewModel,
    onOpenWifiSettings: () -> Unit,
) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val bleConnection by vm.bleConnection.collectAsStateWithLifecycle()
    val transferSettingsFlow = remember(vm) {
        vm.transfer.map { it.settings }.distinctUntilChanged()
    }
    val transferSettings by transferSettingsFlow.collectAsStateWithLifecycle(initialValue = TransferSettings())
    val bleScanFlow = remember(vm) {
        vm.diagnostics.map { it.isScanningBle to it.bleDevices }.distinctUntilChanged()
    }
    val bleScanState by bleScanFlow.collectAsStateWithLifecycle(
        initialValue = false to persistentListOf(),
    )
    val (isScanningBle, discoveredDevices) = bleScanState

    CameraHomeScreen(
        modifier = Modifier.fillMaxSize(),
        connection = connection,
        bleConnection = bleConnection,
        transferSettings = transferSettings,
        isScanningBle = isScanningBle,
        discoveredDevices = discoveredDevices,
        onStartBleScan = vm.diagnosticsController::startBleScan,
        onStopBleScan = vm.diagnosticsController::stopBleScan,
        onReconnectSaved = vm.connectionController::reconnectSavedCamera,
        onPairOrConnectDevice = vm.connectionController::pairDiscoveredDevice,
        onDisconnectBle = vm.connectionController::disconnectBle,
        onToggleGpsSync = vm.connectionController::setGpsSyncEnabled,
        onWakeWifiViaBle = vm.connectionController::wakeAndJoinWifiViaBluetooth,
        onConnectConfiguredWifi = vm.connectionController::connectConfiguredWifi,
        onDisconnectWifi = vm.connectionController::disconnectWifiDirect,
        onConnectWifiQr = vm.connectionController::connectWifiFromQr,
        onOpenWifiSettings = onOpenWifiSettings,
    )
}

@Composable
internal fun LiveTabRoute(
    vm: MainViewModel,
    onOpenSetupGuide: () -> Unit = {},
) {
    val liveView by vm.liveView.collectAsStateWithLifecycle()
    val isUsbAttachedFlow = remember(vm) {
        vm.connection.map { it.isUsbCameraConnected }.distinctUntilChanged()
    }
    val isUsbAttached by isUsbAttachedFlow.collectAsStateWithLifecycle(initialValue = false)

    LiveViewScreen(
        modifier = Modifier.fillMaxSize(),
        state = liveView,
        frameFlow = vm.liveViewFrame,
        isUsbAttached = isUsbAttached,
        onConnectWifi = vm.liveViewController::connectOverWifi,
        onConnectUsb = vm.liveViewController::connectOverUsb,
        onDisconnect = vm.liveViewController::disconnect,
        onToggleGrid = vm.liveViewController::toggleGrid,
        onSelectPropPicker = vm.liveViewController::selectPropPicker,
        onSetPropValue = vm.liveViewController::setPropValue,
        onSetPhotoVideoMode = vm.liveViewController::setPhotoVideoMode,
        onTriggerShutter = vm.liveViewController::triggerShutter,
        onToggleMovieRec = vm.liveViewController::toggleMovieRecording,
        onTapToFocus = vm.liveViewController::tapToFocus,
        onHalfPressFocus = vm.liveViewController::triggerHalfPressFocus,
        onOpenSetupGuide = onOpenSetupGuide,
    )
}

@Composable
internal fun TransferTabRoute(
    vm: MainViewModel,
    onNavigateToConnect: () -> Unit,
) {
    val transfer by vm.transfer.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()

    TransferScreen(
        modifier = Modifier.fillMaxSize(),
        state = transfer,
        connection = connection,
        bitmapStore = vm.bitmapStore,
        onNavigateToCamera = onNavigateToConnect,
        onRefreshUsb = vm.connectionController::refreshUsbDeviceState,
        onScanViaUsb = vm.transferController::scanSdCardViaUsb,
        onScanViaWifi = vm.transferController::scanSdCardViaWifi,
        onGroupByChange = vm.transferController::setGroupBy,
        onToggleSortOrder = vm.transferController::toggleSortOrder,
        onUpdateSettings = vm.transferController::updateSettings,
        onToggleSelect = vm.transferController::toggleMediaSelection,
        onToggleGroupSelect = vm.transferController::toggleGroupSelection,
        onClearSelection = vm.transferController::clearSelection,
        onDownloadSelected = vm.transferController::downloadSelectedMedia,
        onOpenViewer = vm.transferController::openMediaViewer,
        onCloseViewer = vm.transferController::closeMediaViewer,
        onLoadViewerDetails = vm.transferController::loadViewerDetails,
        onDownloadSingle = vm.transferController::downloadSingleItem,
        onVisibleHandlesChanged = vm.transferController::onVisibleMediaHandlesChanged,
    )
}

@Composable
internal fun LooksTabRoute(
    vm: MainViewModel,
    onNavigateToConnect: () -> Unit,
    onEditPreset: (CreativeLookPreset) -> Unit,
    onEditProfile: (PictureProfilePreset) -> Unit,
) {
    val presets by vm.presets.collectAsStateWithLifecycle()
    val pictureProfiles by vm.pictureProfiles.collectAsStateWithLifecycle()
    val looks by vm.looks.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()

    CreativeLooksScreen(
        modifier = Modifier.fillMaxSize(),
        presets = presets,
        pictureProfiles = pictureProfiles,
        looksState = looks,
        connection = connection,
        onSelectSection = vm.looksController::setActiveSection,
        onSelectApplyTarget = vm.looksController::setLookApplyTarget,
        onNavigateToCamera = onNavigateToConnect,
        onRefreshUsb = vm.connectionController::refreshUsbDeviceState,
        onImportFromCamera = {
            if (looks.activeSection == LooksSection.PICTURE_PROFILES) {
                vm.looksController.importPictureProfileFromCamera(onEditProfile)
            } else {
                vm.looksController.importCreativeLookFromCamera(onEditPreset)
            }
        },
        onApplyLook = vm.looksController::applyCreativeLookPreset,
        onRevertLook = vm.looksController::revertCameraLook,
        onResetLookDefaults = vm.looksController::resetCreativeLookToDefaults,
        onEditLook = onEditPreset,
        onDuplicateLook = vm.looksController::duplicatePreset,
        onToggleFavoriteLook = vm.looksController::toggleFavorite,
        onDeleteLook = { vm.looksController.deletePreset(it.id) },
        onApplyProfile = vm.looksController::applyPictureProfilePreset,
        onRevertProfile = vm.looksController::revertCameraProfile,
        onResetProfileOff = vm.looksController::resetPictureProfileToOff,
        onEditProfile = onEditProfile,
        onDuplicateProfile = vm.looksController::duplicatePictureProfile,
        onToggleFavoriteProfile = vm.looksController::togglePictureProfileFavorite,
        onDeleteProfile = { vm.looksController.deletePictureProfile(it.id) },
        onDismissStatus = vm.looksController::clearLookStatus,
        onDismissBlocker = vm.looksController::clearBlocker,
        onCheckCameraReadiness = vm.looksController::checkCameraReadiness,
        onInvalidateReadiness = vm.looksController::invalidateCameraReadiness,
        onRetryBlocked = vm.looksController::retryBlockedOperation,
        onDisablePpAndRetry = vm.looksController::disablePictureProfileAndRetryLook,
        onDisableHlgAndRetry = vm.looksController::disableHlgStillAndRetry,
        onApplyBlockedProfileOnSlot = vm.looksController::applyBlockedProfileOnSlot,
    )
}

@Composable
internal fun SettingsTabRoute(
    vm: MainViewModel,
    onOpenSetupGuide: () -> Unit = {},
) {
    val presetCountFlow = remember(vm) {
        vm.presets.map { it.size }.distinctUntilChanged()
    }
    val presetCount by presetCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val profileCountFlow = remember(vm) {
        vm.pictureProfiles.map { it.size }.distinctUntilChanged()
    }
    val profileCount by profileCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val connection by vm.connection.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val bleConnection by vm.bleConnection.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val transferSettingsFlow = remember(vm) {
        vm.transfer.map { it.settings }.distinctUntilChanged()
    }
    val transferSettings by transferSettingsFlow.collectAsStateWithLifecycle(initialValue = TransferSettings())
    val liveViewStatusFlow = remember(vm) {
        vm.liveView.map { it.status.name }.distinctUntilChanged()
    }
    val liveViewStatusLabel by liveViewStatusFlow.collectAsStateWithLifecycle(initialValue = "DISCONNECTED")
    val diagnosticsActions = remember(vm) {
        DiagnosticsActions(
            onInspectUsb = vm.diagnosticsController::inspectUsb,
            onQueryUsbPtp = vm.diagnosticsController::queryUsbPtpDeviceInfo,
            onProbeUsbReadiness = vm.diagnosticsController::probeUsbReadinessAndLookMap,
            onProbePcRemote = vm.diagnosticsController::probePcRemoteProperties,
            onProbeUsbSd = vm.diagnosticsController::probeUsbContentsProtocolForDiagnostics,
            onTestWifiHost = vm.diagnosticsController::testWifiHostDiscovery,
            onProbeWifiReadiness = vm.diagnosticsController::probeWifiReadinessAndLookMap,
            onProbeWifiProps = vm.diagnosticsController::probeCreativeLookOverWifiForDiagnostics,
            onProbeWifiSd = vm.diagnosticsController::probeWifiContentsProtocolForDiagnostics,
            onStartBleScan = vm.diagnosticsController::startBleScan,
            onStopBleScan = vm.diagnosticsController::stopBleScan,
            onInspectBondedBle = vm.diagnosticsController::inspectBondedBleDevices,
            onWakeWifiViaBle = vm.connectionController::wakeAndJoinWifiViaBluetooth,
            onClearSshKnownHosts = vm.diagnosticsController::clearSshKnownHosts,
            onResetActiveSessions = vm.diagnosticsController::resetActiveCameraSessions,
            onCancelActiveProbe = vm.diagnosticsController::cancelActiveProbe,
            onBuildDiagnosticsReport = vm.diagnosticsController::buildDiagnosticsReport,
            onClearDiagnostics = vm.diagnosticsController::clearDiagnosticsLogs,
            onClearThumbnailCache = vm.diagnosticsController::clearThumbnailCache,
            onRefreshStats = vm.diagnosticsController::refreshCacheStats,
            onShowBanner = vm.diagnosticsController::showStatusBanner,
        )
    }

    SettingsAndDiagnosticsScreen(
        modifier = Modifier.fillMaxSize(),
        presetCount = presetCount,
        profileCount = profileCount,
        connection = connection,
        diagnostics = diagnostics,
        diagnosticsActions = diagnosticsActions,
        transferSettings = transferSettings,
        hasActiveMediaSession = vm.transferController.hasActiveSession,
        liveViewStatusLabel = liveViewStatusLabel,
        diagnosticEntriesFlow = vm.diagnosticEntries,
        bleConnection = bleConnection,
        updateState = updateState,
        onCheckForUpdates = vm.updateController::checkForUpdates,
        onDownloadUpdate = vm.updateController::downloadAndInstallUpdate,
        onRecheckInstallPermission = vm.updateController::recheckInstallPermissionAndRetry,
        onSaveUpdateToDownloads = vm.updateController::savePendingUpdateToDownloads,
        onToggleAutoConnect = vm.connectionController::setAutoConnectEnabled,
        onForgetCamera = vm.connectionController::forgetSavedCamera,
        onExportPresetsJson = vm.looksController::exportBackupJson,
        onImportPresetsJson = vm.looksController::importBackupJson,
        onOpenSetupGuide = onOpenSetupGuide,
    )
}
