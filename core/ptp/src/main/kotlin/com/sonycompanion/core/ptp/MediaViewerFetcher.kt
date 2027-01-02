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
        pairedArw: CameraMediaItem? = null,
        canDecodeHeif: (ByteArray) -> Boolean = { true },
    ): Pair<ByteArray?, MediaExifMetadata>? {
        return if (item.isRemoteTransfer) {
            fetchRemoteTransfer(endpoint, devInfo, item, fetchFullJpeg, cache, isCancelled, onQuickPreview, pairedArw, canDecodeHeif)
        } else {
            fetchLegacy(endpoint, devInfo, item, fetchFullJpeg, cache, isCancelled, pairedArw, canDecodeHeif)
        }
    }

    private fun fetchRemoteTransfer(
        endpoint: PtpEndpoint,
        devInfo: PtpDeviceInfo?,
        item: CameraMediaItem,
        fetchFullJpeg: Boolean,
        cache: MediaThumbnailCache,
        isCancelled: () -> Boolean,
        onQuickPreview: (ByteArray) -> Unit,
        pairedArw: CameraMediaItem? = null,
        canDecodeHeif: (ByteArray) -> Boolean = { true },
    ): Pair<ByteArray?, MediaExifMetadata>? {
        if (isCancelled()) return null
        val fileParam = (item.remoteSlot shl 24) or (item.remoteFileId and 0xFFFF)
        val heifItem = isHeifItem(item)
        var previewBytes: ByteArray? = null
        var previewVerifiedDecodable = false
        if (item.kind != CameraMediaKind.VIDEO) {
            val screenResp = runCatching {
                endpoint.execute(
                    PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA,
                    intArrayOf(item.remoteContentId, fileParam, PtpConstants.SONY_COMPRESSED_SCREENNAIL),
                )
            }.getOrNull()
            val screenData = screenResp?.data
            if (screenResp?.responseCode == PtpConstants.RESP_OK && screenData != null) {
                if (isUsableScreennail(screenData)) {
                    previewBytes = screenData
                    onQuickPreview(screenData)
                } else if (heifItem && HeifContainer.isHeif(screenData) && canDecodeHeif(screenData)) {
                    previewBytes = screenData
                    previewVerifiedDecodable = true
                }
            } else if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "0x923E(2) screennail unavailable for ${item.filename}: code=0x%04X".format(screenResp?.responseCode ?: 0))
            }
        }

        if (isCancelled()) return null

        var exifBytes: ByteArray? = null
        if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && !heifItem && item.sizeBytes in 1L..MAX_REMOTE_FULL_JPEG_BYTES) {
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
                if (previewBytes == null && !HeifContainer.isHeif(exifBytes)) {
                    previewBytes = extractLargestEmbeddedJpeg(exifBytes)
                }
            }
        }

        if (isCancelled()) return null

        if (previewBytes == null && exifBytes != null && HeifContainer.isHeif(exifBytes)) {
            val partialHeif = fetchHeifPreviewViaPartialRead(
                endpoint = endpoint,
                devInfo = devInfo,
                item = item,
                headerBytes = exifBytes,
                canDecodeHeif = canDecodeHeif,
                isCancelled = isCancelled,
            )
            if (partialHeif != null) {
                previewBytes = partialHeif
                previewVerifiedDecodable = true
            }
        }

        if (isCancelled()) return null

        previewBytes = resolveUndecodableHeifFallback(
            endpoint = endpoint,
            devInfo = devInfo,
            item = item,
            previewBytes = previewBytes,
            previewVerifiedDecodable = previewVerifiedDecodable,
            exifBytes = exifBytes,
            pairedArw = pairedArw,
            canDecodeHeif = canDecodeHeif,
            isCancelled = isCancelled,
        )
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
        pairedArw: CameraMediaItem? = null,
        canDecodeHeif: (ByteArray) -> Boolean = { true },
    ): Pair<ByteArray?, MediaExifMetadata>? {
        if (isCancelled()) return null
        val heifItem = isHeifItem(item)
        var previewBytes: ByteArray? = null
        var previewVerifiedDecodable = false
        var exifBytes: ByteArray? = null
        var getObjCode: Int? = null

        if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && !heifItem && item.sizeBytes <= MAX_LEGACY_FULL_JPEG_BYTES) {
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
                if (previewBytes == null && !HeifContainer.isHeif(exifBytes)) {
                    previewBytes = extractLargestEmbeddedJpeg(exifBytes)
                }
            }
        }

        if (isCancelled()) return null

        if (exifBytes == null && heifItem && devInfo?.supportsPartialObject != true &&
            item.sizeBytes in 1L..MAX_LEGACY_FULL_JPEG_BYTES
        ) {
            val out = ByteArrayOutputStream()
            val code = endpoint.streamData(PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
            getObjCode = code
            if (code == PtpConstants.RESP_OK && out.size() > 0) {
                val full = out.toByteArray()
                exifBytes = full
                if (HeifContainer.isHeif(full) && canDecodeHeif(full)) {
                    previewBytes = full
                    previewVerifiedDecodable = true
                }
            }
        }

        if (isCancelled()) return null

        if (previewBytes == null && exifBytes != null && HeifContainer.isHeif(exifBytes)) {
            val partialHeif = fetchHeifPreviewViaPartialRead(
                endpoint = endpoint,
                devInfo = devInfo,
                item = item,
                headerBytes = exifBytes,
                canDecodeHeif = canDecodeHeif,
                isCancelled = isCancelled,
            )
            if (partialHeif != null) {
                previewBytes = partialHeif
                previewVerifiedDecodable = true
            }
        }

        if (isCancelled()) return null

        previewBytes = resolveUndecodableHeifFallback(
            endpoint = endpoint,
            devInfo = devInfo,
            item = item,
            previewBytes = previewBytes,
            previewVerifiedDecodable = previewVerifiedDecodable,
            exifBytes = exifBytes,
            pairedArw = pairedArw,
            canDecodeHeif = canDecodeHeif,
            isCancelled = isCancelled,
        )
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

    private fun fetchHeifPreviewViaPartialRead(
        endpoint: PtpEndpoint,
        devInfo: PtpDeviceInfo?,
        item: CameraMediaItem,
        headerBytes: ByteArray,
        canDecodeHeif: (ByteArray) -> Boolean,
        isCancelled: () -> Boolean,
    ): ByteArray? {
        if (isCancelled()) return null
        val loc = HeifContainer.parsePreviewLocation(headerBytes) ?: return null
        if (loc.offset < 0L || loc.length <= 0L) return null
        if (item.sizeBytes > 0L && loc.offset > item.sizeBytes - loc.length) return null

        val sampleBytes = if (loc.offset <= headerBytes.size.toLong() - loc.length) {
            headerBytes.copyOfRange(loc.offset.toInt(), (loc.offset + loc.length).toInt())
        } else if (item.isRemoteTransfer) {
            val out = ByteArrayOutputStream(loc.length.toInt())
            val ok = runCatching {
                MediaDownloadRunner.streamRemoteTransferRange(
                    endpoint = endpoint,
                    item = item,
                    startOffset = loc.offset,
                    length = loc.length,
                    destination = out,
                    isCancelled = isCancelled,
                )
            }.getOrDefault(false)
            if (ok && out.size().toLong() == loc.length) out.toByteArray() else null
        } else if (devInfo?.supportsPartialObject == true &&
            loc.offset <= Int.MAX_VALUE.toLong() &&
            loc.length <= Int.MAX_VALUE.toLong()
        ) {
            runCatching {
                endpoint.execute(
                    PtpConstants.OP_GET_PARTIAL_OBJECT,
                    intArrayOf(item.objectHandle, loc.offset.toInt(), loc.length.toInt()),
                )
            }.getOrNull()?.takeIf { it.responseCode == PtpConstants.RESP_OK }?.data
                ?.takeIf { it.size.toLong() == loc.length }
        } else {
            null
        }
        if (isCancelled() || sampleBytes == null) return null
        val wrapped = HeifContainer.wrapSingleItemHeif(loc, sampleBytes)
        return wrapped.takeIf(canDecodeHeif)
    }

    private fun resolveUndecodableHeifFallback(
        endpoint: PtpEndpoint,
        devInfo: PtpDeviceInfo?,
        item: CameraMediaItem,
        previewBytes: ByteArray?,
        previewVerifiedDecodable: Boolean,
        exifBytes: ByteArray?,
        pairedArw: CameraMediaItem?,
        canDecodeHeif: (ByteArray) -> Boolean,
        isCancelled: () -> Boolean,
    ): ByteArray? {
        if (pairedArw == null || isCancelled()) return previewBytes
        val heifSource = exifBytes ?: previewBytes
        val isHeif = isHeifItem(item) || (heifSource != null && HeifContainer.isHeif(heifSource))
        if (!isHeif) return previewBytes
        val hasDecodableHeif = previewBytes != null &&
            HeifContainer.isHeif(previewBytes) &&
            (previewVerifiedDecodable || canDecodeHeif(previewBytes))
        if (hasDecodableHeif) return previewBytes
        val arwJpeg = fetchArwEmbeddedJpeg(endpoint, devInfo, pairedArw, isCancelled)
        return arwJpeg ?: previewBytes
    }

    private fun fetchArwEmbeddedJpeg(
        endpoint: PtpEndpoint,
        devInfo: PtpDeviceInfo?,
        arwItem: CameraMediaItem,
        isCancelled: () -> Boolean,
    ): ByteArray? {
        if (isCancelled() || arwItem.sizeBytes <= 0L) return null
        val headerBytes = if (arwItem.isRemoteTransfer) {
            val out = ByteArrayOutputStream()
            val headerLen = minOf(arwItem.sizeBytes, RAW_HEADER_READ_BYTES)
            val ok = runCatching {
                MediaDownloadRunner.streamRemoteTransferRange(
                    endpoint = endpoint,
                    item = arwItem,
                    startOffset = 0L,
                    length = headerLen,
                    destination = out,
                    isCancelled = isCancelled,
                )
            }.getOrDefault(false)
            if (ok && out.size() > 0) out.toByteArray() else null
        } else if (devInfo?.supportsPartialObject == true) {
            val headerLen = minOf(arwItem.sizeBytes, RAW_HEADER_READ_BYTES).toInt().coerceAtLeast(1)
            runCatching {
                endpoint.execute(
                    PtpConstants.OP_GET_PARTIAL_OBJECT,
                    intArrayOf(arwItem.objectHandle, 0, headerLen),
                )
            }.getOrNull()?.takeIf { it.responseCode == PtpConstants.RESP_OK }?.data
        } else {
            null
        }
        if (isCancelled() || headerBytes == null) return null
        return extractLargestEmbeddedJpeg(headerBytes)
    }

    internal fun isHeifItem(item: CameraMediaItem): Boolean {
        val name = item.filename
        return name.endsWith(".HIF", ignoreCase = true) ||
            name.endsWith(".HEIF", ignoreCase = true) ||
            name.endsWith(".HEIC", ignoreCase = true)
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
