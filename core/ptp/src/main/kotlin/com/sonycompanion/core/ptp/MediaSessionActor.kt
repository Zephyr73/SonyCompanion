package com.sonycompanion.core.ptp

import android.util.Log
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class PtpResult(val responseCode: Int, val data: ByteArray?)

sealed interface MediaSessionSource {
    val devInfo: PtpDeviceInfo?

    data class RemoteTransfer(
        override val devInfo: PtpDeviceInfo?,
        val slots: List<Int> = listOf(1),
    ) : MediaSessionSource

    data class LegacyPtp(
        override val devInfo: PtpDeviceInfo?,
        val handles: List<Int>,
    ) : MediaSessionSource
}

/**
 * Abstraction over a single open PTP transport (USB Bulk or Wi-Fi PTP/IP).
 */
interface PtpEndpoint : AutoCloseable {
    val label: String
    fun execute(
        opCode: Short,
        params: IntArray = intArrayOf(),
        expectDataOut: Boolean = false,
    ): PtpResult

    fun sendCommandWithData(
        opCode: Short,
        params: IntArray,
        payload: ByteArray,
    ): Int

    fun streamData(
        opCode: Short,
        params: IntArray,
        destination: OutputStream,
        onProgress: (Long) -> Unit = {},
    ): Int

    fun setEventListener(listener: ((eventCode: Int) -> Unit)?) {}

    fun closeQuietly()
}

/**
 * Single long-lived session coordinator for camera media browsing, thumbnails, viewer, and batch import.
 *
 * All operations execute on a single dedicated thread with a 3-tier priority scheduler:
 * - Priority 1 (Immediate): Viewer preview/EXIF and batch downloads.
 * - Priority 2 (Visible Viewport): Thumbnails for currently visible grid items.
 * - Priority 3 (Background): Chunked catalog metadata scan (0x923B/0x923C pages or 24-handle MTP chunks).
 */
