package com.sonycompanion.app.liveview

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.LiveViewFrameBitmap
import com.sonycompanion.app.LiveViewUiState
import com.sonycompanion.app.R
import com.sonycompanion.app.RemotePropHudItem
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyTelemetryStyle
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
    onOpenSetupGuide: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SonyAlphaPalette.ObsidianBg),
    ) {
        // Unified compact EVF header (replaces redundant app TopHeaderBar on portrait Live View)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.ObsidianBg)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isConnected) {
                        Text(
                            text = state.cameraModel.ifBlank { "Sony α" },
                            color = SonyAlphaPalette.TextPrimary,
                            fontFamily = InterFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        )
                        if (state.modeLabel.isNotBlank()) {
                            ModeBadge(state.modeLabel)
                        }
                        state.batteryPercent?.let { batt ->
                            Text(
                                text = "$batt%",
                                style = SonyTelemetryStyle,
                                color = SonyAlphaPalette.TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                    } else {
                        Image(
                            painter = painterResource(id = R.drawable.ic_sony_alpha),
                            contentDescription = "Sony Alpha",
                            modifier = Modifier.size(width = 21.dp, height = 15.dp),
                        )
                        Text(
                            text = "LIVE VIEW",
                            fontFamily = InterFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.0.sp,
                            color = SonyAlphaPalette.TextPrimary,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isConnected) {
                        GridToggleButton(showGrid = state.showGrid, onToggleGrid = onToggleGrid)
                        DisconnectIconButton(onClick = onDisconnect, sizeDp = 34)
                    }
                    AlphaIconButton(
                        icon = Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = "App Guide",
                        onClick = onOpenSetupGuide,
                        tint = SonyAlphaPalette.TextMuted,
                    )
                }
            }
            AlphaDivider()
        }

        // Edge-to-edge OLED Viewfinder Canvas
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
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        if (!isConnected) {
            AlphaDivider()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelDark)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                ConnectActionRow(
                    isUsbAttached = isUsbAttached,
                    isBusy = state.isBusy,
                    onConnectWifi = onConnectWifi,
                    onConnectUsb = onConnectUsb,
                )
            }
        } else {
            // Unified hairline-divided EVF telemetry strip
            if (editableItems.isNotEmpty()) {
                AlphaDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelDark)
                        .horizontalScroll(rememberScrollState())
                        .height(IntrinsicSize.Min),
                ) {
                    editableItems.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(SonyAlphaPalette.SubtleDivider),
                            )
                        }
                        val selected = state.activePickerPropCode == item.propCode
                        Column(
                            modifier = Modifier
                                .width(IntrinsicSize.Max)
                                .clickable { onSelectPropPicker(item.propCode) }
                                .background(if (selected) SonyAlphaPalette.PanelElevated else SonyAlphaPalette.PanelDark),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.label,
                                    fontFamily = InterFontFamily,
                                    color = SonyAlphaPalette.TextMuted,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                    letterSpacing = 0.7.sp,
                                    maxLines = 1,
                                )
                                Text(
                                    text = item.displayValue,
                                    style = SonyTelemetryStyle,
                                    color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(if (selected) SonyAlphaPalette.AlphaOrange else Color.Transparent),
                            )
                        }
                    }
                }
            }

            // Expanded option picker for selected HUD property
            if (activePickerItem != null) {
                val listState = rememberLazyListState()
                val selectedIndex = activePickerItem.options.indexOfFirst { it.rawValue == activePickerItem.currentValue }
                LaunchedEffect(activePickerItem.propCode) {
                    if (selectedIndex > 0) {
                        listState.scrollToItem((selectedIndex - 2).coerceAtLeast(0))
                    }
                }
                AlphaDivider()
                LazyRow(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelDark)
                        .padding(vertical = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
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
                                .clickable(enabled = !state.isActionBusy) {
                                    onSetPropValue(activePickerItem.propCode, activePickerItem.dataType, opt.rawValue)
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = opt.label,
                                style = SonyTelemetryStyle,
                                color = if (isCur) Color.White else SonyAlphaPalette.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (isCur) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            AlphaDivider()
            // Tactile sharp 0.dp shutter deck (Disconnect moved safely to top EVF header)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.ObsidianBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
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

                PrimaryActionButton(
                    isVideoMode = state.isVideoMode,
                    isRecording = state.isRecording,
                    enabled = !state.isActionBusy,
                    onClick = { if (state.isVideoMode) onToggleMovieRec() else onTriggerShutter() },
                    modifier = Modifier.weight(1f),
                )

                AfFocusButton(
                    enabled = !state.isActionBusy,
                    onClick = onHalfPressFocus,
                    isHalfPressActive = state.isHalfPressActive,
                    isFocusLocked = state.halfPressFocusLocked,
                )
            }
        }
    }
}
