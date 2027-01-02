package com.sonycompanion.core.ptp

import android.util.Log
import com.sonycompanion.core.model.DiagnosticsSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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
 * - Priority 3 (Background): Chunked catalog metadata scan via [MediaCatalogScanner].
 */
class MediaSessionActor(
    private val thumbnailCache: MediaThumbnailCache,
    diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
) {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SonyMediaActor").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val shutdownRequested = AtomicBoolean(false)
    private val catalogScanner = MediaCatalogScanner(diagnosticsSink = diagnosticsSink)

    private sealed interface ImmediateTask {
        val done: CompletableDeferred<Any?>
        fun run(endpoint: PtpEndpoint?, devInfo: PtpDeviceInfo?)
    }

    private class ViewerTask(
        val item: CameraMediaItem,
        val fetchFullJpeg: Boolean,
        val cache: MediaThumbnailCache,
        val onQuickPreview: (ByteArray) -> Unit,
        val pairedArw: CameraMediaItem?,
        val canDecodeHeif: (ByteArray) -> Boolean,
        override val done: CompletableDeferred<Any?>,
    ) : ImmediateTask {
        override fun run(endpoint: PtpEndpoint?, devInfo: PtpDeviceInfo?) {
            if (endpoint == null) error("No active camera session")
            val result = MediaViewerFetcher.fetch(
                endpoint = endpoint,
                devInfo = devInfo,
                item = item,
                fetchFullJpeg = fetchFullJpeg,
                cache = cache,
                isCancelled = { done.isCancelled },
                onQuickPreview = onQuickPreview,
                pairedArw = pairedArw,
                canDecodeHeif = canDecodeHeif,
            )
            if (result != null) {
                done.complete(result)
            }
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
            val outcome = MediaDownloadRunner.runBatch(
                endpoint = endpoint,
                items = items,
                isCancelled = { done.isCancelled },
                onItemStart = onItemStart,
                saveItem = saveItem,
            )
            if (!done.isCancelled) {
                done.complete(outcome)
            }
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
    private val activeImmediateTask = AtomicReference<ImmediateTask?>(null)
    private val visibleItemsRef = AtomicReference<List<CameraMediaItem>>(emptyList())
    private val thumbAttempts = ConcurrentHashMap<Int, Int>()
    private val failedThumbHandles = ConcurrentHashMap.newKeySet<Int>()
    private val fetchedThumbHandles = ConcurrentHashMap.newKeySet<Int>()

    private val sessionGeneration = AtomicInteger(0)
    private val closeRequested = AtomicBoolean(false)
    private val sessionOpenFlag = AtomicBoolean(false)

    val hasActiveSession: Boolean
        get() = sessionOpenFlag.get() && !closeRequested.get() && !shutdownRequested.get()

    // Active actor state (only touched on actor thread)
    private var activeEndpoint: PtpEndpoint? = null
    private var activeDevInfo: PtpDeviceInfo? = null
    private var activeGen = 0
    private var onCatalogUpdateCb: ((List<CameraMediaItem>, Int, Int) -> Unit)? = null
    private var onCatalogCompleteCb: ((List<CameraMediaItem>) -> Unit)? = null
    private var onCatalogErrorCb: ((Throwable) -> Unit)? = null
    private var onThumbLoadedCb: ((Int, ByteArray) -> Unit)? = null
    private var onThumbFailedCb: ((Int) -> Unit)? = null

    init {
        scope.launch {
            try {
                runActorLoop()
            } finally {
                closeActiveEndpoint()
                cancelPendingImmediateTasks()
                scope.cancel()
                runCatching { dispatcher.close() }
                runCatching { executor.shutdown() }
            }
        }
    }

    private fun cancelPendingImmediateTasks() {
        activeImmediateTask.get()?.done?.cancel()
        while (true) {
            val task = immediateQueue.poll() ?: break
            task.done.cancel()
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
                activeImmediateTask.set(imm)
                try {
                    imm.run(activeEndpoint, activeDevInfo)
                } catch (t: Throwable) {
                    if (!imm.done.isCompleted) {
                        imm.done.completeExceptionally(t)
                    }
                } finally {
                    activeImmediateTask.set(null)
                }
                continue
            }

            val endpoint = activeEndpoint
            if (endpoint == null) {
                if (wakeup.receiveCatching().isClosed) break
                continue
            }

            // Priority 2: Visible viewport thumbnails
            val nextThumbItem = findNextVisibleThumbItem()
            if (nextThumbItem != null) {
                fetchNextVisibleThumb(endpoint, nextThumbItem)
                continue
            }

            // Priority 3: Background catalog scan
            if (catalogScanner.hasPendingWork) {
                val gen = activeGen
                catalogScanner.step(
                    endpoint = endpoint,
                    isCurrentSession = { gen == sessionGeneration.get() },
                    onSeedVisible = { topItems ->
                        if (visibleItemsRef.get().isEmpty()) {
                            visibleItemsRef.set(topItems)
                        }
                    },
                    onCatalogUpdate = { list, scanned, total -> onCatalogUpdateCb?.invoke(list, scanned, total) },
                    onCatalogComplete = { list -> onCatalogCompleteCb?.invoke(list) },
                    onCatalogError = { err -> onCatalogErrorCb?.invoke(err) },
                )
                continue
            }

            if (wakeup.receiveCatching().isClosed) break
        }
    }

    private fun fetchNextVisibleThumb(endpoint: PtpEndpoint, item: CameraMediaItem) {
        val cached = thumbnailCache.get(item)
        if (cached != null) {
            thumbAttempts.remove(item.objectHandle)
            fetchedThumbHandles.add(item.objectHandle)
            onThumbLoadedCb?.invoke(item.objectHandle, cached)
            return
        }
        val resp = runCatching {
            if (item.isRemoteTransfer) {
                val fileParam = (item.remoteSlot shl 24) or (item.remoteFileId and 0xFFFF)
                endpoint.execute(
                    PtpConstants.OP_SONY_GET_CONTENTS_COMPRESSED_DATA,
                    intArrayOf(item.remoteContentId, fileParam, PtpConstants.SONY_COMPRESSED_THUMBNAIL),
                )
            } else {
                endpoint.execute(PtpConstants.OP_GET_THUMB, intArrayOf(item.objectHandle))
            }
        }.onFailure { err ->
            Log.w(TAG, "Thumb failed for ${item.filename}: ${err.message}")
        }.getOrNull()
        val bytes = resp?.data
        if (resp?.responseCode == PtpConstants.RESP_OK && bytes != null && bytes.isNotEmpty()) {
            thumbnailCache.put(item, bytes)
            thumbAttempts.remove(item.objectHandle)
            fetchedThumbHandles.add(item.objectHandle)
            onThumbLoadedCb?.invoke(item.objectHandle, bytes)
        } else if (!closeRequested.get() && !shutdownRequested.get()) {
            val nextAttempts = (thumbAttempts[item.objectHandle] ?: 0) + 1
            if (nextAttempts >= MAX_THUMB_ATTEMPTS) {
                thumbAttempts.remove(item.objectHandle)
                failedThumbHandles.add(item.objectHandle)
                onThumbFailedCb?.invoke(item.objectHandle)
            } else {
                thumbAttempts[item.objectHandle] = nextAttempts
            }
        }
    }

    private fun findNextVisibleThumbItem(): CameraMediaItem? {
        val visible = visibleItemsRef.get()
        var best: CameraMediaItem? = null
        var bestAttempts = Int.MAX_VALUE
        for (item in visible) {
            if (item.kind == CameraMediaKind.OTHER) continue
            val h = item.objectHandle
            if (h in fetchedThumbHandles || h in failedThumbHandles) continue
            val attempts = thumbAttempts[h] ?: 0
            if (attempts < bestAttempts) {
                best = item
                bestAttempts = attempts
                if (attempts == 0) break
            }
        }
        return best
    }

    private fun closeActiveEndpoint() {
        val ep = activeEndpoint
        activeEndpoint = null
        activeDevInfo = null
        catalogScanner.reset()
        try {
            if (ep != null) {
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "Closing endpoint ${ep.label}")
                }
                runCatching { ep.closeQuietly() }
                runCatching { ep.close() }
            }
        } finally {
            sessionOpenFlag.set(false)
        }
    }

    suspend fun startSession(
        openEndpoint: () -> Pair<PtpEndpoint, MediaSessionSource>,
        onCatalogUpdate: (items: List<CameraMediaItem>, scannedCount: Int, totalCount: Int) -> Unit,
        onCatalogComplete: (items: List<CameraMediaItem>) -> Unit,
        onCatalogError: (Throwable) -> Unit,
        onThumbnailLoaded: (handle: Int, bytes: ByteArray) -> Unit,
        onThumbnailFailed: (handle: Int) -> Unit = {},
    ) {
        val gen = sessionGeneration.incrementAndGet()
        visibleItemsRef.set(emptyList())
        thumbAttempts.clear()
        failedThumbHandles.clear()
        fetchedThumbHandles.clear()

        val deferred = CompletableDeferred<Any?>()
        immediateQueue.add(
            CustomSessionTask(
                block = { _ ->
                    closeActiveEndpoint()
                    if (gen != sessionGeneration.get()) return@CustomSessionTask Unit
                    val (ep, source) = openEndpoint()
                    if (gen != sessionGeneration.get() || shutdownRequested.get()) {
                        runCatching { ep.closeQuietly() }
                        runCatching { ep.close() }
                        return@CustomSessionTask Unit
                    }
                    activeEndpoint = ep
                    sessionOpenFlag.set(true)
                    activeDevInfo = source.devInfo
                    activeGen = gen
                    onCatalogUpdateCb = onCatalogUpdate
                    onCatalogCompleteCb = onCatalogComplete
                    onCatalogErrorCb = onCatalogError
                    onThumbLoadedCb = onThumbnailLoaded
                    onThumbFailedCb = onThumbnailFailed
                    catalogScanner.start(source, onCatalogComplete)
                    Unit
                },
                done = deferred,
            ),
        )
        if (shutdownRequested.get()) {
            cancelPendingImmediateTasks()
        }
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
                    if (activeEndpoint == null) {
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
        if (shutdownRequested.get()) {
            cancelPendingImmediateTasks()
        }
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
        pairedArw: CameraMediaItem? = null,
        canDecodeHeif: (ByteArray) -> Boolean = { true },
    ): Result<Pair<ByteArray?, MediaExifMetadata>> {
        val deferred = CompletableDeferred<Any?>()
        immediateQueue.add(ViewerTask(item, fetchFullJpeg, thumbnailCache, onQuickPreview, pairedArw, canDecodeHeif, deferred))
        if (shutdownRequested.get()) {
            cancelPendingImmediateTasks()
        }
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
        if (shutdownRequested.get()) {
            cancelPendingImmediateTasks()
        }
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
        if (shutdownRequested.get()) {
            cancelPendingImmediateTasks()
        }
        wakeup.trySend(Unit)
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
    }

    fun shutdown() {
        if (!shutdownRequested.compareAndSet(false, true)) return
        sessionGeneration.incrementAndGet()
        visibleItemsRef.set(emptyList())
        closeRequested.set(true)
        cancelPendingImmediateTasks()
        wakeup.close()
    }

    companion object {
        private const val TAG = "SonyMediaActor"
        internal const val MAX_THUMB_ATTEMPTS = 3
    }
}
