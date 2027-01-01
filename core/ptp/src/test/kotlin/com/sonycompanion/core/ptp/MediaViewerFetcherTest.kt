package com.sonycompanion.core.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream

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
}
