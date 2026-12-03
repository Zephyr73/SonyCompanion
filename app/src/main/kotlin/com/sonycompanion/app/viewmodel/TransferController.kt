package com.sonycompanion.app.viewmodel

import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbManager
import com.sonycompanion.app.ImportFormatPreference
import com.sonycompanion.app.MediaGroupBy
import com.sonycompanion.app.SecretPrefsCipher
import com.sonycompanion.app.TransferMethod
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.TransferUiState
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaSessionActor
import com.sonycompanion.core.ptp.MediaStoreSaver
import com.sonycompanion.core.ptp.MediaThumbnailCache
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns SD-card media browsing, thumbnails, viewer previews/EXIF, MediaStore imports, and Transfer settings.
 */
internal class TransferController(
    private val host: CameraSessionHost,
    private val prefs: SharedPreferences,
) {
    private val thumbnailCache = MediaThumbnailCache(host.app)
    private val mediaActor = MediaSessionActor(thumbnailCache)

    private val _state = MutableStateFlow(TransferUiState(settings = loadTransferSettings()))
    val state: StateFlow<TransferUiState> = _state.asStateFlow()

    private var scanMediaJob: Job? = null
    private var viewerLoadJob: Job? = null

    val hasActiveSession: Boolean
        get() = mediaActor.hasActiveSession

    fun closeSession() {
        scanMediaJob?.cancel()
        scanMediaJob = null
        mediaActor.closeSession()
    }

    fun closeSessionIfOpen() {
        if (mediaActor.hasActiveSession) {
            mediaActor.closeSession()
        }
    }

    fun onUsbDetached() {
        if (host.usbProbe.findFirstSonyDevice() == null && _state.value.activeMethod == TransferMethod.USB) {
            mediaActor.closeSession()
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
            val names = runCatching { MediaStoreSaver.queryImportedFilenames(host.app) }.getOrDefault(emptySet())
            _state.update { it.copy(importedFilenames = names) }
        }
    }

    fun setGroupBy(mode: MediaGroupBy) {
        _state.update { it.copy(groupBy = mode) }
    }

    fun updateSettings(updated: TransferSettings) {
        saveTransferSettings(updated)
        _state.update { it.copy(settings = updated, selectedHandles = emptySet()) }
    }

    fun updateSettingsPreservingSelection(transform: (TransferSettings) -> TransferSettings) {
        _state.update { current ->
            val updated = transform(current.settings)
            if (updated != current.settings) {
                saveTransferSettings(updated)
                current.copy(settings = updated)
            } else {
                current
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
            host.requestUsbPermission(usbManager, sonyDev) { scanSdCardViaUsb() }
            return
        }

        scanMediaJob?.cancel()
        scanMediaJob = host.scope.launch {
            host.ensureRemoteSessionClosed()
            _state.update {
                it.copy(
                    activeMethod = TransferMethod.USB,
                    isScanning = true,
                    items = emptyList(),
                    thumbnails = emptyMap(),
                    selectedHandles = emptySet(),
                    viewerHandle = null,
                    viewerPreviews = emptyMap(),
                    viewerMetadata = emptyMap(),
                    statusText = "Scanning SD card over USB-C…",
                )
            }
            val imported = runCatching { MediaStoreSaver.queryImportedFilenames(host.app) }.getOrDefault(emptySet())
            _state.update { it.copy(importedFilenames = imported) }

            runCatching {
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
                    onThumbnailLoaded = { handle, bytes ->
                        _state.update {
                            it.copy(thumbnails = it.thumbnails + (handle to bytes))
                        }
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
            _state.update {
                it.copy(
                    activeMethod = TransferMethod.WIFI,
                    isScanning = true,
                    items = emptyList(),
                    thumbnails = emptyMap(),
                    selectedHandles = emptySet(),
                    viewerHandle = null,
                    viewerPreviews = emptyMap(),
                    viewerMetadata = emptyMap(),
                    statusText = if (settings.wifiSsid.isNotBlank()) {
                        "Joining Wi-Fi '${settings.wifiSsid}'…"
                    } else {
                        "Searching for Sony camera on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                    },
                )
            }
            val imported = runCatching { MediaStoreSaver.queryImportedFilenames(host.app) }.getOrDefault(emptySet())
            _state.update { it.copy(importedFilenames = imported) }

            val config = runCatching {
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
            runCatching {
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
                    onThumbnailLoaded = { handle, bytes ->
                        _state.update {
                            it.copy(thumbnails = it.thumbnails + (handle to bytes))
                        }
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
            cur.copy(selectedHandles = updated)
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
            cur.copy(selectedHandles = updated)
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedHandles = emptySet()) }
    }

    fun toggleSortOrder() {
        _state.update { it.copy(sortDescending = !it.sortDescending) }
    }

    fun onVisibleMediaHandlesChanged(visibleHandles: List<Int>) {
        if (visibleHandles.isEmpty()) return
        val items = _state.value.items
        if (items.isEmpty()) return
        val byHandle = items.associateBy { it.objectHandle }
        val visibleItems = visibleHandles.mapNotNull { byHandle[it] }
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
        _state.update { it.copy(viewerHandle = null, isViewerLoading = false, viewerError = null) }
    }

    fun loadViewerDetails(handle: Int) {
        val snapshot = _state.value
        val item = snapshot.items.firstOrNull { it.objectHandle == handle } ?: return
        if (handle in snapshot.viewerMetadata && (item.kind != CameraMediaKind.JPEG || handle in snapshot.viewerPreviews)) {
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
            val res = mediaActor.fetchViewerData(
                item = item,
                fetchFullJpeg = true,
                onQuickPreview = { quickBytes ->
                    _state.update { cur ->
                        cur.copy(viewerPreviews = cur.viewerPreviews + (handle to quickBytes))
                    }
                },
            )
            res.onSuccess { (previewBytes, meta) ->
                _state.update { cur ->
                    val updatedPreviews = if (previewBytes != null) {
                        cur.viewerPreviews + (handle to previewBytes)
                    } else {
                        cur.viewerPreviews
                    }
                    cur.copy(
                        isViewerLoading = false,
                        viewerError = if (previewBytes == null) "No preview returned by camera" else null,
                        viewerPreviews = updatedPreviews,
                        viewerMetadata = cur.viewerMetadata + (handle to meta),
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

        host.scope.launch {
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

            val refreshedImported = runCatching { MediaStoreSaver.queryImportedFilenames(host.app) }
                .getOrDefault(_state.value.importedFilenames)
            val destLabel = when {
                toDownload.all { it.kind == CameraMediaKind.VIDEO } -> "Movies/Imports"
                toDownload.any { it.kind == CameraMediaKind.VIDEO } -> "Pictures & Movies/Imports"
                else -> "Pictures/Imports"
            }

            _state.update {
                it.copy(
                    isDownloading = false,
                    selectedHandles = if (clearSelectionAfter) emptySet() else it.selectedHandles,
                    importedFilenames = refreshedImported,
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
        return runCatching {
            when (method) {
                TransferMethod.USB -> {
                    host.refreshUsbDeviceState()
                    val sonyDev = host.usbProbe.findFirstSonyDevice() ?: error("No Sony USB device attached")
                    val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
                    if (!usbManager.hasPermission(sonyDev)) error("USB permission not granted")
                    mediaActor.reattachEndpoint { host.usbSession.openMediaEndpoint(sonyDev) }
                }
                TransferMethod.WIFI -> {
                    val cfg = host.resolveWifiPtpConfig(_state.value.settings)
                    mediaActor.reattachEndpoint { host.ptpIpSession.openMediaEndpoint(cfg) }
                }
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

    private fun loadTransferSettings(): TransferSettings {
        val formatName = prefs.getString("import_format", ImportFormatPreference.JPEG_AND_RAW.name)
        val format = ImportFormatPreference.entries.firstOrNull { it.name == formatName }
            ?: ImportFormatPreference.JPEG_AND_RAW
        val rawWifiPw = prefs.getString("wifi_password", "") ?: ""
        val rawSshPw = prefs.getString("ssh_password", "") ?: ""
        val wifiPw = SecretPrefsCipher.decrypt(rawWifiPw)
        val sshPw = SecretPrefsCipher.decrypt(rawSshPw)
        // Upgrade any legacy plaintext passwords to encrypted storage immediately.
        if ((rawWifiPw.isNotEmpty() && !rawWifiPw.startsWith("v1:")) ||
            (rawSshPw.isNotEmpty() && !rawSshPw.startsWith("v1:"))
        ) {
            prefs.edit()
                .putString("wifi_password", SecretPrefsCipher.encrypt(wifiPw))
                .putString("ssh_password", SecretPrefsCipher.encrypt(sshPw))
                .apply()
        }
        return TransferSettings(
            importFormat = format,
            includeVideos = prefs.getBoolean("include_videos", true),
            wifiSsid = prefs.getString("wifi_ssid", "") ?: "",
            wifiPassword = wifiPw,
            wifiHostIp = prefs.getString("wifi_host_ip", PtpConstants.DEFAULT_CAMERA_DIRECT_IP)
                ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
            useAccessAuthenSsh = prefs.getBoolean("use_access_authen", true),
            sshUsername = prefs.getString("ssh_username", "") ?: "",
            sshPassword = sshPw,
        )
    }

    private fun saveTransferSettings(s: TransferSettings) {
        prefs.edit()
            .putString("import_format", s.importFormat.name)
            .putBoolean("include_videos", s.includeVideos)
            .putString("wifi_ssid", s.wifiSsid)
            .putString("wifi_password", SecretPrefsCipher.encrypt(s.wifiPassword))
            .putString("wifi_host_ip", s.wifiHostIp)
            .putBoolean("use_access_authen", s.useAccessAuthenSsh)
            .putString("ssh_username", s.sshUsername)
            .putString("ssh_password", SecretPrefsCipher.encrypt(s.sshPassword))
            .apply()
    }
}