class MediaSessionActor(
    private val thumbnailCache: MediaThumbnailCache,
    private val diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
) {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SonyMediaActor").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val shutdownRequested = AtomicBoolean(false)

    private sealed interface ImmediateTask {
        val done: CompletableDeferred<Any?>
        fun run(endpoint: PtpEndpoint?, devInfo: PtpDeviceInfo?)
    }

    private class ViewerTask(
        val item: CameraMediaItem,
        val fetchFullJpeg: Boolean,
        val cache: MediaThumbnailCache,
        val onQuickPreview: (ByteArray) -> Unit,
        override val done: CompletableDeferred<Any?>,
    ) : ImmediateTask {
        override fun run(endpoint: PtpEndpoint?, devInfo: PtpDeviceInfo?) {
            if (endpoint == null) error("No active camera session")
            if (item.isRemoteTransfer) {
                runRemoteTransferViewer(endpoint)
            } else {
                runLegacyViewer(endpoint, devInfo)
            }
        }

        private fun runRemoteTransferViewer(endpoint: PtpEndpoint) {
            if (done.isCancelled) return
            val fileParam = (item.remoteSlot shl 24) or (item.remoteFileId and 0xFFFF)
            // 1. Fetch 1616x1080 screennail (0x923E type=2) first for instant preview.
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
                } else {
                    Log.d(TAG, "0x923E(2) screennail unavailable for ${item.filename}: code=0x%04X".format(screenResp?.responseCode ?: 0))
                }
            }

            if (done.isCancelled) return

            // 2. For JPEGs (<= 35 MB), upgrade to full-resolution JPEG via 0x923D so zoomed previews are never blurry.
            var exifBytes: ByteArray? = null
            if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && item.sizeBytes in 1L..(35L * 1024 * 1024)) {
                val out = ByteArrayOutputStream()
                val ok = runCatching {
                    streamRemoteTransferRange(
                        endpoint = endpoint,
                        item = item,
                        startOffset = 0L,
                        length = item.sizeBytes,
                        destination = out,
                        isCancelled = { done.isCancelled },
                    )
                }.getOrDefault(false)
                if (done.isCancelled) return
                if (ok && out.size() > 0) {
                    val full = out.toByteArray()
                    previewBytes = full
                    exifBytes = full
                }
            }

            if (done.isCancelled) return

            // 3. For RAW (or if JPEG full download skipped), read 512 KB header via 0x923D for full TIFF/EXIF tags.
            if (exifBytes == null && item.kind != CameraMediaKind.VIDEO && item.sizeBytes > 0L) {
                val headerLen = minOf(item.sizeBytes, 524_288L)
                val out = ByteArrayOutputStream()
                val ok = runCatching {
                    streamRemoteTransferRange(
                        endpoint = endpoint,
                        item = item,
                        startOffset = 0L,
                        length = headerLen,
                        destination = out,
                        isCancelled = { done.isCancelled },
                    )
                }.getOrDefault(false)
                if (done.isCancelled) return
                if (ok && out.size() > 0) {
                    exifBytes = out.toByteArray()
                    // If 0x923E(2) failed on ARW, check for embedded JPEG preview in the header.
                    if (previewBytes == null) {
                        previewBytes = extractLargestEmbeddedJpeg(exifBytes)
                    }
                }
            }

            if (done.isCancelled) return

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
            Log.d(TAG, "Viewer ${item.filename}: preview=${previewBytes.size}B exif=${exifBytes?.size ?: 0}B hasTags=${meta.hasCameraTags}")
            done.complete(previewBytes to meta)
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

        private fun runLegacyViewer(endpoint: PtpEndpoint, devInfo: PtpDeviceInfo?) {
            if (done.isCancelled) return
            var previewBytes: ByteArray? = null
            var exifBytes: ByteArray? = null
            var getObjCode: Int? = null

            if (item.kind == CameraMediaKind.JPEG && fetchFullJpeg && item.sizeBytes <= 40L * 1024 * 1024) {
                val out = ByteArrayOutputStream()
                val code = endpoint.streamData(PtpConstants.OP_GET_OBJECT, intArrayOf(item.objectHandle), out) {}
                getObjCode = code
                if (code == PtpConstants.RESP_OK && out.size() > 0) {
                    previewBytes = out.toByteArray()
                    exifBytes = previewBytes
                }
            }

            if (done.isCancelled) return

            if (exifBytes == null && devInfo?.supportsPartialObject == true && item.kind != CameraMediaKind.VIDEO) {
                val headerLen = minOf(item.sizeBytes, 524_288L).toInt().coerceAtLeast(1)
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

            if (done.isCancelled) return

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

            val meta = extractMeta(item, exifBytes)
            done.complete(previewBytes to meta)
        }
    }

    private class DownloadBatchTask(
        val items: List<CameraMediaItem>,
        val onItemStart: (index: Int, item: CameraMediaItem) -> Unit,
        val saveItem: (item: CameraMediaItem, writer: (OutputStream) -> Unit) -> Result<Unit>,
        override val done: CompletableDeferred<Any?>,
    ) : ImmediateTask {
        override fun run(endpoint: PtpEndpoint?, devInfo: PtpDeviceInfo?) {
            if (endpoint == null) error("No active camera session")
            var savedCount = 0
            var lastError: String? = null
            items.forEachIndexed { idx, item ->
                if (done.isCancelled) return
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
            done.complete(savedCount to lastError)
        }
    }

    private class CustomSessionTask(
        val block: (PtpEndpoint?) -> Any?,
        override val done: CompletableDeferred<Any?>,
    ) : ImmediateTask {
        override fun run(endpoint: PtpEndpoint?, devInfo: PtpDeviceInfo?) {
            done.complete(block(endpoint))
        }
    }

    private val immediateQueue = ConcurrentLinkedQueue<ImmediateTask>()
    private val visibleItemsRef = AtomicReference<List<CameraMediaItem>>(emptyList())
    private val failedThumbHandles = ConcurrentHashMap.newKeySet<Int>()
    private val fetchedThumbHandles = ConcurrentHashMap.newKeySet<Int>()

    private val sessionGeneration = AtomicInteger(0)
    private val closeRequested = AtomicBoolean(false)
    private val sessionOpenFlag = AtomicBoolean(false)

    val hasActiveSession: Boolean get() = sessionOpenFlag.get()

    // Active actor state (only touched on actor thread)
    private var activeEndpoint: PtpEndpoint? = null
    private var activeDevInfo: PtpDeviceInfo? = null
    private var isRemoteTransferMode = false
    private var remoteSlots: MutableList<Int> = mutableListOf()
    private var remoteSlotIdx = 0
    private var remoteDatesChecked = false
    private var remoteWindows: List<RemoteDateWindow> = emptyList()
    private var remoteWindowIdx = 0
    private var remoteAfterMs = 0L
    private var remotePagesLoaded = 0
    private var pendingHandles: MutableList<Int> = mutableListOf()

    private data class RemoteDateWindow(
        val afterStartMs: Long,
        val stopAfterUtcMs: Long,
        val datesInWindow: List<Long>,
    )
    private var handleCursor = 0
    private var scannedItems: MutableList<CameraMediaItem> = mutableListOf()
    private var seenHandles: HashSet<Int> = HashSet()
    private var activeGen = 0
    private var onCatalogUpdateCb: ((List<CameraMediaItem>, Int, Int) -> Unit)? = null
    private var onCatalogCompleteCb: ((List<CameraMediaItem>) -> Unit)? = null
    private var onCatalogErrorCb: ((Throwable) -> Unit)? = null
    private var onThumbLoadedCb: ((Int, ByteArray) -> Unit)? = null

    init {
        scope.launch {
            runActorLoop()
        }
    }

    private suspend fun runActorLoop() {
        while (!shutdownRequested.get()) {
            if (closeRequested.getAndSet(false)) {
                closeActiveEndpoint()
            }

            // Priority 1: Immediate tasks (viewer, downloads, session switch)
            val imm = immediateQueue.poll()
            if (imm != null) {
                if (imm.done.isCancelled) continue
                try {
                    imm.run(activeEndpoint, activeDevInfo)
                } catch (t: Throwable) {
                    if (!imm.done.isCompleted) {
                        imm.done.completeExceptionally(t)
                    }
                }
                continue
            }

            val endpoint = activeEndpoint
            if (endpoint == null) {
                wakeup.receive()
                continue
            }

            // Priority 2: Visible viewport thumbnails
            val nextThumbItem = findNextVisibleThumbItem()
            if (nextThumbItem != null) {
                val cached = thumbnailCache.get(nextThumbItem)
                if (cached != null) {
                    fetchedThumbHandles.add(nextThumbItem.objectHandle)
                    onThumbLoadedCb?.invoke(nextThumbItem.objectHandle, cached)
                    continue
                }
                val resp = runCatching {
                    if (nextThumbItem.isRemoteTransfer) {
                        val fileParam = (nextThumbItem.remoteSlot shl 24) or (nextThumbItem.remoteFileId and 0xFFFF)
                        endpoint.execute(
                            PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA,
                            intArrayOf(nextThumbItem.remoteContentId, fileParam, PtpConstants.SONY_COMPRESSED_THUMBNAIL),
                        )
                    } else {
                        endpoint.execute(PtpConstants.OP_GET_THUMB, intArrayOf(nextThumbItem.objectHandle))
                    }
                }.onFailure { err ->
                    Log.w(TAG, "Thumb failed for ${nextThumbItem.filename}: ${err.message}")
                }.getOrNull()
                val bytes = resp?.data
                if (resp?.responseCode == PtpConstants.RESP_OK && bytes != null && bytes.isNotEmpty()) {
                    thumbnailCache.put(nextThumbItem, bytes)
                    fetchedThumbHandles.add(nextThumbItem.objectHandle)
                    onThumbLoadedCb?.invoke(nextThumbItem.objectHandle, bytes)
                } else {
                    failedThumbHandles.add(nextThumbItem.objectHandle)
                }
                continue
            }

            // Priority 3: Background catalog scan
            if (isRemoteTransferMode && remoteSlotIdx < remoteSlots.size) {
                stepRemoteTransferCatalog(endpoint)
                continue
            }

            if (!isRemoteTransferMode && handleCursor < pendingHandles.size) {
                stepLegacyCatalog(endpoint)
                continue
            }

            wakeup.receive()
        }
    }

    private fun stepRemoteTransferCatalog(endpoint: PtpEndpoint) {
        val gen = activeGen
        val slot = remoteSlots[remoteSlotIdx]
        try {
            if (!remoteDatesChecked) {
                val dateResp = endpoint.execute(PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST, intArrayOf(slot))
                if (dateResp.responseCode == 0x201D || dateResp.responseCode == 0x2013) {
                    // Empty slot or single-slot camera
                    advanceRemoteSlot(gen)
                    return
                }
                if (dateResp.responseCode != PtpConstants.RESP_OK) {
                    error("GetCapturedDateList(slot=$slot) returned 0x%04X".format(dateResp.responseCode))
                }
                val dates = dateResp.data?.let { SonyRemoteTransferParser.parseCapturedDateList(it) }.orEmpty()
                Log.i(TAG, "0x923B(slot=$slot) dates=${dates.size} min=${dates.minOrNull()} max=${dates.maxOrNull()}")
                if (dates.isEmpty()) {
                    advanceRemoteSlot(gen)
                    return
                }
                remoteWindows = buildNewestFirstWindows(dates)
                remoteWindowIdx = 0
                remoteAfterMs = remoteWindows[0].afterStartMs
                remoteDatesChecked = true
                remotePagesLoaded = 0
                return
            }

            if (remoteWindowIdx >= remoteWindows.size) {
                advanceRemoteSlot(gen)
                return
            }
            val window = remoteWindows[remoteWindowIdx]

            val pageResp = endpoint.execute(
                PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST,
                intArrayOf(
                    remoteAfterMs.toInt(),
                    (remoteAfterMs ushr 32).toInt(),
                    REMOTE_PAGE_SIZE,
                    slot,
                    0,
                ),
            )
            if (pageResp.responseCode != PtpConstants.RESP_OK) {
                error("GetContentsInfoList(slot=$slot) returned 0x%04X".format(pageResp.responseCode))
            }
            val pageData = pageResp.data ?: ByteArray(0)
            val page = SonyRemoteTransferParser.parseContentsInfoList(pageData, slot)
            remotePagesLoaded++
            if (page.parseError != null) {
                Log.w(TAG, "0x923C parse warning: ${page.parseError} (items=${page.items.size}/${page.contentCount})")
            }
            Log.i(
                TAG,
                "0x923C win=$remoteWindowIdx/${remoteWindows.size} page=$remotePagesLoaded " +
                    "after=$remoteAfterMs count=${page.contentCount} items=${page.items.size} lastUtc=${page.lastCreatedUtcMs}",
            )

            var added = 0
            for (item in page.items) {
                if (seenHandles.add(item.objectHandle)) {
                    scannedItems.add(item)
                    added++
                }
            }

            if (gen == sessionGeneration.get()) {
                val sorted = scannedItems.sortedWith(DESC_CAPTURE_COMPARATOR)
                if (visibleItemsRef.get().isEmpty() && sorted.isNotEmpty()) {
                    visibleItemsRef.set(sorted.take(24))
                }
                if (added > 0) {
                    onCatalogUpdateCb?.invoke(sorted, scannedItems.size, scannedItems.size)
                }

                val hitWindowEnd = page.lastCreatedUtcMs >= window.stopAfterUtcMs
                val cursorStalled = page.lastCreatedUtcMs <= remoteAfterMs
                val shortPage = page.contentCount < REMOTE_PAGE_SIZE && page.parseError == null

                if (hitWindowEnd || shortPage) {
                    advanceRemoteWindow(gen)
                } else if (cursorStalled || page.parseError != null) {
                    val baseline = maxOf(remoteAfterMs, page.lastCreatedUtcMs)
                    val nextDate = window.datesInWindow.firstOrNull { it - DAY_MS > baseline }
                    if (nextDate != null) {
                        remoteAfterMs = nextDate - DAY_MS
                    } else {
                        advanceRemoteWindow(gen)
                    }
                } else {
                    remoteAfterMs = page.lastCreatedUtcMs
                }
            }
        } catch (t: Throwable) {
            if (gen == sessionGeneration.get()) {
                Log.e(TAG, "RemoteTransfer catalog failed", t)
                diagnosticsSink.record(DiagChannel.MEDIA, DiagSeverity.ERROR, "0x923C", t.message ?: "RemoteTransfer failed")
                onCatalogErrorCb?.invoke(t)
                remoteSlotIdx = remoteSlots.size
            }
        }
    }

    private fun buildNewestFirstWindows(dates: List<Long>): List<RemoteDateWindow> {
        val sorted = dates.distinct().sorted()
        if (sorted.size <= REMOTE_WINDOW_DATES) {
            return listOf(RemoteDateWindow(afterStartMs = 0L, stopAfterUtcMs = Long.MAX_VALUE, datesInWindow = sorted))
        }
        val windows = mutableListOf<RemoteDateWindow>()
        var endExclusive = sorted.size
        while (endExclusive > 0) {
            val startIdx = maxOf(0, endExclusive - REMOTE_WINDOW_DATES)
            val afterStart = if (startIdx == 0) 0L else maxOf(0L, sorted[startIdx] - DAY_MS)
            val stopAfter = if (endExclusive == sorted.size) Long.MAX_VALUE else sorted[endExclusive] + DAY_MS
            windows.add(
                RemoteDateWindow(
                    afterStartMs = afterStart,
                    stopAfterUtcMs = stopAfter,
                    datesInWindow = sorted.subList(startIdx, endExclusive),
                ),
            )
            endExclusive = startIdx
        }
        return windows
    }

    private fun advanceRemoteWindow(gen: Int) {
        remoteWindowIdx++
        if (remoteWindowIdx < remoteWindows.size) {
            remoteAfterMs = remoteWindows[remoteWindowIdx].afterStartMs
        } else {
            advanceRemoteSlot(gen)
        }
    }

    private fun advanceRemoteSlot(gen: Int) {
        remoteSlotIdx++
        remoteDatesChecked = false
        remoteWindows = emptyList()
        remoteWindowIdx = 0
        remoteAfterMs = 0L
        if (remoteSlotIdx >= remoteSlots.size && gen == sessionGeneration.get()) {
            val finalSorted = scannedItems.sortedWith(DESC_CAPTURE_COMPARATOR)
            diagnosticsSink.record(DiagChannel.MEDIA, DiagSeverity.INFO, "Catalog", "RemoteTransfer scan complete: ${finalSorted.size} items")
            onCatalogCompleteCb?.invoke(finalSorted)
        }
    }

    private fun stepLegacyCatalog(endpoint: PtpEndpoint) {
        val gen = activeGen
        val end = minOf(handleCursor + CATALOG_CHUNK_SIZE, pendingHandles.size)
        var added = 0
        try {
            while (handleCursor < end) {
                if (gen != sessionGeneration.get()) break
                val handle = pendingHandles[handleCursor++]
                if (!seenHandles.add(handle)) continue
                val infoResp = runCatching {
                    endpoint.execute(PtpConstants.OP_GET_OBJECT_INFO, intArrayOf(handle))
                }.getOrNull() ?: continue
                val infoData = infoResp.data ?: continue
                val parsed = PtpObjectParser.parseObjectInfo(handle, infoData) ?: continue
                if (parsed.objectFormat == PtpConstants.FORMAT_ASSOCIATION) continue
                scannedItems.add(parsed)
                added++
            }
            if (gen == sessionGeneration.get()) {
                val sorted = scannedItems.sortedWith(DESC_CAPTURE_COMPARATOR)
                if (visibleItemsRef.get().isEmpty() && sorted.isNotEmpty()) {
                    visibleItemsRef.set(sorted.take(24))
                }
                if (added > 0 || handleCursor >= pendingHandles.size) {
                    onCatalogUpdateCb?.invoke(sorted, handleCursor, pendingHandles.size)
                }
                if (handleCursor >= pendingHandles.size) {
                    onCatalogCompleteCb?.invoke(sorted)
                }
            }
        } catch (t: Throwable) {
            if (gen == sessionGeneration.get()) {
                Log.e(TAG, "Legacy catalog chunk failed", t)
                onCatalogErrorCb?.invoke(t)
                pendingHandles.clear()
            }
        }
    }

    private fun findNextVisibleThumbItem(): CameraMediaItem? {
        val visible = visibleItemsRef.get()
        for (item in visible) {
            if (item.kind == CameraMediaKind.OTHER) continue
            val h = item.objectHandle
            if (h !in fetchedThumbHandles && h !in failedThumbHandles) {
                return item
            }
        }
        return null
    }

    private fun closeActiveEndpoint() {
        val ep = activeEndpoint
        activeEndpoint = null
        sessionOpenFlag.set(false)
        activeDevInfo = null
        isRemoteTransferMode = false
        remoteSlots.clear()
        remoteSlotIdx = 0
        remoteDatesChecked = false
        remoteWindows = emptyList()
        remoteWindowIdx = 0
        remoteAfterMs = 0L
        pendingHandles.clear()
        handleCursor = 0
        scannedItems.clear()
        seenHandles.clear()
        if (ep != null) {
            Log.d(TAG, "Closing endpoint ${ep.label}")
            runCatching { ep.closeQuietly() }
            runCatching { ep.close() }
        }
    }

    suspend fun startSession(
        openEndpoint: () -> Pair<PtpEndpoint, MediaSessionSource>,
        onCatalogUpdate: (items: List<CameraMediaItem>, scannedCount: Int, totalCount: Int) -> Unit,
        onCatalogComplete: (items: List<CameraMediaItem>) -> Unit,
        onCatalogError: (Throwable) -> Unit,
        onThumbnailLoaded: (handle: Int, bytes: ByteArray) -> Unit,
    ) {
        val gen = sessionGeneration.incrementAndGet()
        visibleItemsRef.set(emptyList())
        failedThumbHandles.clear()
        fetchedThumbHandles.clear()

        val deferred = CompletableDeferred<Any?>()
        immediateQueue.add(
            CustomSessionTask(
                block = { _ ->
                    closeActiveEndpoint()
                    if (gen != sessionGeneration.get()) return@CustomSessionTask Unit
                    val (ep, source) = openEndpoint()
                    activeEndpoint = ep
                    sessionOpenFlag.set(true)
                    activeDevInfo = source.devInfo
                    activeGen = gen
                    scannedItems = mutableListOf()
                    seenHandles = HashSet()
                    onCatalogUpdateCb = onCatalogUpdate
                    onCatalogCompleteCb = onCatalogComplete
                    onCatalogErrorCb = onCatalogError
                    onThumbLoadedCb = onThumbnailLoaded

                    when (source) {
                        is MediaSessionSource.RemoteTransfer -> {
                            isRemoteTransferMode = true
                            remoteSlots = source.slots.toMutableList()
                            remoteSlotIdx = 0
                            remoteDatesChecked = false
                            remoteAfterMs = 0L
                            pendingHandles = mutableListOf()
                            handleCursor = 0
                            Log.i(TAG, "Started RemoteTransfer session ${ep.label}, slots=$remoteSlots")
                        }
                        is MediaSessionSource.LegacyPtp -> {
                            isRemoteTransferMode = false
                            remoteSlots = mutableListOf()
                            pendingHandles = source.handles.reversed().toMutableList()
                            handleCursor = 0
                            Log.i(TAG, "Started LegacyPTP session ${ep.label}: ${source.handles.size} handles")
                            if (pendingHandles.isEmpty()) {
                                onCatalogComplete(emptyList())
                            }
                        }
                    }
                    Unit
                },
                done = deferred,
            ),
        )
        wakeup.trySend(Unit)
        deferred.await()
    }

    /**
     * Re-opens the underlying transport endpoint without clearing or re-scanning the
     * already-loaded media catalog (used after temporarily yielding the camera's single PTP link).
     */
    suspend fun reattachEndpoint(
        openEndpoint: () -> Pair<PtpEndpoint, MediaSessionSource>,
    ) {
        val deferred = CompletableDeferred<Any?>()
        immediateQueue.add(
            CustomSessionTask(
                block = { _ ->
                    if (!sessionOpenFlag.get()) {
                        val (ep, source) = openEndpoint()
                        activeEndpoint = ep
                        activeDevInfo = source.devInfo
                        sessionOpenFlag.set(true)
                        Log.i(TAG, "Reattached media endpoint ${ep.label}")
                    }
                    Unit
                },
                done = deferred,
            ),
        )
        wakeup.trySend(Unit)
        deferred.await()
    }

    fun updateVisibleItems(items: List<CameraMediaItem>) {
        visibleItemsRef.set(items)
        wakeup.trySend(Unit)
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun fetchViewerData(
        item: CameraMediaItem,
        fetchFullJpeg: Boolean = true,
        onQuickPreview: (ByteArray) -> Unit = {},
    ): Result<Pair<ByteArray?, MediaExifMetadata>> {
        val deferred = CompletableDeferred<Any?>()
        immediateQueue.add(ViewerTask(item, fetchFullJpeg, thumbnailCache, onQuickPreview, deferred))
        wakeup.trySend(Unit)
        return try {
            Result.success(deferred.await() as Pair<ByteArray?, MediaExifMetadata>)
        } catch (e: CancellationException) {
            deferred.cancel()
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun downloadObjects(
        items: List<CameraMediaItem>,
        onItemStart: (index: Int, item: CameraMediaItem) -> Unit,
        saveItem: (item: CameraMediaItem, writer: (OutputStream) -> Unit) -> Result<Unit>,
    ): Pair<Int, String?> {
        val deferred = CompletableDeferred<Any?>()
        immediateQueue.add(DownloadBatchTask(items, onItemStart, saveItem, deferred))
        wakeup.trySend(Unit)
        return try {
            deferred.await() as Pair<Int, String?>
        } catch (e: CancellationException) {
            deferred.cancel()
            throw e
        } catch (t: Throwable) {
            0 to (t.message ?: "Download failed")
        }
    }

    fun closeSession() {
        sessionGeneration.incrementAndGet()
        sessionOpenFlag.set(false)
        visibleItemsRef.set(emptyList())
        closeRequested.set(true)
        wakeup.trySend(Unit)
    }

    /**
     * Requests session close and suspends until the actor thread has sent `OP_CLOSE_SESSION`
     * and closed the underlying transport socket (preventing concurrent PTP/IP collisions).
     */
    suspend fun closeSessionAndWait(timeoutMs: Long = 1_500L) {
        closeSession()
        if (shutdownRequested.get()) return
        val deferred = CompletableDeferred<Any?>()
        val task = CustomSessionTask(
            block = {
                closeActiveEndpoint()
                Unit
            },
            done = deferred,
        )
        immediateQueue.add(task)
        wakeup.trySend(Unit)
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
    }

    fun shutdown() {
        if (!shutdownRequested.compareAndSet(false, true)) return
        sessionGeneration.incrementAndGet()
        sessionOpenFlag.set(false)
        visibleItemsRef.set(emptyList())
        closeRequested.set(true)
        wakeup.close()
        runCatching { closeActiveEndpoint() }
        scope.cancel()
        runCatching { dispatcher.close() }
        runCatching { executor.shutdownNow() }
    }

    companion object {
        private const val TAG = "SonyMediaActor"
        private const val CATALOG_CHUNK_SIZE = 24
        private const val REMOTE_PAGE_SIZE = 100
        private const val REMOTE_WINDOW_DATES = 8
        private const val DAY_MS = 86_400_000L
        private const val REMOTE_CHUNK_BYTES = 4L * 1024 * 1024

        private val DESC_CAPTURE_COMPARATOR = Comparator<CameraMediaItem> { a, b ->
            val aDate = a.captureDateRaw
            val bDate = b.captureDateRaw
            when {
                aDate.isNotEmpty() && bDate.isNotEmpty() -> {
                    val cmp = bDate.compareTo(aDate)
                    if (cmp != 0) cmp else b.objectHandle.compareTo(a.objectHandle)
                }
                aDate.isNotEmpty() -> -1
                bDate.isNotEmpty() -> 1
                else -> b.objectHandle.compareTo(a.objectHandle)
            }
        }

        private fun streamRemoteTransferRange(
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
}
