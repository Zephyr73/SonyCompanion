package com.sonycompanion.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot

private enum class LookFilterMode {
    ALL,
    FAVORITES,
}

@Composable
fun CreativeLooksScreen(
    modifier: Modifier = Modifier,
    presets: List<CreativeLookPreset>,
    looksState: CreativeLooksUiState,
    connection: ConnectionUiState,
    onSelectApplyTarget: (LookApplyTarget) -> Unit,
    onConfigureWifi: () -> Unit,
    onWakeWifiViaBle: () -> Unit,
    onDisconnectWifi: () -> Unit,
    onImportFromCamera: () -> Unit,
    onApply: (CreativeLookPreset) -> Unit,
    onRevert: () -> Unit,
    onResetDefaults: () -> Unit,
    onDismissStatus: () -> Unit,
    onEdit: (CreativeLookPreset) -> Unit,
    onDuplicate: (CreativeLookPreset) -> Unit,
    onToggleFavorite: (CreativeLookPreset) -> Unit,
    onDelete: (CreativeLookPreset) -> Unit,
) {
    var filterMode by remember { mutableStateOf(LookFilterMode.ALL) }
    var selectedBaseFilter by remember { mutableStateOf<CreativeLookBase?>(null) }
    var pendingConnectPromptAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val availableBases = remember(presets) { presets.map { it.baseLook }.distinct() }
    val displayedPresets = remember(presets, filterMode, selectedBaseFilter) {
        presets.filter { preset ->
            val matchesFav = filterMode != LookFilterMode.FAVORITES || preset.isFavorite
            val matchesBase = selectedBaseFilter == null || preset.baseLook == selectedBaseFilter
            matchesFav && matchesBase
        }
    }

    val wifiConnected = connection.activeWifiSsid != null
    val needsWifiPrompt = looksState.applyTarget == LookApplyTarget.WIFI && !wifiConnected

    fun runOrPromptConnection(action: () -> Unit) {
        if (needsWifiPrompt) {
            pendingConnectPromptAction = action
        } else {
            action()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Minimal 1-row toolbar: target toggle + quiet camera actions
        Column(modifier = Modifier.fillMaxWidth().background(SonyAlphaPalette.PanelDark)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaSegmentedToggle(
                    options = listOf("WI-FI", "USB"),
                    selectedIndex = if (looksState.applyTarget == LookApplyTarget.WIFI) 0 else 1,
                    onSelect = { idx ->
                        onSelectApplyTarget(if (idx == 0) LookApplyTarget.WIFI else LookApplyTarget.USB)
                    },
                )
                Spacer(modifier = Modifier.weight(1f))
                AlphaTextLink(
                    text = "Import",
                    enabled = !looksState.isBusy,
                    onClick = { runOrPromptConnection(onImportFromCamera) },
                )
                looksState.baselineCameraLook?.let { baseline ->
                    AlphaTextLink(
                        text = "Undo (${baseline.baseLook.code})",
                        enabled = !looksState.isBusy,
                        accent = true,
                        onClick = { runOrPromptConnection(onRevert) },
                    )
                }
                AlphaTextLink(
                    text = "Reset ST",
                    enabled = !looksState.isBusy,
                    onClick = { showResetConfirm = true },
                )
            }
            if (looksState.isBusy || connection.isWakingWifi) {
                AlphaProgressBar()
            }
            if (looksState.statusText.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelElevated)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = looksState.statusText,
                        fontSize = 12.sp,
                        color = SonyAlphaPalette.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    if (!looksState.isBusy) {
                        AlphaTextLink(text = "✕", onClick = onDismissStatus)
                    }
                }
            }
            AlphaDivider()
        }

        // Scrollable style list with 88.dp bottom clearance above the bottom-right '+' button
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            if (looksState.applyTarget == LookApplyTarget.WIFI) {
                item(key = "wifi_line") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SonyAlphaPalette.PanelDark)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(if (wifiConnected) SonyAlphaPalette.ReadyGreen else SonyAlphaPalette.AlphaOrange),
                            )
                            Text(
                                text = when {
                                    connection.isWakingWifi -> connection.wifiStatusText.ifBlank { "Waking Wi-Fi…" }
                                    wifiConnected -> connection.activeWifiSsid ?: "Connected"
                                    else -> "Wi-Fi not connected"
                                },
                                fontSize = 12.sp,
                                color = SonyAlphaPalette.TextMuted,
                            )
                        }
                        if (wifiConnected) {
                            AlphaTextLink(text = "Disconnect", onClick = onDisconnectWifi)
                        } else if (connection.savedCameraAddress != null) {
                            AlphaTextLink(
                                text = "Wake Wi-Fi",
                                accent = true,
                                enabled = !connection.isWakingWifi && !looksState.isBusy,
                                onClick = onWakeWifiViaBle,
                            )
                        } else {
                            AlphaTextLink(text = "Connect", accent = true, onClick = onConfigureWifi)
                        }
                    }
                    AlphaDivider()
                }
            }

            item(key = "filters") {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item {
                        AlphaTabUnderline(
                            label = "All (${presets.size})",
                            selected = filterMode == LookFilterMode.ALL && selectedBaseFilter == null,
                            onClick = {
                                filterMode = LookFilterMode.ALL
                                selectedBaseFilter = null
                            },
                        )
                    }
                    item {
                        AlphaTabUnderline(
                            label = "Favorites",
                            selected = filterMode == LookFilterMode.FAVORITES,
                            onClick = {
                                filterMode = if (filterMode == LookFilterMode.FAVORITES) LookFilterMode.ALL else LookFilterMode.FAVORITES
                            },
                        )
                    }
                    items(availableBases) { base ->
                        AlphaTabUnderline(
                            label = base.code,
                            selected = selectedBaseFilter == base,
                            onClick = { selectedBaseFilter = if (selectedBaseFilter == base) null else base },
                        )
                    }
                }
                AlphaDivider()
            }

            items(displayedPresets, key = { it.id }) { preset ->
                LookPresetRow(
                    preset = preset,
                    isApplied = looksState.lastAppliedPresetId == preset.id,
                    isBusy = looksState.isBusy,
                    onClick = { onEdit(preset) },
                    onApply = { runOrPromptConnection { onApply(preset) } },
                    onToggleFavorite = { onToggleFavorite(preset) },
                    onDuplicate = { onDuplicate(preset) },
                    onDelete = { onDelete(preset) },
                )
                AlphaDivider()
            }
        }
    }

    pendingConnectPromptAction?.let { deferredAction ->
        AlphaModal(
            title = "Connect Camera First",
            onDismiss = { pendingConnectPromptAction = null },
            footer = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AlphaTextLink(text = "Cancel", onClick = { pendingConnectPromptAction = null })
                }
            },
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Camera Wi-Fi is not connected yet. Wake the camera hotspot over Bluetooth, configure Wi-Fi Direct / Router, or try shared LAN.",
                    fontSize = 13.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
                if (connection.savedCameraAddress != null) {
                    AlphaButton(
                        text = "Wake Wi-Fi via Bluetooth",
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            pendingConnectPromptAction = null
                            onWakeWifiViaBle()
                        },
                    )
                }
                AlphaButton(
                    text = "Try Auto-Connect / Shared LAN",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        pendingConnectPromptAction = null
                        deferredAction()
                    },
                )
                AlphaButton(
                    text = "Open Wi-Fi Settings",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        pendingConnectPromptAction = null
                        onConfigureWifi()
                    },
                )
            }
        }
    }

    if (showResetConfirm) {
        AlphaModal(
            title = "Reset Camera to ST",
            onDismiss = { showResetConfirm = false },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaTextLink(text = "Cancel", onClick = { showResetConfirm = false })
                    Spacer(modifier = Modifier.width(8.dp))
                    AlphaButton(
                        text = "Reset to ST (0)",
                        primary = true,
                        onClick = {
                            showResetConfirm = false
                            runOrPromptConnection(onResetDefaults)
                        },
                    )
                }
            },
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Resets the A6700's active Creative Look to Standard (ST) with all tonal sliders at 0.",
                    fontSize = 13.sp,
                    color = SonyAlphaPalette.TextPrimary,
                )
                Text(
                    text = "Use Undo instead if you only want to return to the settings active before your last Apply.",
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }
    }
}

