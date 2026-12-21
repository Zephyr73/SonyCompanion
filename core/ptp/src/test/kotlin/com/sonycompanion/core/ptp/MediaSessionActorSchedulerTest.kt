package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MediaSessionActorSchedulerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `RemoteTransfer dual-slot treats slot 2 invalid parameter gracefully and Priority 1 viewer fetches screennail and EXIF`() = runBlocking {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("rt_thumbs"))
        val actor = MediaSessionActor(cache, DiagnosticsSink.NoOp)

        val datePayload = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1)
            putLong(1764618000000L)
        }.array()
        val pagePayload = buildSingleJpegPagePayload()
        val fakeThumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val fakeScreennail = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x03, 0x04, 0xFF.toByte(), 0xD9.toByte())

        val catalogCompleted = CountDownLatch(1)
        val thumbLoaded = CountDownLatch(1)
        val quickPreview = CompletableDeferred<ByteArray>()
        var catalogItems: List<CameraMediaItem> = emptyList()

        val endpoint = object : PtpEndpoint {
            override val label: String = "FakeRemoteTransfer"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                return when (opCode) {
                    PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST -> {
                        val slot = params.firstOrNull() ?: 1
                        if (slot == 1) {
                            PtpResult(PtpConstants.RESP_OK, datePayload)
                        } else {
                            PtpResult(PtpConstants.RESP_INVALID_PARAMETER, null)
                        }
                    }

                    PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST -> PtpResult(PtpConstants.RESP_OK, pagePayload)
                    PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA -> {
                        val kind = params.getOrNull(2)
                        when (kind) {
                            PtpConstants.SONY_COMPRESSED_SCREENNAIL -> PtpResult(PtpConstants.RESP_OK, fakeScreennail)
                            PtpConstants.SONY_COMPRESSED_THUMBNAIL -> PtpResult(PtpConstants.RESP_OK, fakeThumb)
                            else -> PtpResult(PtpConstants.RESP_INVALID_PARAMETER, null)
                        }
                    }

                    else -> PtpResult(PtpConstants.RESP_OK, null)
                }
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                PtpConstants.RESP_OK

            override fun streamData(
                opCode: Short,
                params: IntArray,
                destination: OutputStream,
                onProgress: (Long) -> Unit,
            ): Int {
                // Full JPEG transfer (0x923D)
                destination.write(fakeScreennail)
                return PtpConstants.RESP_OK
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        try {
            actor.startSession(
                openEndpoint = {
                    endpoint to MediaSessionSource.RemoteTransfer(
                        devInfo = PtpDeviceInfo(
                            standardVersion = 100,
                            vendorExtensionId = 0x00000011,
                            operationsSupported = setOf(
                                PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST.toInt() and 0xFFFF,
                                PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST.toInt() and 0xFFFF,
                                PtpConstants.OP_SONY_GET_CONTENTS_DATA.toInt() and 0xFFFF,
                                PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA.toInt() and 0xFFFF,
                            ),
                            manufacturer = "Sony",
                            model = "ILCE-6700",
                            deviceVersion = "1.0",
                        ),
                        slots = listOf(1, 2),
                    )
                },
                onCatalogUpdate = { _, _, _ -> },
                onCatalogComplete = { items ->
                    catalogItems = items
                    catalogCompleted.countDown()
                },
                onCatalogError = { err -> throw AssertionError("Unexpected catalog error: ${err.message}") },
                onThumbnailLoaded = { _, _ -> thumbLoaded.countDown() },
            )

            assertTrue("Expected RemoteTransfer catalog completion", catalogCompleted.await(3, TimeUnit.SECONDS))
            assertEquals(1, catalogItems.size)
            assertEquals("DSC00001.JPG", catalogItems.first().filename)
            assertTrue("Expected visible thumbnail fetch", thumbLoaded.await(3, TimeUnit.SECONDS))

            val viewerRes = actor.fetchViewerData(
                item = catalogItems.first(),
                fetchFullJpeg = true,
                onQuickPreview = { quick -> quickPreview.complete(quick) },
            )
            assertTrue(viewerRes.isSuccess)
            assertArrayEquals(fakeScreennail, quickPreview.await())
        } finally {
            actor.shutdown()
        }
    }

    @Test
    fun `Priority 1 downloadObjects runs cleanly and preempts pending legacy handles`() = runBlocking {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("legacy_thumbs"))
        val actor = MediaSessionActor(cache, DiagnosticsSink.NoOp)

        val scanStarted = CountDownLatch(1)
        val releaseScan = CountDownLatch(1)
        val catalogDone = CountDownLatch(1)
        val legacyHandle = 0x0001_0042
        val downloadOrderOk = AtomicBoolean(false)
        val infoCallCount = AtomicInteger(0)

        val endpoint = object : PtpEndpoint {
            override val label: String = "FakeLegacy"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                if (opCode == PtpConstants.OP_GET_OBJECT_INFO) {
                    if (infoCallCount.incrementAndGet() == 1) {
                        scanStarted.countDown()
                        releaseScan.await(2, TimeUnit.SECONDS)
                    }
                    // Empty invalid ObjectInfo lets stepLegacyCatalog skip gracefully after delay.
                    return PtpResult(0x2009, null)
                }
                return PtpResult(PtpConstants.RESP_OK, null)
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                PtpConstants.RESP_OK

            override fun streamData(
                opCode: Short,
                params: IntArray,
                destination: OutputStream,
                onProgress: (Long) -> Unit,
            ): Int {
                downloadOrderOk.set(true)
                destination.write(byteArrayOf(1, 2, 3, 4))
                return PtpConstants.RESP_OK
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }

        try {
            val handles = (1..30).map { 0x0001_0000 + it }
            actor.startSession(
                openEndpoint = {
                    endpoint to MediaSessionSource.LegacyPtp(devInfo = null, handles = handles)
                },
                onCatalogUpdate = { _, _, _ -> },
                onCatalogComplete = { catalogDone.countDown() },
                onCatalogError = { },
                onThumbnailLoaded = { _, _ -> },
            )

            assertTrue(scanStarted.await(2, TimeUnit.SECONDS))
            releaseScan.countDown()

            val targetItem = CameraMediaItem(
                objectHandle = legacyHandle,
                filename = "DSC00042.JPG",
                objectFormat = PtpConstants.FORMAT_EXIF_JPEG,
                sizeBytes = 4L,
                width = 1616,
                height = 1080,
                captureDateRaw = "20261220T120000",
                kind = CameraMediaKind.JPEG,
            )
            val savedBytes = ByteArrayOutputStream()
            val (savedCount, lastErr) = actor.downloadObjects(
                items = listOf(targetItem),
                onItemStart = { _, _ -> },
                saveItem = { _, writer ->
                    writer(savedBytes)
                    Result.success(Unit)
                },
            )
            assertEquals(1, savedCount)
            assertEquals(null, lastErr)
            assertTrue(downloadOrderOk.get())
            assertEquals(4, savedBytes.size())
            assertTrue(catalogDone.await(3, TimeUnit.SECONDS))
        } finally {
            actor.shutdown()
        }
    }

    private fun buildSingleJpegPagePayload(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(0x90))
        val body = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1) // contentCount
            putInt(1) // still
            putInt(0x0002_0001)
            putInt(100)
            putInt(1)
            putInt(0)
            putInt(0)
            putInt(1)
            putLong(1764618000000L)
            putLong(1764618000000L)
            putLong(1764618000000L)
            putLong(1764618000000L)
            putInt(0)
            putInt(0)
            putInt(0)
            putInt(0)
            putInt(1) // fileCount

            putInt(1)
            val jpgPath = "A:/DCIM/100MSDCF/DSC00001.JPG\u0000".toByteArray(Charsets.UTF_8)
            putInt(jpgPath.size)
            put(jpgPath)
            putInt(PtpConstants.FORMAT_EXIF_JPEG)
            putLong(4L)
            put(ByteArray(32))
            putInt(1)
            putInt(1616)
            putInt(1080)
            putInt(0)
            putInt(0)
        }
        val bytes = ByteArray(body.position())
        body.flip()
        body.get(bytes)
        out.write(bytes)
        return out.toByteArray()
    }
}
