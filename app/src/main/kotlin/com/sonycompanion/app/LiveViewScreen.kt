package com.sonycompanion.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.ptp.SonyRemoteStatus
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun LiveViewScreen(
    state: LiveViewUiState,
    isUsbAttached: Boolean,
    onConnectWifi: () -> Unit,
    onConnectUsb: () -> Unit,
    onToggleStream: () -> Unit,
    onDisconnect: () -> Unit,
    onToggleGrid: () -> Unit,
    onSelectPropPicker: (Int?) -> Unit,
    onSetPropValue: (propCode: Int, dataType: Int, value: Long) -> Unit,
    onSetPhotoVideoMode: (toVideo: Boolean) -> Unit,
    onTriggerShutter: () -> Unit,
    onToggleMovieRec: () -> Unit,
    onTapToFocus: (normalizedX: Float, normalizedY: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isConnected = state.status == SonyRemoteStatus.CONNECTED || state.status == SonyRemoteStatus.STREAMING
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val hudItems = remember(
        state.aperture,
        state.shutterSpeed,
        state.iso,
        state.exposureComp,
        state.focusMode,
        state.focusArea,
        state.whiteBalance,
    ) {
        listOfNotNull(
            state.aperture,
            state.shutterSpeed,
            state.iso,
            state.exposureComp,
            state.focusMode,
            state.focusArea,
            state.whiteBalance,
        )
    }
    val activePickerItem = remember(hudItems, state.activePickerPropCode) {
        hudItems.firstOrNull { it.propCode == state.activePickerPropCode }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SonyAlphaPalette.ObsidianBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header & telemetry strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (state.cameraModel.isNotBlank()) state.cameraModel else "No Camera Connected",
                    color = SonyAlphaPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.modeLabel.isNotBlank()) {
                    Text(
                        text = state.modeLabel,
                        color = SonyAlphaPalette.AlphaOrange,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(SonyAlphaPalette.PanelDark)
                            .border(1.dp, SonyAlphaPalette.HairlineBorder)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                state.batteryPercent?.let { batt ->
                    Text(
                        text = "$batt%",
                        color = SonyAlphaPalette.TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isStreaming) {
                    Text(
                        text = "${state.fps.roundToInt()} FPS · ${state.latencyMs}ms",
                        color = SonyAlphaPalette.AlphaOrange,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .background(SonyAlphaPalette.PanelDark)
                            .border(1.dp, SonyAlphaPalette.HairlineBorder)
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .background(SonyAlphaPalette.PanelDark)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .clickable(onClick = onToggleGrid)
                        .padding(6.dp),
                ) {
                    Icon(
                        imageVector = if (state.showGrid) Icons.Default.GridOn else Icons.Default.GridOff,
                        contentDescription = "Toggle Rule of Thirds Grid",
                        tint = if (state.showGrid) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Interactive Viewfinder Canvas (tap anywhere to focus)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black)
                .border(1.dp, SonyAlphaPalette.HairlineBorder)
                .onSizeChanged { viewportSize = it }
                .pointerInput(isConnected, state.currentFrame, viewportSize) {
                    detectTapGestures { tap ->
                        if (!isConnected) return@detectTapGestures
                        val bmp = state.currentFrame
                        val vw = viewportSize.width.toFloat()
                        val vh = viewportSize.height.toFloat()
                        if (vw <= 0f || vh <= 0f) return@detectTapGestures
                        if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                            val scale = min(vw / bmp.width.toFloat(), vh / bmp.height.toFloat())
                            val drawnW = bmp.width * scale
                            val drawnH = bmp.height * scale
                            val left = (vw - drawnW) / 2f
                            val top = (vh - drawnH) / 2f
                            val nx = ((tap.x - left) / drawnW).coerceIn(0f, 1f)
                            val ny = ((tap.y - top) / drawnH).coerceIn(0f, 1f)
                            onTapToFocus(nx, ny)
                        } else {
                            onTapToFocus((tap.x / vw).coerceIn(0f, 1f), (tap.y / vh).coerceIn(0f, 1f))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = state.currentFrame
            if (bitmap != null) {
                val imageBitmap = remember(bitmap, state.frameSequence) { bitmap.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Camera Live View",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (state.isBusy || state.status == SonyRemoteStatus.CONNECTING) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = SonyAlphaPalette.AlphaOrange,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = state.statusText,
                        color = SonyAlphaPalette.TextMuted,
                        fontSize = 12.sp,
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Videocam,
                        contentDescription = null,
                        tint = SonyAlphaPalette.TextMuted,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = if (isConnected) "Live View Paused" else "Viewfinder Standby",
                        color = SonyAlphaPalette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "On α6700: set USB Connection to PC Remote (for USB-C) or enable PC Remote over Wi-Fi.",
                        color = SonyAlphaPalette.TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }

            // Rule-of-Thirds grid + Touch Focus reticle
            if (bitmap != null && (state.showGrid || state.touchFocusPoint != null)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (state.showGrid) {
                        val lineColor = Color.White.copy(alpha = 0.22f)
                        val thirdW = size.width / 3f
                        val thirdH = size.height / 3f
                        drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), strokeWidth = 1f)
                        drawLine(lineColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), strokeWidth = 1f)
                        drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), strokeWidth = 1f)
                        drawLine(lineColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), strokeWidth = 1f)
                    }
                    state.touchFocusPoint?.let { (nx, ny) ->
                        val scale = min(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
                        val drawnW = bitmap.width * scale
                        val drawnH = bitmap.height * scale
                        val left = (size.width - drawnW) / 2f
                        val top = (size.height - drawnH) / 2f
                        val cx = left + nx * drawnW
                        val cy = top + ny * drawnH
                        val boxSize = 44.dp.toPx()
                        drawRect(
                            color = SonyAlphaPalette.AlphaOrange,
                            topLeft = Offset(cx - boxSize / 2f, cy - boxSize / 2f),
                            size = Size(boxSize, boxSize),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }
            }

            // REC indicator
            if (state.isRecording) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.75f))
                        .border(1.dp, SonyAlphaPalette.AlertRed)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(SonyAlphaPalette.AlertRed, CircleShape),
                    )
                    Text(
                        text = "REC",
                        color = SonyAlphaPalette.AlertRed,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Bottom-left protocol badge
            if (isConnected) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.7f))
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = state.transportLabel,
                        color = SonyAlphaPalette.TextPrimary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (state.sdioVersionLabel.isNotBlank()) {
                        Text(
                            text = state.sdioVersionLabel,
                            color = SonyAlphaPalette.AlphaOrange,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    if (state.propCount > 0) {
                        Text(
                            text = "${state.propCount} props",
                            color = SonyAlphaPalette.TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }

        // Exposure & AF HUD strip (when connected and properties are loaded)
        if (isConnected && hudItems.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                hudItems.forEach { item ->
                    val selected = state.activePickerPropCode == item.propCode
                    val borderColor = when {
                        selected -> SonyAlphaPalette.AlphaOrange
                        item.isEditable -> SonyAlphaPalette.HairlineBorder
                        else -> SonyAlphaPalette.SubtleDivider
                    }
                    Column(
                        modifier = Modifier
                            .background(if (selected) SonyAlphaPalette.PanelHighest else SonyAlphaPalette.PanelDark)
                            .border(1.dp, borderColor)
                            .clickable(enabled = item.isEditable) { onSelectPropPicker(item.propCode) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = item.label,
                            color = SonyAlphaPalette.TextMuted,
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = item.displayValue,
                            color = if (item.isEditable) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // Expanded option picker for selected HUD property
        if (isConnected && activePickerItem != null) {
            val listState = rememberLazyListState()
            val selectedIndex = activePickerItem.options.indexOfFirst { it.rawValue == activePickerItem.currentValue }
            LaunchedEffect(activePickerItem.propCode) {
                if (selectedIndex > 0) {
                    listState.scrollToItem((selectedIndex - 2).coerceAtLeast(0))
                }
            }
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelDark)
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .padding(vertical = 6.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(activePickerItem.options, key = { it.rawValue }) { opt ->
                    val isCur = opt.rawValue == activePickerItem.currentValue
                    Box(
                        modifier = Modifier
                            .background(if (isCur) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.PanelElevated)
                            .border(1.dp, if (isCur) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder)
                            .clickable(enabled = !state.isActionBusy) {
                                onSetPropValue(activePickerItem.propCode, activePickerItem.dataType, opt.rawValue)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = opt.label,
                            color = if (isCur) Color.White else SonyAlphaPalette.TextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        // Error or status line
        if (state.errorText != null || !isConnected) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelDark)
                    .border(1.dp, if (state.errorText != null) SonyAlphaPalette.AlertRed else SonyAlphaPalette.HairlineBorder)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = state.errorText ?: state.statusText,
                    color = if (state.errorText != null) SonyAlphaPalette.AlertRed else SonyAlphaPalette.TextMuted,
                    fontSize = 12.sp,
                )
            }
        }

        // Bottom control deck
        if (!isConnected) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AlphaButton(
                    text = "Connect Wi-Fi",
                    onClick = onConnectWifi,
                    enabled = !state.isBusy,
                    primary = true,
                    icon = Icons.Default.Wifi,
                    modifier = Modifier.weight(1f),
                )
                AlphaButton(
                    text = if (isUsbAttached) "Connect USB-C" else "USB-C",
                    onClick = onConnectUsb,
                    enabled = !state.isBusy,
                    primary = false,
                    icon = Icons.Default.Usb,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Photo / Video mode selector
                Row(
                    modifier = Modifier
                        .background(SonyAlphaPalette.PanelDark)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder),
                ) {
                    ModeTogglePill(
                        label = "PHOTO",
                        selected = !state.isVideoMode,
                        onClick = { onSetPhotoVideoMode(false) },
                    )
                    ModeTogglePill(
                        label = "VIDEO",
                        selected = state.isVideoMode,
                        onClick = { onSetPhotoVideoMode(true) },
                    )
                }

                // Primary Push-to-Shoot / Start-Stop Video button
                val primaryColor = when {
                    state.isVideoMode && state.isRecording -> SonyAlphaPalette.AlertRed
                    state.isVideoMode -> SonyAlphaPalette.PanelHighest
                    else -> SonyAlphaPalette.AlphaOrange
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .background(primaryColor)
                        .border(
                            1.dp,
                            if (state.isVideoMode && !state.isRecording) SonyAlphaPalette.AlertRed else primaryColor,
                        )
                        .clickable(enabled = !state.isActionBusy) {
                            if (state.isVideoMode) onToggleMovieRec() else onTriggerShutter()
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = when {
                            state.isVideoMode && state.isRecording -> Icons.Default.Stop
                            state.isVideoMode -> Icons.Default.FiberManualRecord
                            else -> Icons.Default.CameraAlt
                        },
                        contentDescription = null,
                        tint = if (state.isVideoMode && !state.isRecording) SonyAlphaPalette.AlertRed else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            state.isVideoMode && state.isRecording -> " STOP REC"
                            state.isVideoMode -> " START REC"
                            else -> " SHOOT"
                        },
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                    )
                }

                // Pause/Resume stream
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(SonyAlphaPalette.PanelDark)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .clickable(onClick = onToggleStream),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (state.isStreaming) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (state.isStreaming) "Pause Stream" else "Resume Stream",
                        tint = SonyAlphaPalette.TextPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Disconnect
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(SonyAlphaPalette.PanelDark)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .clickable(onClick = onDisconnect),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Disconnect",
                        tint = SonyAlphaPalette.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(42.dp)
            .width(56.dp)
            .background(if (selected) SonyAlphaPalette.PanelHighest else SonyAlphaPalette.PanelDark)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
