package com.sonycompanion.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.MediaThumbnailCache
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Off-main-thread EXIF-aware JPEG decoder and bounded LRU bitmap cache for Transfer grid
 * thumbnails and swipeable full-screen viewer previews.
 *
 * Keeps raw JPEG [ByteArray]s completely out of Compose state to avoid multi-megabyte UI retention.
 */
class MediaBitmapStore(
    val thumbnailCache: MediaThumbnailCache,
    private val dispatchers: AppDispatchers = AppDispatchers.default(),
) {
    private val gridCache = object : LruCache<Int, ImageBitmap>(GRID_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    private data class ViewerEntry(val version: Int, val bitmap: ImageBitmap)

    private val viewerCache = object : LruCache<Int, ViewerEntry>(VIEWER_MAX_SLOTS) {
        override fun sizeOf(key: Int, value: ViewerEntry): Int = 1
    }

    private val viewerVersionSeq = AtomicInteger(0)

    private val _updatedHandles = MutableSharedFlow<Int>(extraBufferCapacity = 64)
    val updatedHandles: SharedFlow<Int> = _updatedHandles.asSharedFlow()

    fun notifyHandleUpdated(handle: Int) {
        _updatedHandles.tryEmit(handle)
    }

    fun clearViewerPreviews() {
        viewerCache.evictAll()
    }

    fun clearMemory() {
        gridCache.evictAll()
        viewerCache.evictAll()
        _updatedHandles.tryEmit(CACHE_CLEARED_HANDLE)
    }

    fun clearAll() {
        thumbnailCache.clear()
        clearMemory()
    }

    fun peekGridThumbnail(handle: Int): ImageBitmap? = gridCache.get(handle)

    suspend fun loadGridThumbnail(item: CameraMediaItem): ImageBitmap? {
        gridCache.get(item.objectHandle)?.let { return it }
        val raw = withContext(dispatchers.io) {
            thumbnailCache.get(item)
        } ?: return null

        val decoded = withContext(dispatchers.default) {
            decodeSampledOriented(raw, maxEdgePx = GRID_MAX_EDGE_PX)
        } ?: return null

        gridCache.put(item.objectHandle, decoded)
        return decoded
    }

    /**
     * Loads the grid thumbnail for [item], waiting without cancelling sibling tiles if
     * [MediaSessionActor] has not finished fetching it from the camera yet.
     */
    suspend fun awaitAndLoadGridThumbnail(item: CameraMediaItem): ImageBitmap? {
        loadGridThumbnail(item)?.let { return it }
        var loaded: ImageBitmap? = null
        _updatedHandles
            .onSubscription {
                loaded = loadGridThumbnail(item)
                if (loaded != null) emit(item.objectHandle)
            }
            .first { event ->
                if (loaded != null) return@first true
                if (event != item.objectHandle && event != CACHE_CLEARED_HANDLE) return@first false
                loaded = loadGridThumbnail(item)
                loaded != null
            }
        return loaded
    }

    fun peekViewerPreview(handle: Int): ImageBitmap? =
        viewerCache.get(handle)?.bitmap

    suspend fun cacheViewerPreview(
        handle: Int,
        bytes: ByteArray,
        maxEdgePx: Int = VIEWER_MAX_EDGE_PX,
    ): Int? {
        val decoded = withContext(dispatchers.default) {
            decodeSampledOriented(bytes, maxEdgePx = maxEdgePx)
        } ?: return null
        val version = viewerVersionSeq.incrementAndGet()
        viewerCache.put(handle, ViewerEntry(version, decoded))
        return version
    }

    private fun decodeSampledOriented(bytes: ByteArray, maxEdgePx: Int): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while ((maxDim / sampleSize) > maxEdgePx) {
            sampleSize *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }
        val rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        applyExifOrientation(rawBitmap, orientation).asImageBitmap()
    }.getOrNull()

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) {
            bitmap.recycle()
        }
        return rotated
    }

    companion object {
        const val CACHE_CLEARED_HANDLE = -1
        internal const val VIEWER_MAX_SLOTS = 5
        private const val GRID_CACHE_BYTES = 24 * 1024 * 1024
        private const val GRID_MAX_EDGE_PX = 360
        private const val VIEWER_MAX_EDGE_PX = 2048
    }
}
