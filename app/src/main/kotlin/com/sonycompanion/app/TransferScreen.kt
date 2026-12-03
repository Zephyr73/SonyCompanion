package com.sonycompanion.app

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaExifMetadata
import com.sonycompanion.core.ptp.MediaStoreSaver
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class MediaSection(
    val title: String,
    val items: List<CameraMediaItem>,
)

private data class SectionScrollAnchor(
    val startIndex: Int,
    val monthYearLabel: String,
)

private fun labelForGridIndex(anchors: List<SectionScrollAnchor>, index: Int): String {
    if (anchors.isEmpty()) return ""
    var lo = 0
    var hi = anchors.lastIndex
    var best = 0
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (anchors[mid].startIndex <= index) {
            best = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return anchors[best].monthYearLabel
}

private enum class TransferConnectionWarning {
    WIFI_NOT_CONNECTED,
    USB_NOT_CONNECTED,
}

@Composable
fun TransferScreen(
    modifier: Modifier = Modifier,
    state: TransferUiState,
    connection: ConnectionUiState,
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
    var showMethodDialog by remember { mutableStateOf(false) }
    var connectionWarning by remember { mutableStateOf<TransferConnectionWarning?>(null) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    val isMultiSelect = selectMode || state.selectedHandles.isNotEmpty()

    BackHandler(enabled = isMultiSelect) {
        selectMode = false
        onClearSelection()
    }

    val filteredItems = remember(state.items, state.settings, state.sortDescending) {
        val filtered = state.items.filter { item ->
            when (item.kind) {
                CameraMediaKind.JPEG -> state.settings.importFormat == ImportFormatPreference.JPEG_ONLY ||
                    state.settings.importFormat == ImportFormatPreference.JPEG_AND_RAW
                CameraMediaKind.RAW -> state.settings.importFormat == ImportFormatPreference.RAW_ONLY ||
                    state.settings.importFormat == ImportFormatPreference.JPEG_AND_RAW
                CameraMediaKind.VIDEO -> state.settings.includeVideos
                CameraMediaKind.OTHER -> false
            }
        }
        if (state.sortDescending) {
            filtered.sortedByDescending { it.captureDateRaw.ifBlank { "%010d".format(it.objectHandle) } }
        } else {
            filtered.sortedBy { it.captureDateRaw.ifBlank { "%010d".format(it.objectHandle) } }
        }
    }

    val sections = remember(filteredItems, state.groupBy) {
        groupMediaItems(filteredItems, state.groupBy)
    }

    val (scrollAnchors, totalGridItems) = remember(sections) {
        val monthYearFmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
        val anchors = ArrayList<SectionScrollAnchor>(sections.size)
        var cursor = 0
        for (sec in sections) {
            val firstDate = sec.items.firstOrNull()?.captureDateRaw.orEmpty().let(::parseCaptureDate)
            val label = firstDate?.format(monthYearFmt)?.uppercase(Locale.getDefault()) ?: sec.title
            anchors.add(SectionScrollAnchor(startIndex = cursor, monthYearLabel = label))
            cursor += 1 + sec.items.size
        }
        anchors to cursor
    }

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
                        icon = Icons.Default.SdStorage,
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
                            icon = if (isMultiSelect) Icons.Default.Check else Icons.Default.Checklist,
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
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    if (state.items.isEmpty()) {
                        AlphaButton(
                            text = "Scan SD Card",
                            icon = Icons.Default.SdStorage,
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
                            icon = Icons.Default.Tune,
                            onClick = { showSettingsDialog = true },
                        )
                    }
                }
            }

            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(columnsCount),
                modifier = Modifier.fillMaxSize().background(
                    if (!state.isScanning && filteredItems.isEmpty()) Color.Transparent else SonyAlphaPalette.ObsidianBg,
                ),
                verticalArrangement = Arrangement.spacedBy(1.dp),
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                sections.forEach { section ->
                    val groupHandles = section.items.map { it.objectHandle }
                    val allSelected = groupHandles.isNotEmpty() && groupHandles.all { it in state.selectedHandles }

                    item(
                        key = "hdr-${section.title}",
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
                                    fontFamily = FontFamily.Monospace,
                                    color = SonyAlphaPalette.TextMuted,
                                )
                            }
                        }
                    }

                    items(section.items, key = { it.objectHandle }) { item ->
                        val isImported = remember(item.filename, item.objectHandle, state.importedFilenames) {
                            MediaStoreSaver.sanitizeFilename(item.filename, item.objectHandle).lowercase() in state.importedFilenames
                        }
                        MediaThumbTile(
                            item = item,
                            thumbnailBytes = state.thumbnails[item.objectHandle] ?: item.thumbnailBytes,
                            selected = item.objectHandle in state.selectedHandles,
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

            // Interactive Google Photos-style Month & Year fast scrollbar
            if (totalGridItems > 1) {
                val visibleCount = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
                val maxFirstIndex = (totalGridItems - visibleCount).coerceAtLeast(1)
                val canScroll = totalGridItems > visibleCount
                if (canScroll) {
                    val currentFraction = if (isDraggingScrollbar) {
                        dragFraction
                    } else {
                        (gridState.firstVisibleItemIndex.toFloat() / maxFirstIndex.toFloat()).coerceIn(0f, 1f)
                    }
                    val activeIndex = if (isDraggingScrollbar) {
                        (dragFraction * maxFirstIndex).roundToInt().coerceIn(0, totalGridItems - 1)
                    } else {
                        gridState.firstVisibleItemIndex.coerceIn(0, totalGridItems - 1)
                    }
                    val activeMonthLabel = labelForGridIndex(scrollAnchors, activeIndex)

                    BoxWithConstraints(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(
                                top = 6.dp,
                                bottom = if (state.selectedHandles.isNotEmpty()) 64.dp else 6.dp,
                            ),
                    ) {
                        val density = LocalDensity.current
                        val thumbHeightDp = 44.dp
                        val bubbleHeightDp = 32.dp
                        val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                        val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
                        val bubbleHeightPx = with(density) { bubbleHeightDp.toPx() }
                        val thumbHitPaddingPx = with(density) { 28.dp.toPx() }
                        val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                        val thumbOffsetPx = (currentFraction * usableTrackPx).roundToInt()
                        val bubbleOffsetPx = (thumbOffsetPx + (thumbHeightPx - bubbleHeightPx) / 2f)
                            .roundToInt()
                            .coerceIn(0, (trackHeightPx - bubbleHeightPx).roundToInt().coerceAtLeast(0))

                        val latestMaxFirst by rememberUpdatedState(maxFirstIndex)
                        val latestTotal by rememberUpdatedState(totalGridItems)
                        val latestTrackPx by rememberUpdatedState(trackHeightPx)
                        val latestUsableTrackPx by rememberUpdatedState(usableTrackPx)
                        val latestThumbCenterPx by rememberUpdatedState(thumbOffsetPx + thumbHeightPx / 2f)
                        val latestChromeVisible by rememberUpdatedState(showScrollbarChrome)

                        // Floating Month & Year badge next to the thumb while scrolling or scrubbing
                        if ((isDraggingScrollbar || showScrollbarChrome) && activeMonthLabel.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(end = 44.dp)
                                    .offset { IntOffset(0, bubbleOffsetPx) }
                                    .height(bubbleHeightDp)
                                    .background(SonyAlphaPalette.PanelDark)
                                    .border(
                                        1.dp,
                                        if (isDraggingScrollbar) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                                    )
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = activeMonthLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = SonyAlphaPalette.TextPrimary,
                                )
                            }
                        }

                        // Unified single-gesture right-edge scrollbar rail (44.dp wide hit zone, no gesture conflict)
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .width(44.dp)
                                .fillMaxHeight()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val nearThumb = abs(down.position.y - latestThumbCenterPx) <= (thumbHeightPx / 2f + thumbHitPaddingPx)
                                        if (!nearThumb && !latestChromeVisible) {
                                            return@awaitEachGesture
                                        }
                                        down.consume()
                                        isDraggingScrollbar = true
                                        showScrollbarChrome = true

                                        fun updateAtY(y: Float) {
                                            val f = ((y - thumbHeightPx / 2f) / latestUsableTrackPx).coerceIn(0f, 1f)
                                            dragFraction = f
                                            val target = (f * latestMaxFirst).roundToInt().coerceIn(0, (latestTotal - 1).coerceAtLeast(0))
                                            scrubRequests.trySend(target)
                                        }

                                        updateAtY(down.position.y)
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                break
                                            }
                                            change.consume()
                                            updateAtY(change.position.y)
                                        }
                                        isDraggingScrollbar = false
                                    }
                                },
                        ) {
                            // Google Photos-style grab handle when scrolling/dragging, slim indicator when idle
                            val handleWidth = if (isDraggingScrollbar || showScrollbarChrome) 30.dp else 5.dp
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset { IntOffset(0, thumbOffsetPx) }
                                    .width(handleWidth)
                                    .height(thumbHeightDp)
                                    .background(
                                        when {
                                            isDraggingScrollbar -> SonyAlphaPalette.AlphaOrange
                                            showScrollbarChrome -> SonyAlphaPalette.PanelElevated
                                            else -> SonyAlphaPalette.TextMuted.copy(alpha = 0.45f)
                                        },
                                    )
                                    .then(
                                        if (showScrollbarChrome && !isDraggingScrollbar) {
                                            Modifier.border(1.dp, SonyAlphaPalette.HairlineBorder)
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isDraggingScrollbar || showScrollbarChrome) {
                                    Icon(
                                        imageVector = Icons.Default.UnfoldMore,
                                        contentDescription = "Scroll",
                                        modifier = Modifier.size(16.dp),
                                        tint = if (isDraggingScrollbar) Color.White else SonyAlphaPalette.TextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sticky bottom action bar when items are selected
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
                            fontFamily = FontFamily.Monospace,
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
            previews = state.viewerPreviews,
            thumbnails = state.thumbnails,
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
                        onRefreshUsb()
                        if (connection.isUsbCameraConnected) {
                            onScanViaUsb()
                        } else {
                            connectionWarning = TransferConnectionWarning.USB_NOT_CONNECTED
                        }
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
        AlphaModal(
            title = when (warning) {
                TransferConnectionWarning.WIFI_NOT_CONNECTED -> "Wi-Fi Not Connected"
                TransferConnectionWarning.USB_NOT_CONNECTED -> "USB Camera Not Connected"
            },
            onDismiss = { connectionWarning = null },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (warning) {
                        TransferConnectionWarning.WIFI_NOT_CONNECTED -> {
                            AlphaTextLink(text = "Cancel", onClick = { connectionWarning = null })
                            Spacer(modifier = Modifier.width(8.dp))
                            AlphaButton(
                                text = "Go to Camera",
                                primary = true,
                                onClick = {
                                    connectionWarning = null
                                    onNavigateToCamera()
                                },
                            )
                        }
                        TransferConnectionWarning.USB_NOT_CONNECTED -> {
                            AlphaButton(
                                text = "Got It",
                                primary = true,
                                onClick = { connectionWarning = null },
                            )
                        }
                    }
                }
            },
        ) {
            Text(
                text = when (warning) {
                    TransferConnectionWarning.WIFI_NOT_CONNECTED ->
                        "Connect to your camera over Wi-Fi on the Camera tab first before scanning the SD card wirelessly."
                    TransferConnectionWarning.USB_NOT_CONNECTED ->
                        "No Sony camera detected over USB-C. Connect your camera with a USB-C data cable and set USB Connection Mode to Mass Storage (MTP) or PC Remote."
                },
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
    thumbnailBytes: ByteArray?,
    selected: Boolean,
    isMultiSelect: Boolean,
    isImported: Boolean,
    compact: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val thumbBitmap = remember(item.objectHandle, thumbnailBytes) {
        thumbnailBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(SonyAlphaPalette.PanelDark)
            .then(
                if (selected) Modifier.border(2.dp, SonyAlphaPalette.AlphaOrange) else Modifier
            )
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress,
            ),
    ) {
        if (thumbBitmap != null) {
            Image(
                bitmap = thumbBitmap,
                contentDescription = item.filename,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = item.kind.name,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }

        // Top-left badge only for RAW or VIDEO
        if (!compact && (item.kind == CameraMediaKind.RAW || item.kind == CameraMediaKind.VIDEO)) {
            Text(
                text = if (item.kind == CameraMediaKind.VIDEO) "MP4" else "RAW",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }

        // Bottom-right imported indicator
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

        // Top-right selection checkbox in multi-select mode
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

@Composable
private fun MediaViewerOverlay(
    items: List<CameraMediaItem>,
    initialIndex: Int,
    previews: Map<Int, ByteArray>,
    thumbnails: Map<Int, ByteArray>,
    metadataMap: Map<Int, MediaExifMetadata>,
    importedFilenames: Set<String>,
    isLoading: Boolean,
    viewerError: String?,
    isDownloading: Boolean,
    onPageChanged: (CameraMediaItem) -> Unit,
    onImportSingle: (CameraMediaItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { items.size })
    var showMetadataSheet by remember { mutableStateOf(true) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            items.getOrNull(page)?.let(onPageChanged)
        }
    }

    val currentItem = items.getOrNull(pagerState.currentPage) ?: items.first()
    val currentMeta = metadataMap[currentItem.objectHandle]
    val isImported = MediaStoreSaver.sanitizeFilename(currentItem.filename, currentItem.objectHandle)
        .lowercase() in importedFilenames

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val pageItem = items[page]
                val displayBytes = previews[pageItem.objectHandle]
                    ?: thumbnails[pageItem.objectHandle]
                    ?: pageItem.thumbnailBytes
                val bitmap = remember(pageItem.objectHandle, displayBytes) {
                    displayBytes?.let { b ->
                        runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()
                    }
                }
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = pageItem.filename,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (pageItem.kind == CameraMediaKind.VIDEO) {
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .background(Color.Black.copy(alpha = 0.72f))
                                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Videocam,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = SonyAlphaPalette.AlphaOrange,
                                    )
                                    Text(
                                        text = "VIDEO PREVIEW • IMPORT TO PLAY",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = SonyAlphaPalette.TextPrimary,
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Text(
                                text = "${pageItem.kind.name} • ${pageItem.filename}",
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = SonyAlphaPalette.TextMuted,
                            )
                            if (isLoading) {
                                Text(
                                    text = "Loading preview from camera…",
                                    fontSize = 12.sp,
                                    color = SonyAlphaPalette.AlphaOrange,
                                )
                            } else if (!viewerError.isNullOrBlank()) {
                                Text(
                                    text = viewerError,
                                    fontSize = 12.sp,
                                    color = SonyAlphaPalette.AlphaOrange,
                                )
                                AlphaButton(
                                    text = "Retry",
                                    icon = Icons.Default.Refresh,
                                    onClick = { onPageChanged(pageItem) },
                                )
                            }
                        }
                    }
                }
            }

            // Top bar
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        AlphaIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Close viewer",
                            onClick = onDismiss,
                            tint = SonyAlphaPalette.TextPrimary,
                        )
                        Column {
                            Text(
                                text = currentItem.filename,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                color = SonyAlphaPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${pagerState.currentPage + 1} / ${items.size}" +
                                    if (isImported) " • Imported" else "",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (isImported) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.TextMuted,
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AlphaIconButton(
                            icon = if (showMetadataSheet) Icons.Filled.Info else Icons.Outlined.Info,
                            contentDescription = if (showMetadataSheet) "Hide EXIF Info" else "Show EXIF Info",
                            tint = if (showMetadataSheet) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                            bordered = true,
                            onClick = { showMetadataSheet = !showMetadataSheet },
                        )
                        AlphaButton(
                            text = if (isDownloading) "Saving…" else "Import",
                            icon = Icons.Default.Download,
                            primary = true,
                            enabled = !isDownloading,
                            onClick = { onImportSingle(currentItem) },
                        )
                    }
                }
                if (isLoading) {
                    AlphaProgressBar()
                }
            }

            // Bottom metadata panel
            if (showMetadataSheet) {
                MediaMetadataPanel(
                    item = currentItem,
                    metadata = currentMeta,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun MediaMetadataPanel(
    item: CameraMediaItem,
    metadata: MediaExifMetadata?,
    modifier: Modifier = Modifier,
) {
    val sizeMb = String.format(Locale.US, "%.1f MB", item.sizeBytes / (1024.0 * 1024.0))
    val captureLabel = metadata?.dateTimeOriginal ?: formatCaptureDateTime(item.captureDateRaw)
    val dimensions = metadata?.dimensions
        ?: if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else null

    val exposureSummary = listOfNotNull(
        metadata?.aperture,
        metadata?.shutterSpeed,
        metadata?.iso,
        metadata?.focalLength,
    ).joinToString("  •  ")

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark.copy(alpha = 0.94f))
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (exposureSummary.isNotBlank()) {
            Text(
                text = exposureSummary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = SonyAlphaPalette.AlphaOrange,
            )
        }

        val cameraLine = listOfNotNull(metadata?.cameraModel, metadata?.lensModel).joinToString(" • ")
        if (cameraLine.isNotBlank()) {
            Text(
                text = cameraLine,
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextPrimary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = listOfNotNull(item.kind.name, dimensions, sizeMb).joinToString(" • "),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = SonyAlphaPalette.TextMuted,
            )
            if (!captureLabel.isNullOrBlank()) {
                Text(
                    text = captureLabel,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }

        val extraTags = listOfNotNull(
            metadata?.exposureBias?.let { "EV $it" },
            metadata?.whiteBalance?.let { "WB $it" },
            metadata?.gpsCoordinates?.let { "GPS $it" },
        ).joinToString(" • ")
        if (extraTags.isNotBlank()) {
            Text(
                text = extraTags,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WifiTransferPromptDialog(
    initial: TransferSettings,
    confirmLabel: String = "Connect & Scan",
    onDismiss: () -> Unit,
    onConnect: (TransferSettings) -> Unit,
) {
    var hostIp by remember(initial) { mutableStateOf(initial.wifiHostIp.ifBlank { PtpConstants.DEFAULT_CAMERA_DIRECT_IP }) }
    var ssid by remember(initial) { mutableStateOf(initial.wifiSsid) }
    var wifiPw by remember(initial) { mutableStateOf(initial.wifiPassword) }
    var useSsh by remember(initial) { mutableStateOf(initial.useAccessAuthenSsh) }
    var sshUser by remember(initial) { mutableStateOf(initial.sshUsername) }
    var sshPw by remember(initial) { mutableStateOf(initial.sshPassword) }
    var qrStatus by remember(initial) { mutableStateOf("") }

    val context = LocalContext.current
    val isAutoDiscovery = hostIp.equals("auto", ignoreCase = true) || hostIp.isBlank()

    AlphaModal(
        title = "Wi-Fi & Access Settings",
        onDismiss = onDismiss,
        dismissOnClickOutside = false,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(
                    text = confirmLabel,
                    primary = true,
                    onClick = {
                        onConnect(
                            initial.copy(
                                wifiSsid = if (isAutoDiscovery) "" else ssid.trim(),
                                wifiPassword = if (isAutoDiscovery) "" else wifiPw,
                                wifiHostIp = hostIp.trim().ifBlank { "auto" },
                                useAccessAuthenSsh = useSsh,
                                sshUsername = sshUser.trim(),
                                sshPassword = sshPw,
                            ),
                        )
                    },
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlphaButton(
                text = "Scan Camera Wi-Fi QR Code",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val options = GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .enableAutoZoom()
                        .build()
                    GmsBarcodeScanning.getClient(context, options)
                        .startScan()
                        .addOnSuccessListener { barcode ->
                            val parsed = SonyQrParser.parse(barcode.rawValue)
                            if (parsed != null) {
                                hostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP
                                ssid = parsed.ssid
                                wifiPw = parsed.password
                                qrStatus = "Scanned '${parsed.ssid}'."
                            } else {
                                qrStatus = "Unsupported QR (${barcode.rawValue})."
                            }
                        }
                        .addOnFailureListener { e ->
                            qrStatus = "QR scan failed: ${e.message}"
                        }
                },
            )
            if (qrStatus.isNotEmpty()) {
                Text(qrStatus, fontSize = 12.sp, color = SonyAlphaPalette.AlphaOrange)
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AlphaTabUnderline(
                    label = "Phone Hotspot / LAN",
                    selected = isAutoDiscovery && ssid.isBlank(),
                    onClick = {
                        hostIp = "auto"
                        ssid = ""
                        wifiPw = ""
                    },
                )
                AlphaTabUnderline(
                    label = "Camera Hotspot",
                    selected = !isAutoDiscovery,
                    onClick = { hostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP },
                )
            }

            Text(
                text = if (isAutoDiscovery && ssid.isBlank()) {
                    "Shared Wi-Fi / Hotspot: Camera Menu > Network > Cnct./PC Remote > PC Remote [ON] + Wi-Fi Connect."
                } else {
                    "Camera Hotspot (192.168.122.1): PC Remote [ON] + Wi-Fi Direct, then scan QR or leave SSID blank if already joined."
                },
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaInputField(
                label = "CAMERA IP ('auto' OR 192.168.122.1)",
                value = hostIp,
                onValueChange = { hostIp = it },
            )
            if (!isAutoDiscovery) {
                AlphaInputField(
                    label = "HOTSPOT SSID (OPTIONAL)",
                    value = ssid,
                    onValueChange = { ssid = it },
                )
                if (ssid.isNotBlank()) {
                    AlphaInputField(
                        label = "HOTSPOT PASSWORD",
                        value = wifiPw,
                        onValueChange = { wifiPw = it },
                        isPassword = true,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Access Authen. (SSH Port 22)", fontSize = 13.sp, color = SonyAlphaPalette.TextPrimary)
                SonyToggleSwitch(checked = useSsh, onCheckedChange = { useSsh = it })
            }
            Text(
                "Enter User & Password from Access Authen. Info (case-sensitive), or set Access Authen. = Off on your camera.",
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )
            if (useSsh) {
                AlphaInputField(
                    label = "ACCESS AUTHEN. USERNAME",
                    value = sshUser,
                    onValueChange = { sshUser = it },
                )
                AlphaInputField(
                    label = "ACCESS AUTHEN. PASSWORD",
                    value = sshPw,
                    onValueChange = { sshPw = it },
                    isPassword = true,
                )
            }
        }
    }
}

@Composable
private fun TransferSettingsDialog(
    initial: TransferSettings,
    onDismiss: () -> Unit,
    onSave: (TransferSettings) -> Unit,
) {
    var selectedFormat by remember(initial) { mutableStateOf(initial.importFormat) }
    var includeVideos by remember(initial) { mutableStateOf(initial.includeVideos) }

    AlphaModal(
        title = "Transfer Settings",
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(
                    text = "Save",
                    primary = true,
                    onClick = { onSave(initial.copy(importFormat = selectedFormat, includeVideos = includeVideos)) },
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaSectionLabel("Import Format")
            AlphaSegmentedToggle(
                options = ImportFormatPreference.entries.map {
                    when (it) {
                        ImportFormatPreference.JPEG_ONLY -> "JPEG"
                        ImportFormatPreference.RAW_ONLY -> "RAW"
                        ImportFormatPreference.JPEG_AND_RAW -> "JPEG + RAW"
                    }
                },
                selectedIndex = ImportFormatPreference.entries.indexOf(selectedFormat),
                onSelect = { idx -> selectedFormat = ImportFormatPreference.entries[idx] },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Include Videos (MP4)", fontSize = 13.sp, color = SonyAlphaPalette.TextPrimary)
                SonyToggleSwitch(checked = includeVideos, onCheckedChange = { includeVideos = it })
            }
        }
    }
}

private fun groupMediaItems(
    items: List<CameraMediaItem>,
    groupBy: MediaGroupBy,
): List<MediaSection> {
    val today = LocalDate.now()
    val yesterday = today.minusDays(1)
    val dayFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
    val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
    val yearFmt = DateTimeFormatter.ofPattern("yyyy", Locale.getDefault())

    val grouped = linkedMapOf<String, MutableList<CameraMediaItem>>()
    for (item in items) {
        val date = parseCaptureDate(item.captureDateRaw)
        val key = when {
            date == null -> "Unknown Date"
            groupBy == MediaGroupBy.DAY && date == today -> "Today"
            groupBy == MediaGroupBy.DAY && date == yesterday -> "Yesterday"
            groupBy == MediaGroupBy.DAY -> date.format(dayFmt)
            groupBy == MediaGroupBy.MONTH -> date.format(monthFmt)
            else -> date.format(yearFmt)
        }
        grouped.getOrPut(key) { mutableListOf() }.add(item)
    }
    return grouped.map { (title, list) -> MediaSection(title, list) }
}

private fun parseCaptureDate(raw: String): LocalDate? {
    if (raw.length < 8) return null
    val yyyymmdd = raw.substring(0, 8)
    return runCatching { LocalDate.parse(yyyymmdd, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
}

private fun formatCaptureDateTime(raw: String): String? {
    if (raw.length < 8) return null
    return runCatching {
        if (raw.length >= 15 && raw[8] == 'T') {
            val dt = LocalDateTime.parse(raw.substring(0, 15), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
            dt.format(DateTimeFormatter.ofPattern("MMM d, yyyy • HH:mm", Locale.getDefault()))
        } else {
            val d = LocalDate.parse(raw.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE)
            d.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
        }
    }.getOrNull()
}
