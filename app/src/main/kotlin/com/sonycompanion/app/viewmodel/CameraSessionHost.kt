package com.sonycompanion.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Network
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.SonyCompanionApp
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.di.CameraPreferencesStore
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.CoroutineScope
import java.io.File

/**
 * Shared helper for inspecting and clearing TOFU-pinned SSH host keys (`ssh_known_hosts`).
 */
internal object SshKnownHostsStore {
    private const val FILENAME = "ssh_known_hosts"

    fun file(context: Context): File = File(context.filesDir, FILENAME)

    fun readHostSummaries(context: Context): List<String> {
        val target = file(context)
        if (!target.exists()) return emptyList()
        return runCatching {
            target.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith('#') }
                .map { line ->
                    val parts = line.split(Regex("""\s+"""))
                    val host = parts.getOrNull(0).orEmpty()
                    val keyType = parts.getOrNull(1)
                    if (!keyType.isNullOrBlank()) "$host ($keyType)" else host
                }
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context): Boolean {
        val target = file(context)
        return target.exists() && runCatching { target.delete() }.getOrDefault(false)
    }
}

/**
 * Shared coordinator surface allowing domain controllers to share single-session PTP locking,
 * USB permission handling, Wi-Fi/SSH config resolution, and diagnostics logging without coupling.
 */
internal interface CameraSessionHost {
    val app: SonyCompanionApp
    val scope: CoroutineScope
    val dispatchers: AppDispatchers
    val preferencesStore: CameraPreferencesStore
    val diagnosticsRecorder: DiagnosticsRecorder
    val bitmapStore: MediaBitmapStore
    val bleConnector: SonyBleConnector
    val usbProbe: UsbPtpProbe
    val usbSession: UsbPtpSession
    val ptpIpSession: PtpIpSession

    val activeWifiNetwork: Network?
    val hasActiveWifi: Boolean
    val isUsbCameraConnected: Boolean
    val hasActiveMediaSession: Boolean
    val liveViewStatusLabel: String

    fun closeMediaSessionIfOpen()
    suspend fun closeMediaSessionAndWait()
    suspend fun ensureRemoteSessionClosed()
    suspend fun prepareExclusivePtpSession() {
        closeMediaSessionAndWait()
        ensureRemoteSessionClosed()
    }

    fun refreshUsbDeviceState()
    fun onUsbDetached()
    fun requestUsbPermission(
        usbManager: UsbManager,
        device: UsbDevice,
        onGranted: (() -> Unit)? = null,
        onDenied: (() -> Unit)? = null,
    )

    /**
     * Refreshes attached USB state, verifies a Sony device is present, and requests runtime
     * permission when needed before invoking [onReady].
     */
    fun withUsbDevice(
        noDeviceMessage: String,
        onUnavailable: (String) -> Unit,
        onRequestingPermission: () -> Unit = {},
        onPermissionDenied: () -> Unit = { onUnavailable("USB permission denied.") },
        onReady: (UsbDevice) -> Unit,
    ) {
        refreshUsbDeviceState()
        val sonyDev = usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            onUnavailable(noDeviceMessage)
            return
        }
        val usbManager = app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            onRequestingPermission()
            requestUsbPermission(
                usbManager = usbManager,
                device = sonyDev,
                onGranted = { onReady(sonyDev) },
                onDenied = onPermissionDenied,
            )
            return
        }
        onReady(sonyDev)
    }
    suspend fun resolveWifiPtpConfig(settings: TransferSettings, onProgress: (String) -> Unit = {}): WifiPtpConfig
    fun invalidateResolvedWifiHost()

    fun getTransferSettings(): TransferSettings
    suspend fun awaitTransferSettings(): TransferSettings
    fun updateTransferSettings(updated: TransferSettings)
    fun updateTransferSettingsPreservingSelection(transform: (TransferSettings) -> TransferSettings)
    fun getConnectionSnapshot(): ConnectionUiState

    fun releaseWifiNetwork()
    fun stopAllCameraConnections(disconnectBle: Boolean = false)

    fun stopBleScan()
    fun showStatusBanner(message: String)
    fun appendBleLog(body: String, title: String? = null)
    fun appendUsbLog(body: String, title: String? = null)
    fun appendPtpLog(body: String, title: String? = null)
}