@Composable
private fun LookPresetRow(
    preset: CreativeLookPreset,
    isApplied: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val activeAdjustments = remember(preset) {
        buildList {
            if (preset.contrast != 0) add("C${signed(preset.contrast)}")
            if (preset.highlights != 0) add("H${signed(preset.highlights)}")
            if (preset.shadows != 0) add("S${signed(preset.shadows)}")
            if (preset.fade != 0) add("Fade+${preset.fade}")
            if (preset.saturation != 0) add("Sat${signed(preset.saturation)}")
            if (preset.sharpness != 0 && preset.sharpness != 3) add("Shp${preset.sharpness}")
            if (preset.clarity != 0) add("Clr+${preset.clarity}")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isApplied) SonyAlphaPalette.PanelDark else SonyAlphaPalette.ObsidianBg)
            .clickable(onClick = onClick),
    ) {
        // Left active line
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(if (preset.notes.isNotBlank()) 136.dp else 118.dp)
                .background(if (isApplied) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.ObsidianBg),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = preset.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SonyAlphaPalette.TextPrimary,
                    )
                    val meta = buildList {
                        add("${preset.baseLook.code} • ${preset.baseLook.label}")
                        if (preset.targetSlot != CreativeLookSlot.ACTIVE) add(preset.targetSlot.label)
                        if (preset.includeWhiteBalance) add("${preset.whiteBalanceKelvin}K")
                    }.joinToString("  ·  ")
                    Text(
                        text = meta,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (isApplied) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                    )
                }
                Icon(
                    imageVector = if (preset.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (preset.isFavorite) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable(onClick = onToggleFavorite),
                )
            }

            LookPaletteComparisonStrip(preset = preset, compact = true)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (activeAdjustments.isNotEmpty()) {
                        Text(
                            text = activeAdjustments.joinToString(" "),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SonyAlphaPalette.TextMuted,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    AlphaTextLink(text = "Copy", onClick = onDuplicate)
                    AlphaTextLink(text = "Delete", onClick = onDelete)
                }
                AlphaButton(
                    text = if (isApplied) "Applied" else "Apply",
                    primary = !isApplied,
                    enabled = !isBusy,
                    onClick = onApply,
                )
            }
        }
    }
}

