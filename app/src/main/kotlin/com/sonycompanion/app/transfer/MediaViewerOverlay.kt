package com.sonycompanion.app.transfer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaProgressBar
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyTelemetryStyle
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaExifMetadata
import com.sonycompanion.core.ptp.MediaStoreSaver
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val EXIF_DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)
private val PTP_DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.US)
private val DISPLAY_DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("MMM d, yyyy, HH:mm", Locale.US)
private val DISPLAY_DATE_FORMAT = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val DIMENSIONS_REGEX = Regex("""(\d+)\s*[×xX]\s*(\d+)""")
private val FOCAL_EQ_REGEX = Regex("""^(.+?)\s*\(([^)]+)\)\s*$""")

@Composable
internal fun MediaViewerOverlay(
    items: List<CameraMediaItem>,
    initialIndex: Int,
    previewVersions: ImmutableMap<Int, Int>,
    bitmapStore: MediaBitmapStore,
    metadataMap: ImmutableMap<Int, MediaExifMetadata>,
    importedFilenames: ImmutableSet<String>,
    isLoading: Boolean,
    viewerError: String?,
    isDownloading: Boolean,
    onPageChanged: (CameraMediaItem) -> Unit,
    onImportSingle: (CameraMediaItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { items.size })
    var showChrome by rememberSaveable { mutableStateOf(true) }
    var showDetailsSheet by rememberSaveable { mutableStateOf(false) }
    var currentZoomScale by remember { mutableFloatStateOf(1f) }

    val latestShowDetails by rememberUpdatedState(showDetailsSheet)
    val latestShowChrome by rememberUpdatedState(showChrome)

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            currentZoomScale = 1f
            items.getOrNull(page)?.let(onPageChanged)
        }
    }

    val currentItem = items.getOrNull(pagerState.currentPage) ?: items.first()
    val currentMeta = metadataMap[currentItem.objectHandle]
    val isImported = MediaStoreSaver.sanitizeFilename(currentItem.filename, currentItem.objectHandle)
        .lowercase(Locale.US) in importedFilenames

    val handleSingleTap = {
        if (latestShowDetails) {
            showDetailsSheet = false
        } else {
            showChrome = !latestShowChrome
        }
    }
    val latestOnSingleTap by rememberUpdatedState(handleSingleTap)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg),
        ) {
            HorizontalPager(
                state = pagerState,
                key = { page -> items[page].objectHandle },
                userScrollEnabled = currentZoomScale <= 1.01f,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val pageItem = items[page]
                val previewVersion = previewVersions[pageItem.objectHandle] ?: 0
                val thumbBitmap by produceState<ImageBitmap?>(
                    initialValue = bitmapStore.peekGridThumbnail(pageItem.objectHandle),
                    key1 = pageItem.objectHandle,
                ) {
                    if (value == null) {
                        value = bitmapStore.awaitAndLoadGridThumbnail(pageItem)
                    }
                }
                val previewBitmap = remember(pageItem.objectHandle, previewVersion) {
                    if (previewVersion > 0) bitmapStore.peekViewerPreview(pageItem.objectHandle) else null
                }
                val bitmap = previewBitmap ?: thumbBitmap

                var pageScale by remember(pageItem.objectHandle) { mutableFloatStateOf(1f) }
                var offsetX by remember(pageItem.objectHandle) { mutableFloatStateOf(0f) }
                var offsetY by remember(pageItem.objectHandle) { mutableFloatStateOf(0f) }
                var boxSize by remember { mutableStateOf(IntSize.Zero) }

                LaunchedEffect(pagerState.currentPage) {
                    if (pagerState.currentPage != page && pageScale != 1f) {
                        pageScale = 1f
                        offsetX = 0f
                        offsetY = 0f
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .onSizeChanged { boxSize = it },
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(pageItem.objectHandle) {
                                    detectTapGestures(
                                        onTap = { latestOnSingleTap() },
                                        onDoubleTap = {
                                            if (pageScale > 1.01f) {
                                                pageScale = 1f
                                                offsetX = 0f
                                                offsetY = 0f
                                                showChrome = true
                                            } else {
                                                pageScale = 2.5f
                                                showDetailsSheet = false
                                                showChrome = false
                                            }
                                            if (pagerState.currentPage == page) {
                                                currentZoomScale = pageScale
                                            }
                                        },
                                    )
                                }
                                .pointerInput(pageItem.objectHandle) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val event = awaitPointerEvent()
                                            val zoomChange = event.calculateZoom()
                                            val panChange = event.calculatePan()
                                            val isMultiTouch = event.changes.count { it.pressed } > 1
                                            if (isMultiTouch || pageScale > 1.01f) {
                                                val nextScale = (pageScale * zoomChange).coerceIn(1f, 5f)
                                                val maxX = ((boxSize.width * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                                                val maxY = ((boxSize.height * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                                                pageScale = nextScale
                                                if (nextScale <= 1.01f) {
                                                    offsetX = 0f
                                                    offsetY = 0f
                                                } else {
                                                    offsetX = (offsetX + panChange.x).coerceIn(-maxX, maxX)
                                                    offsetY = (offsetY + panChange.y).coerceIn(-maxY, maxY)
                                                    showDetailsSheet = false
                                                    showChrome = false
                                                }
                                                if (pagerState.currentPage == page) {
                                                    currentZoomScale = nextScale
                                                }
                                                event.changes.forEach { it.consume() }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    }
                                },
                        ) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = pageItem.filename,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = pageScale
                                        scaleY = pageScale
                                        translationX = offsetX
                                        translationY = offsetY
                                    },
                            )
                            if (pageItem.kind == CameraMediaKind.VIDEO) {
                                VideoPreviewBadge(modifier = Modifier.align(Alignment.Center))
                            } else if (!isLoading && !viewerError.isNullOrBlank() && pagerState.currentPage == page && previewBitmap == null) {
                                ViewerErrorBar(
                                    errorText = viewerError,
                                    onRetry = { onPageChanged(pageItem) },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(bottom = if (showChrome) 108.dp else 24.dp, start = 16.dp, end = 16.dp),
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { latestOnSingleTap() },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp),
                            ) {
                                Text(
                                    text = pageItem.filename,
                                    fontSize = 14.sp,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    color = SonyAlphaPalette.TextPrimary,
                                )
                                if (isLoading) {
                                    Text(
                                        text = "Loading preview from camera…",
                                        fontSize = 12.sp,
                                        fontFamily = InterFontFamily,
                                        color = SonyAlphaPalette.TextMuted,
                                    )
                                } else if (!viewerError.isNullOrBlank()) {
                                    Text(
                                        text = viewerError,
                                        fontSize = 12.sp,
                                        fontFamily = InterFontFamily,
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
            }

            AnimatedVisibility(
                visible = showChrome,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                ViewerTopBar(
                    filename = currentItem.filename,
                    pageIndex = pagerState.currentPage + 1,
                    totalCount = items.size,
                    kindTag = formatKindTag(currentItem.kind),
                    isImported = isImported,
                    isLoading = isLoading,
                    onDismiss = onDismiss,
                )
            }

            AnimatedVisibility(
                visible = showChrome && !showDetailsSheet,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                ViewerBottomHud(
                    metadata = currentMeta,
                    isImported = isImported,
                    isDownloading = isDownloading,
                    onShowInfo = { showDetailsSheet = true },
                    onImport = { onImportSingle(currentItem) },
                )
            }

            AnimatedVisibility(
                visible = showDetailsSheet,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                ViewerDetailsSheet(
                    item = currentItem,
                    metadata = currentMeta,
                    isLoading = isLoading,
                    isImported = isImported,
                    isDownloading = isDownloading,
                    onImport = { onImportSingle(currentItem) },
                    onDismiss = { showDetailsSheet = false },
                )
            }
        }
    }
}

@Composable
private fun ViewerTopBar(
    filename: String,
    pageIndex: Int,
    totalCount: Int,
    kindTag: String,
    isImported: Boolean,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.72f),
                        Color.Black.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
                ),
            )
            .statusBarsPadding(),
    ) {
        if (isLoading) {
            AlphaProgressBar()
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AlphaIconButton(
                icon = Icons.Default.Close,
                contentDescription = "Close viewer",
                onClick = onDismiss,
                tint = SonyAlphaPalette.TextPrimary,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = filename,
                    fontSize = 14.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    color = SonyAlphaPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "$pageIndex / $totalCount",
                        style = SonyTelemetryStyle,
                        fontSize = 11.sp,
                        color = SonyAlphaPalette.TextMuted,
                    )
                    if (isImported) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = SonyAlphaPalette.ReadyGreen,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "Saved",
                                fontSize = 11.sp,
                                fontFamily = InterFontFamily,
                                color = SonyAlphaPalette.ReadyGreen,
                            )
                        }
                    }
                }
            }
            Text(
                text = kindTag,
                style = SonyTelemetryStyle,
                fontSize = 10.sp,
                color = SonyAlphaPalette.TextMuted,
                modifier = Modifier
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun ViewerBottomHud(
    metadata: MediaExifMetadata?,
    isImported: Boolean,
    isDownloading: Boolean,
    onShowInfo: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val exposureReadouts = listOfNotNull(
        metadata?.shutterSpeed?.takeIf { it.isNotBlank() },
        metadata?.aperture?.takeIf { it.isNotBlank() },
        metadata?.iso?.takeIf { it.isNotBlank() },
        metadata?.focalLength?.takeIf { it.isNotBlank() }?.let { parseFocalLengthParts(it).first },
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.45f),
                        Color.Black.copy(alpha = 0.86f),
                    ),
                ),
            )
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (exposureReadouts.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                exposureReadouts.forEach { readout ->
                    Text(
                        text = readout,
                        style = SonyTelemetryStyle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = SonyAlphaPalette.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaButton(
                text = "Info",
                icon = Icons.Outlined.Info,
                primary = false,
                onClick = onShowInfo,
            )
            AlphaButton(
                text = importButtonLabel(isDownloading = isDownloading, isImported = isImported),
                icon = Icons.Default.Download,
                primary = true,
                enabled = !isDownloading,
                onClick = onImport,
            )
        }
    }
}

