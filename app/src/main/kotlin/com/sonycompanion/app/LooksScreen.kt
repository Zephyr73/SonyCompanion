package com.sonycompanion.app

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlin.math.roundToInt

private enum class LookFilterMode {
    ALL,
    FAVORITES,
}

private enum class LookConnectionWarning {
    WIFI_NOT_CONNECTED,
    USB_NOT_CONNECTED,
}

@Composable
fun CreativeLooksScreen(
    modifier: Modifier = Modifier,
    presets: List<CreativeLookPreset>,
    looksState: CreativeLooksUiState,
    connection: ConnectionUiState,
    onSelectApplyTarget: (LookApplyTarget) -> Unit,
    onNavigateToCamera: () -> Unit,
    onRefreshUsb: () -> Unit,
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
    var connectionWarning by remember { mutableStateOf<LookConnectionWarning?>(null) }
    var pendingDeletePreset by remember { mutableStateOf<CreativeLookPreset?>(null) }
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

    fun runWithConnectionCheck(action: () -> Unit) {
        when (looksState.applyTarget) {
            LookApplyTarget.WIFI -> {
                if (!wifiConnected) {
                    connectionWarning = LookConnectionWarning.WIFI_NOT_CONNECTED
                } else {
                    action()
                }
            }
            LookApplyTarget.USB -> {
                onRefreshUsb()
                action()
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Minimal 1-row toolbar: target toggle + compact icon camera actions
        Column(modifier = Modifier.fillMaxWidth().background(SonyAlphaPalette.PanelDark)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaSegmentedToggle(
                    options = listOf("WI-FI", "USB"),
                    selectedIndex = if (looksState.applyTarget == LookApplyTarget.WIFI) 0 else 1,
                    onSelect = { idx ->
                        val target = if (idx == 0) LookApplyTarget.WIFI else LookApplyTarget.USB
                        if (target == LookApplyTarget.USB) onRefreshUsb()
                        onSelectApplyTarget(target)
                    },
                )
                Spacer(modifier = Modifier.weight(1f))
                AlphaTextLink(
                    text = "Import",
                    enabled = !looksState.isBusy,
                    onClick = { runWithConnectionCheck(onImportFromCamera) },
                )
                looksState.baselineCameraLook?.let { baseline ->
                    AlphaTextLink(
                        text = "Undo (${baseline.baseLook.code})",
                        enabled = !looksState.isBusy,
                        accent = true,
                        onClick = { runWithConnectionCheck(onRevert) },
                    )
                }
                AlphaTextLink(
                    text = "Reset",
                    enabled = !looksState.isBusy,
                    onClick = { runWithConnectionCheck { showResetConfirm = true } },
                )
            }
            AnimatedVisibility(visible = looksState.isBusy || connection.isWakingWifi) {
                AlphaProgressBar()
            }
            AnimatedVisibility(
                visible = looksState.statusText.isNotBlank(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelElevated)
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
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
                        AlphaIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Dismiss status",
                            onClick = onDismissStatus,
                            tint = SonyAlphaPalette.TextMuted,
                        )
                    }
                }
            }
            AlphaDivider()
        }

        // Scrollable style list (1 column in portrait, 2 columns in landscape) with clearance above '+' FAB
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (isLandscape) 2 else 1),
            modifier = Modifier
                .weight(1f)
                .background(if (isLandscape) SonyAlphaPalette.SubtleDivider else SonyAlphaPalette.ObsidianBg),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                Column(modifier = Modifier.background(SonyAlphaPalette.ObsidianBg)) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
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
                    if (!isLandscape) {
                        AlphaDivider()
                    }
                }
            }

            if (displayedPresets.isEmpty()) {
                item(key = "empty_filter", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SonyAlphaPalette.ObsidianBg)
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (presets.isEmpty()) {
                                "No Creative Look presets saved yet."
                            } else {
                                "No presets match the selected filter."
                            },
                            fontSize = 13.sp,
                            color = SonyAlphaPalette.TextMuted,
                        )
                        if (presets.isNotEmpty()) {
                            AlphaTextLink(
                                text = "Show All (${presets.size})",
                                accent = true,
                                onClick = {
                                    filterMode = LookFilterMode.ALL
                                    selectedBaseFilter = null
                                },
                            )
                        }
                    }
                }
            } else {
                items(displayedPresets, key = { it.id }) { preset ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LookPresetRow(
                            preset = preset,
                            isApplied = looksState.lastAppliedPresetId == preset.id,
                            isBusy = looksState.isBusy,
                            onClick = { onEdit(preset) },
                            onApply = { runWithConnectionCheck { onApply(preset) } },
                            onToggleFavorite = { onToggleFavorite(preset) },
                            onDuplicate = { onDuplicate(preset) },
                            onDelete = { pendingDeletePreset = preset },
                        )
                        if (!isLandscape) {
                            AlphaDivider()
                        }
                    }
                }
            }
        }
    }

    connectionWarning?.let { warning ->
        AlphaModal(
            title = when (warning) {
                LookConnectionWarning.WIFI_NOT_CONNECTED -> "Wi-Fi Not Connected"
                LookConnectionWarning.USB_NOT_CONNECTED -> "USB Camera Not Connected"
            },
            onDismiss = { connectionWarning = null },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (warning) {
                        LookConnectionWarning.WIFI_NOT_CONNECTED -> {
                            AlphaTextLink(text = "Cancel", onClick = { connectionWarning = null })
                            Spacer(modifier = Modifier.width(8.dp))
                            AlphaButton(
                                text = "Go to Camera",
                                primary = true,
                                onClick = {
                                    connectionWarning = null
                                    onNavigateToCamera()
                                },
                            )
                        }
                        LookConnectionWarning.USB_NOT_CONNECTED -> {
                            AlphaButton(
                                text = "Got It",
                                primary = true,
                                onClick = { connectionWarning = null },
                            )
                        }
                    }
                }
            },
        ) {
            Text(
                text = when (warning) {
                    LookConnectionWarning.WIFI_NOT_CONNECTED ->
                        "Connect to your camera over Wi-Fi on the Camera tab first before applying or importing Creative Looks."
                    LookConnectionWarning.USB_NOT_CONNECTED ->
                        "No Sony camera detected over USB-C. Connect your camera with a USB-C data cable and set USB Connection Mode to PC Remote."
                },
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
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
                            runWithConnectionCheck(onResetDefaults)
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
                    text = "Resets your camera's active Creative Look to Standard (ST) with tonal sliders at 0 and White Balance at AWB (A0 / G0).",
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

    pendingDeletePreset?.let { target ->
        AlphaModal(
            title = "Delete Preset?",
            onDismiss = { pendingDeletePreset = null },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaTextLink(text = "Cancel", onClick = { pendingDeletePreset = null })
                    Spacer(modifier = Modifier.width(8.dp))
                    AlphaButton(
                        text = "Delete",
                        primary = true,
                        onClick = {
                            pendingDeletePreset = null
                            onDelete(target)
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
                    text = "Delete \"${target.name}\" (${target.baseLook.code} • ${target.baseLook.label})?",
                    fontSize = 13.sp,
                    color = SonyAlphaPalette.TextPrimary,
                )
                Text(
                    text = "This removes the preset from your saved library on this device.",
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
            if (preset.contrast != 0) add("Contrast" to signed(preset.contrast))
            if (preset.highlights != 0) add("Highlights" to signed(preset.highlights))
            if (preset.shadows != 0) add("Shadows" to signed(preset.shadows))
            if (preset.fade != 0) add("Fade" to "+${preset.fade}")
            if (preset.saturation != 0) add("Sat" to signed(preset.saturation))
            if (preset.sharpness != 0 && preset.sharpness != 3) add("Sharp" to preset.sharpness.toString())
            if (preset.clarity != 0) add("Clarity" to "+${preset.clarity}")
        }
    }

    val wbSpec = remember(preset) {
        val ab = preset.wbShiftAmberBlue
        val gm = preset.wbShiftGreenMagenta
        val shiftParts = listOfNotNull(
            ab.takeIf { it != 0.0 }?.let { CreativeLookPreset.formatAbShift(it) },
            gm.takeIf { it != 0.0 }?.let { CreativeLookPreset.formatGmShift(it) },
        )
        val shift = if (shiftParts.isNotEmpty()) " ${shiftParts.joinToString(" ")}" else ""
        when (val wb = preset.effectiveWbMode) {
            WhiteBalanceMode.KEEP_CAMERA -> "Keep Camera"
            WhiteBalanceMode.KELVIN -> "${preset.whiteBalanceKelvin}K$shift"
            else -> "${wb.shortLabel}$shift"
        }
    }

    val slotSpec = remember(preset) {
        when (preset.targetSlot) {
            CreativeLookSlot.ACTIVE -> "Active Look"
            else -> preset.targetSlot.label
        }
    }

    val accentStripeColor = if (isApplied) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.ObsidianBg
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isApplied) SonyAlphaPalette.PanelDark else SonyAlphaPalette.ObsidianBg)
            .drawBehind {
                drawRect(
                    color = accentStripeColor,
                    size = Size(width = 3.dp.toPx(), height = size.height),
                )
            }
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
            // Row 1: Preset Title + Applied badge + Favorite
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = preset.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SonyAlphaPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    )
                    if (isApplied) {
                        AlphaStatusBadge(text = "APPLIED", accentColor = SonyAlphaPalette.AlphaOrange)
                    }
                }
                AlphaIconButton(
                    icon = if (preset.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (preset.isFavorite) "Unfavorite" else "Favorite",
                    tint = if (preset.isFavorite) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                    onClick = onToggleFavorite,
                )
            }

            // Row 2: Unambiguous Camera Target Spec Grid (Look / Slot / White Balance)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelDark)
                    .border(1.dp, SonyAlphaPalette.SubtleDivider)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LookSpecCell(
                    label = "BASE LOOK",
                    value = "${preset.baseLook.code} (${preset.baseLook.label})",
                    highlighted = true,
                    modifier = Modifier.weight(1.1f),
                )
                LookSpecCell(
                    label = "SLOT",
                    value = slotSpec,
                    highlighted = false,
                    modifier = Modifier.weight(0.8f),
                )
                LookSpecCell(
                    label = "WHITE BAL",
                    value = wbSpec,
                    highlighted = false,
                    modifier = Modifier.weight(1f),
                )
            }

            // Row 3: Dual Reference vs Styled Color Bar
            LookPaletteComparisonStrip(preset = preset, compact = true)

            // Row 4: Full-width readable Tone & Color Recipe
            if (activeAdjustments.isEmpty()) {
                Text(
                    text = "Tone & Color: Camera neutral defaults (0)",
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    activeAdjustments.forEach { (param, valText) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = param,
                                fontSize = 11.sp,
                                color = SonyAlphaPalette.TextMuted,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            )
                            Text(
                                text = valText,
                                fontSize = 11.sp,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Medium,
                                color = SonyAlphaPalette.TextPrimary,
                                style = TextStyle(
                                    fontFeatureSettings = "tnum",
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                ),
                            )
                        }
                    }
                }
            }

            // Row 5: Clean Action Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.offset(x = (-8).dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlphaTextLink(text = "Duplicate", onClick = onDuplicate)
                    AlphaTextLink(text = "Delete", onClick = onDelete)
                }
                AlphaButton(
                    text = if (isApplied) "Reapply" else "Apply",
                    primary = true,
                    enabled = !isBusy,
                    onClick = onApply,
                )
            }
        }
}