private fun signed(value: Int): String = if (value > 0) "+$value" else value.toString()

/**
 * Split-pane Sony Alpha preset editor:
 * - Stationary top header displays Standard vs Live Look dual palette comparison.
 * - Scrollable lower pane adjusts sliders cleanly without leaving the preview out of sight.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreativeLookEditorDialog(
    initial: CreativeLookPreset,
    onDismiss: () -> Unit,
    onSave: (CreativeLookPreset) -> Unit,
    onSaveAndApply: (CreativeLookPreset) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var baseLook by remember { mutableStateOf(initial.baseLook) }
    var slot by remember { mutableStateOf(initial.targetSlot) }
    var contrast by remember { mutableStateOf(initial.contrast) }
    var highlights by remember { mutableStateOf(initial.highlights) }
    var shadows by remember { mutableStateOf(initial.shadows) }
    var fade by remember { mutableStateOf(initial.fade) }
    var saturation by remember { mutableStateOf(initial.saturation) }
    var sharpness by remember { mutableStateOf(initial.sharpness) }
    var sharpnessRange by remember { mutableStateOf(initial.sharpnessRange) }
    var clarity by remember { mutableStateOf(initial.clarity) }
    var includeWb by remember { mutableStateOf(initial.includeWhiteBalance) }
    var wbKelvin by remember { mutableStateOf(initial.whiteBalanceKelvin) }
    var wbAb by remember { mutableStateOf(initial.wbShiftAmberBlue) }
    var wbGm by remember { mutableStateOf(initial.wbShiftGreenMagenta) }
    var notes by remember { mutableStateOf(initial.notes) }

    val livePreset = initial.copy(
        name = name.ifBlank { "Untitled Look" },
        baseLook = baseLook,
        targetSlot = slot,
        contrast = contrast,
        highlights = highlights,
        shadows = shadows,
        fade = fade,
        saturation = saturation,
        sharpness = sharpness,
        sharpnessRange = sharpnessRange,
        clarity = clarity,
        includeWhiteBalance = includeWb,
        whiteBalanceKelvin = wbKelvin,
        wbShiftAmberBlue = wbAb,
        wbShiftGreenMagenta = wbGm,
        notes = notes,
    ).clamped()

    AlphaModal(
        title = "Creative Look Studio",
        onDismiss = onDismiss,
        modifier = Modifier.fillMaxHeight(0.88f),
        headerExtra = {
            LookPaletteComparisonStrip(preset = livePreset, compact = false)
        },
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Save", onClick = { onSave(livePreset) })
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Save & Apply", primary = true, onClick = { onSaveAndApply(livePreset) })
            }
        },
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaInputField(
                label = "PRESET NAME",
                value = name,
                onValueChange = { name = it },
            )

            AlphaSectionLabel("Base Look")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CreativeLookBase.entries.forEach { look ->
                    AlphaTabUnderline(
                        label = "${look.code} ${look.label}",
                        selected = baseLook == look,
                        onClick = { baseLook = look },
                    )
                }
            }

            AlphaSectionLabel("Target Slot")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CreativeLookSlot.entries.forEach { s ->
                    AlphaTabUnderline(
                        label = s.label,
                        selected = slot == s,
                        onClick = { slot = s },
                    )
                }
            }

            AlphaSlider("Contrast", contrast, -9..9) { contrast = it }
            AlphaSlider("Highlights", highlights, -9..9) { highlights = it }
            AlphaSlider("Shadows", shadows, -9..9) { shadows = it }
            AlphaSlider("Fade", fade, 0..9) { fade = it }
            AlphaSlider("Saturation", saturation, -9..9) { saturation = it }
            AlphaSlider("Sharpness", sharpness, 0..9) { sharpness = it }
            AlphaSlider("Sharpness Range", sharpnessRange, 1..5) { sharpnessRange = it }
            AlphaSlider("Clarity", clarity, 0..9) { clarity = it }

            AlphaDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("White Balance Shift (Kelvin)", fontSize = 13.sp, color = SonyAlphaPalette.TextPrimary)
                SonyToggleSwitch(checked = includeWb, onCheckedChange = { includeWb = it })
            }
            if (includeWb) {
                AlphaSlider(
                    label = "Color Temp",
                    value = wbKelvin,
                    range = 2500..9900,
                    stepSize = 100,
                    valueFormatter = { "${it}K" },
                    onValueChange = { wbKelvin = it },
                )
                AlphaSlider("WB Amber–Blue", wbAb, -7..7) { wbAb = it }
                AlphaSlider("WB Green–Magenta", wbGm, -7..7) { wbGm = it }
            }

            AlphaInputField(
                label = "NOTES",
                value = notes,
                onValueChange = { notes = it },
                singleLine = false,
            )
        }
    }
}
