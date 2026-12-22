package com.sonycompanion.core.ptp

import android.util.Log
import java.io.ByteArrayOutputStream

/**
 * Fetches high-resolution viewer previews and EXIF headers over Sony RemoteTransfer (`0x923E`/`0x923D`)
 * or legacy PTP (`GetObject`/`GetPartialObject`/`GetThumb`).
 */
internal object MediaViewerFetcher {

    private const val TAG = "SonyMediaActor"
    private const val MAX_REMOTE_FULL_JPEG_BYTES = 35L * 1024 * 1024
    private const val MAX_LEGACY_FULL_JPEG_BYTES = 40L * 1024 * 1024
    private const val HEADER_READ_BYTES = 524_288L

    fun fetch(
        endpoint: PtpEndpoint,
        devInfo: PtpDeviceInfo?,
        item: CameraMediaItem,
        fetchFullJpeg: Boolean,
        cache: MediaThumbnailCache,
        isCancelled: () -> Boolean,
        onQuickPreview: (ByteArray) -> Unit,
    ): Pair<ByteArray?, MediaExifMetadata>? {
        return if (item.isRemoteTransfer) {
            fetchRemoteTransfer(endpoint, item, fetchFullJpeg, cache, isCancelled, onQuickPreview)
        } else {
            fetchLegacy(endpoint, devInfo, item, fetchFullJpeg, cache, isCancelled)
        }
    }

