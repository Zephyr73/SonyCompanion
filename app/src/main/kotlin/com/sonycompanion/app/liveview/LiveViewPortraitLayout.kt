package com.sonycompanion.app.liveview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.LiveViewFrameBitmap
import com.sonycompanion.app.LiveViewUiState
import com.sonycompanion.app.RemotePropHudItem
import com.sonycompanion.app.SonyAlphaPalette
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun PortraitLiveViewLayout(
    state: LiveViewUiState,
    frameFlow: StateFlow<LiveViewFrameBitmap>,
    isConnected: Boolean,
    isUsbAttached: Boolean,
    editableItems: ImmutableList<RemotePropHudItem>,
    readOnlySummary: String,
    activePickerItem: RemotePropHudItem?,
    onConnectWifi: () -> Unit,
    onConnectUsb: () -> Unit,
    onDisconnect: () -> Unit,
    onToggleGrid: () -> Unit,
    onSelectPropPicker: (Int?) -> Unit,
    onSetPropValue: (propCode: Int, dataType: Int, value: Long) -> Unit,
    onSetPhotoVideoMode: (toVideo: Boolean) -> Unit,
    onTriggerShutter: () -> Unit,
    onToggleMovieRec: () -> Unit,
    onTapToFocus: (normalizedX: Float, normalizedY: Float) -> Unit,
    onHalfPressFocus: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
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
                    ModeBadge(state.modeLabel)
                }
                state.batteryPercent?.let { batt ->
                    Text(
                        text = "$batt%",
                        color = SonyAlphaPalette.TextMuted,
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GridToggleButton(showGrid = state.showGrid, onToggleGrid = onToggleGrid)
            }
        }

        // Interactive Viewfinder Canvas with overlaid transient status/error so AF never jumps layout
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            ViewfinderCanvas(
                state = state,
                frameFlow = frameFlow,
                isConnected = isConnected,
                readOnlySummary = readOnlySummary,
                showFloatingStats = false,
                onToggleGrid = onToggleGrid,
                onTapToFocus = onTapToFocus,
                modifier = Modifier.fillMaxSize(),
            )
            if (state.errorText != null) {
                StatusNoticeBox(
                    text = state.errorText,
                    isError = true,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp),
                )
            }
        }

        // Editable Exposure & AF HUD strip (only parameters writable in the current camera mode)
        if (isConnected && editableItems.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                editableItems.forEach { item ->
                    val selected = state.activePickerPropCode == item.propCode
                    Column(
                        modifier = Modifier
                            .background(if (selected) SonyAlphaPalette.PanelHighest else SonyAlphaPalette.PanelDark)
                            .border(
                                1.dp,
                                if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                            )
                            .clickable { onSelectPropPicker(item.propCode) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = item.label,
                            color = SonyAlphaPalette.TextMuted,
                            fontSize = 9.sp,
                            fontFamily = JetBrainsMonoFamily,
                        )
                        Text(
                            text = item.displayValue,
                            color = SonyAlphaPalette.TextPrimary,
                            fontSize = 12.sp,
                            fontFamily = JetBrainsMonoFamily,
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
                items(
                    items = activePickerItem.options,
                    key = { it.rawValue },
                    contentType = { "prop_option" },
                ) { opt ->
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
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        if (!isConnected) {
            StatusNoticeBox(text = state.statusText, isError = false)
            ConnectActionRow(
                isUsbAttached = isUsbAttached,
                isBusy = state.isBusy,
                onConnectWifi = onConnectWifi,
                onConnectUsb = onConnectUsb,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.canSwitchMode) {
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
                }

                AfFocusButton(
                    enabled = !state.isActionBusy,
                    onClick = onHalfPressFocus,
                )

                PrimaryActionButton(
                    isVideoMode = state.isVideoMode,
                    isRecording = state.isRecording,
                    enabled = !state.isActionBusy,
                    onClick = { if (state.isVideoMode) onToggleMovieRec() else onTriggerShutter() },
                    modifier = Modifier.weight(1f),
                )

                DisconnectIconButton(onClick = onDisconnect)
            }
        }
    }
}
