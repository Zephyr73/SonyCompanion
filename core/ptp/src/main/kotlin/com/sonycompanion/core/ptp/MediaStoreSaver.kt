package com.sonycompanion.core.ptp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.model.runCatchingCancellable
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Saves downloaded camera media into Android MediaStore:
 * - Photos (JPEG / HEIF / RAW): Pictures/Imports
 * - Videos (MP4 / MOV): Movies/Imports
 */
object MediaStoreSaver {

    const val PHOTOS_SUBDIR = "Imports"

    suspend fun saveWithStream(
        context: Context,
        item: CameraMediaItem,
        dispatchers: AppDispatchers = AppDispatchers.default(),
        writeToStream: suspend (OutputStream) -> Unit,
    ): Result<Uri> = withContext(dispatchers.io) {
        runCatchingCancellable {
            saveWithStreamInternal(context, item) { out -> writeToStream(out) }
        }
    }

    /**
     * Synchronous variant for callers already running on a dedicated I/O worker thread
     * (such as [MediaSessionActor]), avoiding unnecessary coroutine dispatcher hops.
     */
    fun saveWithStreamBlocking(
        context: Context,
        item: CameraMediaItem,
        writeToStream: (OutputStream) -> Unit,
    ): Result<Uri> = runCatching {
        saveWithStreamInternal(context, item, writeToStream)
    }

    private inline fun saveWithStreamInternal(
        context: Context,
        item: CameraMediaItem,
        writeToStream: (OutputStream) -> Unit,
    ): Uri {
        val resolver = context.contentResolver
        val isVideo = item.kind == CameraMediaKind.VIDEO
        val mime = when (item.kind) {
            CameraMediaKind.JPEG -> if (item.filename.lowercase().endsWith(".hif") ||
                item.filename.lowercase().endsWith(".heif")
            ) {
                "image/heif"
            } else {
                "image/jpeg"
            }
            CameraMediaKind.RAW -> "image/x-sony-arw"
            CameraMediaKind.VIDEO -> "video/mp4"
            CameraMediaKind.OTHER -> "application/octet-stream"
        }

        val photosDir = "${Environment.DIRECTORY_PICTURES}/$PHOTOS_SUBDIR"
        val videosDir = "${Environment.DIRECTORY_MOVIES}/$PHOTOS_SUBDIR"
        val downloadsDir = "${Environment.DIRECTORY_DOWNLOADS}/$PHOTOS_SUBDIR"
        val safeName = sanitizeFilename(item.filename, item.objectHandle)
        val dateTakenMs = parseCaptureEpochMs(item.captureDateRaw)

        val candidates: List<Pair<Uri, String>> = when {
            isVideo -> listOf(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to videosDir,
            )
            item.kind == CameraMediaKind.RAW -> listOf(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to photosDir,
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to photosDir,
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to downloadsDir,
            )
            else -> listOf(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to photosDir,
            )
        }

        var uri: Uri? = null
        var lastError: Throwable? = null
        for ((collection, targetDir) in candidates) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, targetDir)
                if (dateTakenMs != null) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, dateTakenMs)
                }
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            try {
                uri = resolver.insert(collection, values)
                if (uri != null) break
            } catch (t: Throwable) {
                lastError = t
            }
        }

        val insertedUri = uri
            ?: throw IllegalStateException("MediaStore insert failed for $safeName", lastError)

        return try {
            resolver.openOutputStream(insertedUri)?.use { out ->
                writeToStream(out)
            } ?: error("Failed to open OutputStream for $insertedUri")

            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(insertedUri, doneValues, null, null)
            insertedUri
        } catch (t: Throwable) {
            runCatching { resolver.delete(insertedUri, null, null) }
            throw t
        }
    }

    /**
     * Queries MediaStore for filenames already saved in Pictures/Imports and Movies/Imports
     * so the gallery can display an imported badge.
     */
    suspend fun queryImportedFilenames(
        context: Context,
        dispatchers: AppDispatchers = AppDispatchers.default(),
    ): Set<String> = withContext(dispatchers.io) {
        val result = HashSet<String>()
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        val queries = listOf(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        )
        for (uri in queries) {
            runCatching {
                resolver.query(
                    uri,
                    projection,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf("%$PHOTOS_SUBDIR%"),
                    null,
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        while (cursor.moveToNext()) {
                            cursor.getString(nameIdx)?.let { result.add(it.lowercase()) }
                        }
                    }
                }
            }
        }
        result
    }

    private val dateTimeFormats = listOf(
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.US),
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.US),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.US),
    )

    private fun parseCaptureEpochMs(raw: String): Long? {
        if (raw.length < 8) return null
        val cleaned = raw.trim()
        val zone = ZoneId.systemDefault()
        for (formatter in dateTimeFormats) {
            val sampleLen = if (formatter === dateTimeFormats[0]) 15 else if (formatter === dateTimeFormats[1]) 14 else 19
            if (cleaned.length >= sampleLen) {
                val parsed = runCatching {
                    LocalDateTime.parse(cleaned.take(sampleLen), formatter).atZone(zone).toInstant().toEpochMilli()
                }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return runCatching {
            LocalDate.parse(cleaned.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    fun sanitizeFilename(raw: String, fallbackHandle: Int): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim().trimStart('.')
        return base.replace(Regex("[\\x00-\\x1F]"), "").ifBlank { "DSC_$fallbackHandle.bin" }
    }
}
