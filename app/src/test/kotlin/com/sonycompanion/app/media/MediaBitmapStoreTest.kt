package com.sonycompanion.app.media

import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaThumbnailCache
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaBitmapStoreTest {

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
}
