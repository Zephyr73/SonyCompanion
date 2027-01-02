package com.sonycompanion.app

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.di.CameraPreferencesStore
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.viewmodel.CameraSessionHost
import com.sonycompanion.app.viewmodel.TransferController
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaSessionActor
import com.sonycompanion.core.ptp.MediaSessionSource
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.PtpEndpoint
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.PtpResult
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
import org.robolectric.util.ReflectionHelpers
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransferControllerTest {

    private lateinit var app: SonyCompanionApp
    private lateinit var testScope: CoroutineScope
    private lateinit var dispatchers: AppDispatchers
    private lateinit var mediaActor: MediaSessionActor
    private lateinit var controller: TransferController
    private lateinit var fakeHost: CameraSessionHost
    private var resolveGate = CompletableDeferred<WifiPtpConfig>()
    private var fakeUsbDevice: UsbDevice? = null

    private fun loopbackConfig(port: Int): WifiPtpConfig {
        val redirectingFactory = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun connect(endpoint: SocketAddress?, timeout: Int) {
                    val targetPort = (endpoint as? InetSocketAddress)?.port ?: 0
                    if (targetPort == PtpConstants.SSH_ACCESS_AUTHEN_PORT) {
                        throw IOException("SSH disabled in loopback test")
                    }
                    super.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), timeout)
                }
            }

            override fun createSocket(host: String?, p: Int): Socket = Socket("127.0.0.1", port)
            override fun createSocket(host: String?, p: Int, localHost: InetAddress?, localPort: Int): Socket =
                Socket("127.0.0.1", port, localHost, localPort)
            override fun createSocket(host: InetAddress?, p: Int): Socket = Socket("127.0.0.1", port)
            override fun createSocket(address: InetAddress?, p: Int, localAddress: InetAddress?, localPort: Int): Socket =
                Socket("127.0.0.1", port, localAddress, localPort)
        }
        return WifiPtpConfig(host = "127.0.0.1", useAccessAuthenSsh = false, socketFactory = redirectingFactory)
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val dispatcher = UnconfinedTestDispatcher()
        testScope = CoroutineScope(SupervisorJob() + dispatcher)
        dispatchers = AppDispatchers(io = dispatcher, default = dispatcher, main = dispatcher)
        resolveGate = CompletableDeferred()
        fakeUsbDevice = null

        mediaActor = MediaSessionActor(app.container.bitmapStore.thumbnailCache, app.container.diagnosticsRecorder)
        fakeHost = object : CameraSessionHost {
            override val app: SonyCompanionApp = this@TransferControllerTest.app
            override val scope: CoroutineScope = testScope
            override val dispatchers: AppDispatchers = this@TransferControllerTest.dispatchers
            override val preferencesStore: CameraPreferencesStore = app.container.preferencesStore
            override val diagnosticsRecorder: DiagnosticsRecorder = app.container.diagnosticsRecorder
            override val bitmapStore: MediaBitmapStore = app.container.bitmapStore
            override val bleConnector: SonyBleConnector = app.container.bleConnector
            override val usbProbe: UsbPtpProbe = app.container.usbProbe
            override val usbSession: UsbPtpSession = app.container.usbSession
            override val ptpIpSession: PtpIpSession = app.container.ptpIpSession

            override val activeWifiNetwork: Network? = null
            override val hasActiveWifi: Boolean = false
            override val isUsbCameraConnected: Boolean = false
            override val hasActiveMediaSession: Boolean get() = controller.hasActiveSession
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

            override fun withUsbDevice(
                noDeviceMessage: String,
                onUnavailable: (String) -> Unit,
                onRequestingPermission: () -> Unit,
                onPermissionDenied: () -> Unit,
                onReady: (UsbDevice) -> Unit,
            ) {
                val dev = fakeUsbDevice
                if (dev == null) {
                    onUnavailable(noDeviceMessage)
                } else {
                    onReady(dev)
                }
            }

            override suspend fun resolveWifiPtpConfig(
                settings: TransferSettings,
                onProgress: (String) -> Unit,
            ): WifiPtpConfig = resolveGate.await()

            override fun invalidateResolvedWifiHost() = Unit
            override fun getTransferSettings(): TransferSettings = TransferSettings()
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
        controller = TransferController(fakeHost, mediaActor)
    }

    @After
    fun tearDown() {
        controller.shutdown()
        testScope.cancel()
    }

    @Test
    fun `putBoundedPreviewVersion evicts eldest entry past capacity 5 and updates recency`() {
        var map = emptyMap<Int, Int>()
        for (handle in 1..5) {
            map = TransferController.putBoundedPreviewVersion(map, handle, handle * 10)
        }
        assertEquals(5, map.size)

        // Touch handle 1 so handle 2 becomes eldest before inserting handle 6.
        map = TransferController.putBoundedPreviewVersion(map, 1, 15)
        map = TransferController.putBoundedPreviewVersion(map, 6, 60)

        assertEquals(5, map.size)
        assertTrue(1 in map)
        assertEquals(15, map[1])
        assertFalse(2 in map)
        assertTrue(6 in map)
    }

    @Test
    fun `putBoundedPreviewVersion keeps monotonic max version for same handle`() {
        val initial = TransferController.putBoundedPreviewVersion(emptyMap(), 42, 3)
        val downgraded = TransferController.putBoundedPreviewVersion(initial, 42, 1)
        assertEquals(3, downgraded[42])
    }

    @Test
    fun `closeSession while Wi-Fi scan awaits resolveWifiPtpConfig clears isScanning`() {
        controller.scanSdCardViaWifi(TransferSettings(wifiSsid = "DIRECT-TEST:ILCE-6700"))
        assertTrue(controller.state.value.isScanning)

        controller.closeSession()
        assertFalse(controller.state.value.isScanning)
        assertEquals("", controller.state.value.statusText)
    }

    @Test
    fun `closeSession and closeSessionAndWait during active background catalog scan clear isScanning`() = runBlocking {
        val objectInfo = buildMinimalJpegObjectInfo("DSC00001.JPG", sizeBytes = 4)
        val scanStarted = CountDownLatch(1)
        val releaseScan = CountDownLatch(1)
        LoopbackPtpServer(
            onGetObjectInfo = {
                // Flat GetObjectHandles skips GetObjectInfo during openMediaEndpoint(), so the 1st call is catalogScanner.step().
                scanStarted.countDown()
                releaseScan.await(5, TimeUnit.SECONDS)
                objectInfo
            },
        ).use { server ->
            resolveGate.complete(loopbackConfig(server.port))
            controller.scanSdCardViaWifi(TransferSettings(wifiHostIp = "127.0.0.1"))
            assertTrue("Background catalog scan did not start", scanStarted.await(5, TimeUnit.SECONDS))
            assertTrue(controller.state.value.isScanning)

            controller.closeSession()
            releaseScan.countDown()
            assertFalse(controller.state.value.isScanning)
            assertEquals("", controller.state.value.statusText)
        }

        // Repeat with closeSessionAndWait()
        val scanStarted2 = CountDownLatch(1)
        val releaseScan2 = CountDownLatch(1)
        resolveGate = CompletableDeferred()
        LoopbackPtpServer(
            onGetObjectInfo = {
                scanStarted2.countDown()
                releaseScan2.await(5, TimeUnit.SECONDS)
                objectInfo
            },
        ).use { server ->
            resolveGate.complete(loopbackConfig(server.port))
            controller.scanSdCardViaWifi(TransferSettings(wifiHostIp = "127.0.0.1"))
            assertTrue("Second background catalog scan did not start", scanStarted2.await(5, TimeUnit.SECONDS))
            assertTrue(controller.state.value.isScanning)

            val releaser = thread(isDaemon = true) {
                Thread.sleep(50L)
                releaseScan2.countDown()
            }
            controller.closeSessionAndWait()
            releaser.join(1_000L)
            assertFalse(controller.state.value.isScanning)
            assertEquals("", controller.state.value.statusText)
        }
    }

    @Test
    fun `closeSession and closeSessionAndWait during in-flight download clear isDownloading`() = runBlocking {
        val objectInfo = buildMinimalJpegObjectInfo("DSC00001.JPG", sizeBytes = 4)
        val downloadStarted = CountDownLatch(1)
        val releaseDownload = CountDownLatch(1)
        val item = CameraMediaItem(
            objectHandle = 100,
            filename = "DSC00001.JPG",
            objectFormat = 0x3801,
            sizeBytes = 4L,
            width = 100,
            height = 100,
            captureDateRaw = "",
            kind = CameraMediaKind.JPEG,
        )

        LoopbackPtpServer(
            onGetObjectInfo = { objectInfo },
            onGetObject = {
                downloadStarted.countDown()
                releaseDownload.await(5, TimeUnit.SECONDS)
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            },
        ).use { server ->
            resolveGate.complete(loopbackConfig(server.port))
            controller.scanSdCardViaWifi(TransferSettings(wifiHostIp = "127.0.0.1"))
            awaitCondition { !controller.state.value.isScanning && controller.state.value.items.isNotEmpty() }

            controller.downloadSingleItem(item)
            assertTrue("Download did not start", downloadStarted.await(5, TimeUnit.SECONDS))
            assertTrue(controller.state.value.isDownloading)

            controller.closeSession()
            releaseDownload.countDown()
            assertFalse(controller.state.value.isDownloading)
            assertEquals("", controller.state.value.downloadProgressText)
        }

        // Repeat with closeSessionAndWait()
        val downloadStarted2 = CountDownLatch(1)
        val releaseDownload2 = CountDownLatch(1)
        resolveGate = CompletableDeferred()
        LoopbackPtpServer(
            onGetObjectInfo = { objectInfo },
            onGetObject = {
                downloadStarted2.countDown()
                releaseDownload2.await(5, TimeUnit.SECONDS)
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            },
        ).use { server ->
            resolveGate.complete(loopbackConfig(server.port))
            controller.scanSdCardViaWifi(TransferSettings(wifiHostIp = "127.0.0.1"))
            awaitCondition { !controller.state.value.isScanning && controller.state.value.items.isNotEmpty() }

            controller.downloadSingleItem(item)
            assertTrue("Second download did not start", downloadStarted2.await(5, TimeUnit.SECONDS))
            assertTrue(controller.state.value.isDownloading)

            val releaser = thread(isDaemon = true) {
                Thread.sleep(50L)
                releaseDownload2.countDown()
            }
            controller.closeSessionAndWait()
            releaser.join(1_000L)
            assertFalse(controller.state.value.isDownloading)
            assertEquals("", controller.state.value.downloadProgressText)
        }
    }

    @Test
    fun `closeSession during loadViewerDetails clears isViewerLoading`() = runBlocking {
        val objectInfo = buildMinimalJpegObjectInfo("DSC00002.JPG", sizeBytes = 4)
        val viewerStarted = CountDownLatch(1)
        val releaseViewer = CountDownLatch(1)
        LoopbackPtpServer(
            onGetObjectInfo = { objectInfo },
            onGetObject = {
                viewerStarted.countDown()
                releaseViewer.await(5, TimeUnit.SECONDS)
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            },
        ).use { server ->
            resolveGate.complete(loopbackConfig(server.port))
            controller.scanSdCardViaWifi(TransferSettings(wifiHostIp = "127.0.0.1"))
            awaitCondition { !controller.state.value.isScanning && controller.state.value.items.isNotEmpty() }

            controller.loadViewerDetails(100)
            assertTrue("Viewer load did not start", viewerStarted.await(5, TimeUnit.SECONDS))
            assertTrue(controller.state.value.isViewerLoading)

            controller.closeSession()
            releaseViewer.countDown()
            assertFalse(controller.state.value.isViewerLoading)
        }
    }

    @Test
    fun `onUsbDetached while scanning surfaces disconnect message and clears isScanning`() = runBlocking {
        val actorEntered = CountDownLatch(1)
        val releaseActor = CountDownLatch(1)
        mediaActor.startSession(
            openEndpoint = {
                object : PtpEndpoint {
                    override val label: String = "Blocker"
                    override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                        PtpResult(PtpConstants.RESP_OK, null)
                    override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                        PtpConstants.RESP_OK
                    override fun streamData(
                        opCode: Short,
                        params: IntArray,
                        destination: OutputStream,
                        onProgress: (Long) -> Unit,
                    ): Int = PtpConstants.RESP_OK
                    override fun closeQuietly() = Unit
                    override fun close() = Unit
                } to MediaSessionSource.LegacyPtp(null, listOf(100))
            },
            onCatalogUpdate = { _, _, _ -> },
            onCatalogComplete = {},
            onCatalogError = {},
            onThumbnailLoaded = { _, _ -> },
        )
        // Hold the actor thread inside an immediate task so USB scan stays in isScanning=true.
        val blockerJob = launchBlockingHolder(mediaActor, actorEntered, releaseActor)
        assertTrue(actorEntered.await(5, TimeUnit.SECONDS))

        fakeUsbDevice = ReflectionHelpers.newInstance(UsbDevice::class.java)
        controller.scanSdCardViaUsb()
        assertEquals(TransferMethod.USB, controller.state.value.activeMethod)
        assertTrue(controller.state.value.isScanning)

        controller.onUsbDetached()
        releaseActor.countDown()
        blockerJob.cancel()

        assertFalse(controller.state.value.isScanning)
        assertFalse(controller.state.value.isDownloading)
        assertEquals("USB camera disconnected.", controller.state.value.statusText)
        assertEquals("", controller.state.value.downloadProgressText)
    }

    @Test
    fun `closeSessionIfOpen followed immediately by closeSessionAndWait waits for endpoint close`() = runBlocking {
        val closeQuietlyDone = AtomicBoolean(false)
        val socketClosed = AtomicBoolean(false)
        mediaActor.reattachEndpoint {
            object : PtpEndpoint {
                override val label: String = "SlowClose"
                override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                    PtpResult(PtpConstants.RESP_OK, null)

                override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                    PtpConstants.RESP_OK

                override fun streamData(
                    opCode: Short,
                    params: IntArray,
                    destination: OutputStream,
                    onProgress: (Long) -> Unit,
                ): Int = PtpConstants.RESP_OK

                override fun closeQuietly() {
                    Thread.sleep(100)
                    closeQuietlyDone.set(true)
                }

                override fun close() {
                    socketClosed.set(true)
                }
            } to MediaSessionSource.LegacyPtp(devInfo = null, handles = emptyList())
        }
        assertTrue(controller.hasActiveSession)

        controller.closeSessionIfOpen()
        assertFalse(controller.hasActiveSession)
        controller.closeSessionAndWait()

        assertTrue("Expected closeQuietly to finish before closeSessionAndWait returned", closeQuietlyDone.get())
        assertTrue("Expected socket close to finish before closeSessionAndWait returned", socketClosed.get())
    }

    private fun launchBlockingHolder(
        actor: MediaSessionActor,
        entered: CountDownLatch,
        release: CountDownLatch,
    ): kotlinx.coroutines.Job {
        val job = kotlinx.coroutines.Job()
        thread(isDaemon = true) {
            runBlocking(job) {
                actor.downloadObjects(
                    items = listOf(
                        CameraMediaItem(
                            objectHandle = 999,
                            filename = "BLOCK.JPG",
                            objectFormat = 0x3801,
                            sizeBytes = 4L,
                            width = 100,
                            height = 100,
                            captureDateRaw = "",
                            kind = CameraMediaKind.JPEG,
                        ),
                    ),
                    onItemStart = { _, _ ->
                        entered.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    },
                    saveItem = { _, _ -> Result.success(Unit) },
                )
            }
        }
        return job
    }

    private fun awaitCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(15L)
        }
        assertTrue("Timed out waiting for condition", predicate())
    }

    private fun buildMinimalJpegObjectInfo(filename: String, sizeBytes: Int): ByteArray {
        val nameWithNull = "$filename\u0000"
        val nameChars = nameWithNull.length
        val fixedSize = 52
        val total = fixedSize + 1 + nameChars * 2 + 1 + 1
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x00010001) // storageId
            putShort(0x3801) // format EXIF/JPEG
            putShort(0) // protection
            putInt(sizeBytes) // compressed size
            putShort(0) // thumb format
            putInt(0) // thumb compressed size
            putInt(0) // thumb pix width
            putInt(0) // thumb pix height
            putInt(100) // image pix width
            putInt(100) // image pix height
            putInt(24) // image bit depth
            putInt(0) // parent object
            putShort(0) // association type
            putInt(0) // association desc
            putInt(0) // sequence number
            put(nameChars.toByte())
            nameWithNull.forEach { putShort(it.code.toShort()) }
            put(0) // capture date empty
            put(0) // modification date empty
        }.array()
    }

    private class LoopbackPtpServer(
        private val onGetObjectInfo: () -> ByteArray? = { null },
        private val onGetObject: () -> ByteArray? = { null },
    ) : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort

        @Volatile
        private var closed = false
        private val worker: Thread = thread(isDaemon = true, name = "LoopbackPtpServer") {
            serve()
        }

        private fun serve() {
            var cmdSock: Socket? = null
            var evtSock: Socket? = null
            try {
                var cmdIn: DataInputStream? = null
                var cmdOut: OutputStream? = null
                while (!closed && cmdIn == null) {
                    val candidate = server.accept()
                    val candidateIn = DataInputStream(candidate.getInputStream())
                    try {
                        readPacket(candidateIn) // InitCommandRequest (ignore TCP probe connects that close immediately)
                        cmdSock = candidate
                        cmdIn = candidateIn
                        cmdOut = candidate.getOutputStream()
                        writePacket(cmdOut, 2, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array())
                    } catch (_: EOFException) {
                        runCatching { candidate.close() }
                    }
                }
                val activeIn = cmdIn ?: return
                val activeOut = cmdOut ?: return

                evtSock = server.accept()
                val evtIn = DataInputStream(evtSock.getInputStream())
                val evtOut = evtSock.getOutputStream()
                readPacket(evtIn) // InitEventRequest
                writePacket(evtOut, 4, ByteArray(0))

                while (!closed) {
                    val (type, payload) = readPacket(activeIn)
                    if (type != 6) continue // PKT_CMD_REQUEST
                    val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
                    buf.int // dataPhaseInfo
                    val opCode = buf.short
                    val txId = buf.int
                    when (opCode) {
                        PtpConstants.OP_OPEN_SESSION,
                        PtpConstants.OP_CLOSE_SESSION,
                        PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE,
                        -> sendCmdResponse(activeOut, txId, PtpConstants.RESP_OK)
                        PtpConstants.OP_GET_DEVICE_INFO -> sendCmdResponse(activeOut, txId, PtpConstants.RESP_OPERATION_NOT_SUPPORTED)
                        PtpConstants.OP_GET_STORAGE_IDS -> {
                            val data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                                .putInt(1).putInt(0x00010001).array()
                            sendDataAndResponse(activeOut, txId, data, PtpConstants.RESP_OK)
                        }
                        PtpConstants.OP_GET_OBJECT_HANDLES -> {
                            val data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                                .putInt(1).putInt(100).array()
                            sendDataAndResponse(activeOut, txId, data, PtpConstants.RESP_OK)
                        }
                        PtpConstants.OP_GET_OBJECT_INFO -> {
                            val data = onGetObjectInfo()
                            if (data != null) {
                                sendDataAndResponse(activeOut, txId, data, PtpConstants.RESP_OK)
                            } else {
                                sendCmdResponse(activeOut, txId, PtpConstants.RESP_GENERAL_ERROR)
                            }
                        }
                        PtpConstants.OP_GET_OBJECT -> {
                            val data = onGetObject()
                            if (data != null) {
                                sendDataAndResponse(activeOut, txId, data, PtpConstants.RESP_OK)
                            } else {
                                sendCmdResponse(activeOut, txId, PtpConstants.RESP_GENERAL_ERROR)
                            }
                        }
                        else -> sendCmdResponse(activeOut, txId, PtpConstants.RESP_OK)
                    }
                }
            } catch (_: Throwable) {
                // Closed by test teardown.
            } finally {
                runCatching { evtSock?.close() }
                runCatching { cmdSock?.close() }
            }
        }

        private fun readPacket(input: DataInputStream): Pair<Int, ByteArray> {
            val header = ByteArray(8)
            input.readFully(header)
            val hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val len = hb.int
            val type = hb.int
            val payload = ByteArray(len - 8)
            if (payload.isNotEmpty()) input.readFully(payload)
            return type to payload
        }

        private fun writePacket(out: OutputStream, type: Int, payload: ByteArray) {
            val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(8 + payload.size)
                .putInt(type)
                .put(payload)
                .array()
            out.write(buf)
            out.flush()
        }

        private fun sendDataAndResponse(out: OutputStream, txId: Int, data: ByteArray, respCode: Int) {
            val start = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(txId).putLong(data.size.toLong()).array()
            writePacket(out, 9, start) // PKT_START_DATA
            val end = ByteBuffer.allocate(4 + data.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(txId).put(data).array()
            writePacket(out, 12, end) // PKT_END_DATA
            sendCmdResponse(out, txId, respCode)
        }

        private fun sendCmdResponse(out: OutputStream, txId: Int, respCode: Int) {
            val payload = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(respCode.toShort()).putInt(txId).array()
            writePacket(out, 7, payload) // PKT_CMD_RESPONSE
        }

        override fun close() {
            closed = true
            runCatching { server.close() }
            worker.join(1_000L)
        }
    }
}
