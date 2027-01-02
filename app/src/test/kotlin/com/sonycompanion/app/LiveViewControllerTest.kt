package com.sonycompanion.app

import android.graphics.Bitmap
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
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.PtpEndpoint
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.PtpResult
import com.sonycompanion.core.ptp.SonyRemoteCapabilities
import com.sonycompanion.core.ptp.SonyRemoteSession
import com.sonycompanion.core.ptp.SonyRemoteStatus
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveViewControllerTest {

    private lateinit var testScope: CoroutineScope
    private lateinit var controller: LiveViewController
    private lateinit var fakeHost: CameraSessionHost
    private var hasWifiFlag = false
    private var resolveCalls = 0
    private var stopAllCalls = 0
    private var resolveGate = CompletableDeferred<WifiPtpConfig>()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<SonyCompanionApp>()
        val dispatcher = UnconfinedTestDispatcher()
        testScope = CoroutineScope(SupervisorJob() + dispatcher)
        hasWifiFlag = false
        resolveCalls = 0
        stopAllCalls = 0
        resolveGate = CompletableDeferred()

        fakeHost = object : CameraSessionHost {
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
            override fun stopAllCameraConnections(disconnectBle: Boolean) {
                stopAllCalls += 1
            }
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

    private fun validTestJpeg(): ByteArray {
        val bmp = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun `long exposure 0x200F busy frames do not stop camera connections while real disconnect does`() = runBlocking {
        val jpegFrame = validTestJpeg()
        val frameCalls = AtomicInteger(0)
        val triggerDrop = AtomicBoolean(false)
        val endpoint = object : PtpEndpoint {
            override val label: String = "Wi-Fi (192.168.122.1)"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                when (opCode) {
                    PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                    PtpConstants.OP_GET_OBJECT -> {
                        if (triggerDrop.get()) throw EOFException("camera powered off")
                        val n = frameCalls.incrementAndGet()
                        if (n <= 2) PtpResult(PtpConstants.RESP_OK, jpegFrame) else PtpResult(PtpConstants.RESP_ACCESS_DENIED, null)
                    }
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val session = SonyRemoteSession(fakeHost.diagnosticsRecorder)
        val customController = LiveViewController(fakeHost, session)
        try {
            val caps = SonyRemoteCapabilities(transportLabel = "Wi-Fi (192.168.122.1)", cameraModel = "ILCE-6700")
            assertTrue(session.connect { endpoint to caps }.isSuccess)
            assertTrue(session.startLiveView().isSuccess)

            val busyDeadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < busyDeadline && frameCalls.get() < 10) {
                Thread.sleep(20L)
            }
            assertEquals(0, stopAllCalls)
            assertEquals(SonyRemoteStatus.STREAMING, session.state.value.status)

            triggerDrop.set(true)
            val dropDeadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < dropDeadline && stopAllCalls == 0) {
                Thread.sleep(20L)
            }
            assertEquals(1, stopAllCalls)
            assertEquals(SonyRemoteStatus.ERROR, session.state.value.status)
        } finally {
            customController.shutdown()
        }
    }

    @Test
    fun `onUsbDetached disconnects active USB Live View but preserves active Wi-Fi Live View`() = runBlocking {
        val jpegFrame = validTestJpeg()
        fun fakeEndpoint(label: String) = object : PtpEndpoint {
            override val label: String = label
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                when (opCode) {
                    PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO -> PtpResult(PtpConstants.RESP_OK, ByteArray(8))
                    PtpConstants.OP_GET_OBJECT -> PtpResult(PtpConstants.RESP_OK, jpegFrame)
                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        // Wi-Fi Live View must NOT disconnect on unrelated USB detach
        val wifiSession = SonyRemoteSession(fakeHost.diagnosticsRecorder)
        val wifiController = LiveViewController(fakeHost, wifiSession)
        try {
            val wifiCaps = SonyRemoteCapabilities(transportLabel = "Wi-Fi (192.168.122.1)", cameraModel = "ILCE-6700")
            assertTrue(wifiSession.connect { fakeEndpoint("Wi-Fi") to wifiCaps }.isSuccess)
            assertTrue(wifiSession.startLiveView().isSuccess)
            wifiController.onUsbDetached()
            assertEquals(SonyRemoteStatus.STREAMING, wifiSession.state.value.status)
        } finally {
            wifiController.shutdown()
        }

        // USB Live View MUST disconnect immediately on USB detach when no Sony USB device remains
        val usbSession = SonyRemoteSession(fakeHost.diagnosticsRecorder)
        val usbController = LiveViewController(fakeHost, usbSession)
        try {
            val usbCaps = SonyRemoteCapabilities(transportLabel = "USB (ILCE-6700)", cameraModel = "ILCE-6700")
            assertTrue(usbSession.connect { fakeEndpoint("USB") to usbCaps }.isSuccess)
            assertTrue(usbSession.startLiveView().isSuccess)
            usbController.onUsbDetached()
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && usbSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                Thread.sleep(15L)
            }
            assertEquals(SonyRemoteStatus.DISCONNECTED, usbSession.state.value.status)
            assertEquals("USB camera disconnected.", usbController.state.value.errorText)
        } finally {
            usbController.shutdown()
        }
    }

    @Test
    fun `triggerShutter surfaces AF warning when focus fails and half-press toggle updates UI state`() = runBlocking {
        val s1Down = AtomicBoolean(false)
        var failFocus = true
        fun propsBytes(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(3).putInt(0).array())
            // 0x500A = AF-S (0x0002)
            out.write(
                ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_FOCUS_MODE.toShort())
                    putShort(0x0004)
                    put(1); put(1); putShort(0x0002); putShort(0x0002); put(0)
                }.array(),
            )
            // 0xD213 = 3 (NotFocused) or 2 (Focused) while S1 down
            val ind = if (!s1Down.get()) 1 else if (failFocus) 3 else 2
            out.write(
                ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_FOCUS_INDICATION.toShort())
                    putShort(0x0002)
                    put(0); put(1); put(ind.toByte()); put(ind.toByte()); put(0)
                }.array(),
            )
            // 0xD249 = 717 (unchanged)
            out.write(
                ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(PtpConstants.DPC_SONY_REMAINING_SHOTS.toShort())
                    putShort(0x0006)
                    put(0); put(2); putInt(717); putInt(717); put(0)
                }.array(),
            )
            return out.toByteArray()
        }

        val endpoint = object : PtpEndpoint {
            override val label: String = "Wi-Fi"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                if (opCode == PtpConstants.OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO) {
                    PtpResult(PtpConstants.RESP_OK, propsBytes())
                } else {
                    PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int {
                if (opCode == PtpConstants.OP_SONY_SET_CONTROL_DEVICE_B && params.firstOrNull() == PtpConstants.CTRL_SONY_S1_SHUTTER) {
                    val btn = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                    s1Down.set(btn == PtpConstants.CTRL_BUTTON_DOWN)
                }
                return PtpConstants.RESP_OK
            }

            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int =
                PtpConstants.RESP_OK
            override fun setEventListener(listener: ((Int) -> Unit)?) = Unit
            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        val session = SonyRemoteSession(fakeHost.diagnosticsRecorder)
        val customController = LiveViewController(fakeHost, session)
        try {
            assertTrue(session.connect { endpoint to SonyRemoteCapabilities("Wi-Fi", cameraModel = "ILCE-6700") }.isSuccess)
            assertEquals("AF-S", customController.state.value.focusMode?.displayValue)

            // AF fails to lock -> non-silent UI error instead of silent nothing
            customController.triggerShutter()
            val warnDeadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < warnDeadline && customController.state.value.errorText == null) {
                Thread.sleep(15L)
            }
            assertTrue(customController.state.value.errorText.orEmpty().contains("AF did not lock"))

            // Half-press toggle engages S1 and reflects locked state in UI
            failFocus = false
            customController.triggerHalfPressFocus()
            val hpDeadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < hpDeadline &&
                (!customController.state.value.isHalfPressActive || customController.state.value.halfPressFocusLocked != true)
            ) {
                Thread.sleep(15L)
            }
            assertTrue(customController.state.value.isHalfPressActive)
            assertEquals(true, customController.state.value.halfPressFocusLocked)
        } finally {
            customController.shutdown()
        }
    }
}