@Composable
private fun LookSpecCell(
    label: String,
    value: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp,
            color = SonyAlphaPalette.TextMuted,
            maxLines = 1,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            color = if (highlighted) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextPrimary.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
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
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var baseLook by remember(initial.id) { mutableStateOf(initial.baseLook) }
    var slot by remember(initial.id) { mutableStateOf(initial.targetSlot) }
    var contrast by remember(initial.id) { mutableStateOf(initial.contrast) }
    var highlights by remember(initial.id) { mutableStateOf(initial.highlights) }
    var shadows by remember(initial.id) { mutableStateOf(initial.shadows) }
    var fade by remember(initial.id) { mutableStateOf(initial.fade) }
    var saturation by remember(initial.id) { mutableStateOf(initial.saturation) }
    var sharpness by remember(initial.id) { mutableStateOf(initial.sharpness) }
    var sharpnessRange by remember(initial.id) { mutableStateOf(initial.sharpnessRange) }
    var clarity by remember(initial.id) { mutableStateOf(initial.clarity) }
    var wbMode by remember(initial.id) { mutableStateOf(initial.effectiveWbMode) }
    var wbKelvin by remember(initial.id) { mutableStateOf(initial.whiteBalanceKelvin) }
    var wbAb by remember(initial.id) { mutableStateOf(initial.wbShiftAmberBlue) }
    var wbGm by remember(initial.id) { mutableStateOf(initial.wbShiftGreenMagenta) }
    var notes by remember(initial.id) { mutableStateOf(initial.notes) }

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
        wbMode = wbMode,
        includeWhiteBalance = wbMode != WhiteBalanceMode.KEEP_CAMERA,
        whiteBalanceKelvin = wbKelvin,
        wbShiftAmberBlue = wbAb,
        wbShiftGreenMagenta = wbGm,
        notes = notes,
    ).clamped()

    AlphaModal(
        title = "Creative Look Studio",
        onDismiss = onDismiss,
        dismissOnClickOutside = false,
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

            AlphaSectionLabel("White Balance")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WhiteBalanceMode.entries.forEach { mode ->
                    AlphaTabUnderline(
                        label = mode.shortLabel,
                        selected = wbMode == mode,
                        onClick = { wbMode = mode },
                    )
                }
            }
            if (wbMode == WhiteBalanceMode.KELVIN) {
                AlphaSlider(
                    label = "Color Temp",
                    value = wbKelvin,
                    range = 2500..9900,
                    stepSize = 100,
                    valueFormatter = { "${it}K" },
                    onValueChange = { wbKelvin = it },
                )
            }
            if (wbMode != WhiteBalanceMode.KEEP_CAMERA) {
                val abTicks = (wbAb / CreativeLookPreset.WB_AB_STEP).roundToInt().coerceIn(-14, 14)
                AlphaSlider(
                    label = "WB Amber–Blue",
                    value = abTicks,
                    range = -14..14,
                    showStepButtons = true,
                    valueFormatter = {
                        CreativeLookPreset.formatAbShift(it * CreativeLookPreset.WB_AB_STEP, zeroLabel = "0")
                    },
                    onValueChange = {
                        wbAb = CreativeLookPreset.snapShift(
                            it * CreativeLookPreset.WB_AB_STEP,
                            CreativeLookPreset.WB_AB_STEP,
                        )
                    },
                )
                val gmTicks = (wbGm / CreativeLookPreset.WB_GM_STEP).roundToInt().coerceIn(-28, 28)
                AlphaSlider(
                    label = "WB Green–Magenta",
                    value = gmTicks,
                    range = -28..28,
                    showStepButtons = true,
                    valueFormatter = {
                        CreativeLookPreset.formatGmShift(it * CreativeLookPreset.WB_GM_STEP, zeroLabel = "0")
                    },
                    onValueChange = {
                        wbGm = CreativeLookPreset.snapShift(
                            it * CreativeLookPreset.WB_GM_STEP,
                            CreativeLookPreset.WB_GM_STEP,
                        )
                    },
                )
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
