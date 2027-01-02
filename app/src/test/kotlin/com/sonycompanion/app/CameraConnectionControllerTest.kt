package com.sonycompanion.app

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.di.CameraPreferencesStore
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.viewmodel.CameraConnectionController
import com.sonycompanion.app.viewmodel.CameraConnectionHelpers
import com.sonycompanion.app.viewmodel.CameraSessionHost
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.ble.WifiHotspotCredentials
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.model.DiagnosticsSink
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetwork
import java.io.DataInputStream
import java.io.IOException
import java.io.PushbackInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    shadows = [
        SonyBleConnectorTest.FakeBluetoothDeviceShadow::class,
        SonyBleConnectorTest.FakeBluetoothGattShadow::class,
    ],
)
class CameraConnectionControllerTest {

    @Test
    fun `mergeBleHotspotCredentials preserves Shared Wi-Fi auto configuration`() {
        val autoShared = TransferSettings(
            wifiSsid = "",
            wifiPassword = "",
            wifiHostIp = "auto",
            useAccessAuthenSsh = true,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = autoShared,
            ssid = "DIRECT-SONY-6700",
            password = "secret-password",
        )
        assertEquals(autoShared, merged)
    }

    @Test
    fun `mergeBleHotspotCredentials preserves static Shared LAN IP when hotspot SSID is blank`() {
        val staticLan = TransferSettings(
            wifiSsid = "",
            wifiPassword = "",
            wifiHostIp = "192.168.1.50",
            useAccessAuthenSsh = true,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = staticLan,
            ssid = "DIRECT-SONY-6700",
            password = "secret-password",
        )
        assertEquals(staticLan, merged)
    }

