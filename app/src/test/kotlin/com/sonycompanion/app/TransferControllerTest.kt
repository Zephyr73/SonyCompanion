package com.sonycompanion.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.sonycompanion.core.ptp.HeifContainer
import com.sonycompanion.core.ptp.HeifInfo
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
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
import java.util.concurrent.atomic.AtomicInteger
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

    @Test
    fun `loadViewerDetails falls back to paired ARW embedded JPEG when 422 HIF cannot decode under JPEG_ONLY filter`() = runBlocking {
        val hifBytes = buildSynthetic422Heif()
        val paddedJpeg = buildPaddedValidJpeg()
        val arwBytes = ByteArray(512) + paddedJpeg + ByteArray(512)
        val devInfoBytes = buildRemoteTransferDeviceInfo()
        val dateBytes = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1)
            putLong(1764618000000L)
        }.array()
        val pageBytes = buildRemoteTransferPairPage(hifBytes.size.toLong(), arwBytes.size.toLong())
        val heifScreennail = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) +
            "heix".toByteArray() + ByteArray(16)

        val customBitmapStore = MediaBitmapStore(
            thumbnailCache = app.container.bitmapStore.thumbnailCache,
            dispatchers = dispatchers,
            bitmapDecoder = { bytes, _ ->
                if (HeifContainer.isHeif(bytes)) {
                    null
                } else {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            },
        )
        val localActor = MediaSessionActor(customBitmapStore.thumbnailCache, app.container.diagnosticsRecorder)
        val localHost = object : CameraSessionHost by fakeHost {
            override val bitmapStore: MediaBitmapStore = customBitmapStore
            override val hasActiveMediaSession: Boolean get() = localActor.hasActiveSession
        }
        val localController = TransferController(localHost, localActor)

        try {
            LoopbackPtpServer(
                onGetDeviceInfo = { devInfoBytes },
                onCustomCommand = { opCode, params ->
                    when (opCode) {
                        PtpConstants.OP_SONY_SDIO_CONNECT,
                        PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO,
                        -> PtpConstants.RESP_OK to null
                        PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST -> {
                            if (params.firstOrNull() == 1) {
                                PtpConstants.RESP_OK to dateBytes
                            } else {
                                PtpConstants.RESP_INVALID_PARAMETER to null
                            }
                        }
                        PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST -> PtpConstants.RESP_OK to pageBytes
                        PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA -> PtpConstants.RESP_OK to heifScreennail
                        PtpConstants.OP_SONY_GET_CONTENTS_DATA -> {
                            val fileId = params.getOrElse(1) { 0 } and 0xFFFF
                            val src = if (fileId == 1) hifBytes else arwBytes
                            val offset = params.getOrElse(2) { 0 }
                            val want = params.getOrElse(4) { 0 } and 0x7FFFFFFF
                            val end = minOf(src.size, offset + want)
                            PtpConstants.RESP_OK to src.copyOfRange(offset, end)
                        }
                        else -> null
                    }
                },
            ).use { server ->
                resolveGate.complete(loopbackConfig(server.port))
                localController.scanSdCardViaWifi(
                    TransferSettings(wifiHostIp = "127.0.0.1", importFormat = ImportFormatPreference.JPEG_ONLY),
                )
                awaitCondition { !localController.state.value.isScanning && localController.state.value.items.size == 2 }
                assertEquals(1, localController.state.value.filteredItems.size)
                val hifItem = localController.state.value.filteredItems.single()
                assertEquals("A6702794.HIF", hifItem.filename)

                localController.loadViewerDetails(hifItem.objectHandle)
                awaitCondition {
                    !localController.state.value.isViewerLoading &&
                        hifItem.objectHandle in localController.state.value.viewerMetadata
                }

                assertNotNull(localController.state.value.viewerPreviewVersions[hifItem.objectHandle])
                assertNotNull(customBitmapStore.peekViewerPreview(hifItem.objectHandle))
                val meta = checkNotNull(localController.state.value.viewerMetadata[hifItem.objectHandle])
                assertEquals("SONY ILCE-6700", meta.cameraModel)
                assertEquals("6192 × 4128", meta.dimensions)
            }
        } finally {
            localController.shutdown()
        }
    }

    @Test
    fun `loadViewerDetails uses heifFallbackDecoder before falling back to paired ARW`() = runBlocking {
        val hifBytes = buildSynthetic422Heif()
        val paddedJpeg = buildPaddedValidJpeg()
        val arwBytes = ByteArray(512) + paddedJpeg + ByteArray(512)
        val devInfoBytes = buildRemoteTransferDeviceInfo()
        val dateBytes = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1)
            putLong(1764618000000L)
        }.array()
        val pageBytes = buildRemoteTransferPairPage(hifBytes.size.toLong(), arwBytes.size.toLong())
        val heifScreennail = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) +
            "heix".toByteArray() + ByteArray(16)
        val arwReads = AtomicInteger(0)
        val heifFallbackCalls = AtomicInteger(0)

        val customBitmapStore = MediaBitmapStore(
            thumbnailCache = app.container.bitmapStore.thumbnailCache,
            dispatchers = dispatchers,
            bitmapDecoder = { bytes, _ ->
                if (HeifContainer.isHeif(bytes)) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            },
            heifFallbackDecoder = {
                heifFallbackCalls.incrementAndGet()
                Bitmap.createBitmap(16, 10, Bitmap.Config.ARGB_8888)
            },
        )
        val localActor = MediaSessionActor(customBitmapStore.thumbnailCache, app.container.diagnosticsRecorder)
        val localHost = object : CameraSessionHost by fakeHost {
            override val bitmapStore: MediaBitmapStore = customBitmapStore
            override val hasActiveMediaSession: Boolean get() = localActor.hasActiveSession
        }
        val localController = TransferController(localHost, localActor)

        try {
            LoopbackPtpServer(
                onGetDeviceInfo = { devInfoBytes },
                onCustomCommand = { opCode, params ->
                    when (opCode) {
                        PtpConstants.OP_SONY_SDIO_CONNECT,
                        PtpConstants.OP_SONY_SDIO_GET_EXT_DEVICE_INFO,
                        -> PtpConstants.RESP_OK to null
                        PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST -> {
                            if (params.firstOrNull() == 1) PtpConstants.RESP_OK to dateBytes
                            else PtpConstants.RESP_INVALID_PARAMETER to null
                        }
                        PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST -> PtpConstants.RESP_OK to pageBytes
                        PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA -> PtpConstants.RESP_OK to heifScreennail
                        PtpConstants.OP_SONY_GET_CONTENTS_DATA -> {
                            val fileId = params.getOrElse(1) { 0 } and 0xFFFF
                            if (fileId == 2) arwReads.incrementAndGet()
                            val src = if (fileId == 1) hifBytes else arwBytes
                            val offset = params.getOrElse(2) { 0 }
                            val want = params.getOrElse(4) { 0 } and 0x7FFFFFFF
                            val end = minOf(src.size, offset + want)
                            PtpConstants.RESP_OK to src.copyOfRange(offset, end)
                        }
                        else -> null
                    }
                },
            ).use { server ->
                resolveGate.complete(loopbackConfig(server.port))
                localController.scanSdCardViaWifi(
                    TransferSettings(wifiHostIp = "127.0.0.1", importFormat = ImportFormatPreference.JPEG_ONLY),
                )
                awaitCondition { !localController.state.value.isScanning && localController.state.value.items.size == 2 }
                val hifItem = localController.state.value.filteredItems.single()

                localController.loadViewerDetails(hifItem.objectHandle)
                awaitCondition {
                    !localController.state.value.isViewerLoading &&
                        hifItem.objectHandle in localController.state.value.viewerMetadata
                }

                assertEquals(0, arwReads.get())
                assertTrue(heifFallbackCalls.get() >= 2)
                assertNotNull(customBitmapStore.peekViewerPreview(hifItem.objectHandle))
                val meta = checkNotNull(localController.state.value.viewerMetadata[hifItem.objectHandle])
                assertEquals("SONY ILCE-6700", meta.cameraModel)
                assertEquals("6192 × 4128", meta.dimensions)
            }
        } finally {
            localController.shutdown()
        }
    }

    private fun buildPaddedValidJpeg(): ByteArray {
        val rawBmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        assertTrue(rawBmp.compress(Bitmap.CompressFormat.JPEG, 90, out))
        rawBmp.recycle()
        val base = out.toByteArray()
        val comPayload = ByteArray(40_000) { 0x41 }
        val comLen = comPayload.size + 2
        return byteArrayOf(
            base[0],
            base[1],
            0xFF.toByte(),
            0xFE.toByte(),
            (comLen shr 8).toByte(),
            comLen.toByte(),
        ) + comPayload + base.copyOfRange(2, base.size)
    }

    private fun buildSynthetic422Heif(): ByteArray {
        fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(ByteBuffer.allocate(4).putInt(8 + payload.size).array())
            out.write(type.toByteArray(Charsets.ISO_8859_1))
            out.write(payload)
            return out.toByteArray()
        }
        fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray =
            box(type, byteArrayOf(version.toByte(), 0, 0, flags.toByte()) + payload)
        fun u16(v: Int) = ByteBuffer.allocate(2).putShort(v.toShort()).array()
        fun u32(v: Int) = ByteBuffer.allocate(4).putInt(v).array()

        val tiff = ByteArray(64)
        val tb = ByteBuffer.wrap(tiff).order(ByteOrder.LITTLE_ENDIAN)
        tb.put(0, 'I'.code.toByte()); tb.put(1, 'I'.code.toByte()); tb.putShort(2, 0x2A); tb.putInt(4, 8)
        tb.putShort(8, 2)
        val make = "SONY\u0000".toByteArray(Charsets.US_ASCII)
        val model = "ILCE-6700\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(make, 0, tiff, 40, make.size)
        System.arraycopy(model, 0, tiff, 48, model.size)
        tb.putShort(10, 0x010F); tb.putShort(12, 2); tb.putInt(14, make.size); tb.putInt(18, 40)
        tb.putShort(22, 0x0110); tb.putShort(24, 2); tb.putInt(26, model.size); tb.putInt(30, 48)

        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        fun infe(id: Int, type: String) = fullBox("infe", 2, 0, u16(id) + u16(0) + type.toByteArray())
        val iinf = fullBox("iinf", 0, 0, u16(3) + infe(1, "hvc1") + infe(5, "grid") + infe(9, "Exif"))
        val iref = fullBox("iref", 0, 0, box("dimg", u16(5) + u16(1) + u16(1)))
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val hvcc = ByteArray(23).apply { this[16] = HeifInfo.CHROMA_422.toByte(); this[17] = 2; this[18] = 2 }
        val ipco = box("ipco", ispe + box("hvcC", hvcc))
        val ipma = fullBox("ipma", 0, 0, u32(2) + u16(1) + byteArrayOf(1, 2) + u16(5) + byteArrayOf(1, 1))
        val iprp = box("iprp", ipco + ipma)
        val exifItem = u32(0) + tiff
        fun ilocBody(exifOffset: Int): ByteArray =
            u16(0x4400) + u16(1) + u16(9) + u16(0) + u16(1) + u32(exifOffset) + u32(exifItem.size)
        val metaLen = 12 + pitm.size + iinf.size + iref.size + (8 + 4 + ilocBody(0).size) + iprp.size
        val iloc = fullBox("iloc", 0, 0, ilocBody(ftyp.size + metaLen))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iref + iloc + iprp)
        return ftyp + meta + exifItem
    }

    private fun buildRemoteTransferDeviceInfo(): ByteArray {
        val out = ByteArrayOutputStream()
        fun writePtpString(text: String) {
            val withNull = "$text\u0000"
            out.write(withNull.length)
            out.write(withNull.toByteArray(Charsets.UTF_16LE))
        }
        fun writeUint16Array(values: List<Int>) {
            val buf = ByteBuffer.allocate(4 + values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(values.size)
            values.forEach { buf.putShort(it.toShort()) }
            out.write(buf.array())
        }
        out.write(
            ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(100)
                putInt(0x00000011)
                putShort(100)
            }.array(),
        )
        writePtpString("Sony Corporation")
        out.write(byteArrayOf(0, 0))
        writeUint16Array(listOf(0x1001, 0x1002, 0x9201, 0x923B, 0x923C, 0x923D, 0x923E))
        writeUint16Array(emptyList())
        writeUint16Array(emptyList())
        writeUint16Array(emptyList())
        writeUint16Array(emptyList())
        writePtpString("Sony")
        writePtpString("ILCE-6700")
        writePtpString("1.03")
        return out.toByteArray()
    }

    private fun buildRemoteTransferPairPage(hifSize: Long, arwSize: Long): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(0x90))
        val body = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1) // contentCount
            putInt(1) // type = still
            putInt(0x00020001) // contentId
            putInt(100) // dirNumber
            putInt(1) // fileNumber
            putInt(0); putInt(0); putInt(1)
            putLong(1764618000000L); putLong(1764618000000L)
            putLong(1764618000000L); putLong(1764618000000L)
            putInt(0); putInt(0); putInt(0); putInt(0)
            putInt(2) // fileCount

            putInt(1) // fileId = HIF
            val hifPath = "A:/DCIM/100MSDCF/A6702794.HIF\u0000".toByteArray(Charsets.UTF_8)
            putInt(hifPath.size); put(hifPath)
            putInt(PtpConstants.FORMAT_SONY_HEIF)
            putLong(hifSize)
            put(ByteArray(32))
            putInt(1); putInt(160); putInt(120)
            putInt(0); putInt(0)

            putInt(2) // fileId = ARW
            val arwPath = "A:/DCIM/100MSDCF/A6702794.ARW\u0000".toByteArray(Charsets.UTF_8)
            putInt(arwPath.size); put(arwPath)
            putInt(PtpConstants.FORMAT_SONY_RAW)
            putLong(arwSize)
            put(ByteArray(32))
            putInt(1); putInt(6192); putInt(4128)
            putInt(0); putInt(0)
        }
        val bytes = ByteArray(body.position())
        body.flip()
        body.get(bytes)
        out.write(bytes)
        return out.toByteArray()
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
        private val onGetDeviceInfo: () -> ByteArray? = { null },
        private val onCustomCommand: ((opCode: Short, params: IntArray) -> Pair<Int, ByteArray?>?)? = null,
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
                    val params = IntArray(buf.remaining() / 4) { buf.int }
                    val custom = onCustomCommand?.invoke(opCode, params)
                    if (custom != null) {
                        val (code, data) = custom
                        if (data != null) {
                            sendDataAndResponse(activeOut, txId, data, code)
                        } else {
                            sendCmdResponse(activeOut, txId, code)
                        }
                        continue
                    }
                    when (opCode) {
                        PtpConstants.OP_OPEN_SESSION,
                        PtpConstants.OP_CLOSE_SESSION,
                        PtpConstants.OP_SONY_SET_CONTENTS_TRANSFER_MODE,
                        -> sendCmdResponse(activeOut, txId, PtpConstants.RESP_OK)
                        PtpConstants.OP_GET_DEVICE_INFO -> {
                            val data = onGetDeviceInfo()
                            if (data != null) {
                                sendDataAndResponse(activeOut, txId, data, PtpConstants.RESP_OK)
                            } else {
                                sendCmdResponse(activeOut, txId, PtpConstants.RESP_OPERATION_NOT_SUPPORTED)
                            }
                        }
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