    private fun fetchRemoteTransfer(
        endpoint: PtpEndpoint,
        item: CameraMediaItem,
        fetchFullJpeg: Boolean,
        cache: MediaThumbnailCache,
        isCancelled: () -> Boolean,
        onQuickPreview: (ByteArray) -> Unit,
    ): Pair<ByteArray?, MediaExifMetadata>? {
        if (isCancelled()) return null
        val fileParam = (item.remoteSlot shl 24) or (item.remoteFileId and 0xFFFF)
        var previewBytes: ByteArray? = null
        if (item.kind != CameraMediaKind.VIDEO) {
            val screenResp = runCatching {
                endpoint.execute(
                    PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA,
                    intArrayOf(item.remoteContentId, fileParam, PtpConstants.SONY_COMPRESSED_SCREENNAIL),
                )
            }.getOrNull()
            if (screenResp?.responseCode == PtpConstants.RESP_OK && screenResp.data != null && screenResp.data.isNotEmpty()) {
                previewBytes = screenResp.data
                onQuickPreview(screenResp.data)
            } else if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "0x923E(2) screennail unavailable for ${item.filename}: code=0x%04X".format(screenResp?.responseCode ?: 0))
            }
        }

        if (isCancelled()) return null

        var exifBytes: ByteArray? = null
        if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && item.sizeBytes in 1L..MAX_REMOTE_FULL_JPEG_BYTES) {
            val out = ByteArrayOutputStream()
            val ok = runCatching {
                MediaDownloadRunner.streamRemoteTransferRange(
                    endpoint = endpoint,
                    item = item,
                    startOffset = 0L,
                    length = item.sizeBytes,
                    destination = out,
                    isCancelled = isCancelled,
                )
            }.getOrDefault(false)
            if (isCancelled()) return null
            if (ok && out.size() > 0) {
                val full = out.toByteArray()
                previewBytes = full
                exifBytes = full
            }
        }

        if (isCancelled()) return null

        if (exifBytes == null && item.kind != CameraMediaKind.VIDEO && item.sizeBytes > 0L) {
            val headerLen = minOf(item.sizeBytes, HEADER_READ_BYTES)
            val out = ByteArrayOutputStream()
            val ok = runCatching {
                MediaDownloadRunner.streamRemoteTransferRange(
                    endpoint = endpoint,
                    item = item,
                    startOffset = 0L,
                    length = headerLen,
                    destination = out,
                    isCancelled = isCancelled,
                )
            }.getOrDefault(false)
            if (isCancelled()) return null
            if (ok && out.size() > 0) {
                exifBytes = out.toByteArray()
                if (previewBytes == null) {
                    previewBytes = extractLargestEmbeddedJpeg(exifBytes)
                }
            }
        }

        if (isCancelled()) return null

        if (previewBytes == null) {
            previewBytes = cache.get(item) ?: runCatching {
                endpoint.execute(
                    PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA,
                    intArrayOf(item.remoteContentId, fileParam, PtpConstants.SONY_COMPRESSED_THUMBNAIL),
                )
            }.getOrNull()?.takeIf { it.responseCode == PtpConstants.RESP_OK }?.data?.takeIf { it.isNotEmpty() }
        }

        if (exifBytes == null) exifBytes = previewBytes
        if (previewBytes == null) {
            error("Preview unavailable for ${item.filename}")
        }

        val meta = extractMeta(item, exifBytes)
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Viewer ${item.filename}: preview=${previewBytes.size}B exif=${exifBytes?.size ?: 0}B hasTags=${meta.hasCameraTags}")
        }
        return previewBytes to meta
    }

    private fun fetchLegacy(
        endpoint: PtpEndpoint,
        devInfo: PtpDeviceInfo?,
        item: CameraMediaItem,
        fetchFullJpeg: Boolean,
        cache: MediaThumbnailCache,
        isCancelled: () -> Boolean,
    ): Pair<ByteArray?, MediaExifMetadata>? {
        if (isCancelled()) return null
        var previewBytes: ByteArray? = null
        var exifBytes: ByteArray? = null
        var getObjCode: Int? = null

        if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && item.sizeBytes <= MAX_LEGACY_FULL_JPEG_BYTES) {
            val out = ByteArrayOutputStream()
            val code = endpoint.streamData(PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
            getObjCode = code
            if (code == PtpConstants.RESP_OK && out.size() > 0) {
                previewBytes = out.toByteArray()
                exifBytes = previewBytes
            }
        }

        if (isCancelled()) return null

        if (exifBytes == null && devInfo?.supportsPartialObject == true && item.kind != CameraMediaKind.VIDEO) {
            val headerLen = minOf(item.sizeBytes, HEADER_READ_BYTES).toInt().coerceAtLeast(1)
            val partialResp = runCatching {
                endpoint.execute(
                    PtpConstants.OP_GET_PARTIAL_OBJECT,
                    intArrayOf(item.objectHandle, 0, headerLen),
                )
            }.getOrNull()
            if (partialResp?.responseCode == PtpConstants.RESP_OK && partialResp.data != null) {
                exifBytes = partialResp.data
                if (previewBytes == null) {
                    previewBytes = extractLargestEmbeddedJpeg(exifBytes)
                }
            }
        }

        if (isCancelled()) return null

        if (previewBytes == null) {
            val cached = cache.get(item)
            val thumbResp = if (cached == null) {
                runCatching {
                    endpoint.execute(PtpConstants.OP_GET_THUMB, intArrayOf(item.objectHandle))
                }.getOrNull()
            } else {
                null
            }
            previewBytes = cached ?: thumbResp?.data?.takeIf { it.isNotEmpty() }?.also {
                cache.put(item, it)
            }
            if (exifBytes == null) exifBytes = previewBytes
            if (previewBytes == null) {
                error(
                    "Preview unavailable (GetObject=${getObjCode?.let { "0x%04X".format(it) } ?: "-"}, " +
                        "GetThumb=${thumbResp?.let { "0x%04X".format(it.responseCode) } ?: "-"})",
                )
            }
        }

        return previewBytes to extractMeta(item, exifBytes)
    }

    private fun extractLargestEmbeddedJpeg(bytes: ByteArray): ByteArray? {
        var best: ByteArray? = null
        var i = 0
        while (i + 3 < bytes.size) {
            if (bytes[i] == 0xFF.toByte() && bytes[i + 1] == 0xD8.toByte() && bytes[i + 2] == 0xFF.toByte()) {
                var j = i + 3
                while (j + 1 < bytes.size) {
                    if (bytes[j] == 0xFF.toByte() && bytes[j + 1] == 0xD9.toByte()) {
                        val len = (j + 2) - i
                        if (len >= 32_768 && (best == null || len > best.size)) {
                            best = bytes.copyOfRange(i, j + 2)
                        }
                        i = j + 2
                        break
                    }
                    j++
                }
                if (j + 1 >= bytes.size) break
            } else {
                i++
            }
        }
        return best
    }

    private fun extractMeta(item: CameraMediaItem, exifBytes: ByteArray?): MediaExifMetadata {
        return if (exifBytes != null) {
            MediaMetadataExtractor.extract(exifBytes, item.width, item.height)
        } else {
            MediaExifMetadata(
                dimensions = if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else null,
            )
        }
    }
}