    @Test
    fun `mergeBleHotspotCredentials populates credentials when default Direct AP IP has blank SSID`() {
        val defaultDirect = TransferSettings(
            wifiSsid = "",
            wifiPassword = "",
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = defaultDirect,
            ssid = "DIRECT-SONY-6700",
            password = "secret-password",
        )
        assertEquals("DIRECT-SONY-6700", merged.wifiSsid)
        assertEquals("secret-password", merged.wifiPassword)
        assertEquals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, merged.wifiHostIp)
    }

    @Test
    fun `mergeBleHotspotCredentials populates direct hotspot credentials and default camera IP`() {
        val direct = TransferSettings(
            wifiSsid = "DIRECT-OLD",
            wifiPassword = "old",
            wifiHostIp = "192.168.1.50",
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = direct,
            ssid = "DIRECT-NEW-A6700",
            password = "new-pass",
        )
        assertEquals("DIRECT-NEW-A6700", merged.wifiSsid)
        assertEquals("new-pass", merged.wifiPassword)
        assertEquals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, merged.wifiHostIp)
    }

    @Test
    fun `mergeBleHotspotCredentials ignores blank SSID and blank password`() {
        val existing = TransferSettings(
            wifiSsid = "DIRECT-KEEP",
            wifiPassword = "keep-password",
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = existing,
            ssid = "   ",
            password = "",
        )
        assertEquals("DIRECT-KEEP", merged.wifiSsid)
        assertEquals("keep-password", merged.wifiPassword)
    }

    @Test
    fun `resolveWakeWifiPassword preserves saved password only for matching SSID`() {
        val saved = TransferSettings(
            wifiSsid = "DIRECT-A6700",
            wifiPassword = "saved-password",
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        assertEquals(
            "saved-password",
            CameraConnectionHelpers.resolveWakeWifiPassword(
                WifiHotspotCredentials(ssid = "DIRECT-A6700", password = ""),
                saved,
            ),
        )
        assertNull(
            CameraConnectionHelpers.resolveWakeWifiPassword(
                WifiHotspotCredentials(ssid = "DIRECT-OTHER", password = ""),
                saved,
            ),
        )
        assertEquals(
            "fresh-password",
            CameraConnectionHelpers.resolveWakeWifiPassword(
                WifiHotspotCredentials(ssid = "DIRECT-OTHER", password = "fresh-password"),
                saved,
            ),
        )
    }

    @Test
    fun `isSupportedSonyCameraName covers Alpha ZV Cinema Line and Sony prefixes`() {
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("ILCE-6700"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("ilme-fx3"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("ZV-E10M2"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("DSC-RX100M7"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("Sony Alpha"))
        assertFalse(CameraConnectionController.isSupportedSonyCameraName("Canon EOS R5"))
        assertFalse(CameraConnectionController.isSupportedSonyCameraName(null))
    }

    @Test
    fun `disconnectWifiDirect aborts blocked turnOffCameraWifi when 2s timeout fires`() {
        val server = ServerSocket(PtpConstants.PTPIP_DEFAULT_PORT)
        val openSessionReceived = CountDownLatch(1)
        val clientClosed = CountDownLatch(1)
        val serverThread = thread(isDaemon = true) {
            server.use { srv ->
                val (cmdSock, cmdIn) = acceptNonProbeSocket(srv)
                val cmdOut = cmdSock.getOutputStream()
                readPtpPacket(cmdIn)
                cmdOut.write(
                    ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(16)
                        putInt(2) // PKT_INIT_COMMAND_ACK
                        putInt(12)
                        putInt(0)
                    }.array(),
                )
                cmdOut.flush()

                val (evtSock, evtIn) = acceptNonProbeSocket(srv)
                val evtOut = evtSock.getOutputStream()
                readPtpPacket(evtIn)
                evtOut.write(
                    ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(8)
                        putInt(4) // PKT_INIT_EVENT_ACK
                    }.array(),
                )
                evtOut.flush()

                try {
                    // Read OpenSession request and stall without replying until client aborts.
                    readPtpPacket(cmdIn)
                    openSessionReceived.countDown()
                    while (cmdIn.read() != -1) { /* wait for abortActiveSession() to close socket */ }
                    clientClosed.countDown()
                } catch (_: IOException) {
                    clientClosed.countDown()
                } finally {
                    runCatching { cmdSock.close() }
                    runCatching { evtSock.close() }
                }
            }
        }

        val app = ApplicationProvider.getApplicationContext<SonyCompanionApp>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = PtpIpSession(DiagnosticsSink.NoOp)
        val host = object : CameraSessionHost {
            override val app: SonyCompanionApp = app
            override val scope: CoroutineScope = scope
            override val dispatchers: AppDispatchers = AppDispatchers(
                io = Dispatchers.IO,
                default = Dispatchers.Default,
                main = Dispatchers.Default,
            )
            override val preferencesStore: CameraPreferencesStore = app.container.preferencesStore
            override val diagnosticsRecorder: DiagnosticsRecorder = app.container.diagnosticsRecorder
            override val bitmapStore: MediaBitmapStore = app.container.bitmapStore
            override val bleConnector: SonyBleConnector = app.container.bleConnector
            override val usbProbe: UsbPtpProbe = app.container.usbProbe
            override val usbSession: UsbPtpSession = app.container.usbSession
            override val ptpIpSession: PtpIpSession = session
            override val activeWifiNetwork: Network? = null
            override val hasActiveWifi: Boolean = true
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
            ): WifiPtpConfig = WifiPtpConfig(host = "127.0.0.1")

            override fun invalidateResolvedWifiHost() = Unit
            override fun getTransferSettings(): TransferSettings = TransferSettings(wifiHostIp = "127.0.0.1")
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
        val controller = CameraConnectionController(host)
        controller.setActiveWifiNetworkForTest(ShadowNetwork.newInstance(1))

        try {
            controller.disconnectWifiDirect()
            assertTrue("Expected OpenSession to reach mock server", openSessionReceived.await(2, TimeUnit.SECONDS))
            // 2s timeout must abort the blocked socket while turnOffCameraWifi is still waiting.
            assertTrue(
                "Expected 2s timeout to abort blocked turnOffCameraWifi promptly",
                clientClosed.await(3_500, TimeUnit.MILLISECONDS),
            )
            val deadline = System.currentTimeMillis() + 1_500L
            while (controller.connection.value.wifiStatusText != "Camera Wi-Fi turned off & disconnected" &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(25)
            }
            assertEquals(
                "Camera Wi-Fi turned off & disconnected",
                controller.connection.value.wifiStatusText,
            )
        } finally {
            controller.shutdown()
            session.abortActiveSession()
            scope.cancel()
            runCatching { server.close() }
            serverThread.join(1_000)
        }
    }

    private fun createStubHost(
        app: SonyCompanionApp,
        scope: CoroutineScope,
        dispatchers: AppDispatchers,
        bleConnector: SonyBleConnector = app.container.bleConnector,
        ptpIpSession: PtpIpSession = app.container.ptpIpSession,
    ): CameraSessionHost = object : CameraSessionHost {
        override val app: SonyCompanionApp = app
        override val scope: CoroutineScope = scope
        override val dispatchers: AppDispatchers = dispatchers
        override val preferencesStore: CameraPreferencesStore = app.container.preferencesStore
        override val diagnosticsRecorder: DiagnosticsRecorder = app.container.diagnosticsRecorder
        override val bitmapStore: MediaBitmapStore = app.container.bitmapStore
        override val bleConnector: SonyBleConnector = bleConnector
        override val usbProbe: UsbPtpProbe = app.container.usbProbe
        override val usbSession: UsbPtpSession = app.container.usbSession
        override val ptpIpSession: PtpIpSession = ptpIpSession
        override val activeWifiNetwork: Network? = null
        override val hasActiveWifi: Boolean = true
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
        ): WifiPtpConfig = WifiPtpConfig(host = "127.0.0.1")

        override fun invalidateResolvedWifiHost() = Unit
        override fun getTransferSettings(): TransferSettings = TransferSettings(wifiHostIp = "127.0.0.1")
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

    @Test
    fun `pairDiscoveredDevice defers save and LocationSyncService until bonded and cancel cleans up`() = runTest {
        SonyBleConnectorTest.FakeBluetoothState.reset()
        SonyBleConnectorTest.FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE
        val app = ApplicationProvider.getApplicationContext<SonyCompanionApp>()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        app.container.preferencesStore.clearSavedCamera()

        val testDispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = AppDispatchers(io = testDispatcher, default = testDispatcher, main = testDispatcher)
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val bleConnector = SonyBleConnector(app, dispatchers = dispatchers)
        val controller = CameraConnectionController(createStubHost(app, scope, dispatchers, bleConnector = bleConnector))

        try {
            val btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:10")
            val discovered = DiscoveredSonyBleDevice(
                address = "AA:BB:CC:DD:EE:10",
                name = "ILCE-6700",
                rssi = -50,
                manufacturerDataHex = "",
                device = device,
            )

            runCurrent()
            controller.pairDiscoveredDevice(discovered)
            runCurrent()

            // Before bonding succeeds, camera is not saved and LocationSyncService is not started.
            assertNull(controller.connection.value.savedCameraAddress)
            assertNull(app.container.preferencesStore.loadConnectionState().savedCameraAddress)
            assertNull(shadowOf(app).nextStartedService)
            assertEquals("AA:BB:CC:DD:EE:10", bleConnector.state.value.connectedAddress)

            // Cancelling pairing broadcasts BOND_NONE -> clears connectedAddress and closes GATT.
            SonyBleConnectorTest.FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE
            app.sendBroadcast(
                Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                    .putExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE),
            )
            ShadowLooper.idleMainLooper()
            runCurrent()

            assertNull(bleConnector.state.value.connectedAddress)
            assertEquals(1, SonyBleConnectorTest.FakeBluetoothState.closedCount)
            assertNull(controller.connection.value.savedCameraAddress)
            assertNull(shadowOf(app).nextStartedService)

            // Re-try pairing and tap Cancel (disconnectBle) directly before bond completes.
            controller.pairDiscoveredDevice(discovered)
            assertEquals("AA:BB:CC:DD:EE:10", bleConnector.state.value.connectedAddress)
            controller.disconnectBle()
            assertNull(bleConnector.state.value.connectedAddress)
            assertEquals(2, SonyBleConnectorTest.FakeBluetoothState.closedCount)
        } finally {
            controller.shutdown()
            bleConnector.release()
            scope.cancel()
        }
    }

    private fun acceptNonProbeSocket(srv: ServerSocket): Pair<Socket, DataInputStream> {
        while (true) {
            val sock = srv.accept()
            val pb = PushbackInputStream(sock.getInputStream())
            val firstByte = pb.read()
            if (firstByte < 0) {
                sock.close()
                continue
            }
            pb.unread(firstByte)
            return sock to DataInputStream(pb)
        }
    }

    private fun readPtpPacket(input: DataInputStream) {
        val hdr = ByteArray(8)
        input.readFully(hdr)
        val len = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN).int
        val body = ByteArray((len - 8).coerceAtLeast(0))
        if (body.isNotEmpty()) input.readFully(body)
    }
}
