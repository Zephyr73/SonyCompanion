package com.sonycompanion.core.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class RemoteTransferPage(
    val items: List<CameraMediaItem>,
    val contentCount: Int,
    val lastCreatedUtcMs: Long,
    val parseError: String? = null,
)

/**
 * Decodes Sony RemoteTransfer responses:
 * - 0x923B (GetCapturedDateList)
 * - 0x923C (GetContentsInfoList)
 */
object SonyRemoteTransferParser {

    private const val LIST_HEADER_BYTES = 0x90
    private const val VIDEO_PARAM_BYTES = 0x4C
    private const val AUDIO_PARAM_BYTES = 0x10
    private const val UMID_BYTES = 32
    private const val MAX_CONTENT_COUNT = 100_000

    private val ptpDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").withZone(ZoneOffset.UTC)

    fun parseCapturedDateList(data: ByteArray): List<Long> {
        if (data.size < 4) return emptyList()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        if (count <= 0 || count > buf.remaining() / 8) return emptyList()
        return List(count) { buf.long }
    }

    fun parseContentsInfoList(data: ByteArray, slot: Int): RemoteTransferPage {
        if (data.size < LIST_HEADER_BYTES + 4) {
            return RemoteTransferPage(emptyList(), 0, 0L)
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(LIST_HEADER_BYTES)
        val contentCount = buf.int
        if (contentCount <= 0 || contentCount > MAX_CONTENT_COUNT) {
            return RemoteTransferPage(emptyList(), 0, 0L)
        }

        val items = ArrayList<CameraMediaItem>(minOf(contentCount, buf.remaining() / 68 + 1))
        var lastCreatedUtcMs = 0L
        var parseError: String? = null

        fun failOut(reason: String): RemoteTransferPage = RemoteTransferPage(
            items = items,
            contentCount = contentCount,
            lastCreatedUtcMs = lastCreatedUtcMs,
            parseError = reason,
        )

        for (i in 0 until contentCount) {
            if (buf.remaining() < 68) {
                parseError = "content[$i] truncated header (${buf.remaining()}B left)"
                break
            }
            buf.int // type (1=still, 4=movie)
            val contentId = buf.int
            val dirNumber = buf.int
            buf.int // fileNumber
            buf.int // groupType
            buf.int // groupId
            buf.int // representative
            val createdUtcMs = buf.long
            buf.long // modifiedUtcMs
            val createdLocalMs = buf.long
            buf.long // modifiedLocalMs
            buf.int // rating
            buf.int // protected
            buf.int // dummy

            lastCreatedUtcMs = createdUtcMs

            val shotMarkCount = buf.int
            if (shotMarkCount > 0 && buf.remaining() >= shotMarkCount) {
                buf.position(buf.position() + shotMarkCount)
            } else if (shotMarkCount < 0 || buf.remaining() < shotMarkCount) {
                return failOut("content[$i] bad shotMarkCount=$shotMarkCount (${buf.remaining()}B left)")
            }

            if (buf.remaining() < 4) return failOut("content[$i] missing fileCount")
            val fileCount = buf.int
            val captureDateRaw = formatMsAsPtpDate(if (createdLocalMs > 0) createdLocalMs else createdUtcMs)

            for (j in 0 until fileCount) {
                if (buf.remaining() < 8) return failOut("content[$i].file[$j] truncated header")
                val fileId = buf.int and 0xFFFF
                val pathLen = buf.int
                if (pathLen < 0 || buf.remaining() < pathLen) {
                    return failOut("content[$i].file[$j] bad pathLen=$pathLen (${buf.remaining()}B left)")
                }
                val pathBytes = ByteArray(pathLen)
                buf.get(pathBytes)
                val fullPath = String(pathBytes, Charsets.UTF_8).trimEnd('\u0000')
                val normalizedPath = fullPath.replace('\\', '/')
                val parentDir = normalizedPath.substringBeforeLast('/', missingDelimiterValue = "")
                val folder = when {
                    parentDir.isNotEmpty() -> "slot$slot:$parentDir"
                    dirNumber > 0 -> "slot$slot:dir$dirNumber"
                    else -> ""
                }
                val filename = normalizedPath.substringAfterLast('/').ifBlank {
                    "IMG_${contentId}_$fileId"
                }

                if (buf.remaining() < 12 + UMID_BYTES + 12) {
                    return failOut("content[$i].file[$j] truncated body (${buf.remaining()}B left)")
                }
                val format = buf.int
                val sizeBytes = buf.long
                buf.position(buf.position() + UMID_BYTES)

                var width = 0
                var height = 0
                val hasImageParams = buf.int
                if (hasImageParams != 0) {
                    if (buf.remaining() < 8) return failOut("content[$i].file[$j] truncated imageParams")
                    width = buf.int
                    height = buf.int
                }

                if (buf.remaining() < 4) return failOut("content[$i].file[$j] missing hasVideoParams")
                val hasVideoParams = buf.int
                if (hasVideoParams != 0) {
                    if (buf.remaining() < VIDEO_PARAM_BYTES) {
                        return failOut("content[$i].file[$j] truncated videoParams (${buf.remaining()}B left)")
                    }
                    buf.position(buf.position() + VIDEO_PARAM_BYTES)
                }

                if (buf.remaining() < 4) return failOut("content[$i].file[$j] missing hasAudioParams")
                val hasAudioParams = buf.int
                if (hasAudioParams != 0) {
                    if (buf.remaining() < AUDIO_PARAM_BYTES) {
                        return failOut("content[$i].file[$j] truncated audioParams (${buf.remaining()}B left)")
                    }
                    buf.position(buf.position() + AUDIO_PARAM_BYTES)
                }

                val ext = filename.substringAfterLast('.', "").lowercase()
                val kind = when {
                    format == PtpConstants.FORMAT_EXIF_JPEG ||
                        format == PtpConstants.FORMAT_SONY_HEIF ||
                        format == PtpConstants.FORMAT_HEIF ||
                        ext in setOf("jpg", "jpeg", "hif", "heif") -> CameraMediaKind.JPEG
                    format == PtpConstants.FORMAT_SONY_RAW ||
                        ext in setOf("arw", "dng") -> CameraMediaKind.RAW
                    format == PtpConstants.FORMAT_MP4 ||
                        format == PtpConstants.FORMAT_MPEG ||
                        format == PtpConstants.FORMAT_ASF ||
                        ext in setOf("mp4", "mov", "mts", "m2ts") -> CameraMediaKind.VIDEO
                    else -> CameraMediaKind.OTHER
                }

                // Skip sidecar XML files (e.g., 0xBA82) from the media gallery
                if (kind == CameraMediaKind.OTHER) continue

                val uniqueHandle = ((slot and 0x03) shl 29) xor
                    ((fileId and 0x1F) shl 24) xor
                    (contentId and 0x00FF_FFFF)
                items.add(
                    CameraMediaItem(
                        objectHandle = uniqueHandle,
                        filename = filename,
                        objectFormat = format,
                        sizeBytes = sizeBytes,
                        width = width,
                        height = height,
                        captureDateRaw = captureDateRaw,
                        kind = kind,
                        remoteSlot = slot,
                        remoteContentId = contentId,
                        remoteFileId = fileId,
                        folder = folder,
                    ),
                )
            }
        }

        return RemoteTransferPage(
            items = items,
            contentCount = contentCount,
            lastCreatedUtcMs = lastCreatedUtcMs,
            parseError = parseError,
        )
    }

    private fun formatMsAsPtpDate(ms: Long): String {
        if (ms <= 0L) return ""
        return ptpDateFormatter.format(Instant.ofEpochMilli(ms))
    }
}
