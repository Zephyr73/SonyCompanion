package com.sonycompanion.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.sonycompanion.app.liveview.LandscapeLiveViewLayout
import com.sonycompanion.app.liveview.PortraitLiveViewLayout
import com.sonycompanion.core.ptp.SonyRemoteStatus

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
    onHalfPressFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isConnected = state.status == SonyRemoteStatus.CONNECTED || state.status == SonyRemoteStatus.STREAMING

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
    val rawEditableItems = remember(hudItems) { hudItems.filter { it.isEditable } }
    var stableEditableItems by remember { mutableStateOf<List<RemotePropHudItem>>(emptyList()) }
    var stableReadOnlySummary by remember { mutableStateOf("") }
    if (!isConnected) {
        stableEditableItems = emptyList()
        stableReadOnlySummary = ""
    } else if (rawEditableItems.isNotEmpty()) {
        stableEditableItems = rawEditableItems
        stableReadOnlySummary = hudItems
            .filter { !it.isEditable }
            .joinToString(" · ") { "${it.label} ${it.displayValue}" }
    }
    val editableItems = if (rawEditableItems.isNotEmpty()) rawEditableItems else stableEditableItems
    val readOnlySummary = if (rawEditableItems.isNotEmpty()) {
        stableReadOnlySummary
    } else if (stableEditableItems.isNotEmpty()) {
        stableReadOnlySummary
    } else {
        hudItems
            .filter { !it.isEditable }
            .joinToString(" · ") { "${it.label} ${it.displayValue}" }
    }
    val activePickerItem = remember(editableItems, state.activePickerPropCode) {
        editableItems.firstOrNull { it.propCode == state.activePickerPropCode }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(SonyAlphaPalette.ObsidianBg),
    ) {
        val isLandscape = maxWidth > maxHeight
        if (isLandscape) {
            LandscapeLiveViewLayout(
                state = state,
                isConnected = isConnected,
                isUsbAttached = isUsbAttached,
                editableItems = editableItems,
                readOnlySummary = readOnlySummary,
                activePickerItem = activePickerItem,
                onConnectWifi = onConnectWifi,
                onConnectUsb = onConnectUsb,
                onToggleStream = onToggleStream,
                onDisconnect = onDisconnect,
                onToggleGrid = onToggleGrid,
                onSelectPropPicker = onSelectPropPicker,
                onSetPropValue = onSetPropValue,
                onSetPhotoVideoMode = onSetPhotoVideoMode,
                onTriggerShutter = onTriggerShutter,
                onToggleMovieRec = onToggleMovieRec,
                onTapToFocus = onTapToFocus,
                onHalfPressFocus = onHalfPressFocus,
            )
        } else {
            PortraitLiveViewLayout(
                state = state,
                isConnected = isConnected,
                isUsbAttached = isUsbAttached,
                editableItems = editableItems,
                readOnlySummary = readOnlySummary,
                activePickerItem = activePickerItem,
                onConnectWifi = onConnectWifi,
                onConnectUsb = onConnectUsb,
                onToggleStream = onToggleStream,
                onDisconnect = onDisconnect,
                onToggleGrid = onToggleGrid,
                onSelectPropPicker = onSelectPropPicker,
                onSetPropValue = onSetPropValue,
                onSetPhotoVideoMode = onSetPhotoVideoMode,
                onTriggerShutter = onTriggerShutter,
                onToggleMovieRec = onToggleMovieRec,
                onTapToFocus = onTapToFocus,
                onHalfPressFocus = onHalfPressFocus,
            )
        }
    }
}