private data class ExposureCell(
    val label: String,
    val value: String,
    val subtitle: String? = null,
)

@Composable
private fun ViewerDetailsSheet(
    item: CameraMediaItem,
    metadata: MediaExifMetadata?,
    isLoading: Boolean,
    isImported: Boolean,
    isDownloading: Boolean,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayDate = formatViewerDateTime(metadata?.dateTimeOriginal, item.captureDateRaw)
    val focalParts = metadata?.focalLength?.takeIf { it.isNotBlank() }?.let(::parseFocalLengthParts)
    val exposureCells = listOfNotNull(
        metadata?.shutterSpeed?.takeIf { it.isNotBlank() }?.let { ExposureCell("SHUTTER", it) },
        metadata?.aperture?.takeIf { it.isNotBlank() }?.let { ExposureCell("APERTURE", it) },
        metadata?.iso?.takeIf { it.isNotBlank() }?.let { ExposureCell("ISO", it.removePrefix("ISO ").trim()) },
        focalParts?.let { (primary, equivalent) -> ExposureCell("FOCAL", primary, equivalent) },
    )
    val specRows = listOfNotNull(
        metadata?.cameraModel?.takeIf { it.isNotBlank() }?.let { "Camera" to it },
        metadata?.lensModel?.takeIf { it.isNotBlank() }?.let { "Lens" to it },
        metadata?.exposureBias?.takeIf { it.isNotBlank() }?.let { "Exposure" to formatExposureBiasLabel(it) },
        metadata?.whiteBalance?.takeIf { it.isNotBlank() }?.let { "White Balance" to it },
        formatResolutionWithMegapixels(metadata?.dimensions, item.width, item.height)?.let { "Resolution" to it },
        "File" to "${formatFileSize(item.sizeBytes)}  ${formatKindTag(item.kind)}",
        metadata?.gpsCoordinates?.takeIf { it.isNotBlank() }?.let { "Location" to it },
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 460.dp)
            .background(SonyAlphaPalette.PanelDark)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(SonyAlphaPalette.HairlineBorder),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.filename,
                    fontSize = 14.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = SonyAlphaPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!displayDate.isNullOrBlank()) {
                    Text(
                        text = displayDate,
                        fontSize = 12.sp,
                        fontFamily = InterFontFamily,
                        color = SonyAlphaPalette.TextMuted,
                    )
                }
            }
            AlphaIconButton(
                icon = Icons.Default.Close,
                contentDescription = "Close details",
                onClick = onDismiss,
                tint = SonyAlphaPalette.TextMuted,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 14.dp),
        ) {
            if (exposureCells.isNotEmpty()) {
                ExposureStrip(
                    cells = exposureCells,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            if (metadata == null && isLoading) {
                Text(
                    text = "Reading EXIF from camera…",
                    fontSize = 12.sp,
                    fontFamily = InterFontFamily,
                    color = SonyAlphaPalette.TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                specRows.forEachIndexed { index, (label, value) ->
                    ViewerSpecRow(label = label, value = value)
                    if (index < specRows.lastIndex) {
                        AlphaDivider()
                    }
                }
            }

            AlphaButton(
                text = importButtonLabel(isDownloading = isDownloading, isImported = isImported),
                icon = Icons.Default.Download,
                primary = true,
                enabled = !isDownloading,
                onClick = onImport,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun ExposureStrip(
    cells: List<ExposureCell>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelElevated)
            .border(1.dp, SonyAlphaPalette.SubtleDivider)
            .height(IntrinsicSize.Min),
    ) {
        cells.forEachIndexed { index, cell ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(SonyAlphaPalette.SubtleDivider),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = cell.label,
                    fontSize = 9.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp,
                    color = SonyAlphaPalette.TextMuted,
                    maxLines = 1,
                )
                Text(
                    text = cell.value,
                    style = SonyTelemetryStyle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SonyAlphaPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!cell.subtitle.isNullOrBlank()) {
                    Text(
                        text = cell.subtitle,
                        fontSize = 10.sp,
                        fontFamily = InterFontFamily,
                        color = SonyAlphaPalette.TextMuted,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerSpecRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontFamily = InterFontFamily,
            color = SonyAlphaPalette.TextMuted,
            modifier = Modifier.padding(end = 16.dp),
        )
        Text(
            text = value,
            style = SonyTelemetryStyle,
            fontSize = 12.sp,
            color = SonyAlphaPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun VideoPreviewBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Videocam,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = SonyAlphaPalette.TextPrimary,
        )
        Text(
            text = "Video · Import to play",
            fontSize = 12.sp,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.Medium,
            color = SonyAlphaPalette.TextPrimary,
        )
    }
}

@Composable
private fun ViewerErrorBar(
    errorText: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.84f))
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = errorText,
            fontSize = 12.sp,
            fontFamily = InterFontFamily,
            color = SonyAlphaPalette.AlphaOrange,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        AlphaButton(
            text = "Retry",
            icon = Icons.Default.Refresh,
            onClick = onRetry,
        )
    }
}

private fun importButtonLabel(isDownloading: Boolean, isImported: Boolean): String = when {
    isDownloading -> "Saving…"
    isImported -> "Import Again"
    else -> "Import"
}

private fun formatKindTag(kind: CameraMediaKind): String = when (kind) {
    CameraMediaKind.RAW -> "RAW"
    CameraMediaKind.JPEG -> "JPG"
    CameraMediaKind.VIDEO -> "VIDEO"
    CameraMediaKind.OTHER -> "FILE"
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        val kb = bytes / 1024.0
        String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
}

private fun formatExposureBiasLabel(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.contains("EV", ignoreCase = true)) trimmed else "$trimmed EV"
}

