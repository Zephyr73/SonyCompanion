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
    private const val RAW_HEADER_READ_BYTES = 4L * 1024 * 1024
    private const val MIN_EMBEDDED_JPEG_BYTES = 32_768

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
            // A 4:2:2 HEIF shot returns an HEVC screennail that Android cannot decode; skip HEIF screennails.
            if (screenResp?.responseCode == PtpConstants.RESP_OK && screenResp.data != null &&
                isUsableScreennail(screenResp.data)
            ) {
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
            val headerBytes = if (item.kind == CameraMediaKind.RAW && previewBytes == null) RAW_HEADER_READ_BYTES else HEADER_READ_BYTES
            val headerLen = minOf(item.sizeBytes, headerBytes)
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

    internal fun isUsableScreennail(bytes: ByteArray): Boolean =
        bytes.isNotEmpty() && !HeifContainer.isHeif(bytes)

    /** Largest complete JPEG (>= 32 KB) embedded in [bytes], e.g. the 1616x1080 preview inside an ARW. */
    internal fun extractLargestEmbeddedJpeg(bytes: ByteArray): ByteArray? {
        var best: ByteArray? = null
        var i = 0
        while (i + 3 < bytes.size) {
            if (bytes[i] == 0xFF.toByte() && bytes[i + 1] == 0xD8.toByte() && bytes[i + 2] == 0xFF.toByte()) {
                val end = jpegEnd(bytes, i)
                if (end < 0) {
                    i++
                    continue
                }
                val len = end - i
                if (len >= MIN_EMBEDDED_JPEG_BYTES && (best == null || len > best.size)) {
                    best = bytes.copyOfRange(i, end)
                }
                i = end
            } else {
                i++
            }
        }
        return best
    }

    /** Walks marker segments so an EXIF thumbnail nested in APP1 does not end the outer JPEG early. */
    private fun jpegEnd(b: ByteArray, start: Int): Int {
        var p = start + 2
        while (p + 4 <= b.size) {
            if (b[p] != 0xFF.toByte()) return -1
            val marker = b[p + 1].toInt() and 0xFF
            if (marker == 0xFF) {
                p++
                continue
            }
            if (marker == 0xDA) return scanEntropy(b, p)
            val segLen = ((b[p + 2].toInt() and 0xFF) shl 8) or (b[p + 3].toInt() and 0xFF)
            if (segLen < 2) return -1
            p += 2 + segLen
        }
        return -1
    }

    private fun scanEntropy(b: ByteArray, sos: Int): Int {
        val segLen = ((b[sos + 2].toInt() and 0xFF) shl 8) or (b[sos + 3].toInt() and 0xFF)
        var p = sos + 2 + segLen
        while (p + 1 < b.size) {
            if (b[p] == 0xFF.toByte()) {
                val m = b[p + 1].toInt() and 0xFF
                if (m == 0xD9) return p + 2
                if (m != 0x00 && m !in 0xD0..0xD7 && m != 0xFF) return -1
            }
            p++
        }
        return -1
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
