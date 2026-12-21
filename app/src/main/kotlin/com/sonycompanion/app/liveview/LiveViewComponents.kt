package com.sonycompanion.app.liveview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.LiveViewFrameBitmap
import com.sonycompanion.app.LiveViewUiState
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.core.ptp.SonyRemoteStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.min

@Composable
internal fun ViewfinderCanvas(
    state: LiveViewUiState,
    frameFlow: StateFlow<LiveViewFrameBitmap>,
    isConnected: Boolean,
    readOnlySummary: String,
    showFloatingStats: Boolean,
    onToggleGrid: () -> Unit,
    onTapToFocus: (normalizedX: Float, normalizedY: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasFrameFlow = remember(frameFlow) {
        frameFlow.map { it.bitmap != null }.distinctUntilChanged()
    }
    val hasFrame by hasFrameFlow.collectAsStateWithLifecycle(initialValue = false)
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val latestViewport by rememberUpdatedState(viewportSize)
    val latestOnTap by rememberUpdatedState(onTapToFocus)

    Box(
        modifier = modifier
            .background(Color.Black)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .onSizeChanged { viewportSize = it }
            // Key strictly on isConnected so 30fps frame updates never cancel detectTapGestures mid-tap.
            .pointerInput(isConnected, frameFlow) {
                detectTapGestures { tap ->
                    if (!isConnected) return@detectTapGestures
                    val bmp = frameFlow.value.bitmap
                    val vw = latestViewport.width.toFloat()
                    val vh = latestViewport.height.toFloat()
                    if (vw <= 0f || vh <= 0f) return@detectTapGestures
                    if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                        val scale = min(vw / bmp.width.toFloat(), vh / bmp.height.toFloat())
                        val drawnW = bmp.width * scale
                        val drawnH = bmp.height * scale
                        val left = (vw - drawnW) / 2f
                        val top = (vh - drawnH) / 2f
                        if (tap.x < left || tap.x > left + drawnW || tap.y < top || tap.y > top + drawnH) {
                            return@detectTapGestures
                        }
                        val nx = ((tap.x - left) / drawnW).coerceIn(0f, 1f)
                        val ny = ((tap.y - top) / drawnH).coerceIn(0f, 1f)
                        latestOnTap(nx, ny)
                    } else {
                        latestOnTap((tap.x / vw).coerceIn(0f, 1f), (tap.y / vh).coerceIn(0f, 1f))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (hasFrame) {
            ViewfinderBitmapLayer(
                frameFlow = frameFlow,
                showGrid = state.showGrid,
                touchFocusPoint = state.touchFocusPoint,
                touchFocusLocked = state.touchFocusLocked,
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
                    text = "Set camera USB Connection to PC Remote (for USB-C) or connect Wi-Fi on the Connect tab.",
                    color = SonyAlphaPalette.TextMuted,
                    fontSize = 12.sp,
                )
            }
        }

        // REC tally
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
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Top-right floating telemetry in landscape mode
        if (showFloatingStats) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.modeLabel.isNotBlank()) {
                    ModeBadge(state.modeLabel)
                }
                state.batteryPercent?.let { batt ->
                    Text(
                        text = "$batt%",
                        color = SonyAlphaPalette.TextPrimary,
                        fontSize = 10.sp,
                        fontFamily = JetBrainsMonoFamily,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.7f))
                            .border(1.dp, SonyAlphaPalette.HairlineBorder)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
                GridToggleButton(showGrid = state.showGrid, onToggleGrid = onToggleGrid)
            }
        }

        // Bottom-right passive read-only exposure readout (e.g. auto-metered SS in Aperture Priority)
        if (isConnected && readOnlySummary.isNotBlank()) {
            Text(
                text = readOnlySummary,
                color = SonyAlphaPalette.TextMuted,
                fontSize = 10.sp,
                fontFamily = JetBrainsMonoFamily,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.7f))
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Isolated leaf composable collecting 30fps live view bitmaps so parent HUD overlays,
 * mode badges, and exposure readouts never recompose on frame updates.
 */
@Composable
private fun ViewfinderBitmapLayer(
    frameFlow: StateFlow<LiveViewFrameBitmap>,
    showGrid: Boolean,
    touchFocusPoint: Pair<Float, Float>?,
    touchFocusLocked: Boolean?,
) {
    val frameState by frameFlow.collectAsStateWithLifecycle()
    val bitmap = frameState.bitmap ?: return
    val imageBitmap = remember(bitmap, frameState.sequenceNumber) { bitmap.asImageBitmap() }

    Box(modifier = Modifier.fillMaxSize()) {
        Image(
            bitmap = imageBitmap,
            contentDescription = "Camera Live View",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )

        if (showGrid || touchFocusPoint != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val scale = min(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
                val drawnW = bitmap.width * scale
                val drawnH = bitmap.height * scale
                val left = (size.width - drawnW) / 2f
                val top = (size.height - drawnH) / 2f

                if (showGrid) {
                    val lineColor = Color.White.copy(alpha = 0.22f)
                    val thirdW = drawnW / 3f
                    val thirdH = drawnH / 3f
                    drawLine(lineColor, Offset(left + thirdW, top), Offset(left + thirdW, top + drawnH), strokeWidth = 1f)
                    drawLine(lineColor, Offset(left + thirdW * 2f, top), Offset(left + thirdW * 2f, top + drawnH), strokeWidth = 1f)
                    drawLine(lineColor, Offset(left, top + thirdH), Offset(left + drawnW, top + thirdH), strokeWidth = 1f)
                    drawLine(lineColor, Offset(left, top + thirdH * 2f), Offset(left + drawnW, top + thirdH * 2f), strokeWidth = 1f)
                }
                touchFocusPoint?.let { (nx, ny) ->
                    val cx = left + nx * drawnW
                    val cy = top + ny * drawnH
                    val boxSize = 44.dp.toPx()
                    val reticleColor = if (touchFocusLocked == true) {
                        SonyAlphaPalette.ReadyGreen
                    } else {
                        SonyAlphaPalette.AlphaOrange
                    }
                    drawRect(
                        color = reticleColor,
                        topLeft = Offset(cx - boxSize / 2f, cy - boxSize / 2f),
                        size = Size(boxSize, boxSize),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ModeBadge(label: String) {
    Text(
        text = label,
        color = SonyAlphaPalette.AlphaOrange,
        fontSize = 11.sp,
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun GridToggleButton(showGrid: Boolean, onToggleGrid: () -> Unit) {
    Box(
        modifier = Modifier
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .clickable(onClick = onToggleGrid)
            .padding(6.dp),
    ) {
        Icon(
            imageVector = if (showGrid) Icons.Default.GridOn else Icons.Default.GridOff,
            contentDescription = "Toggle Rule of Thirds Grid",
            tint = if (showGrid) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
internal fun StatusNoticeBox(
    text: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark.copy(alpha = 0.92f))
            .border(1.dp, if (isError) SonyAlphaPalette.AlertRed else SonyAlphaPalette.HairlineBorder)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            color = if (isError) SonyAlphaPalette.AlertRed else SonyAlphaPalette.TextMuted,
            fontSize = 12.sp,
        )
    }
}

@Composable
internal fun ConnectActionRow(
    isUsbAttached: Boolean,
    isBusy: Boolean,
    onConnectWifi: () -> Unit,
    onConnectUsb: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AlphaButton(
            text = "Connect Wi-Fi",
            onClick = onConnectWifi,
            enabled = !isBusy,
            primary = true,
            icon = Icons.Default.Wifi,
            modifier = Modifier.weight(1f),
        )
        AlphaButton(
            text = if (isUsbAttached) "Connect USB-C" else "USB-C",
            onClick = onConnectUsb,
            enabled = !isBusy,
            primary = false,
            icon = Icons.Default.Usb,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun AfFocusButton(
    enabled: Boolean,
    onClick: () -> Unit,
    heightDp: Int = 42,
) {
    Box(
        modifier = Modifier
            .height(heightDp.dp)
            .width(42.dp)
            .background(SonyAlphaPalette.PanelElevated)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "AF",
            color = SonyAlphaPalette.AlphaOrange,
            fontSize = 11.sp,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun PrimaryActionButton(
    isVideoMode: Boolean,
    isRecording: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    heightDp: Int = 42,
) {
    val primaryColor = when {
        isVideoMode && isRecording -> SonyAlphaPalette.AlertRed
        isVideoMode -> SonyAlphaPalette.PanelHighest
        else -> SonyAlphaPalette.AlphaOrange
    }
    Row(
        modifier = modifier
            .height(heightDp.dp)
            .background(primaryColor)
            .border(1.dp, if (isVideoMode && !isRecording) SonyAlphaPalette.AlertRed else primaryColor)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = when {
                isVideoMode && isRecording -> Icons.Default.Stop
                isVideoMode -> Icons.Default.FiberManualRecord
                else -> Icons.Default.CameraAlt
            },
            contentDescription = null,
            tint = if (isVideoMode && !isRecording) SonyAlphaPalette.AlertRed else Color.White,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = when {
                isVideoMode && isRecording -> " STOP REC"
                isVideoMode -> " START REC"
                else -> " SHOOT"
            },
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
        )
    }
}

@Composable
internal fun DisconnectIconButton(
    onClick: () -> Unit,
    sizeDp: Int = 42,
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .clickable(onClick = onClick),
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

@Composable
internal fun ModeTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    heightDp: Int = 42,
) {
    Box(
        modifier = modifier
            .height(heightDp.dp)
            .width(56.dp)
            .background(if (selected) SonyAlphaPalette.PanelHighest else SonyAlphaPalette.PanelDark)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
            fontSize = 10.sp,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
