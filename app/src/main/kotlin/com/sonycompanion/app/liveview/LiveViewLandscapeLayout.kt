package com.sonycompanion.app.liveview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.LiveViewFrameBitmap
import com.sonycompanion.app.LiveViewUiState
import com.sonycompanion.app.RemotePropHudItem
import com.sonycompanion.app.SonyAlphaPalette
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun LandscapeLiveViewLayout(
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
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Left stage: edge-to-edge full-height viewfinder + optional floating error banner
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            ViewfinderCanvas(
                state = state,
                frameFlow = frameFlow,
                isConnected = isConnected,
                readOnlySummary = readOnlySummary,
                showFloatingStats = true,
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
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        // Side-docked vertical picker drawer in landscape (never crushes viewfinder height)
        if (isConnected && activePickerItem != null) {
            val listState = rememberLazyListState()
            val selectedIndex = activePickerItem.options.indexOfFirst { it.rawValue == activePickerItem.currentValue }
            LaunchedEffect(activePickerItem.propCode) {
                if (selectedIndex > 0) {
                    listState.scrollToItem((selectedIndex - 2).coerceAtLeast(0))
                }
            }
            Column(
                modifier = Modifier
                    .width(104.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.PanelDark)
                    .border(1.dp, SonyAlphaPalette.HairlineBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelHighest)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activePickerItem.label,
                        color = SonyAlphaPalette.AlphaOrange,
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Picker",
                        tint = SonyAlphaPalette.TextMuted,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { onSelectPropPicker(null) },
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(
                        items = activePickerItem.options,
                        key = { it.rawValue },
                        contentType = { "prop_option" },
                    ) { opt ->
                        val isCur = opt.rawValue == activePickerItem.currentValue
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isCur) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.PanelElevated)
                                .border(
                                    1.dp,
                                    if (isCur) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                                )
                                .clickable(enabled = !state.isActionBusy) {
                                    onSetPropValue(activePickerItem.propCode, activePickerItem.dataType, opt.rawValue)
                                }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = opt.label,
                                color = if (isCur) Color.White else SonyAlphaPalette.TextPrimary,
                                fontSize = 11.sp,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Right thumb control rail
        Column(
            modifier = Modifier
                .width(196.dp)
                .fillMaxHeight()
                .background(SonyAlphaPalette.PanelDark)
                .border(1.dp, SonyAlphaPalette.HairlineBorder)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!isConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "LIVE VIEW",
                        color = SonyAlphaPalette.AlphaOrange,
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                    )
                    AlphaIconButton(
                        icon = Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = "App Guide",
                        onClick = onOpenSetupGuide,
                        tint = SonyAlphaPalette.TextMuted,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = if (state.errorText != null) {
                            "Tap Wi-Fi or USB-C below to reconnect."
                        } else {
                            state.statusText
                        },
                        color = SonyAlphaPalette.TextMuted,
                        fontSize = 11.sp,
                    )
                }
                AlphaButton(
                    text = "Wi-Fi",
                    onClick = onConnectWifi,
                    enabled = !state.isBusy,
                    primary = true,
                    icon = Icons.Default.Wifi,
                    modifier = Modifier.fillMaxWidth(),
                )
                AlphaButton(
                    text = if (isUsbAttached) "USB-C" else "USB",
                    onClick = onConnectUsb,
                    enabled = !state.isBusy,
                    primary = false,
                    icon = Icons.Default.Usb,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                // Rail header: camera model + disconnect action
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.cameraModel.ifBlank { "Sony α" },
                        color = SonyAlphaPalette.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AlphaIconButton(
                            icon = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = "App Guide",
                            onClick = onOpenSetupGuide,
                            tint = SonyAlphaPalette.TextMuted,
                            modifier = Modifier.size(30.dp),
                        )
                        DisconnectIconButton(
                            onClick = onDisconnect,
                            sizeDp = 30,
                        )
                    }
                }

                // Mode switcher (only when camera permits software Still/Movie switching)
                if (state.canSwitchMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, SonyAlphaPalette.HairlineBorder),
                    ) {
                        ModeTogglePill(
                            label = "PHOTO",
                            selected = !state.isVideoMode,
                            onClick = { onSetPhotoVideoMode(false) },
                            modifier = Modifier.weight(1f),
                            heightDp = 30,
                        )
                        ModeTogglePill(
                            label = "VIDEO",
                            selected = state.isVideoMode,
                            onClick = { onSetPhotoVideoMode(true) },
                            modifier = Modifier.weight(1f),
                            heightDp = 30,
                        )
                    }
                }

                // Scrollable editable exposure/focus tiles
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    editableItems.forEach { item ->
                        val selected = state.activePickerPropCode == item.propCode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (selected) SonyAlphaPalette.PanelHighest else SonyAlphaPalette.PanelElevated)
                                .border(
                                    1.dp,
                                    if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                                )
                                .clickable { onSelectPropPicker(item.propCode) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.label,
                                color = SonyAlphaPalette.TextMuted,
                                fontSize = 10.sp,
                                fontFamily = JetBrainsMonoFamily,
                                maxLines = 1,
                            )
                            Text(
                                text = item.displayValue,
                                color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                                fontSize = 11.sp,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Bottom ergonomic AF + Shutter / Rec buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AfFocusButton(
                        enabled = !state.isActionBusy,
                        onClick = onHalfPressFocus,
                        heightDp = 46,
                        isHalfPressActive = state.isHalfPressActive,
                        isFocusLocked = state.halfPressFocusLocked,
                    )
                    PrimaryActionButton(
                        isVideoMode = state.isVideoMode,
                        isRecording = state.isRecording,
                        enabled = !state.isActionBusy,
                        onClick = { if (state.isVideoMode) onToggleMovieRec() else onTriggerShutter() },
                        modifier = Modifier.weight(1f),
                        heightDp = 46,
                    )
                }
            }
        }
    }
}
