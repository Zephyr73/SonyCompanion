package com.sonycompanion.core.ptp

import android.content.Context
import java.io.File

/**
 * Two-tier (in-memory LRU + disk cache) thumbnail store keyed by objectHandle + filename + sizeBytes.
 */
class MediaThumbnailCache private constructor(
    private val diskDirProvider: () -> File,
) {
    constructor(context: Context) : this(
        { File(context.applicationContext.cacheDir, "media_thumbs") },
    )

    internal companion object TestFactory {
        fun forDirectory(dir: File): MediaThumbnailCache =
            MediaThumbnailCache { dir }
    }

    private val memoryLock = Any()
    private var memoryBytes = 0L
    private val memoryCache = object : LinkedHashMap<String, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            if (eldest == null) return false
            if (memoryBytes <= MAX_MEMORY_BYTES) return false
            memoryBytes -= eldest.value.size.toLong()
            return true
        }
    }

    private val diskLock = Any()
    private var resolvedDiskDir: File? = null
    private var trackedDiskBytes: Long = -1L

    private fun ensureDiskDirLocked(): File {
        val existing = resolvedDiskDir
        if (existing != null) return existing
        val dir = diskDirProvider()
        dir.mkdirs()
        resolvedDiskDir = dir
        return dir
    }

    fun keyFor(item: CameraMediaItem): String {
        val safeName = item.filename.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "${item.objectHandle}_${item.sizeBytes}_$safeName"
    }

    fun totalDiskBytes(): Long = synchronized(diskLock) {
        ensureDiskBytesInitializedLocked()
    }

    private fun ensureDiskBytesInitializedLocked(): Long {
        if (trackedDiskBytes < 0L) {
            val dir = ensureDiskDirLocked()
            trackedDiskBytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
        }
        return trackedDiskBytes
    }

    fun clear() {
        synchronized(memoryLock) {
            memoryCache.clear()
            memoryBytes = 0L
        }
        synchronized(diskLock) {
            val dir = ensureDiskDirLocked()
            dir.listFiles()?.forEach { it.delete() }
            trackedDiskBytes = 0L
        }
    }

    private fun getMemory(key: String): ByteArray? = synchronized(memoryLock) {
        memoryCache[key]
    }

    private fun putMemory(key: String, bytes: ByteArray) {
        synchronized(memoryLock) {
            memoryCache.remove(key)?.let { prev ->
                memoryBytes -= prev.size.toLong()
            }
            memoryCache[key] = bytes
            memoryBytes += bytes.size.toLong()
        }
    }

    fun get(item: CameraMediaItem): ByteArray? {
        val key = keyFor(item)
        getMemory(key)?.let { return it }

        val bytes = synchronized(diskLock) {
            val file = File(ensureDiskDirLocked(), "$key.jpg")
            if (file.exists() && file.length() > 0L) {
                runCatching {
                    val now = System.currentTimeMillis()
                    if (now - file.lastModified() > 60_000L) {
                        file.setLastModified(now)
                    }
                    file.readBytes()
                }.getOrNull()
            } else {
                null
            }
        }
        if (bytes != null && bytes.isNotEmpty()) {
            putMemory(key, bytes)
            return bytes
        }
        return null
    }

    fun put(item: CameraMediaItem, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val key = keyFor(item)
        putMemory(key, bytes)
        synchronized(diskLock) {
            runCatching {
                val dir = ensureDiskDirLocked()
                ensureDiskBytesInitializedLocked()
                val tmp = File(dir, "$key.jpg.tmp")
                val target = File(dir, "$key.jpg")
                val oldLen = if (target.exists()) target.length() else 0L
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                    tmp.delete()
                }
                trackedDiskBytes = (trackedDiskBytes - oldLen + target.length()).coerceAtLeast(0L)
                if (trackedDiskBytes > MAX_DISK_BYTES) {
                    pruneDiskIfNeeded()
                }
            }
        }
    }

    private fun pruneDiskIfNeeded() {
        val files = ensureDiskDirLocked().listFiles() ?: return
        var total = files.sumOf { it.length() }
        trackedDiskBytes = total
        if (total <= MAX_DISK_BYTES) return
        val sorted = files.sortedBy { it.lastModified() }
        for (f in sorted) {
            val len = f.length()
            if (f.delete()) {
                total -= len
                trackedDiskBytes = total.coerceAtLeast(0L)
                if (total <= TARGET_DISK_BYTES) break
            }
        }
    }

    object Constants {
        const val MAX_MEMORY_BYTES = 8L * 1024 * 1024
        const val MAX_DISK_BYTES = 64L * 1024 * 1024
        const val TARGET_DISK_BYTES = 48L * 1024 * 1024
    }
}

private const val MAX_MEMORY_BYTES = MediaThumbnailCache.Constants.MAX_MEMORY_BYTES
private const val MAX_DISK_BYTES = MediaThumbnailCache.Constants.MAX_DISK_BYTES
private const val TARGET_DISK_BYTES = MediaThumbnailCache.Constants.TARGET_DISK_BYTES
