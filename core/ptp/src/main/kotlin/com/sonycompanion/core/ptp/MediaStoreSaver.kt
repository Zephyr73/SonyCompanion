package com.sonycompanion.core.ptp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Saves downloaded camera media directly into Android MediaStore (Pictures/SonyCompanion or Movies/SonyCompanion).
 */
object MediaStoreSaver {

    suspend fun saveWithStream(
        context: Context,
        item: CameraMediaItem,
        writeToStream: suspend (OutputStream) -> Unit,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
        val resolver = context.contentResolver
        val isVideo = item.kind == CameraMediaKind.VIDEO
        val collection = if (isVideo) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }

        val mime = when (item.kind) {
            CameraMediaKind.JPEG -> if (item.filename.lowercase().endsWith(".hif")) "image/heif" else "image/jpeg"
            CameraMediaKind.RAW -> "image/x-sony-arw"
            CameraMediaKind.VIDEO -> "video/mp4"
            CameraMediaKind.OTHER -> "application/octet-stream"
        }

        val relativeDir = if (isVideo) {
            "${Environment.DIRECTORY_MOVIES}/SonyCompanion"
        } else {
            "${Environment.DIRECTORY_PICTURES}/SonyCompanion"
        }

        // For RAW (.ARW), MediaStore Images may reject unknown MIME on some devices; fallback to Downloads if needed
        val targetCollection = if (item.kind == CameraMediaKind.RAW) {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            collection
        }
        val targetDir = if (item.kind == CameraMediaKind.RAW) {
            "${Environment.DIRECTORY_DOWNLOADS}/SonyCompanion"
        } else {
            relativeDir
        }

        val safeName = sanitizeFilename(item.filename, item.objectHandle)

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, targetDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(targetCollection, values)
            ?: error("MediaStore insert returned null for $safeName")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                writeToStream(out)
            } ?: error("Failed to open OutputStream for $uri")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        }
    }

    private fun sanitizeFilename(raw: String, fallbackHandle: Int): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim().trimStart('.')
        return base.replace(Regex("[\\x00-\\x1F]"), "").ifBlank { "DSC_$fallbackHandle.bin" }
    }
}
