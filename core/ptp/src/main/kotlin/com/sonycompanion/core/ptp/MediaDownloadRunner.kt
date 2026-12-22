package com.sonycompanion.core.ptp

import java.io.OutputStream

/**
 * Chunked RemoteTransfer (`0x923D`) and legacy PTP (`GetObject`) media download runner.
 */
internal object MediaDownloadRunner {

    private const val REMOTE_CHUNK_BYTES = 4L * 1024 * 1024

    fun runBatch(
        endpoint: PtpEndpoint,
        items: List<CameraMediaItem>,
        isCancelled: () -> Boolean,
        onItemStart: (index: Int, item: CameraMediaItem) -> Unit,
        saveItem: (item: CameraMediaItem, writer: (OutputStream) -> Unit) -> Result<Unit>,
    ): Pair<Int, String?> {
        var savedCount = 0
        var lastError: String? = null
        items.forEachIndexed { idx, item ->
            if (isCancelled()) return savedCount to lastError
            onItemStart(idx, item)
            val res = saveItem(item) { out ->
                if (item.isRemoteTransfer) {
                    if (item.sizeBytes <= 0L) error("Unknown file size for ${item.filename}")
                    val ok = streamRemoteTransferRange(
                        endpoint = endpoint,
                        item = item,
                        startOffset = 0L,
                        length = item.sizeBytes,
                        destination = out,
                        isCancelled = isCancelled,
                        throwOnError = true,
                    )
                    if (!ok) error("GetContentsData(${item.filename}) aborted")
                } else {
                    val code = endpoint.streamData(PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
                    if (code != PtpConstants.RESP_OK) {
                        error("GetObject(${item.filename}) returned 0x%04X".format(code))
                    }
                }
            }
            if (res.isSuccess) {
                savedCount++
            } else {
                lastError = res.exceptionOrNull()?.message ?: "Save failed"
            }
        }
        return savedCount to lastError
    }

    fun streamRemoteTransferRange(
        endpoint: PtpEndpoint,
        item: CameraMediaItem,
        startOffset: Long,
        length: Long,
        destination: OutputStream,
        isCancelled: () -> Boolean = { false },
        throwOnError: Boolean = false,
    ): Boolean {
        val fileParam = (item.remoteSlot shl 24) or (item.remoteFileId and 0xFFFF)
        val totalFileSize = item.sizeBytes
        var offset = startOffset
        val end = minOf(startOffset + length, totalFileSize)
        while (offset < end) {
            if (isCancelled()) return false
            val want = minOf(REMOTE_CHUNK_BYTES, end - offset).toInt()
            val isLast = (offset + want) >= totalFileSize
            val sizeParam = if (isLast) want or (1 shl 31) else want
            var copied = 0L
            val code = endpoint.streamData(
                PtpConstants.OP_SONY_GET_CONTENTS_DATA,
                intArrayOf(
                    item.remoteContentId,
                    fileParam,
                    offset.toInt(),
                    (offset ushr 32).toInt(),
                    sizeParam,
                ),
                destination,
            ) { bytes -> copied = bytes }
            if (code != PtpConstants.RESP_OK) {
                if (throwOnError) error("GetContentsData(${item.filename}) returned 0x%04X".format(code))
                return false
            }
            offset += if (copied > 0L) copied else want.toLong()
        }
        return true
    }
}
