package com.sonycompanion.app.media

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaThumbnailCache
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaBitmapStoreTest {

    private val minimalHeifHeader = byteArrayOf(
        0, 0, 0, 0x18,
        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
        'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'x'.code.toByte(),
    ) + ByteArray(12)

    private val minimalJpegHeader = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 2, 0xFF.toByte(), 0xD9.toByte(),
    )

    @Test
    fun `awaitGridThumbState and awaitAndLoadGridThumbnail return without hanging when handle fails`() = runBlocking {
        val store = MediaBitmapStore(MediaThumbnailCache(ApplicationProvider.getApplicationContext()))
        val item = CameraMediaItem(
            objectHandle = 0x0001_0099,
            filename = "DSC00099.JPG",
            objectFormat = PtpConstants.FORMAT_EXIF_JPEG,
            sizeBytes = 1024L,
            width = 1616,
            height = 1080,
            captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG,
        )

        store.markHandleFailed(item.objectHandle)

        val state = withTimeout(1_000L) { store.awaitGridThumbState(item) }
        assertEquals(GridThumbState.Failed, state)

        val bitmap = withTimeout(1_000L) { store.awaitAndLoadGridThumbnail(item) }
        assertNull(bitmap)
    }

    @Test
    fun `cacheViewerPreview and canDecode try Android decoder first then HEIF fallback only for HEIF`() = runBlocking {
        val androidCalls = AtomicInteger(0)
        val fallbackCalls = AtomicInteger(0)
        val store = MediaBitmapStore(
            thumbnailCache = MediaThumbnailCache(ApplicationProvider.getApplicationContext()),
            bitmapDecoder = { _, _ ->
                androidCalls.incrementAndGet()
                null
            },
            heifFallbackDecoder = {
                fallbackCalls.incrementAndGet()
                Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            },
        )

        assertFalse(store.canDecode(minimalJpegHeader))
        assertEquals(1, androidCalls.get())
        assertEquals(0, fallbackCalls.get())

        assertTrue(store.canDecode(minimalHeifHeader))
        assertEquals(2, androidCalls.get())
        assertEquals(1, fallbackCalls.get())

        val version = store.cacheViewerPreview(handle = 7, bytes = minimalHeifHeader)
        assertNotNull(version)
        assertNotNull(store.peekViewerPreview(7))
        assertEquals(3, androidCalls.get())
        assertEquals(2, fallbackCalls.get())
    }

    @Test
    fun `HeifDe265Decoder returns null safely when native library is missing`() {
        assertFalse(HeifDe265Decoder.isAvailable)
        assertNull(HeifDe265Decoder.decodePreview(minimalHeifHeader))
    }

    @Test
    fun `irotToExifOrientation maps counter-clockwise quarter turns correctly`() {
        assertEquals(ExifInterface.ORIENTATION_NORMAL, HeifDe265Decoder.irotToExifOrientation(0))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, HeifDe265Decoder.irotToExifOrientation(1))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, HeifDe265Decoder.irotToExifOrientation(2))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, HeifDe265Decoder.irotToExifOrientation(3))
        assertEquals(ExifInterface.ORIENTATION_NORMAL, HeifDe265Decoder.irotToExifOrientation(4))
    }
}
