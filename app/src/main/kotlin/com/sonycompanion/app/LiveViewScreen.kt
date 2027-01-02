package com.sonycompanion.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.sonycompanion.app.liveview.LandscapeLiveViewLayout
import com.sonycompanion.app.liveview.PortraitLiveViewLayout
import com.sonycompanion.core.ptp.SonyRemoteStatus
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow

@Composable
fun LiveViewScreen(
    state: LiveViewUiState,
    frameFlow: StateFlow<LiveViewFrameBitmap>,
    isUsbAttached: Boolean,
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
    modifier: Modifier = Modifier,
    onOpenSetupGuide: () -> Unit = {},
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
    val editableItems = remember(hudItems) { hudItems.filter { it.isEditable }.toImmutableList() }
    val readOnlySummary = remember(hudItems) {
        hudItems
            .filter { !it.isEditable }
            .joinToString(" · ") { item ->
                if (item.displayValue.startsWith(item.label, ignoreCase = true)) {
                    item.displayValue
                } else {
                    "${item.label} ${item.displayValue}"
                }
            }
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
                frameFlow = frameFlow,
                isConnected = isConnected,
                isUsbAttached = isUsbAttached,
                editableItems = editableItems,
                readOnlySummary = readOnlySummary,
                activePickerItem = activePickerItem,
                onConnectWifi = onConnectWifi,
                onConnectUsb = onConnectUsb,
                onDisconnect = onDisconnect,
                onToggleGrid = onToggleGrid,
                onSelectPropPicker = onSelectPropPicker,
                onSetPropValue = onSetPropValue,
                onSetPhotoVideoMode = onSetPhotoVideoMode,
                onTriggerShutter = onTriggerShutter,
                onToggleMovieRec = onToggleMovieRec,
                onTapToFocus = onTapToFocus,
                onHalfPressFocus = onHalfPressFocus,
                onOpenSetupGuide = onOpenSetupGuide,
            )
        } else {
            PortraitLiveViewLayout(
                state = state,
                frameFlow = frameFlow,
                isConnected = isConnected,
                isUsbAttached = isUsbAttached,
                editableItems = editableItems,
                readOnlySummary = readOnlySummary,
                activePickerItem = activePickerItem,
                onConnectWifi = onConnectWifi,
                onConnectUsb = onConnectUsb,
                onDisconnect = onDisconnect,
                onToggleGrid = onToggleGrid,
                onSelectPropPicker = onSelectPropPicker,
                onSetPropValue = onSetPropValue,
                onSetPhotoVideoMode = onSetPhotoVideoMode,
                onTriggerShutter = onTriggerShutter,
                onToggleMovieRec = onToggleMovieRec,
                onTapToFocus = onTapToFocus,
                onHalfPressFocus = onHalfPressFocus,
                onOpenSetupGuide = onOpenSetupGuide,
            )
        }
    }
}