internal fun formatViewerDateTime(exifDateTime: String?, ptpRawDate: String): String? {
    val exifClean = exifDateTime?.trim().orEmpty()
    if (exifClean.length >= 19) {
        runCatching {
            LocalDateTime.parse(exifClean.substring(0, 19), EXIF_DATE_TIME_FORMAT).format(DISPLAY_DATE_TIME_FORMAT)
        }.getOrNull()?.let { return it }
    }
    if (exifClean.length >= 10 && exifClean[4] == ':' && exifClean[7] == ':') {
        runCatching {
            val normalized = exifClean.substring(0, 10).replace(":", "")
            LocalDate.parse(normalized, DateTimeFormatter.BASIC_ISO_DATE).format(DISPLAY_DATE_FORMAT)
        }.getOrNull()?.let { return it }
    }
    val ptpClean = ptpRawDate.trim()
    if (ptpClean.length >= 15 && ptpClean[8] == 'T') {
        runCatching {
            LocalDateTime.parse(ptpClean.substring(0, 15), PTP_DATE_TIME_FORMAT).format(DISPLAY_DATE_TIME_FORMAT)
        }.getOrNull()?.let { return it }
    }
    if (ptpClean.length >= 8) {
        runCatching {
            LocalDate.parse(ptpClean.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE).format(DISPLAY_DATE_FORMAT)
        }.getOrNull()?.let { return it }
    }
    return exifClean.takeIf { it.isNotBlank() }
}

internal fun formatResolutionWithMegapixels(exifDimensions: String?, width: Int, height: Int): String? {
    val parsedDims = exifDimensions?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
        DIMENSIONS_REGEX.find(raw)?.let { match ->
            val w = match.groupValues[1].toIntOrNull()
            val h = match.groupValues[2].toIntOrNull()
            if (w != null && h != null && w > 0 && h > 0) w to h else null
        }
    }
    val (w, h) = parsedDims ?: if (width > 0 && height > 0) width to height else return null
    val totalPixels = w.toLong() * h.toLong()
    return if (totalPixels >= 1_000_000L) {
        val mp = totalPixels / 1_000_000.0
        String.format(Locale.US, "%d × %d (%.1f MP)", w, h, mp)
    } else {
        "$w × $h"
    }
}

internal fun parseFocalLengthParts(focalLength: String): Pair<String, String?> {
    val trimmed = focalLength.trim()
    val match = FOCAL_EQ_REGEX.find(trimmed) ?: return trimmed to null
    val primary = match.groupValues[1].trim()
    val equivalent = match.groupValues[2].trim().takeIf { it.isNotBlank() }
    return primary to equivalent
}
