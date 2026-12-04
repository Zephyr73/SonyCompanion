package com.sonycompanion.app.media

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.MediaThumbnailCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext

/**
 * Off-main-thread JPEG decoder and bounded LRU bitmap cache for Transfer grid thumbnails
 * and swipeable full-screen viewer previews.
 *
 * Eliminates UI-thread [BitmapFactory.decodeByteArray] jank and prevents unbounded
 * raw JPEG [ByteArray] retention in Compose state.
 */
class MediaBitmapStore(
    val thumbnailCache: MediaThumbnailCache,
) {
    private val gridCache = object : LruCache<Int, ImageBitmap>(GRID_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    private val viewerCache = object : LruCache<ViewerKey, ImageBitmap>(VIEWER_MAX_SLOTS) {
        override fun sizeOf(key: ViewerKey, value: ImageBitmap): Int = 1
    }

    private data class ViewerKey(val handle: Int, val byteCount: Int)

    private val _updatedHandles = MutableSharedFlow<Int>(extraBufferCapacity = 64)
    val updatedHandles: SharedFlow<Int> = _updatedHandles.asSharedFlow()

    fun notifyHandleUpdated(handle: Int) {
        _updatedHandles.tryEmit(handle)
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

    suspend fun loadGridThumbnail(
        item: CameraMediaItem,
        inlineBytes: ByteArray? = null,
    ): ImageBitmap? {
        gridCache.get(item.objectHandle)?.let { return it }
        val raw = inlineBytes ?: withContext(Dispatchers.IO) {
            thumbnailCache.get(item)
        } ?: return null

        val decoded = withContext(Dispatchers.Default) {
            decodeSampled(raw, maxEdgePx = GRID_MAX_EDGE_PX)
        } ?: return null

        gridCache.put(item.objectHandle, decoded)
        return decoded
    }

    /**
     * Loads the grid thumbnail for [item], waiting without cancelling sibling tiles if
     * [MediaSessionActor] has not finished fetching it from the camera yet.
     */
    suspend fun awaitAndLoadGridThumbnail(item: CameraMediaItem): ImageBitmap? {
        loadGridThumbnail(item, item.thumbnailBytes)?.let { return it }
        var loaded: ImageBitmap? = null
        _updatedHandles
            .onSubscription {
                loaded = loadGridThumbnail(item, item.thumbnailBytes)
                if (loaded != null) emit(item.objectHandle)
            }
            .first { event ->
                if (loaded != null) return@first true
                if (event != item.objectHandle && event != CACHE_CLEARED_HANDLE) return@first false
                loaded = loadGridThumbnail(item, item.thumbnailBytes)
                loaded != null
            }
        return loaded
    }

    fun peekViewerPreview(handle: Int, byteCount: Int): ImageBitmap? =
        viewerCache.get(ViewerKey(handle, byteCount))

    suspend fun loadViewerPreview(
        handle: Int,
        bytes: ByteArray,
        maxEdgePx: Int = VIEWER_MAX_EDGE_PX,
    ): ImageBitmap? {
        val key = ViewerKey(handle, bytes.size)
        viewerCache.get(key)?.let { return it }
        val decoded = withContext(Dispatchers.Default) {
            decodeSampled(bytes, maxEdgePx = maxEdgePx)
        } ?: return null
        viewerCache.put(key, decoded)
        return decoded
    }

    private fun decodeSampled(bytes: ByteArray, maxEdgePx: Int): ImageBitmap? = runCatching {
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
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }.getOrNull()

    companion object {
        const val CACHE_CLEARED_HANDLE = -1
        private const val GRID_CACHE_BYTES = 24 * 1024 * 1024
        private const val GRID_MAX_EDGE_PX = 360
        private const val VIEWER_MAX_SLOTS = 4
        private const val VIEWER_MAX_EDGE_PX = 2048
    }
}
