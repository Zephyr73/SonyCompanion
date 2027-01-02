package com.sonycompanion.app

import android.app.Application
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Network
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sonycompanion.app.di.AppContainer
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.viewmodel.CameraConnectionController
import com.sonycompanion.app.viewmodel.CameraSessionHost
import com.sonycompanion.app.viewmodel.DiagnosticsController
import com.sonycompanion.app.viewmodel.LiveViewController
import com.sonycompanion.app.viewmodel.LooksController
import com.sonycompanion.app.viewmodel.TransferController
import com.sonycompanion.app.viewmodel.UpdateController
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Lightweight coordinator owning the dependency container, shared [CameraSessionHost] contract,
 * and feature controllers while exposing immutable UI state streams.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appInstance = application as SonyCompanionApp
    private val container: AppContainer = appInstance.container

    val bitmapStore: MediaBitmapStore = container.bitmapStore

    private val host: CameraSessionHost = object : CameraSessionHost {
        override val app: SonyCompanionApp get() = appInstance
        override val scope: CoroutineScope get() = viewModelScope
        override val dispatchers get() = container.dispatchers
        override val preferencesStore get() = container.preferencesStore
        override val diagnosticsRecorder get() = container.diagnosticsRecorder
        override val bitmapStore get() = this@MainViewModel.bitmapStore
        override val bleConnector get() = container.bleConnector
        override val usbProbe get() = container.usbProbe
        override val usbSession get() = container.usbSession
        override val ptpIpSession get() = container.ptpIpSession

        override val activeWifiNetwork: Network? get() = connectionController.activeWifiNetwork
        override val hasActiveWifi: Boolean get() = connectionController.hasActiveWifi
        override val isUsbCameraConnected: Boolean get() = connectionController.isUsbCameraConnected
        override val hasActiveMediaSession: Boolean get() = transferController.hasActiveSession
        override val liveViewStatusLabel: String get() = liveViewController.state.value.status.name

        override fun closeMediaSessionIfOpen() = transferController.closeSessionIfOpen()
        override suspend fun closeMediaSessionAndWait() = transferController.closeSessionAndWait()
        override suspend fun ensureRemoteSessionClosed() = liveViewController.ensureSessionClosed()
        override fun refreshUsbDeviceState() = connectionController.refreshUsbDeviceState()
        override fun onUsbDetached() {
            transferController.onUsbDetached()
            liveViewController.onUsbDetached()
        }
        override fun requestUsbPermission(
            usbManager: UsbManager,
            device: UsbDevice,
            onGranted: (() -> Unit)?,
            onDenied: (() -> Unit)?,
        ) = connectionController.requestUsbPermission(usbManager, device, onGranted, onDenied)

        override suspend fun resolveWifiPtpConfig(settings: TransferSettings, onProgress: (String) -> Unit): WifiPtpConfig =
            connectionController.resolveWifiPtpConfig(settings, onProgress)

        override fun invalidateResolvedWifiHost() = connectionController.invalidateResolvedWifiHost()

        override fun getTransferSettings(): TransferSettings = transferController.state.value.settings
        override suspend fun awaitTransferSettings(): TransferSettings = transferController.awaitLoadedSettings()
        override fun updateTransferSettings(updated: TransferSettings) = transferController.updateSettings(updated)
        override fun updateTransferSettingsPreservingSelection(transform: (TransferSettings) -> TransferSettings) =
            transferController.updateSettingsPreservingSelection(transform)

        override fun getConnectionSnapshot(): ConnectionUiState = connectionController.connection.value
        override fun releaseWifiNetwork() = connectionController.releaseWifiNetwork()
        override fun stopAllCameraConnections(disconnectBle: Boolean) =
            this@MainViewModel.stopAllCameraConnections(disconnectBle)

        override fun stopBleScan() = diagnosticsController.stopBleScan()
        override fun showStatusBanner(message: String) = diagnosticsController.showStatusBanner(message)
        override fun appendBleLog(body: String, title: String?) = diagnosticsController.appendBleLog(body, title)
        override fun appendUsbLog(body: String, title: String?) = diagnosticsController.appendUsbLog(body, title)
        override fun appendPtpLog(body: String, title: String?) = diagnosticsController.appendPtpLog(body, title)
    }

    internal val diagnosticsController = DiagnosticsController(host, container.bleScanner)
    internal val updateController = UpdateController(host)
    internal val looksController = LooksController(
        host,
        container.database.creativeLookDao(),
        container.database.pictureProfileDao(),
    )
    internal val transferController = TransferController(host)
    internal val liveViewController = LiveViewController(host)
    internal val connectionController = CameraConnectionController(host)

    val connection: StateFlow<ConnectionUiState> = connectionController.connection
    val bleConnection: StateFlow<BleConnectionState> = container.bleConnector.state
    val presets: StateFlow<ImmutableList<CreativeLookPreset>> = looksController.presets
    val pictureProfiles: StateFlow<ImmutableList<PictureProfilePreset>> = looksController.pictureProfiles
    val transfer: StateFlow<TransferUiState> = transferController.state
    val looks: StateFlow<CreativeLooksUiState> = looksController.state
    val diagnostics: StateFlow<DiagnosticsUiState> = diagnosticsController.state
    val diagnosticEntries: StateFlow<ImmutableList<DiagEntry>> = diagnosticsController.diagnosticEntries
    val updateState: StateFlow<AppUpdateUiState> = updateController.state
    val liveView: StateFlow<LiveViewUiState> = liveViewController.state
    val liveViewFrame: StateFlow<LiveViewFrameBitmap> = liveViewController.liveViewFrame

    init {
        looksController.seedStarterPresetsIfNeeded()
        transferController.refreshImportedFilenames()
        viewModelScope.launch {
            connection
                .map { it.activeWifiSsid != null }
                .distinctUntilChanged()
                .collect { wifiReady ->
                    if (wifiReady) {
                        liveViewController.onWifiBecameAvailable()
                    }
                }
        }
    }

    override fun onCleared() {
        container.ptpIpSession.abortActiveSession()
        transferController.shutdown()
        liveViewController.shutdown()
        connectionController.shutdown()
        super.onCleared()
    }

    private fun stopAllCameraConnections(disconnectBle: Boolean = false) {
        liveViewController.cancelJobs()
        transferController.closeSession()
        connectionController.releaseWifiNetwork()
        viewModelScope.launch {
            liveViewController.ensureSessionClosed()
        }
        if (disconnectBle) {
            container.bleConnector.disconnect()
            LocationSyncService.stop(appInstance)
        }
    }

    fun refreshUsbDeviceState() = connectionController.refreshUsbDeviceState()

    companion object {
        fun factory(application: SonyCompanionApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(application) as T
            }
    }
}
