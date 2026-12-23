package com.sonycompanion.core.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaThumbnailCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun item(handle: Int, name: String, size: Long = 1024L) = CameraMediaItem(
        objectHandle = handle,
        filename = name,
        objectFormat = PtpConstants.FORMAT_EXIF_JPEG,
        sizeBytes = size,
        width = 6000,
        height = 4000,
        captureDateRaw = "20261218T120000",
        kind = CameraMediaKind.JPEG,
    )

    @Test
    fun `put and get track disk bytes accurately and clear resets to zero`() {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("thumbs"))
        val item1 = item(1, "DSC00001.JPG", 5000L)
        val item2 = item(2, "DSC00002.JPG", 6000L)
        val bytes1 = ByteArray(128) { 0x11 }
        val bytes2 = ByteArray(256) { 0x22 }

        cache.put(item1, bytes1)
        cache.put(item2, bytes2)

        assertArrayEquals(bytes1, cache.get(item1))
        assertArrayEquals(bytes2, cache.get(item2))
        assertEquals(384L, cache.totalDiskBytes())

        cache.clear()
        assertEquals(0L, cache.totalDiskBytes())
        assertNull(cache.get(item1))
    }

    @Test
    fun `keyFor produces distinct sanitized keys for different filenames`() {
        val cache = MediaThumbnailCache.forDirectory(tempFolder.newFolder("keys"))
        val k1 = cache.keyFor(item(1, "DSC00001.JPG"))
        val k2 = cache.keyFor(item(1, "DSC00002.JPG"))
        assertNotEquals(k1, k2)
    }

    @Test
    fun `constructor defers disk directory creation until first disk operation`() {
        val lazyDir = java.io.File(tempFolder.root, "lazy_thumbs")
        val cache = MediaThumbnailCache.forDirectory(lazyDir)
        assertEquals(false, lazyDir.exists())
        assertEquals(0L, cache.totalDiskBytes())
        assertEquals(true, lazyDir.exists())
    }
}
