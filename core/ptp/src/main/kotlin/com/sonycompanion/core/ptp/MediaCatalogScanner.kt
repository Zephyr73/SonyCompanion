package com.sonycompanion.core.ptp

import android.util.Log
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.DiagnosticsSink

/**
 * Stateful catalog pagination engine for both Sony RemoteTransfer (newest-first 8-date sliding
 * windows via `0x923B`/`0x923C`) and Legacy PTP/MTP (`GetObjectInfo` chunks).
 * Must only be accessed from [MediaSessionActor]'s single thread (or unit tests).
 */
internal class MediaCatalogScanner(
    private val diagnosticsSink: DiagnosticsSink = DiagnosticsSink.NoOp,
    private val remotePageSize: Int = REMOTE_PAGE_SIZE,
    private val windowDatesCount: Int = REMOTE_WINDOW_DATES,
    private val legacyChunkSize: Int = CATALOG_CHUNK_SIZE,
) {
    internal data class RemoteDateWindow(
        val afterStartMs: Long,
        val stopAfterUtcMs: Long,
        val datesInWindow: List<Long>,
    )

    var isRemoteTransferMode: Boolean = false
        private set

    private val remoteSlots: MutableList<Int> = mutableListOf()
    private var remoteSlotIdx = 0
    private var remoteDatesChecked = false
    private var remoteWindows: List<RemoteDateWindow> = emptyList()
    private var remoteWindowIdx = 0
    private var remoteAfterMs = 0L
    private var remotePagesLoaded = 0
    private val pendingHandles: MutableList<Int> = mutableListOf()
    private var handleCursor = 0
    private val scannedItems: MutableList<CameraMediaItem> = mutableListOf()
    private val seenHandles: HashSet<Int> = HashSet()

    val hasPendingWork: Boolean
        get() = if (isRemoteTransferMode) remoteSlotIdx < remoteSlots.size else handleCursor < pendingHandles.size

    fun reset() {
        isRemoteTransferMode = false
        remoteSlots.clear()
        remoteSlotIdx = 0
        remoteDatesChecked = false
        remoteWindows = emptyList()
        remoteWindowIdx = 0
        remoteAfterMs = 0L
        remotePagesLoaded = 0
        pendingHandles.clear()
        handleCursor = 0
        scannedItems.clear()
        seenHandles.clear()
    }

    fun start(
        source: MediaSessionSource,
        onCatalogComplete: (List<CameraMediaItem>) -> Unit,
    ) {
        reset()
        when (source) {
            is MediaSessionSource.RemoteTransfer -> {
                isRemoteTransferMode = true
                remoteSlots.addAll(source.slots)
            }
            is MediaSessionSource.LegacyPtp -> {
                isRemoteTransferMode = false
                pendingHandles.addAll(source.handles.reversed())
                if (pendingHandles.isEmpty()) {
                    onCatalogComplete(emptyList())
                }
            }
        }
    }

    fun step(
        endpoint: PtpEndpoint,
        isCurrentSession: () -> Boolean,
        onSeedVisible: (List<CameraMediaItem>) -> Unit,
        onCatalogUpdate: (List<CameraMediaItem>, Int, Int) -> Unit,
        onCatalogComplete: (List<CameraMediaItem>) -> Unit,
        onCatalogError: (Throwable) -> Unit,
    ) {
        if (isRemoteTransferMode) {
            stepRemoteTransfer(endpoint, isCurrentSession, onSeedVisible, onCatalogUpdate, onCatalogComplete, onCatalogError)
        } else {
            stepLegacy(endpoint, isCurrentSession, onSeedVisible, onCatalogUpdate, onCatalogComplete, onCatalogError)
        }
    }

    private fun stepRemoteTransfer(
        endpoint: PtpEndpoint,
        isCurrentSession: () -> Boolean,
        onSeedVisible: (List<CameraMediaItem>) -> Unit,
        onCatalogUpdate: (List<CameraMediaItem>, Int, Int) -> Unit,
        onCatalogComplete: (List<CameraMediaItem>) -> Unit,
        onCatalogError: (Throwable) -> Unit,
    ) {
        val slot = remoteSlots[remoteSlotIdx]
        try {
            if (!remoteDatesChecked) {
                val dateResp = endpoint.execute(PtpConstants.OP_SONY_GET_CAPTURED_DATE_LIST, intArrayOf(slot))
                if (dateResp.responseCode == PtpConstants.RESP_INVALID_PARAMETER ||
                    dateResp.responseCode == 0x2013 ||
                    (slot > 1 && dateResp.responseCode != PtpConstants.RESP_OK)
                ) {
                    advanceRemoteSlot(isCurrentSession, onCatalogComplete)
                    return
                }
                if (dateResp.responseCode != PtpConstants.RESP_OK) {
                    error("GetCapturedDateList(slot=$slot) returned 0x%04X".format(dateResp.responseCode))
                }
                val dates = dateResp.data?.let { SonyRemoteTransferParser.parseCapturedDateList(it) }.orEmpty()
                if (dates.isEmpty()) {
                    advanceRemoteSlot(isCurrentSession, onCatalogComplete)
                    return
                }
                remoteWindows = buildNewestFirstWindows(dates, windowDatesCount)
                remoteWindowIdx = 0
                remoteAfterMs = remoteWindows[0].afterStartMs
                remoteDatesChecked = true
                remotePagesLoaded = 0
                return
            }

            if (remoteWindowIdx >= remoteWindows.size) {
                advanceRemoteSlot(isCurrentSession, onCatalogComplete)
                return
            }
            val window = remoteWindows[remoteWindowIdx]

            val pageResp = endpoint.execute(
                PtpConstants.OP_SONY_GET_CONTENTS_INFO_LIST,
                intArrayOf(
                    remoteAfterMs.toInt(),
                    (remoteAfterMs ushr 32).toInt(),
                    remotePageSize,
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

            var added = 0
            for (item in page.items) {
                if (seenHandles.add(item.objectHandle)) {
                    scannedItems.add(item)
                    added++
                }
            }

            if (isCurrentSession()) {
                val sorted = scannedItems.sortedWith(MediaComparators.DESC_CAPTURE)
                if (sorted.isNotEmpty()) {
                    onSeedVisible(sorted.take(24))
                }
                if (added > 0) {
                    onCatalogUpdate(sorted, scannedItems.size, scannedItems.size)
                }

                val hitWindowEnd = page.lastCreatedUtcMs >= window.stopAfterUtcMs
                val cursorStalled = page.lastCreatedUtcMs <= remoteAfterMs
                val shortPage = page.contentCount < remotePageSize && page.parseError == null

                if (hitWindowEnd || shortPage) {
                    advanceRemoteWindow(isCurrentSession, onCatalogComplete)
                } else if (cursorStalled || page.parseError != null) {
                    val baseline = maxOf(remoteAfterMs, page.lastCreatedUtcMs)
                    val nextDate = window.datesInWindow.firstOrNull { it - DAY_MS > baseline }
                    if (nextDate != null) {
                        remoteAfterMs = nextDate - DAY_MS
                    } else {
                        advanceRemoteWindow(isCurrentSession, onCatalogComplete)
                    }
                } else {
                    remoteAfterMs = page.lastCreatedUtcMs
                }
            }
        } catch (t: Throwable) {
            if (isCurrentSession()) {
                Log.e(TAG, "RemoteTransfer catalog failed", t)
                diagnosticsSink.record(DiagChannel.MEDIA, DiagSeverity.ERROR, "0x923C", t.message ?: "RemoteTransfer failed")
                onCatalogError(t)
                remoteSlotIdx = remoteSlots.size
            }
        }
    }

    private fun advanceRemoteWindow(
        isCurrentSession: () -> Boolean,
        onCatalogComplete: (List<CameraMediaItem>) -> Unit,
    ) {
        remoteWindowIdx++
        if (remoteWindowIdx < remoteWindows.size) {
            remoteAfterMs = remoteWindows[remoteWindowIdx].afterStartMs
        } else {
            advanceRemoteSlot(isCurrentSession, onCatalogComplete)
        }
    }

    private fun advanceRemoteSlot(
        isCurrentSession: () -> Boolean,
        onCatalogComplete: (List<CameraMediaItem>) -> Unit,
    ) {
        remoteSlotIdx++
        remoteDatesChecked = false
        remoteWindows = emptyList()
        remoteWindowIdx = 0
        remoteAfterMs = 0L
        if (remoteSlotIdx >= remoteSlots.size && isCurrentSession()) {
            val finalSorted = scannedItems.sortedWith(MediaComparators.DESC_CAPTURE)
            diagnosticsSink.record(DiagChannel.MEDIA, DiagSeverity.INFO, "Catalog", "RemoteTransfer scan complete: ${finalSorted.size} items")
            onCatalogComplete(finalSorted)
        }
    }

    private fun stepLegacy(
        endpoint: PtpEndpoint,
        isCurrentSession: () -> Boolean,
        onSeedVisible: (List<CameraMediaItem>) -> Unit,
        onCatalogUpdate: (List<CameraMediaItem>, Int, Int) -> Unit,
        onCatalogComplete: (List<CameraMediaItem>) -> Unit,
        onCatalogError: (Throwable) -> Unit,
    ) {
        val end = minOf(handleCursor + legacyChunkSize, pendingHandles.size)
        var added = 0
        try {
            while (handleCursor < end) {
                if (!isCurrentSession()) break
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
            if (isCurrentSession()) {
                val sorted = scannedItems.sortedWith(MediaComparators.DESC_CAPTURE)
                if (sorted.isNotEmpty()) {
                    onSeedVisible(sorted.take(24))
                }
                if (added > 0 || handleCursor >= pendingHandles.size) {
                    onCatalogUpdate(sorted, handleCursor, pendingHandles.size)
                }
                if (handleCursor >= pendingHandles.size) {
                    onCatalogComplete(sorted)
                }
            }
        } catch (t: Throwable) {
            if (isCurrentSession()) {
                Log.e(TAG, "Legacy catalog chunk failed", t)
                onCatalogError(t)
                pendingHandles.clear()
            }
        }
    }

    companion object {
        private const val TAG = "SonyMediaActor"
        private const val CATALOG_CHUNK_SIZE = 24
        private const val REMOTE_PAGE_SIZE = 100
        private const val REMOTE_WINDOW_DATES = 8
        private const val DAY_MS = 86_400_000L

        internal fun buildNewestFirstWindows(
            dates: List<Long>,
            windowSize: Int = REMOTE_WINDOW_DATES,
        ): List<RemoteDateWindow> {
            val sorted = dates.distinct().sorted()
            if (sorted.size <= windowSize) {
                return listOf(RemoteDateWindow(afterStartMs = 0L, stopAfterUtcMs = Long.MAX_VALUE, datesInWindow = sorted))
            }
            val windows = mutableListOf<RemoteDateWindow>()
            var endExclusive = sorted.size
            while (endExclusive > 0) {
                val startIdx = maxOf(0, endExclusive - windowSize)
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
    }
}
