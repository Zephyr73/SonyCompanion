package com.sonycompanion.core.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

class MediaViewerFetcherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun seg(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    /** SOI + APP1 carrying a nested thumbnail JPEG + SOS + [entropy] bytes + EOI. */
    private fun jpegWithNestedThumb(entropy: Int): ByteArray {
        val thumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 0, 2, 0xFF.toByte(), 0xD9.toByte())
        val soi = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        val sosHeader = seg(0xDA, byteArrayOf(0, 0, 0))
        val data = ByteArray(entropy) { 0x11 }
        return soi + seg(0xE1, thumb) + sosHeader + data + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    }

    private val heifScreennail = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) +
        "heix".toByteArray() + ByteArray(16)

    @Test
    fun `isUsableScreennail rejects HEIF and accepts JPEG`() {
        assertFalse(MediaViewerFetcher.isUsableScreennail(heifScreennail))
        assertTrue(MediaViewerFetcher.isUsableScreennail(jpegWithNestedThumb(10)))
    }

    @Test
    fun `embedded JPEG extraction keeps the outer image when an EXIF thumbnail is nested`() {
        val jpeg = jpegWithNestedThumb(50_000)
        val container = ByteArray(1000) + jpeg + ByteArray(500)
        val found = MediaViewerFetcher.extractLargestEmbeddedJpeg(container)
        assertNotNull(found)
        assertArrayEquals(jpeg, found)
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(4).putInt(8 + payload.size).array())
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray =
        box(type, byteArrayOf(version.toByte(), 0, 0, flags.toByte()) + payload)

    private fun u16(v: Int) = ByteBuffer.allocate(2).putShort(v.toShort()).array()
    private fun u32(v: Int) = ByteBuffer.allocate(4).putInt(v).array()

    private fun buildSampleHeif(chromaFormat: Int): ByteArray {
        val data = ByteArray(64)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 'I'.code.toByte()); b.put(1, 'I'.code.toByte()); b.putShort(2, 0x2A); b.putInt(4, 8)
        b.putShort(8, 2)
        val make = "SONY\u0000".toByteArray(Charsets.US_ASCII)
        val model = "ILCE-6700\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(make, 0, data, 40, make.size)
        System.arraycopy(model, 0, data, 48, model.size)
        b.putShort(10, 0x010F); b.putShort(12, 2); b.putInt(14, make.size); b.putInt(18, 40)
        b.putShort(22, 0x0110); b.putShort(24, 2); b.putInt(26, model.size); b.putInt(30, 48)

        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        fun infe(id: Int, type: String) = fullBox("infe", 2, 0, u16(id) + u16(0) + type.toByteArray())
        val iinf = fullBox("iinf", 0, 0, u16(3) + infe(1, "hvc1") + infe(5, "grid") + infe(9, "Exif"))
        val iref = fullBox("iref", 0, 0, box("dimg", u16(5) + u16(1) + u16(1)))
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val hvccPayload = ByteArray(23).apply { this[16] = chromaFormat.toByte(); this[17] = 2; this[18] = 2 }
        val ipco = box("ipco", ispe + box("hvcC", hvccPayload))
        val ipma = fullBox("ipma", 0, 0, u32(2) + u16(1) + byteArrayOf(1, 2) + u16(5) + byteArrayOf(1, 1))
        val iprp = box("iprp", ipco + ipma)
        val exifItem = u32(0) + data
        fun ilocBody(exifOffset: Int): ByteArray =
            u16(0x4400) + u16(1) + u16(9) + u16(0) + u16(1) + u32(exifOffset) + u32(exifItem.size)
        val metaLen = 12 + pitm.size + iinf.size + iref.size + (8 + 4 + ilocBody(0).size) + iprp.size
        val iloc = fullBox("iloc", 0, 0, ilocBody(ftyp.size + metaLen))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iref + iloc + iprp)
        return ftyp + meta + exifItem
    }

    private fun remoteEndpointForFiles(
        filesByFileId: Map<Int, ByteArray>,
        arwStreamCount: AtomicInteger = AtomicInteger(0),
    ): PtpEndpoint = object : PtpEndpoint {
        override val label = "FakeRemote"
        override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
            if (opCode == PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA) {
                PtpResult(PtpConstants.RESP_OK, heifScreennail)
            } else {
                PtpResult(PtpConstants.RESP_OK, null)
            }

        override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK

        override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
            val fileId = params[1] and 0xFFFF
            if (fileId == 2) arwStreamCount.incrementAndGet()
            val bytes = filesByFileId[fileId] ?: return PtpConstants.RESP_GENERAL_ERROR
            val offset = params[2]
            val size = params[4] and 0x7FFFFFFF
            val end = minOf(bytes.size, offset + size)
            destination.write(bytes, offset, end - offset)
            onProgress((end - offset).toLong())
            return PtpConstants.RESP_OK
        }

        override fun closeQuietly() = Unit
        override fun close() = Unit
    }

    @Test
    fun `findMatchingArw matches same folder name and capture time only`() {
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702794.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = 5_000_000L, width = 6192, height = 4128, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, folder = "slot1:A:/DCIM/100MSDCF",
        )
        val matching = hif.copy(
            objectHandle = 2, filename = "a6702794.arw", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            kind = CameraMediaKind.RAW, folder = "slot1:a:/dcim/100msdcf",
        )
        val wrongFolder = matching.copy(objectHandle = 3, folder = "slot1:A:/DCIM/101MSDCF")
        val wrongName = matching.copy(objectHandle = 4, filename = "A6702795.ARW")
        val wrongTime = matching.copy(objectHandle = 5, captureDateRaw = "20261220T120001")
        val dngFile = matching.copy(objectHandle = 6, filename = "A6702794.DNG")
        val jpgFile = matching.copy(objectHandle = 7, filename = "A6702794.JPG", kind = CameraMediaKind.JPEG)

        assertEquals(matching, hif.findMatchingArw(listOf(hif, wrongFolder, wrongName, wrongTime, dngFile, jpgFile, matching)))
        assertNull(hif.findMatchingArw(listOf(hif, wrongFolder, wrongName, wrongTime, dngFile, jpgFile)))
        assertNull(hif.copy(folder = "").findMatchingArw(listOf(matching.copy(folder = ""))))
        assertNull(hif.copy(captureDateRaw = "").findMatchingArw(listOf(matching.copy(captureDateRaw = ""))))
    }

    @Test
    fun `undecodable 422 HIF with matching ARW returns ARW embedded JPEG and keeps HIF metadata`() {
        val hifBytes = buildSampleHeif(chromaFormat = HeifInfo.CHROMA_422)
        val embedded = jpegWithNestedThumb(45_000)
        val arwBytes = ByteArray(1024) + embedded + ByteArray(2048)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702794.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val arw = hif.copy(
            objectHandle = 2, filename = "A6702794.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = arwBytes.size.toLong(), kind = CameraMediaKind.RAW, remoteFileId = 2,
        )
        val arwReads = AtomicInteger(0)
        val endpoint = remoteEndpointForFiles(mapOf(1 to hifBytes, 2 to arwBytes), arwReads)
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("c422")), { false }, {},
                pairedArw = arw, canDecodeHeif = { false },
            ),
        )
        assertTrue(arwReads.get() > 0)
        assertArrayEquals(embedded, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `decodable 422 HIF does not fetch paired ARW`() {
        val hifBytes = buildSampleHeif(chromaFormat = HeifInfo.CHROMA_422)
        val embedded = jpegWithNestedThumb(45_000)
        val arwBytes = ByteArray(1024) + embedded + ByteArray(2048)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702794.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val arw = hif.copy(
            objectHandle = 2, filename = "A6702794.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = arwBytes.size.toLong(), kind = CameraMediaKind.RAW, remoteFileId = 2,
        )
        val arwReads = AtomicInteger(0)
        val endpoint = remoteEndpointForFiles(mapOf(1 to hifBytes, 2 to arwBytes), arwReads)
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("c422ok")), { false }, {},
                pairedArw = arw, canDecodeHeif = { true },
            ),
        )
        assertEquals(0, arwReads.get())
        assertArrayEquals(heifScreennail, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `undecodable 420 HIF with matching ARW falls back to ARW embedded JPEG and keeps HIF metadata`() {
        val hifBytes = buildSampleHeif(chromaFormat = HeifInfo.CHROMA_420)
        val embedded = jpegWithNestedThumb(45_000)
        val arwBytes = ByteArray(1024) + embedded + ByteArray(2048)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702804.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val arw = hif.copy(
            objectHandle = 2, filename = "A6702804.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = arwBytes.size.toLong(), kind = CameraMediaKind.RAW, remoteFileId = 2,
        )
        val arwReads = AtomicInteger(0)
        val endpoint = remoteEndpointForFiles(mapOf(1 to hifBytes, 2 to arwBytes), arwReads)
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("c420")), { false }, {},
                pairedArw = arw, canDecodeHeif = { false },
            ),
        )
        assertTrue(arwReads.get() > 0)
        assertArrayEquals(embedded, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `decodable 420 HIF does not fetch paired ARW`() {
        val hifBytes = buildSampleHeif(chromaFormat = HeifInfo.CHROMA_420)
        val embedded = jpegWithNestedThumb(45_000)
        val arwBytes = ByteArray(1024) + embedded + ByteArray(2048)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702804.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val arw = hif.copy(
            objectHandle = 2, filename = "A6702804.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = arwBytes.size.toLong(), kind = CameraMediaKind.RAW, remoteFileId = 2,
        )
        val arwReads = AtomicInteger(0)
        val endpoint = remoteEndpointForFiles(mapOf(1 to hifBytes, 2 to arwBytes), arwReads)
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("c420ok")), { false }, {},
                pairedArw = arw, canDecodeHeif = { true },
            ),
        )
        assertEquals(0, arwReads.get())
        assertArrayEquals(heifScreennail, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `partial streamRemoteTransferRange sets end-of-transfer bit on final chunk`() {
        val seenSizeParams = mutableListOf<Int>()
        val arw = CameraMediaItem(
            objectHandle = 2, filename = "A6702806.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = 30L * 1024 * 1024, width = 6192, height = 4128, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.RAW, remoteSlot = 1, remoteContentId = 7, remoteFileId = 2,
        )
        val endpoint = object : PtpEndpoint {
            override val label = "FakePartial"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                PtpResult(PtpConstants.RESP_OK, null)

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
                PtpConstants.RESP_OK

            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
                seenSizeParams += params[4]
                val want = params[4] and 0x7FFFFFFF
                onProgress(want.toLong())
                return PtpConstants.RESP_OK
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }
        val ok = MediaDownloadRunner.streamRemoteTransferRange(
            endpoint = endpoint,
            item = arw,
            startOffset = 0L,
            length = 5L * 1024 * 1024,
            destination = ByteArrayOutputStream(),
        )
        assertTrue(ok)
        assertEquals(2, seenSizeParams.size)
        assertEquals(0, seenSizeParams[0] and (1 shl 31))
        assertTrue(seenSizeParams[1] and (1 shl 31) != 0)
    }

    @Test
    fun `undecodable 422 HIF without paired ARW falls back to thumbnail and keeps HIF metadata`() {
        val hifBytes = buildSampleHeif(chromaFormat = HeifInfo.CHROMA_422)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702794.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val endpoint = remoteEndpointForFiles(mapOf(1 to hifBytes))
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("c422solo")), { false }, {},
                pairedArw = null, canDecodeHeif = { false },
            ),
        )
        assertArrayEquals(heifScreennail, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `legacy PTP undecodable 422 HIF falls back to ARW embedded JPEG via GetPartialObject`() {
        val hifBytes = buildSampleHeif(chromaFormat = HeifInfo.CHROMA_422)
        val embedded = jpegWithNestedThumb(45_000)
        val arwBytes = ByteArray(1024) + embedded + ByteArray(2048)
        val hif = CameraMediaItem(
            objectHandle = 10, filename = "A6702794.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, folder = "00010001/00000000",
        )
        val arw = hif.copy(
            objectHandle = 20, filename = "A6702794.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = arwBytes.size.toLong(), kind = CameraMediaKind.RAW,
        )
        val devInfo = PtpDeviceInfo(
            standardVersion = 100, vendorExtensionId = 0x11,
            operationsSupported = setOf(PtpConstants.OP_GET_PARTIAL_OBJECT.toInt() and 0xFFFF),
            manufacturer = "Sony", model = "ILCE-6700", deviceVersion = "1.0",
        )
        var partialArwCalled = false
        val endpoint = object : PtpEndpoint {
            override val label = "FakeLegacy"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                if (opCode == PtpConstants.OP_GET_PARTIAL_OBJECT) {
                    val handle = params.firstOrNull()
                    if (handle == hif.objectHandle) {
                        val len = minOf(hifBytes.size, params.getOrElse(2) { hifBytes.size })
                        return PtpResult(PtpConstants.RESP_OK, hifBytes.copyOf(len))
                    }
                    if (handle == arw.objectHandle) {
                        partialArwCalled = true
                        return PtpResult(PtpConstants.RESP_OK, arwBytes)
                    }
                }
                return PtpResult(PtpConstants.RESP_GENERAL_ERROR, null)
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
                if (opCode == PtpConstants.OP_GET_OBJECT && params.firstOrNull() == hif.objectHandle) {
                    destination.write(hifBytes)
                    return PtpConstants.RESP_OK
                }
                return PtpConstants.RESP_GENERAL_ERROR
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, devInfo, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("c422legacy")), { false }, {},
                pairedArw = arw, canDecodeHeif = { false },
            ),
        )
        assertTrue(partialArwCalled)
        assertArrayEquals(embedded, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `RAW with an undecodable HEIF screennail falls back to the JPEG embedded in the file`() {
        val embedded = jpegWithNestedThumb(60_000)
        val file = ByteArray(2048) + embedded + ByteArray(4096)
        val endpoint = object : PtpEndpoint {
            override val label = "Fake"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                if (opCode == PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA) {
                    PtpResult(PtpConstants.RESP_OK, heifScreennail)
                } else {
                    PtpResult(PtpConstants.RESP_OK, null)
                }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK

            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
                val offset = params[2]
                val size = params[4] and 0x7FFFFFFF
                val end = minOf(file.size, offset + size)
                destination.write(file, offset, end - offset)
                onProgress((end - offset).toLong())
                return PtpConstants.RESP_OK
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }
        val item = CameraMediaItem(
            objectHandle = 1, filename = "A6702794.ARW", objectFormat = 0, sizeBytes = file.size.toLong(),
            width = 0, height = 0, captureDateRaw = "", kind = CameraMediaKind.RAW,
            remoteSlot = 1, remoteContentId = 7, remoteFileId = 3,
        )
        var quick: ByteArray? = null
        val result = MediaViewerFetcher.fetch(
            endpoint, null, item, true,
            MediaThumbnailCache.forDirectory(tempFolder.newFolder("c")), { false }, { quick = it },
        )
        assertNotNull(result)
        assertEquals(null, quick)
        assertArrayEquals(embedded, result!!.first)
    }

    private fun buildSampleHeifWithScreennail(screennailPayload: ByteArray): Pair<ByteArray, HeifPreviewLocation> {
        val data = ByteArray(64)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 'I'.code.toByte()); b.put(1, 'I'.code.toByte()); b.putShort(2, 0x2A); b.putInt(4, 8)
        b.putShort(8, 2)
        val make = "SONY\u0000".toByteArray(Charsets.US_ASCII)
        val model = "ILCE-6700\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(make, 0, data, 40, make.size)
        System.arraycopy(model, 0, data, 48, model.size)
        b.putShort(10, 0x010F); b.putShort(12, 2); b.putInt(14, make.size); b.putInt(18, 40)
        b.putShort(22, 0x0110); b.putShort(24, 2); b.putInt(26, model.size); b.putInt(30, 48)

        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        fun infe(id: Int, type: String) = fullBox("infe", 2, 0, u16(id) + u16(0) + type.toByteArray())
        val iinf = fullBox("iinf", 0, 0, u16(4) + infe(1, "hvc1") + infe(5, "grid") + infe(6, "hvc1") + infe(9, "Exif"))
        val iref = fullBox("iref", 0, 0, box("dimg", u16(5) + u16(1) + u16(1)) + box("thmb", u16(6) + u16(1) + u16(5)))
        val ispePrimary = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val ispeScreen = fullBox("ispe", 0, 0, u32(1616) + u32(1080))
        val hvccBytes = ByteArray(23).apply { this[16] = HeifInfo.CHROMA_422.toByte(); this[21] = 3 }
        val ipco = box("ipco", ispePrimary + ispeScreen + box("hvcC", hvccBytes))
        val ipma = fullBox(
            "ipma",
            0,
            0,
            u32(3) +
                u16(1) + byteArrayOf(1, 3) +
                u16(5) + byteArrayOf(1, 1) +
                u16(6) + byteArrayOf(2, 2, 3),
        )
        val iprp = box("iprp", ipco + ipma)
        val exifItem = u32(0) + data
        val gap = ByteArray(600_000)
        fun ilocBody(exifOff: Int, screenOff: Int): ByteArray =
            u16(0x4400) + u16(2) +
                u16(6) + u16(0) + u16(1) + u32(screenOff) + u32(screennailPayload.size) +
                u16(9) + u16(0) + u16(1) + u32(exifOff) + u32(exifItem.size)
        val metaLen = 12 + pitm.size + iinf.size + iref.size + (8 + 4 + ilocBody(0, 0).size) + iprp.size
        val exifOff = ftyp.size + metaLen
        val screenOff = exifOff + exifItem.size + gap.size
        val iloc = fullBox("iloc", 0, 0, ilocBody(exifOff, screenOff))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iref + iloc + iprp)
        val file = ftyp + meta + exifItem + gap + screennailPayload
        val loc = HeifPreviewLocation(1616, 1080, screenOff.toLong(), screennailPayload.size.toLong(), hvccBytes, 0)
        return file to loc
    }

    @Test
    fun `RemoteTransfer HEIF uses partial read of preview item when screennail fails without downloading full HIF or ARW`() {
        val sample = ByteArray(128) { 0x42 }
        val (hifBytes, loc) = buildSampleHeifWithScreennail(sample)
        val arwBytes = ByteArray(1024) + jpegWithNestedThumb(45_000) + ByteArray(1024)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702806.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val arw = hif.copy(
            objectHandle = 2, filename = "A6702806.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = arwBytes.size.toLong(), kind = CameraMediaKind.RAW, remoteFileId = 2,
        )
        val fullReads = AtomicInteger(0)
        val arwReads = AtomicInteger(0)
        val partialPreviewReads = AtomicInteger(0)
        val endpoint = object : PtpEndpoint {
            override val label = "FakePartialHeif"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult =
                PtpResult(PtpConstants.RESP_GENERAL_ERROR, null)

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
                val fileId = params[1] and 0xFFFF
                val offset = params[2]
                val want = params[4] and 0x7FFFFFFF
                if (fileId == 2) arwReads.incrementAndGet()
                if (fileId == 1 && offset == 0 && want >= hifBytes.size) fullReads.incrementAndGet()
                if (fileId == 1 && offset == loc.offset.toInt() && want == loc.length.toInt()) {
                    partialPreviewReads.incrementAndGet()
                }
                val src = if (fileId == 1) hifBytes else arwBytes
                val end = minOf(src.size, offset + want)
                destination.write(src, offset, end - offset)
                onProgress((end - offset).toLong())
                return PtpConstants.RESP_OK
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("cPartialRemote")), { false }, {},
                pairedArw = arw, canDecodeHeif = { HeifContainer.extractPreviewPayload(it) != null },
            ),
        )
        assertEquals(0, fullReads.get())
        assertEquals(0, arwReads.get())
        assertEquals(1, partialPreviewReads.get())
        assertTrue(sample.contentEquals(checkNotNull(HeifContainer.extractPreviewPayload(result.first!!)).sampleBytes))
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `Legacy PTP HEIF uses targeted GetPartialObject for preview item without GetObject or ARW`() {
        val sample = ByteArray(128) { 0x55 }
        val (hifBytes, loc) = buildSampleHeifWithScreennail(sample)
        val hif = CameraMediaItem(
            objectHandle = 10, filename = "A6702806.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, folder = "00010001/00000000",
        )
        val arw = hif.copy(
            objectHandle = 20, filename = "A6702806.ARW", objectFormat = PtpConstants.FORMAT_SONY_RAW,
            sizeBytes = 100_000L, kind = CameraMediaKind.RAW,
        )
        val devInfo = PtpDeviceInfo(
            standardVersion = 100, vendorExtensionId = 0x11,
            operationsSupported = setOf(PtpConstants.OP_GET_PARTIAL_OBJECT.toInt() and 0xFFFF),
            manufacturer = "Sony", model = "ILCE-6700", deviceVersion = "1.0",
        )
        val getObjectCalls = AtomicInteger(0)
        val arwReads = AtomicInteger(0)
        val partialPreviewCalls = AtomicInteger(0)
        val endpoint = object : PtpEndpoint {
            override val label = "FakeLegacyPartialHeif"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                if (opCode == PtpConstants.OP_GET_PARTIAL_OBJECT) {
                    val handle = params[0]
                    val offset = params[1]
                    val len = params[2]
                    if (handle == arw.objectHandle) {
                        arwReads.incrementAndGet()
                        return PtpResult(PtpConstants.RESP_GENERAL_ERROR, null)
                    }
                    if (offset == loc.offset.toInt() && len == loc.length.toInt()) {
                        partialPreviewCalls.incrementAndGet()
                    }
                    val end = minOf(hifBytes.size, offset + len)
                    return PtpResult(PtpConstants.RESP_OK, hifBytes.copyOfRange(offset, end))
                }
                return PtpResult(PtpConstants.RESP_GENERAL_ERROR, null)
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
                if (opCode == PtpConstants.OP_GET_OBJECT) getObjectCalls.incrementAndGet()
                return PtpConstants.RESP_GENERAL_ERROR
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, devInfo, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("cPartialLegacy")), { false }, {},
                pairedArw = arw, canDecodeHeif = { HeifContainer.extractPreviewPayload(it) != null },
            ),
        )
        assertEquals(0, getObjectCalls.get())
        assertEquals(0, arwReads.get())
        assertEquals(1, partialPreviewCalls.get())
        assertTrue(sample.contentEquals(checkNotNull(HeifContainer.extractPreviewPayload(result.first!!)).sampleBytes))
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }

    @Test
    fun `HEIF with undecodable preview and no paired ARW falls back to thumbnail`() {
        val sample = ByteArray(128) { 0x66 }
        val (hifBytes, _) = buildSampleHeifWithScreennail(sample)
        val thumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val hif = CameraMediaItem(
            objectHandle = 1, filename = "A6702806.HIF", objectFormat = PtpConstants.FORMAT_SONY_HEIF,
            sizeBytes = hifBytes.size.toLong(), width = 160, height = 120, captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG, remoteSlot = 1, remoteContentId = 7, remoteFileId = 1,
            folder = "slot1:A:/DCIM/100MSDCF",
        )
        val endpoint = object : PtpEndpoint {
            override val label = "FakeThumbFallback"
            override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
                return if (opCode == PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA) {
                    if (params.getOrNull(2) == PtpConstants.SONY_COMPRESSED_SCREENNAIL) {
                        PtpResult(PtpConstants.RESP_OK, heifScreennail)
                    } else {
                        PtpResult(PtpConstants.RESP_OK, thumb)
                    }
                } else {
                    PtpResult(PtpConstants.RESP_OK, null)
                }
            }

            override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int = PtpConstants.RESP_OK
            override fun streamData(opCode: Short, params: IntArray, destination: OutputStream, onProgress: (Long) -> Unit): Int {
                val offset = params[2]
                val want = params[4] and 0x7FFFFFFF
                val end = minOf(hifBytes.size, offset + want)
                destination.write(hifBytes, offset, end - offset)
                onProgress((end - offset).toLong())
                return PtpConstants.RESP_OK
            }

            override fun closeQuietly() = Unit
            override fun close() = Unit
        }
        val result = checkNotNull(
            MediaViewerFetcher.fetch(
                endpoint, null, hif, true,
                MediaThumbnailCache.forDirectory(tempFolder.newFolder("cThumbFallback")), { false }, {},
                pairedArw = null, canDecodeHeif = { false },
            ),
        )
        assertArrayEquals(thumb, result.first)
        assertEquals("SONY ILCE-6700", result.second.cameraModel)
        assertEquals("6192 × 4128", result.second.dimensions)
    }
}
