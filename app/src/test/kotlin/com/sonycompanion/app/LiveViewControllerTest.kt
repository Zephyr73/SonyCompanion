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

    @Test
    fun `P mode shows real 0x5007 aperture and 0x5010 EV, switching to Auto updates without freeze, and EV revert restores 0x5010`() =
        runBlocking {
            var modeRaw = 0x0001_0002 // P
            var fRaw = 280 // F2.8
            var fEn = 2 // DisplayOnly in P
            var ssRaw = 0x0001_0028 // 1/40
            var ssEn = 2
            var evRaw = 300 // +0.3
            var evEn = 1 // Writable in P
            var isoEn = 1
            var rejectPropSet = false

            fun putUint16Prop(out: ByteArrayOutputStream, code: Int, gs: Int, en: Int, cur: Int, enums: List<Int> = emptyList()) {
                val size = 11 + if (enums.isNotEmpty()) 2 + enums.size * 2 else 0
                out.write(
                    ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putShort(code.toShort()); putShort(0x0004)
                        put(gs.toByte()); put(en.toByte())
                        putShort(cur.toShort()); putShort(cur.toShort())
                        if (enums.isEmpty()) {
                            put(0)
                        } else {
                            put(2); putShort(enums.size.toShort())
                            enums.forEach { putShort(it.toShort()) }
                        }
                    }.array(),
                )
            }

            fun putInt16Prop(out: ByteArrayOutputStream, code: Int, gs: Int, en: Int, cur: Int, enums: List<Int> = emptyList()) {
                val size = 11 + if (enums.isNotEmpty()) 2 + enums.size * 2 else 0
                out.write(
                    ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putShort(code.toShort()); putShort(0x0003)
                        put(gs.toByte()); put(en.toByte())
                        putShort(cur.toShort()); putShort(cur.toShort())
                        if (enums.isEmpty()) {
                            put(0)
                        } else {
                            put(2); putShort(enums.size.toShort())
                            enums.forEach { putShort(it.toShort()) }
                        }
                    }.array(),
                )
            }

            fun putUint32Prop(out: ByteArrayOutputStream, code: Int, gs: Int, en: Int, cur: Int, enums: List<Int> = emptyList()) {
                val size = 15 + if (enums.isNotEmpty()) 2 + enums.size * 4 else 0
                out.write(
                    ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putShort(code.toShort()); putShort(0x0006)
                        put(gs.toByte()); put(en.toByte())
                        putInt(cur); putInt(cur)
                        if (enums.isEmpty()) {
                            put(0)
                        } else {
                            put(2); putShort(enums.size.toShort())
                            enums.forEach { putInt(it) }
                        }
                    }.array(),
                )
            }

            fun propsBytes(): ByteArray {
                val out = ByteArrayOutputStream()
                out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(7).putInt(0).array())
                putUint32Prop(out, PtpConstants.DPC_SONY_EXPOSURE_PROGRAM, 1, 2, modeRaw)
                putUint16Prop(out, PtpConstants.DPC_F_NUMBER, 1, fEn, fRaw, listOf(280, 400, 560))
                putUint16Prop(out, PtpConstants.DPC_SONY_F_NUMBER, 0, 1, 1) // bogus a6700 0xD20C = 1
                putUint32Prop(out, PtpConstants.DPC_SONY_SHUTTER_SPEED, 1, ssEn, ssRaw, listOf(0x0001_0028, 0x0001_007D))
                putInt16Prop(out, PtpConstants.DPC_EXPOSURE_COMP, 1, evEn, evRaw, listOf(-300, 0, 300, 700))
                // bogus a6700 0xD20E = UINT8 13
                out.write(
                    ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putShort(PtpConstants.DPC_SONY_EXPOSURE_COMP.toShort()); putShort(0x0002)
                        put(0); put(1); put(13); put(13); put(0)
                    }.array(),
                )
                putUint32Prop(out, PtpConstants.DPC_SONY_ISO, 1, isoEn, 0x00FF_FFFF, listOf(0x00FF_FFFF, 400, 800))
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

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                    if (rejectPropSet) PtpConstants.RESP_DEVICE_BUSY else PtpConstants.RESP_OK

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

                // 1. P mode: DisplayOnly 0x5007 shows real F2.8 (NOT F0 from 0xD20C); 0x5010 EV is editable and shows +0.3
                assertEquals("P", customController.state.value.modeLabel)
                assertEquals("F2.8", customController.state.value.aperture?.displayValue)
                assertEquals(PtpConstants.DPC_F_NUMBER, customController.state.value.aperture?.propCode)
                assertFalse(customController.state.value.aperture?.isEditable ?: true)
                assertEquals("+0.3", customController.state.value.exposureComp?.displayValue)
                assertEquals(PtpConstants.DPC_EXPOSURE_COMP, customController.state.value.exposureComp?.propCode)
                assertTrue(customController.state.value.exposureComp?.isEditable == true)

                // 2. Rejected optimistic EV write on 0x5010 reverts cleanly back to +0.3
                rejectPropSet = true
                customController.setPropValue(PtpConstants.DPC_EXPOSURE_COMP, 0x0003, 700L)
                val revDeadline = System.currentTimeMillis() + 2_000L
                while (System.currentTimeMillis() < revDeadline && customController.state.value.errorText == null) {
                    Thread.sleep(15L)
                }
                assertEquals("+0.3", customController.state.value.exposureComp?.displayValue)
                assertTrue(customController.state.value.errorText.orEmpty().contains("0x2019"))

                // 3. Dial switched P -> Auto where ALL props are DisplayOnly (editablePropCodes empty):
                // HUD must NOT freeze on P / F2.8 / 1/40!
                modeRaw = 0x0004_8000 // Auto
                fRaw = 560 // F5.6
                ssRaw = 0x0001_007D // 1/125
                evRaw = 0
                evEn = 2
                isoEn = 2
                assertTrue(session.refreshProperties().isSuccess)
                val autoDeadline = System.currentTimeMillis() + 1_500L
                while (System.currentTimeMillis() < autoDeadline && customController.state.value.modeLabel != "Auto") {
                    Thread.sleep(15L)
                }
                assertEquals("Auto", customController.state.value.modeLabel)
                assertEquals("F5.6", customController.state.value.aperture?.displayValue)
                assertEquals("1/125", customController.state.value.shutterSpeed?.displayValue)
                assertEquals("±0.0", customController.state.value.exposureComp?.displayValue)
                assertFalse(customController.state.value.exposureComp?.isEditable ?: true)
                assertFalse(customController.state.value.iso?.isEditable ?: true)

                // 4. While S1 half-press is active and props dip to DisplayOnly, strip keeps editability AND live values still update!
                modeRaw = 0x0001_0002 // back to P (editable EV/ISO)
                evEn = 1
                isoEn = 1
                fRaw = 280
                assertTrue(session.refreshProperties().isSuccess)
                val pAgainDeadline = System.currentTimeMillis() + 1_500L
                while (System.currentTimeMillis() < pAgainDeadline && customController.state.value.modeLabel != "P") {
                    Thread.sleep(15L)
                }
                assertTrue(customController.state.value.iso?.isEditable == true)

                rejectPropSet = false
                assertTrue(session.setHalfPress(true).isSuccess)
                evEn = 2
                isoEn = 2
                fRaw = 400 // F4 metered during S1
                assertTrue(session.refreshProperties().isSuccess)
                val s1Deadline = System.currentTimeMillis() + 1_500L
                while (System.currentTimeMillis() < s1Deadline &&
                    customController.state.value.aperture?.displayValue != "F4"
                ) {
                    Thread.sleep(15L)
                }
                assertEquals("F4", customController.state.value.aperture?.displayValue)
                assertTrue("Editable strip must not flicker off during S1 half-press", customController.state.value.iso?.isEditable == true)
            } finally {
                customController.shutdown()
            }
        }
}
