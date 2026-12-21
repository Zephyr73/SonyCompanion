package com.sonycompanion.app

import androidx.activity.compose.PredictiveBackHandler
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.transfer.MediaViewerOverlay
import com.sonycompanion.app.transfer.TransferFastScrollbar
import com.sonycompanion.app.transfer.TransferSettingsDialog
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaStoreSaver
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private enum class TransferConnectionWarning {
    WIFI_NOT_CONNECTED,
}

@Composable
fun TransferScreen(
    modifier: Modifier = Modifier,
    state: TransferUiState,
    connection: ConnectionUiState,
    bitmapStore: MediaBitmapStore,
    onNavigateToCamera: () -> Unit,
    onRefreshUsb: () -> Unit,
    onScanViaUsb: () -> Unit,
    onScanViaWifi: (TransferSettings) -> Unit,
    onGroupByChange: (MediaGroupBy) -> Unit,
    onToggleSortOrder: () -> Unit,
    onUpdateSettings: (TransferSettings) -> Unit,
    onToggleSelect: (Int) -> Unit,
    onToggleGroupSelect: (List<Int>) -> Unit,
    onClearSelection: () -> Unit,
    onDownloadSelected: () -> Unit,
    onOpenViewer: (Int) -> Unit,
    onCloseViewer: () -> Unit,
    onLoadViewerDetails: (Int) -> Unit,
    onDownloadSingle: (CameraMediaItem) -> Unit,
    onVisibleHandlesChanged: (List<Int>) -> Unit = {},
) {
    var showMethodDialog by rememberSaveable { mutableStateOf(false) }
    var connectionWarning by rememberSaveable { mutableStateOf<TransferConnectionWarning?>(null) }
    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    val isMultiSelect = selectMode || state.selectedHandles.isNotEmpty()

    PredictiveBackHandler(enabled = isMultiSelect) { progress ->
        try {
            progress.collect { }
            selectMode = false
            onClearSelection()
        } catch (_: CancellationException) {
            // System predictive back cancelled by user
        }
    }

    val filteredItems = state.filteredItems
    val sections = state.sections
    val scrollAnchors = state.scrollAnchors
    val totalGridItems = state.totalGridItems

    val columnsCount = when (state.groupBy) {
        MediaGroupBy.DAY -> 4
        MediaGroupBy.MONTH -> 5
        MediaGroupBy.YEAR -> 6
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Top toolbar
        Column(modifier = Modifier.fillMaxWidth().background(SonyAlphaPalette.PanelDark)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaButton(
                        text = if (state.isScanning) "Scanning…" else "Scan SD",
                        primary = true,
                        enabled = !state.isScanning && !state.isDownloading,
                        onClick = {
                            onRefreshUsb()
                            showMethodDialog = true
                        },
                    )
                    if (filteredItems.isNotEmpty()) {
                        AlphaButton(
                            text = if (isMultiSelect) "Done" else "Select",
                            onClick = {
                                if (isMultiSelect) {
                                    selectMode = false
                                    onClearSelection()
                                } else {
                                    selectMode = true
                                }
                            },
                        )
                    }
                }
                AlphaIconButton(
                    icon = Icons.Default.Tune,
                    contentDescription = "Transfer Settings",
                    tint = SonyAlphaPalette.TextMuted,
                    onClick = { showSettingsDialog = true },
                )
            }

            Column(
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${state.statusText} • ${state.settings.importFormat.label}",
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
                if (state.downloadProgressText.isNotEmpty()) {
                    Text(
                        text = state.downloadProgressText,
                        fontSize = 12.sp,
                        color = SonyAlphaPalette.AlphaOrange,
                    )
                }
            }

            AnimatedVisibility(visible = state.isScanning || state.isDownloading) {
                AlphaProgressBar()
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MediaGroupBy.entries.forEach { mode ->
                    AlphaTabUnderline(
                        label = mode.label,
                        selected = state.groupBy == mode,
                        onClick = { onGroupByChange(mode) },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                AlphaTextLink(
                    text = if (state.sortDescending) "Newest" else "Oldest",
                    icon = if (state.sortDescending) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                    accent = true,
                    onClick = onToggleSortOrder,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            AlphaDivider()
        }

        // Seamless squared Google Photos-style grid
        val gridState = rememberLazyGridState()
        var isDraggingScrollbar by remember { mutableStateOf(false) }
        var dragFraction by remember { mutableFloatStateOf(0f) }
        var userScrolledDuringScan by remember { mutableStateOf(false) }
        var showScrollbarChrome by remember { mutableStateOf(false) }
        val scrubRequests = remember { Channel<Int>(Channel.CONFLATED) }

        LaunchedEffect(gridState) {
            scrubRequests.consumeAsFlow().collect { target ->
                gridState.scrollToItem(target)
            }
        }

        LaunchedEffect(state.isScanning) {
            if (state.isScanning) {
                userScrolledDuringScan = false
            }
        }

        LaunchedEffect(gridState.isScrollInProgress) {
            if (gridState.isScrollInProgress && state.isScanning && !isDraggingScrollbar) {
                userScrolledDuringScan = true
            }
        }

        // Keep viewport pinned to top while scanning unless user manually scrolled.
        val firstSectionHandle = sections.firstOrNull()?.items?.firstOrNull()?.objectHandle
        LaunchedEffect(firstSectionHandle, state.isScanning) {
            if (state.isScanning && !userScrolledDuringScan && !isDraggingScrollbar && gridState.firstVisibleItemIndex != 0) {
                gridState.scrollToItem(0)
            }
        }

        // Jump to top when toggling sort direction.
        LaunchedEffect(state.sortDescending) {
            if (totalGridItems > 0) {
                gridState.scrollToItem(0)
            }
        }

        // Show scrollbar handle & Month/Year pill while dragging or scrolling, auto-hiding after idle.
        LaunchedEffect(gridState.isScrollInProgress, isDraggingScrollbar) {
            if (gridState.isScrollInProgress || isDraggingScrollbar) {
                showScrollbarChrome = true
            } else if (showScrollbarChrome) {
                delay(1400)
                if (!gridState.isScrollInProgress && !isDraggingScrollbar) {
                    showScrollbarChrome = false
                }
            }
        }

        LaunchedEffect(gridState) {
            snapshotFlow {
                gridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Int }
            }
                .distinctUntilChanged()
                .collect { visibleHandles ->
                    if (visibleHandles.isNotEmpty()) {
                        onVisibleHandlesChanged(visibleHandles)
                    }
                }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (!state.isScanning && filteredItems.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.SdStorage,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = SonyAlphaPalette.TextMuted,
                    )
                    Text(
                        text = if (state.items.isEmpty()) "No Media Loaded" else "No Matching Media",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SonyAlphaPalette.TextPrimary,
                    )
                    Text(
                        text = if (state.items.isEmpty()) {
                            "Tap Scan SD to browse photos and videos from your camera over USB-C or Wi-Fi."
                        } else {
                            "${state.items.size} file(s) on SD card are hidden by your current format filter (${state.settings.importFormat.label})."
                        },
                        fontSize = 12.sp,
                        color = SonyAlphaPalette.TextMuted,
                        textAlign = TextAlign.Center,
                    )
                    if (state.items.isEmpty()) {
                        AlphaButton(
                            text = "Scan SD Card",
                            primary = true,
                            enabled = !state.isDownloading,
                            onClick = {
                                onRefreshUsb()
                                showMethodDialog = true
                            },
                        )
                    } else {
                        AlphaButton(
                            text = "Transfer Settings",
                            onClick = { showSettingsDialog = true },
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(columnsCount),
                    modifier = Modifier.fillMaxSize().background(SonyAlphaPalette.ObsidianBg),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    sections.forEach { section ->
                        val groupHandles = section.handles
                        val allSelected = groupHandles.isNotEmpty() && groupHandles.all { it in state.selectedHandles }

                        item(
                            key = "hdr-${section.title}",
                            contentType = "section_header",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(SonyAlphaPalette.ObsidianBg)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = section.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SonyAlphaPalette.TextPrimary,
                                )
                                if (isMultiSelect) {
                                    AlphaTextLink(
                                        text = if (allSelected) "Deselect" else "Select All (${section.items.size})",
                                        accent = allSelected,
                                        onClick = { onToggleGroupSelect(groupHandles) },
                                    )
                                } else {
                                    Text(
                                        text = "${section.items.size}",
                                        fontSize = 11.sp,
                                        fontFamily = JetBrainsMonoFamily,
                                        color = SonyAlphaPalette.TextMuted,
                                    )
                                }
                            }
                        }

                        items(
                            items = section.items,
                            key = { it.objectHandle },
                            contentType = { "media_tile" },
                        ) { item ->
                            val isImported = remember(item.filename, item.objectHandle, state.importedFilenames) {
                                MediaStoreSaver.sanitizeFilename(item.filename, item.objectHandle).lowercase() in state.importedFilenames
                            }
                            MediaThumbTile(
                                item = item,
                                bitmapStore = bitmapStore,
                                selectedProvider = { item.objectHandle in state.selectedHandles },
                                isMultiSelect = isMultiSelect,
                                isImported = isImported,
                                compact = state.groupBy != MediaGroupBy.DAY,
                                onTap = {
                                    if (isMultiSelect) {
                                        onToggleSelect(item.objectHandle)
                                    } else {
                                        onOpenViewer(item.objectHandle)
                                    }
                                },
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectMode = true
                                    if (item.objectHandle !in state.selectedHandles) {
                                        onToggleSelect(item.objectHandle)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (totalGridItems > 1) {
                TransferFastScrollbar(
                    gridState = gridState,
                    totalGridItems = totalGridItems,
                    scrollAnchors = scrollAnchors,
                    hasSelectionBar = state.selectedHandles.isNotEmpty(),
                    isDraggingScrollbar = isDraggingScrollbar,
                    dragFraction = dragFraction,
                    showScrollbarChrome = showScrollbarChrome,
                    onDragStateChange = { isDraggingScrollbar = it },
                    onDragFractionChange = { dragFraction = it },
                    onShowChrome = { showScrollbarChrome = true },
                    onScrubToIndex = { scrubRequests.trySend(it) },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }

            if (state.selectedHandles.isNotEmpty()) {
                val selectedItems = remember(state.selectedHandles, filteredItems) {
                    filteredItems.filter { it.objectHandle in state.selectedHandles }
                }
                val destLabel = when {
                    selectedItems.isNotEmpty() && selectedItems.all { it.kind == CameraMediaKind.VIDEO } -> "Movies/Imports"
                    selectedItems.any { it.kind == CameraMediaKind.VIDEO } -> "Pictures & Movies/Imports"
                    else -> "Pictures/Imports"
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelDark),
                ) {
                    AlphaDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${state.selectedHandles.size} selected → $destLabel",
                            fontSize = 12.sp,
                            fontFamily = JetBrainsMonoFamily,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        AlphaButton(
                            text = if (state.isDownloading) "Importing…" else "Import (${state.selectedHandles.size})",
                            icon = Icons.Default.Download,
                            primary = true,
                            enabled = !state.isDownloading,
                            onClick = onDownloadSelected,
                        )
                    }
                }
            }
        }
    }

    val viewerHandle = state.viewerHandle
    if (viewerHandle != null && filteredItems.isNotEmpty()) {
        val initialIdx = filteredItems.indexOfFirst { it.objectHandle == viewerHandle }.coerceAtLeast(0)
        MediaViewerOverlay(
            items = filteredItems,
            initialIndex = initialIdx,
            previewVersions = state.viewerPreviewVersions,
            bitmapStore = bitmapStore,
            metadataMap = state.viewerMetadata,
            importedFilenames = state.importedFilenames,
            isLoading = state.isViewerLoading,
            viewerError = state.viewerError,
            isDownloading = state.isDownloading,
            onPageChanged = { item -> onLoadViewerDetails(item.objectHandle) },
            onImportSingle = onDownloadSingle,
            onDismiss = onCloseViewer,
        )
    }

    if (showMethodDialog) {
        val wifiReady = connection.activeWifiSsid != null
        val usbReady = connection.isUsbCameraConnected
        AlphaModal(
            title = "Select Source",
            onDismiss = { showMethodDialog = false },
            footer = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AlphaTextLink(text = "Cancel", onClick = { showMethodDialog = false })
                }
            },
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AlphaButton(
                    text = if (usbReady) {
                        "USB-C (${connection.usbCameraName ?: "Sony Camera"})"
                    } else {
                        "USB-C Cable (Not Attached)"
                    },
                    icon = Icons.Default.Usb,
                    primary = usbReady,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMethodDialog = false
                        onScanViaUsb()
                    },
                )
                AlphaButton(
                    text = if (wifiReady) {
                        "Wi-Fi (${connection.activeWifiSsid})"
                    } else {
                        "Wi-Fi (Not Connected)"
                    },
                    icon = Icons.Default.Wifi,
                    primary = wifiReady && !usbReady,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMethodDialog = false
                        if (wifiReady) {
                            onScanViaWifi(state.settings)
                        } else {
                            connectionWarning = TransferConnectionWarning.WIFI_NOT_CONNECTED
                        }
                    },
                )
            }
        }
    }

    connectionWarning?.let { warning ->
        when (warning) {
            TransferConnectionWarning.WIFI_NOT_CONNECTED -> Unit
        }
        AlphaModal(
            title = "Wi-Fi Not Connected",
            onDismiss = { connectionWarning = null },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaTextLink(text = "Cancel", onClick = { connectionWarning = null })
                    Spacer(modifier = Modifier.width(8.dp))
                    AlphaButton(
                        text = "Go to Connect",
                        primary = true,
                        onClick = {
                            connectionWarning = null
                            onNavigateToCamera()
                        },
                    )
                }
            },
        ) {
            Text(
                text = "Connect to your camera over Wi-Fi on the Connect tab first before scanning the SD card wirelessly.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    if (showSettingsDialog) {
        TransferSettingsDialog(
            initial = state.settings,
            onDismiss = { showSettingsDialog = false },
            onSave = { updated ->
                showSettingsDialog = false
                onUpdateSettings(updated)
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaThumbTile(
    item: CameraMediaItem,
    bitmapStore: MediaBitmapStore,
    selectedProvider: () -> Boolean,
    isMultiSelect: Boolean,
    isImported: Boolean,
    compact: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val selected = selectedProvider()
    val thumbBitmap by produceState<ImageBitmap?>(
        initialValue = bitmapStore.peekGridThumbnail(item.objectHandle),
        key1 = item.objectHandle,
    ) {
        if (value == null) {
            value = bitmapStore.awaitAndLoadGridThumbnail(item)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(SonyAlphaPalette.PanelDark)
            .then(
                if (selected) Modifier.border(2.dp, SonyAlphaPalette.AlphaOrange) else Modifier,
            )
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress,
            ),
    ) {
        val loadedThumb = thumbBitmap
        if (loadedThumb != null) {
            Image(
                bitmap = loadedThumb,
                contentDescription = item.filename,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = item.kind.name,
                    fontSize = 10.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }

        if (!compact && (item.kind == CameraMediaKind.RAW || item.kind == CameraMediaKind.VIDEO)) {
            Text(
                text = if (item.kind == CameraMediaKind.VIDEO) "MP4" else "RAW",
                fontSize = 9.sp,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }

        if (isImported) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(14.dp)
                    .background(SonyAlphaPalette.ReadyGreen.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Imported",
                    modifier = Modifier.size(10.dp),
                    tint = Color.Black,
                )
            }
        }

        if (isMultiSelect) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(18.dp)
                    .background(if (selected) SonyAlphaPalette.AlphaOrange else Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, if (selected) SonyAlphaPalette.AlphaOrange else Color.White.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        modifier = Modifier.size(12.dp),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}
