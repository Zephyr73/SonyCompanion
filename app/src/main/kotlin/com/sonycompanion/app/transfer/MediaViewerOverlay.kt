package com.sonycompanion.app.transfer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaProgressBar
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SonyAlphaPalette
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
    var showMetadataSheet by rememberSaveable { mutableStateOf(true) }
    var currentZoomScale by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            currentZoomScale = 1f
            items.getOrNull(page)?.let(onPageChanged)
        }
    }

    val currentItem = items.getOrNull(pagerState.currentPage) ?: items.first()
    val currentMeta = metadataMap[currentItem.objectHandle]
    val isImported = MediaStoreSaver.sanitizeFilename(currentItem.filename, currentItem.objectHandle)
        .lowercase() in importedFilenames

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
                                        onDoubleTap = {
                                            if (pageScale > 1.01f) {
                                                pageScale = 1f
                                                offsetX = 0f
                                                offsetY = 0f
                                            } else {
                                                pageScale = 2.5f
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
                                        fontFamily = JetBrainsMonoFamily,
                                        color = SonyAlphaPalette.TextPrimary,
                                    )
                                }
                            } else if (!isLoading && !viewerError.isNullOrBlank() && pagerState.currentPage == page && previewBitmap == null) {
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 120.dp)
                                        .background(Color.Black.copy(alpha = 0.8f))
                                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = viewerError,
                                        fontSize = 11.sp,
                                        color = SonyAlphaPalette.AlphaOrange,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    AlphaButton(
                                        text = "Retry",
                                        icon = Icons.Default.Refresh,
                                        onClick = { onPageChanged(pageItem) },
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
                                fontFamily = JetBrainsMonoFamily,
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
                                fontFamily = JetBrainsMonoFamily,
                                color = SonyAlphaPalette.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${pagerState.currentPage + 1} / ${items.size}" +
                                    if (isImported) " • Imported" else "",
                                fontSize = 11.sp,
                                fontFamily = JetBrainsMonoFamily,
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
                fontFamily = JetBrainsMonoFamily,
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
                fontFamily = JetBrainsMonoFamily,
                color = SonyAlphaPalette.TextMuted,
            )
            if (!captureLabel.isNullOrBlank()) {
                Text(
                    text = captureLabel,
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }

        val extraTags = listOfNotNull(
            metadata?.exposureBias?.let { if (it.contains("EV", ignoreCase = true)) it else "EV $it" },
            metadata?.whiteBalance?.let { "WB $it" },
            metadata?.gpsCoordinates?.let { "GPS $it" },
        ).joinToString(" • ")
        if (extraTags.isNotBlank()) {
            Text(
                text = extraTags,
                fontSize = 11.sp,
                fontFamily = JetBrainsMonoFamily,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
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
