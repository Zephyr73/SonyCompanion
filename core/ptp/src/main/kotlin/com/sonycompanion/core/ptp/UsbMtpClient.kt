package com.sonycompanion.core.ptp

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpConstants
import android.mtp.MtpDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/**
 * Native Android MtpDevice client for fast, reliable USB-C photo/video transfer
 * when the Sony camera is in 'Image Transfer (MTP)' mode.
 */
class UsbMtpClient(private val context: Context) {

    suspend fun listCameraMedia(
        device: UsbDevice,
        onBatchLoaded: suspend (List<CameraMediaItem>) -> Unit = {},
    ): Result<List<CameraMediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(device)) {
                error("USB permission not granted")
            }
            val conn = usbManager.openDevice(device) ?: error("Failed to open USB device")
            val mtp = MtpDevice(device)
            if (!mtp.open(conn)) {
                conn.close()
                error("Failed to open MTP session (make sure camera USB mode is 'Image Transfer (MTP)')")
            }

            try {
                val storageIds = mtp.storageIds ?: error("No storage IDs found on camera")
                val items = mutableListOf<CameraMediaItem>()
                var pendingEmit = 0

                // Pass 1: Fast catalog across all storage slots (metadata only) so every date & item loads fast.
                for (storageId in storageIds) {
                    val handles = mtp.getObjectHandles(storageId, 0, 0) ?: continue
                    for (handle in handles.reversed()) {
                        val info = mtp.getObjectInfo(handle) ?: continue
                        if (info.format == MtpConstants.FORMAT_ASSOCIATION) continue

                        val filename = info.name ?: "IMG_$handle"
                        val ext = filename.substringAfterLast('.', "").lowercase()
                        val kind = when {
                            info.format == MtpConstants.FORMAT_EXIF_JPEG ||
                                info.format == MtpConstants.FORMAT_JFIF ||
                                ext in setOf("jpg", "jpeg", "hif", "heif") -> CameraMediaKind.JPEG
                            ext in setOf("arw", "dng") -> CameraMediaKind.RAW
                            info.format == MtpConstants.FORMAT_MPEG ||
                                info.format == MtpConstants.FORMAT_MP4_CONTAINER ||
                                ext in setOf("mp4", "mov", "mts", "m2ts") -> CameraMediaKind.VIDEO
                            else -> CameraMediaKind.OTHER
                        }

                        val item = CameraMediaItem(
                            objectHandle = handle,
                            filename = filename,
                            objectFormat = info.format,
                            sizeBytes = info.compressedSizeLong,
                            width = info.imagePixWidth,
                            height = info.imagePixHeight,
                            captureDateRaw = formatDateCreated(info.dateCreated),
                            kind = kind,
                        )
                        items.add(item)
                        pendingEmit++
                        if (pendingEmit >= 60) {
                            onBatchLoaded(items.toList())
                            pendingEmit = 0
                        }
                    }
                }
                if (pendingEmit > 0 || items.isNotEmpty()) {
                    onBatchLoaded(items.toList())
                }

                // Pass 2: Stream thumbnails progressively from newest to oldest without blocking the catalog.
                var thumbBatch = 0
                for (i in items.indices) {
                    val item = items[i]
                    if (item.kind == CameraMediaKind.OTHER) continue
                    val thumb = runCatching { mtp.getThumbnail(item.objectHandle) }.getOrNull()
                    if (thumb != null && thumb.isNotEmpty()) {
                        items[i] = item.copy(thumbnailBytes = thumb)
                        thumbBatch++
                        if (thumbBatch >= 12) {
                            onBatchLoaded(items.toList())
                            thumbBatch = 0
                        }
                    }
                }
                if (thumbBatch > 0) {
                    onBatchLoaded(items.toList())
                }
                items.toList()
            } finally {
                runCatching { mtp.close() }
            }
        }
    }

    suspend fun downloadObject(
        device: UsbDevice,
        objectHandle: Int,
        destination: OutputStream,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usbManager.hasPermission(device)) error("USB permission not granted")
            val conn = usbManager.openDevice(device) ?: error("Failed to open USB device")
            val mtp = MtpDevice(device)
            if (!mtp.open(conn)) {
                conn.close()
                error("Failed to open MTP session")
            }

            val tmpFile = File.createTempFile("sony_mtp_", ".bin", context.cacheDir)
            try {
                // MtpDevice.importFile(handle, path) avoids FIFO pipe failures seen on some Android builds.
                val ok = mtp.importFile(objectHandle, tmpFile.absolutePath)
                if (!ok) error("MTP importFile returned false for handle $objectHandle")
                tmpFile.inputStream().use { input ->
                    input.copyTo(destination, bufferSize = 64 * 1024)
                }
                destination.flush()
            } finally {
                tmpFile.delete()
                runCatching { mtp.close() }
            }
        }
    }

    private fun formatDateCreated(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = epochMs }
        return String.format(
            java.util.Locale.US,
            "%04d%02d%02dT%02d%02d%02d",
            cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH),
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE),
            cal.get(java.util.Calendar.SECOND),
        )
    }
}
