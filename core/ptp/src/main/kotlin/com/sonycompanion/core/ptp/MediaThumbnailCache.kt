package com.sonycompanion.core.ptp

import android.content.Context
import android.util.LruCache
import java.io.File

/**
 * Two-tier (in-memory LRU + disk cache) thumbnail store keyed by objectHandle + filename + sizeBytes.
 */
class MediaThumbnailCache(context: Context) {

    private val memoryCache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

    private val diskDir = File(context.cacheDir, "media_thumbs").apply { mkdirs() }
    private val diskLock = Any()

    fun keyFor(item: CameraMediaItem): String =
        "${item.objectHandle}_${item.sizeBytes}_${item.filename.hashCode()}"

    fun get(item: CameraMediaItem): ByteArray? {
        val key = keyFor(item)
        memoryCache.get(key)?.let { return it }

        val file = File(diskDir, "$key.jpg")
        val bytes = synchronized(diskLock) {
            if (file.exists() && file.length() > 0L) {
                runCatching {
                    file.setLastModified(System.currentTimeMillis())
                    file.readBytes()
                }.getOrNull()
            } else {
                null
            }
        }
        if (bytes != null && bytes.isNotEmpty()) {
            memoryCache.put(key, bytes)
            return bytes
        }
        return null
    }

    fun put(item: CameraMediaItem, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val key = keyFor(item)
        memoryCache.put(key, bytes)
        synchronized(diskLock) {
            runCatching {
                File(diskDir, "$key.jpg").writeBytes(bytes)
                pruneDiskIfNeeded()
            }
        }
    }

    private fun pruneDiskIfNeeded() {
        val files = diskDir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        val sorted = files.sortedBy { it.lastModified() }
        for (f in sorted) {
            val len = f.length()
            if (f.delete()) {
                total -= len
                if (total <= TARGET_DISK_BYTES) break
            }
        }
    }

    companion object {
        private const val MAX_DISK_BYTES = 64L * 1024 * 1024
        private const val TARGET_DISK_BYTES = 48L * 1024 * 1024
    }
}
