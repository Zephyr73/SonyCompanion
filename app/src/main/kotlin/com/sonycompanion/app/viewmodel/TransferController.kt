package com.sonycompanion.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbManager
import com.sonycompanion.app.MediaGroupBy
import com.sonycompanion.app.TransferMethod
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.TransferUiState
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.core.model.runCatchingCancellable
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaSessionActor
import com.sonycompanion.core.ptp.MediaStoreSaver
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns SD-card media browsing, off-thread catalog grouping, bounded viewer previews/EXIF,
 * MediaStore imports, and Transfer settings.
 */
internal class TransferController(
    private val host: CameraSessionHost,
) {
    private val mediaActor = MediaSessionActor(host.bitmapStore.thumbnailCache, host.diagnosticsRecorder)

    private val _state = MutableStateFlow(TransferUiState())
    val state: StateFlow<TransferUiState> = _state.asStateFlow()

    @Volatile
    private var itemsByHandle: Map<Int, CameraMediaItem> = emptyMap()

    @Volatile
    private var lastVisibleHandles: List<Int> = emptyList()

    @Volatile
    private var settingsModifiedByCaller = false

    private var scanMediaJob: Job? = null
    private var viewerLoadJob: Job? = null
    private var downloadJob: Job? = null

    val hasActiveSession: Boolean
        get() = mediaActor.hasActiveSession

    private val initialSettingsJob: Job

    init {
        initialSettingsJob = host.scope.launch {
            val loaded = host.preferencesStore.loadTransferSettings()
            _state.update { cur ->
                if (!settingsModifiedByCaller) cur.copy(settings = loaded) else cur
            }
        }

        // Recompute filtered/sorted/grouped sections and fast-scrollbar anchors off the main thread.
        host.scope.launch {
            _state
                .map { CatalogInputs(it.items, it.settings, it.groupBy, it.sortDescending) }
                .distinctUntilChanged()
                .map { inputs ->
                    inputs.items to TransferCatalogPipeline.compute(
                        inputs.items,
                        inputs.settings,
                        inputs.groupBy,
                        inputs.sortDescending,
                    )
                }
                .flowOn(host.dispatchers.default)
                .collect { (items, computed) ->
                    itemsByHandle = items.associateBy { it.objectHandle }
                    _state.update { cur ->
                        cur.copy(
                            filteredItems = computed.filteredItems,
                            sections = computed.sections,
                            scrollAnchors = computed.scrollAnchors,
                            totalGridItems = computed.totalGridItems,
                        )
                    }
                }
        }
    }

    private data class CatalogInputs(
        val items: List<CameraMediaItem>,
        val settings: TransferSettings,
        val groupBy: MediaGroupBy,
        val sortDescending: Boolean,
    )

    fun closeSession() {
        scanMediaJob?.cancel()
        scanMediaJob = null
        viewerLoadJob?.cancel()
        viewerLoadJob = null
        downloadJob?.cancel()
        downloadJob = null
        mediaActor.closeSession()
    }

    fun closeSessionIfOpen() {
        if (mediaActor.hasActiveSession) {
            mediaActor.closeSession()
        }
    }

    suspend fun closeSessionAndWait() {
        scanMediaJob?.cancel()
        scanMediaJob = null
        viewerLoadJob?.cancel()
        viewerLoadJob = null
        downloadJob?.cancel()
        downloadJob = null
        if (mediaActor.hasActiveSession) {
            mediaActor.closeSessionAndWait()
        }
    }

    fun shutdown() {
        closeSession()
        mediaActor.shutdown()
    }

    fun onUsbDetached() {
        if (host.usbProbe.findFirstSonyDevice() == null && _state.value.activeMethod == TransferMethod.USB) {
            closeSession()
            _state.update {
                if (it.isScanning || it.isDownloading) {
                    it.copy(
                        isScanning = false,
                        isDownloading = false,
                        statusText = "USB camera disconnected.",
                        downloadProgressText = "",
                    )
                } else {
                    it
                }
            }
        }
    }

    fun refreshImportedFilenames() {
        host.scope.launch {
            val names = runCatchingCancellable { MediaStoreSaver.queryImportedFilenames(host.app) }.getOrDefault(emptySet())
            _state.update { it.copy(importedFilenames = names.toImmutableSet()) }
        }
    }

    fun setGroupBy(mode: MediaGroupBy) {
        _state.update { it.copy(groupBy = mode) }
    }

    suspend fun awaitLoadedSettings(): TransferSettings {
        initialSettingsJob.join()
        return _state.value.settings
    }

    fun updateSettings(updated: TransferSettings) {
        settingsModifiedByCaller = true
        host.scope.launch { host.preferencesStore.saveTransferSettings(updated) }
        _state.update { it.copy(settings = updated, selectedHandles = persistentSetOf()) }
    }

    fun updateSettingsPreservingSelection(transform: (TransferSettings) -> TransferSettings) {
        host.scope.launch {
            initialSettingsJob.join()
            var changedSettings: TransferSettings? = null
            _state.update { current ->
                val updated = transform(current.settings)
                if (updated != current.settings) {
                    settingsModifiedByCaller = true
                    changedSettings = updated
                    current.copy(settings = updated)
                } else {
                    current
                }
            }
            changedSettings?.let { updated ->
                host.preferencesStore.saveTransferSettings(updated)
            }
        }
    }

    fun scanSdCardViaUsb() {
        host.refreshUsbDeviceState()
        val sonyDev = host.usbProbe.findFirstSonyDevice()
        if (sonyDev == null) {
            _state.update {
                it.copy(statusText = "No Sony USB device found. Connect your camera via USB-C (MTP or PC Remote mode).")
            }
            return
        }
        val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!usbManager.hasPermission(sonyDev)) {
            _state.update { it.copy(statusText = "Waiting for USB permission…") }
            host.requestUsbPermission(
                usbManager = usbManager,
                device = sonyDev,
                onGranted = { scanSdCardViaUsb() },
                onDenied = { _state.update { it.copy(statusText = "USB permission denied.") } },
            )
            return
        }

        scanMediaJob?.cancel()
        scanMediaJob = host.scope.launch {
            host.ensureRemoteSessionClosed()
            host.bitmapStore.clearViewerPreviews()
            _state.update {
                it.copy(
                    activeMethod = TransferMethod.USB,
                    isScanning = true,
                    items = emptyList(),
                    selectedHandles = persistentSetOf(),
                    viewerHandle = null,
                    viewerPreviewVersions = persistentMapOf(),
                    viewerMetadata = persistentMapOf(),
                    statusText = "Scanning SD card over USB-C…",
                )
            }
            val imported = runCatchingCancellable { MediaStoreSaver.queryImportedFilenames(host.app) }.getOrDefault(emptySet())
            _state.update { it.copy(importedFilenames = imported.toImmutableSet()) }

            runCatchingCancellable {
                mediaActor.startSession(
                    openEndpoint = { host.usbSession.openMediaEndpoint(sonyDev) },
                    onCatalogUpdate = { partial, scanned, total ->
                        _state.update {
                            it.copy(
                                items = partial,
                                statusText = "USB: Scanning $scanned/$total (${partial.size} media)…",
                            )
                        }
                    },
                    onCatalogComplete = { list ->
                        _state.update {
                            it.copy(
                                isScanning = false,
                                items = list,
                                statusText = if (list.isEmpty()) {
                                    "0 media files found on SD card."
                                } else {
                                    formatFoundSummary("USB", list)
                                },
                            )
                        }
                    },
                    onCatalogError = { err ->
                        _state.update {
                            it.copy(isScanning = false, statusText = "USB scan failed: ${err.message}")
                        }
                    },
                    onThumbnailLoaded = { handle, _ ->
                        host.bitmapStore.notifyHandleUpdated(handle)
                    },
                )
            }.onFailure { err ->
                _state.update {
                    it.copy(isScanning = false, statusText = "USB scan failed: ${err.message}")
                }
            }
        }
    }

    fun scanSdCardViaWifi(settings: TransferSettings) {
        updateSettings(settings)
        scanMediaJob?.cancel()
        scanMediaJob = host.scope.launch {
            host.ensureRemoteSessionClosed()
            host.bitmapStore.clearViewerPreviews()
            _state.update {
                it.copy(
                    activeMethod = TransferMethod.WIFI,
                    isScanning = true,
                    items = emptyList(),
                    selectedHandles = persistentSetOf(),
                    viewerHandle = null,
                    viewerPreviewVersions = persistentMapOf(),
                    viewerMetadata = persistentMapOf(),
                    statusText = if (settings.wifiSsid.isNotBlank()) {
                        "Joining Wi-Fi '${settings.wifiSsid}'…"
                    } else {
                        "Searching for Sony camera on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                    },
                )
            }
            val imported = runCatchingCancellable { MediaStoreSaver.queryImportedFilenames(host.app) }.getOrDefault(emptySet())
            _state.update { it.copy(importedFilenames = imported.toImmutableSet()) }

            val config = runCatchingCancellable {
                host.resolveWifiPtpConfig(settings) { step ->
                    _state.update { it.copy(statusText = step) }
                }
            }.getOrElse { err ->
                _state.update {
                    it.copy(
                        isScanning = false,
                        statusText = err.message ?: "Wi-Fi connection failed.",
                    )
                }
                return@launch
            }
            val resolvedHost = config.host

            _state.update { it.copy(statusText = "Opening PTP/IP session on $resolvedHost…") }
            runCatchingCancellable {
                mediaActor.startSession(
                    openEndpoint = { host.ptpIpSession.openMediaEndpoint(config) },
                    onCatalogUpdate = { partial, scanned, total ->
                        _state.update {
                            it.copy(
                                items = partial,
                                statusText = "Wi-Fi ($resolvedHost): Scanning $scanned/$total (${partial.size} media)…",
                            )
                        }
                    },
                    onCatalogComplete = { list ->
                        _state.update {
                            it.copy(
                                isScanning = false,
                                items = list,
                                statusText = if (list.isEmpty()) {
                                    "0 media files found on SD card."
                                } else {
                                    formatFoundSummary("Wi-Fi ($resolvedHost)", list)
                                },
                            )
                        }
                    },
                    onCatalogError = { err ->
                        _state.update {
                            it.copy(
                                isScanning = false,
                                statusText = "Wi-Fi scan failed ($resolvedHost): ${err.message}",
                            )
                        }
                    },
                    onThumbnailLoaded = { handle, _ ->
                        host.bitmapStore.notifyHandleUpdated(handle)
                    },
                )
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isScanning = false,
                        statusText = "Wi-Fi scan failed ($resolvedHost): ${err.message}",
                    )
                }
            }
        }
    }

    fun toggleMediaSelection(handle: Int) {
        _state.update { cur ->
            val updated = if (handle in cur.selectedHandles) {
                cur.selectedHandles - handle
            } else {
                cur.selectedHandles + handle
            }
            cur.copy(selectedHandles = updated.toImmutableSet())
        }
    }

    fun toggleGroupSelection(groupHandles: List<Int>) {
        _state.update { cur ->
            val allSelected = groupHandles.isNotEmpty() && groupHandles.all { it in cur.selectedHandles }
            val updated = if (allSelected) {
                cur.selectedHandles - groupHandles.toSet()
            } else {
                cur.selectedHandles + groupHandles
            }
            cur.copy(selectedHandles = updated.toImmutableSet())
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedHandles = persistentSetOf()) }
    }

    fun toggleSortOrder() {
        _state.update { it.copy(sortDescending = !it.sortDescending) }
    }

    fun onVisibleMediaHandlesChanged(visibleHandles: List<Int>) {
        if (visibleHandles.isEmpty()) return
        lastVisibleHandles = visibleHandles
        val map = itemsByHandle
        if (map.isEmpty()) return
        val visibleItems = visibleHandles.mapNotNull { map[it] }
        if (visibleItems.isNotEmpty()) {
            mediaActor.updateVisibleItems(visibleItems)
        }
    }

    fun openMediaViewer(handle: Int) {
        _state.update { it.copy(viewerHandle = handle, viewerError = null) }
        loadViewerDetails(handle)
    }

    fun closeMediaViewer() {
        viewerLoadJob?.cancel()
        host.bitmapStore.clearViewerPreviews()
        _state.update {
            it.copy(
                viewerHandle = null,
                viewerPreviewVersions = persistentMapOf(),
                isViewerLoading = false,
                viewerError = null,
            )
        }
    }

    fun loadViewerDetails(handle: Int) {
        val snapshot = _state.value
        val item = itemsByHandle[handle] ?: snapshot.items.firstOrNull { it.objectHandle == handle } ?: return
        val needsPreviewReload = item.kind != CameraMediaKind.VIDEO &&
            host.bitmapStore.peekViewerPreview(handle) == null
        if (handle in snapshot.viewerMetadata && !needsPreviewReload) {
            _state.update { it.copy(viewerError = null) }
            return
        }

        viewerLoadJob?.cancel()
        viewerLoadJob = host.scope.launch {
            _state.update { it.copy(isViewerLoading = true, viewerError = null) }
            if (!ensureMediaSessionReady()) {
                _state.update {
                    it.copy(
                        isViewerLoading = false,
                        viewerError = "Camera session closed. Reconnect or scan SD card again.",
                    )
                }
                return@launch
            }
            var fullDecodedReady = false
            val res = mediaActor.fetchViewerData(
                item = item,
                fetchFullJpeg = true,
                onQuickPreview = { quickBytes ->
                    host.scope.launch {
                        if (fullDecodedReady) return@launch
                        val ver = host.bitmapStore.cacheViewerPreview(handle, quickBytes) ?: return@launch
                        _state.update { cur ->
                            if (cur.viewerHandle == null || fullDecodedReady) {
                                cur
                            } else {
                                cur.copy(
                                    viewerPreviewVersions = putBoundedPreviewVersion(cur.viewerPreviewVersions, handle, ver),
                                )
                            }
                        }
                    }
                },
            )
            res.onSuccess { (previewBytes, meta) ->
                fullDecodedReady = true
                val ver = if (previewBytes != null) {
                    host.bitmapStore.cacheViewerPreview(handle, previewBytes)
                } else {
                    null
                }
                _state.update { cur ->
                    val updatedVersions = if (ver != null) {
                        putBoundedPreviewVersion(cur.viewerPreviewVersions, handle, ver)
                    } else {
                        cur.viewerPreviewVersions
                    }
                    cur.copy(
                        isViewerLoading = false,
                        viewerError = if (previewBytes == null) "No preview returned by camera" else null,
                        viewerPreviewVersions = updatedVersions,
                        viewerMetadata = (cur.viewerMetadata + (handle to meta)).toImmutableMap(),
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isViewerLoading = false,
                        viewerError = err.message ?: "Failed to load preview",
                    )
                }
            }
        }
    }

    fun downloadSingleItem(item: CameraMediaItem) {
        downloadItems(listOf(item), clearSelectionAfter = false)
    }

    fun downloadSelectedMedia() {
        val snapshot = _state.value
        val toDownload = snapshot.items.filter { it.objectHandle in snapshot.selectedHandles }
        downloadItems(toDownload, clearSelectionAfter = true)
    }

    private fun downloadItems(toDownload: List<CameraMediaItem>, clearSelectionAfter: Boolean) {
        val snapshot = _state.value
        if (snapshot.activeMethod == null || toDownload.isEmpty() || snapshot.isDownloading) return

        downloadJob?.cancel()
        downloadJob = host.scope.launch {
            _state.update { it.copy(isDownloading = true, downloadProgressText = "Starting transfer…") }

            if (!ensureMediaSessionReady()) {
                _state.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgressText = "Camera session closed. Reconnect or scan SD card again.",
                    )
                }
                return@launch
            }

            val (savedCount, lastError) = mediaActor.downloadObjects(
                items = toDownload,
                onItemStart = { idx, item ->
                    _state.update {
                        it.copy(downloadProgressText = "Importing ${idx + 1}/${toDownload.size}: ${item.filename}")
                    }
                },
                saveItem = { item, writer ->
                    MediaStoreSaver.saveWithStreamBlocking(host.app, item, writer).map { Unit }
                },
            )

            val refreshedImported = runCatchingCancellable { MediaStoreSaver.queryImportedFilenames(host.app) }
                .getOrDefault(_state.value.importedFilenames)
            val destLabel = when {
                toDownload.all { it.kind == CameraMediaKind.VIDEO } -> "Movies/Imports"
                toDownload.any { it.kind == CameraMediaKind.VIDEO } -> "Pictures & Movies/Imports"
                else -> "Pictures/Imports"
            }

            _state.update {
                it.copy(
                    isDownloading = false,
                    selectedHandles = if (clearSelectionAfter) persistentSetOf() else it.selectedHandles,
                    importedFilenames = refreshedImported.toImmutableSet(),
                    downloadProgressText = if (savedCount == toDownload.size) {
                        "Saved $savedCount/${toDownload.size} to $destLabel."
                    } else {
                        "Saved $savedCount/${toDownload.size}. Error: ${lastError ?: "Unknown failure"}"
                    },
                )
            }
        }
    }

    private suspend fun ensureMediaSessionReady(): Boolean {
        if (mediaActor.hasActiveSession) return true
        val method = _state.value.activeMethod ?: return false
        host.ensureRemoteSessionClosed()
        val loadedSettings = awaitLoadedSettings()
        return runCatchingCancellable {
            when (method) {
                TransferMethod.USB -> {
                    host.refreshUsbDeviceState()
                    val sonyDev = host.usbProbe.findFirstSonyDevice() ?: error("No Sony USB device attached")
                    val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
                    if (!usbManager.hasPermission(sonyDev)) {
                        host.requestUsbPermission(
                            usbManager = usbManager,
                            device = sonyDev,
                            onDenied = { _state.update { it.copy(statusText = "USB permission denied.") } },
                        )
                        error("USB permission required — approve prompt and retry.")
                    }
                    mediaActor.reattachEndpoint { host.usbSession.openMediaEndpoint(sonyDev) }
                }
                TransferMethod.WIFI -> {
                    val cfg = host.resolveWifiPtpConfig(loadedSettings)
                    mediaActor.reattachEndpoint { host.ptpIpSession.openMediaEndpoint(cfg) }
                }
            }
            val visibleItems = lastVisibleHandles.mapNotNull { itemsByHandle[it] }
            if (visibleItems.isNotEmpty()) {
                mediaActor.updateVisibleItems(visibleItems)
            }
            true
        }.getOrElse { false }
    }

    private fun formatFoundSummary(prefix: String, list: List<CameraMediaItem>): String {
        val jpg = list.count { it.kind == CameraMediaKind.JPEG }
        val raw = list.count { it.kind == CameraMediaKind.RAW }
        val vid = list.count { it.kind == CameraMediaKind.VIDEO }
        return "$prefix: Found ${list.size} file(s) ($jpg JPG, $raw RAW, $vid Video)."
    }

    companion object {
        internal fun putBoundedPreviewVersion(
            existing: Map<Int, Int>,
            handle: Int,
            version: Int,
        ): ImmutableMap<Int, Int> {
            val next = LinkedHashMap<Int, Int>(existing)
            val prev = next.remove(handle)
            next[handle] = if (prev != null) maxOf(prev, version) else version
            while (next.size > MediaBitmapStore.VIEWER_MAX_SLOTS) {
                val eldestKey = next.keys.firstOrNull() ?: break
                next.remove(eldestKey)
            }
            return next.toImmutableMap()
        }
    }
}
