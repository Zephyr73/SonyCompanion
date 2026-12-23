package com.sonycompanion.app

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.di.CameraPreferencesStore
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.viewmodel.CameraSessionHost
import com.sonycompanion.app.viewmodel.LiveViewController
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveViewControllerTest {

    private lateinit var testScope: CoroutineScope
    private lateinit var controller: LiveViewController
    private var hasWifiFlag = false
    private var resolveCalls = 0
    private var resolveGate = CompletableDeferred<WifiPtpConfig>()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<SonyCompanionApp>()
        val dispatcher = UnconfinedTestDispatcher()
        testScope = CoroutineScope(SupervisorJob() + dispatcher)
        hasWifiFlag = false
        resolveCalls = 0
        resolveGate = CompletableDeferred()

        val fakeHost = object : CameraSessionHost {
            override val app: SonyCompanionApp = app
            override val scope: CoroutineScope = testScope
            override val dispatchers: AppDispatchers = AppDispatchers(
                io = dispatcher,
                default = dispatcher,
                main = dispatcher,
            )
            override val preferencesStore: CameraPreferencesStore = app.container.preferencesStore
            override val diagnosticsRecorder: DiagnosticsRecorder = app.container.diagnosticsRecorder
            override val bitmapStore: MediaBitmapStore = app.container.bitmapStore
            override val bleConnector: SonyBleConnector = app.container.bleConnector
            override val usbProbe: UsbPtpProbe = app.container.usbProbe
            override val usbSession: UsbPtpSession = app.container.usbSession
            override val ptpIpSession: PtpIpSession = app.container.ptpIpSession

            override val activeWifiNetwork: Network? = null
            override val hasActiveWifi: Boolean get() = hasWifiFlag
            override val isUsbCameraConnected: Boolean = false
            override val hasActiveMediaSession: Boolean = false
            override val liveViewStatusLabel: String = "DISCONNECTED"

            override fun closeMediaSessionIfOpen() = Unit
            override suspend fun closeMediaSessionAndWait() = Unit
            override suspend fun ensureRemoteSessionClosed() = Unit
            override fun refreshUsbDeviceState() = Unit
            override fun onUsbDetached() = Unit
            override fun requestUsbPermission(
                usbManager: UsbManager,
                device: UsbDevice,
                onGranted: (() -> Unit)?,
                onDenied: (() -> Unit)?,
            ) = Unit

            override suspend fun resolveWifiPtpConfig(
                settings: TransferSettings,
                onProgress: (String) -> Unit,
            ): WifiPtpConfig {
                resolveCalls += 1
                return resolveGate.await()
            }

            override fun invalidateResolvedWifiHost() = Unit
            override fun getTransferSettings(): TransferSettings = TransferSettings(wifiSsid = "DIRECT-TEST:ILCE-6700")
            override suspend fun awaitTransferSettings(): TransferSettings = getTransferSettings()
            override fun updateTransferSettings(updated: TransferSettings) = Unit
            override fun updateTransferSettingsPreservingSelection(transform: (TransferSettings) -> TransferSettings) = Unit
            override fun getConnectionSnapshot(): ConnectionUiState = ConnectionUiState()
            override fun releaseWifiNetwork() = Unit
            override fun stopAllCameraConnections(disconnectBle: Boolean) = Unit
            override fun stopBleScan() = Unit
            override fun showStatusBanner(message: String) = Unit
            override fun appendBleLog(body: String, title: String?) = Unit
            override fun appendUsbLog(body: String, title: String?) = Unit
            override fun appendPtpLog(body: String, title: String?) = Unit
        }
        controller = LiveViewController(fakeHost)
    }

    @After
    fun tearDown() {
        controller.shutdown()
        testScope.cancel()
    }

    @Test
    fun `leaving live tab mid-join clears isBusy and unblocks auto-connect`() {
        controller.setLiveTabActive(true)
        controller.connectOverWifi()

        assertEquals(1, resolveCalls)
        assertTrue(controller.state.value.isBusy)

        // Switching to Connect cancels the pending join; loading state must clear cleanly.
        controller.setLiveTabActive(false)
        assertFalse(controller.state.value.isBusy)
        assertEquals(LiveViewController.STANDBY_STATUS_TEXT, controller.state.value.statusText)

        // Returning to Live after Wi-Fi connects must auto-start a fresh connection attempt.
        hasWifiFlag = true
        controller.setLiveTabActive(true)
        assertEquals(2, resolveCalls)
        assertTrue(controller.state.value.isBusy)
    }

    @Test
    fun `onWifiBecameAvailable auto-connects while live tab is visible`() {
        controller.setLiveTabActive(true)
        assertEquals(0, resolveCalls)

        hasWifiFlag = true
        controller.onWifiBecameAvailable()
        assertEquals(1, resolveCalls)
        assertTrue(controller.state.value.isBusy)
    }
}
