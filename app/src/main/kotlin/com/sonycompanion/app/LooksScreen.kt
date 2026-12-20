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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import com.sonycompanion.core.ptp.PictureProfileBlocker
import kotlin.math.roundToInt

private enum class LookFilterMode {
    ALL,
    FAVORITES,
}

private enum class LookConnectionWarning {
    WIFI_NOT_CONNECTED,
    USB_NOT_CONNECTED,
}

private data class PendingDeleteTarget(
    val title: String,
    val subtitle: String,
    val onConfirm: () -> Unit,
)

@Composable
fun CreativeLooksScreen(
    modifier: Modifier = Modifier,
    presets: List<CreativeLookPreset>,
    pictureProfiles: List<PictureProfilePreset>,
    looksState: CreativeLooksUiState,
    connection: ConnectionUiState,
    onSelectSection: (LooksSection) -> Unit,
    onSelectApplyTarget: (LookApplyTarget) -> Unit,
    onNavigateToCamera: () -> Unit,
    onRefreshUsb: () -> Unit,
    onImportFromCamera: () -> Unit,
    onApplyLook: (CreativeLookPreset) -> Unit,
    onRevertLook: () -> Unit,
    onResetLookDefaults: () -> Unit,
    onEditLook: (CreativeLookPreset) -> Unit,
    onDuplicateLook: (CreativeLookPreset) -> Unit,
    onToggleFavoriteLook: (CreativeLookPreset) -> Unit,
    onDeleteLook: (CreativeLookPreset) -> Unit,
    onApplyProfile: (PictureProfilePreset) -> Unit,
    onRevertProfile: () -> Unit,
    onResetProfileOff: () -> Unit,
    onEditProfile: (PictureProfilePreset) -> Unit,
    onDuplicateProfile: (PictureProfilePreset) -> Unit,
    onToggleFavoriteProfile: (PictureProfilePreset) -> Unit,
    onDeleteProfile: (PictureProfilePreset) -> Unit,
    onDismissStatus: () -> Unit,
    onDismissBlocker: () -> Unit,
) {
    val isProfiles = looksState.activeSection == LooksSection.PICTURE_PROFILES
    var filterMode by remember { mutableStateOf(LookFilterMode.ALL) }
    var selectedBaseFilter by remember { mutableStateOf<CreativeLookBase?>(null) }
    var selectedProfileGroupFilter by remember { mutableStateOf<String?>(null) }
    var connectionWarning by remember { mutableStateOf<LookConnectionWarning?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingDeleteTarget?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val availableBases = remember(presets) { presets.map { it.baseLook }.distinct() }
    val availableProfileGroups = remember(pictureProfiles) {
        pictureProfiles.map { it.slot.groupLabel }.distinct()
    }

    val displayedLooks = remember(presets, filterMode, selectedBaseFilter) {
        presets.filter { preset ->
            val matchesFav = filterMode != LookFilterMode.FAVORITES || preset.isFavorite
            val matchesBase = selectedBaseFilter == null || preset.baseLook == selectedBaseFilter
            matchesFav && matchesBase
        }
    }
    val displayedProfiles = remember(pictureProfiles, filterMode, selectedProfileGroupFilter) {
        pictureProfiles.filter { profile ->
            val matchesFav = filterMode != LookFilterMode.FAVORITES || profile.isFavorite
            val matchesGroup = selectedProfileGroupFilter == null || profile.slot.groupLabel == selectedProfileGroupFilter
            matchesFav && matchesGroup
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

    val activeUndoLabel = if (isProfiles) {
        looksState.baselineCameraProfile?.let { "Undo (${it.slot.code})" }
    } else {
        looksState.baselineCameraLook?.let { "Undo (${it.baseLook.code})" }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Unified toolbar: section toggle (Creative Looks / Picture Profiles) + shared camera controls
        Column(modifier = Modifier.fillMaxWidth().background(SonyAlphaPalette.PanelDark)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                AlphaSegmentedToggle(
                    options = listOf("CREATIVE LOOKS", "PICTURE PROFILES"),
                    selectedIndex = if (isProfiles) 1 else 0,
                    onSelect = { idx ->
                        val next = if (idx == 0) LooksSection.CREATIVE_LOOKS else LooksSection.PICTURE_PROFILES
                        if (next != looksState.activeSection) {
                            filterMode = LookFilterMode.ALL
                            selectedBaseFilter = null
                            selectedProfileGroupFilter = null
                            onSelectSection(next)
                        }
                    },
                )
            }
            AlphaDivider()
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
                if (activeUndoLabel != null) {
                    AlphaTextLink(
                        text = activeUndoLabel,
                        enabled = !looksState.isBusy,
                        accent = true,
                        onClick = {
                            runWithConnectionCheck(if (isProfiles) onRevertProfile else onRevertLook)
                        },
                    )
                }
                AlphaTextLink(
                    text = if (isProfiles) "Off" else "Reset",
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

        // Scrollable preset list (1 column in portrait, 2 columns in landscape) with clearance above '+' FAB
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
                PresetFilterBar(
                    totalCount = if (isProfiles) pictureProfiles.size else presets.size,
                    favoriteSelected = filterMode == LookFilterMode.FAVORITES,
                    categoryLabels = if (isProfiles) availableProfileGroups else availableBases.map { it.code },
                    selectedCategory = if (isProfiles) selectedProfileGroupFilter else selectedBaseFilter?.code,
                    showBottomDivider = !isLandscape,
                    onSelectAll = {
                        filterMode = LookFilterMode.ALL
                        selectedBaseFilter = null
                        selectedProfileGroupFilter = null
                    },
                    onToggleFavorites = {
                        filterMode = if (filterMode == LookFilterMode.FAVORITES) LookFilterMode.ALL else LookFilterMode.FAVORITES
                    },
                    onSelectCategory = { label ->
                        if (isProfiles) {
                            selectedProfileGroupFilter = if (selectedProfileGroupFilter == label) null else label
                        } else {
                            val match = CreativeLookBase.entries.firstOrNull { it.code == label }
                            selectedBaseFilter = if (selectedBaseFilter == match) null else match
                        }
                    },
                )
            }

            if (isProfiles) {
                item(key = "pp_info_strip", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SonyAlphaPalette.PanelDark)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Switches camera Picture Profile slot (0xD23F) + optional White Balance. Creative Look is disabled while PP is active.",
                            fontSize = 11.sp,
                            color = SonyAlphaPalette.TextMuted,
                        )
                    }
                }
                if (displayedProfiles.isEmpty()) {
                    item(key = "empty_profiles", span = { GridItemSpan(maxLineSpan) }) {
                        PresetEmptyState(
                            hasAnySaved = pictureProfiles.isNotEmpty(),
                            emptyMessage = "No Picture Profile presets saved yet. Tap + New Profile or Import.",
                            totalCount = pictureProfiles.size,
                            onShowAll = {
                                filterMode = LookFilterMode.ALL
                                selectedProfileGroupFilter = null
                            },
                        )
                    }
                } else {
                    items(displayedProfiles, key = { it.id }) { profile ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            PictureProfilePresetRow(
                                profile = profile,
                                isApplied = looksState.lastAppliedProfileId == profile.id,
                                isBusy = looksState.isBusy,
                                onClick = { onEditProfile(profile) },
                                onApply = { runWithConnectionCheck { onApplyProfile(profile) } },
                                onToggleFavorite = { onToggleFavoriteProfile(profile) },
                                onDuplicate = { onDuplicateProfile(profile) },
                                onDelete = {
                                    pendingDelete = PendingDeleteTarget(
                                        title = profile.name,
                                        subtitle = "${profile.slot.code} • ${profile.slot.label}",
                                        onConfirm = { onDeleteProfile(profile) },
                                    )
                                },
                            )
                            if (!isLandscape) {
                                AlphaDivider()
                            }
                        }
                    }
                }
            } else {
                if (displayedLooks.isEmpty()) {
                    item(key = "empty_filter", span = { GridItemSpan(maxLineSpan) }) {
                        PresetEmptyState(
                            hasAnySaved = presets.isNotEmpty(),
                            emptyMessage = "No Creative Look presets saved yet.",
                            totalCount = presets.size,
                            onShowAll = {
                                filterMode = LookFilterMode.ALL
                                selectedBaseFilter = null
                            },
                        )
                    }
                } else {
                    items(displayedLooks, key = { it.id }) { preset ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            LookPresetRow(
                                preset = preset,
                                isApplied = looksState.lastAppliedPresetId == preset.id,
                                isBusy = looksState.isBusy,
                                onClick = { onEditLook(preset) },
                                onApply = { runWithConnectionCheck { onApplyLook(preset) } },
                                onToggleFavorite = { onToggleFavoriteLook(preset) },
                                onDuplicate = { onDuplicateLook(preset) },
                                onDelete = {
                                    pendingDelete = PendingDeleteTarget(
                                        title = preset.name,
                                        subtitle = "${preset.baseLook.code} • ${preset.baseLook.label}",
                                        onConfirm = { onDeleteLook(preset) },
                                    )
                                },
                            )
                            if (!isLandscape) {
                                AlphaDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    connectionWarning?.let { warning ->
        PresetConnectionWarningModal(
            sectionLabel = looksState.activeSection.label,
            warning = warning,
            onDismiss = { connectionWarning = null },
            onNavigateToCamera = {
                connectionWarning = null
                onNavigateToCamera()
            },
        )
    }

    if (showResetConfirm) {
        PresetResetConfirmModal(
            isProfile = isProfiles,
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                showResetConfirm = false
                runWithConnectionCheck(if (isProfiles) onResetProfileOff else onResetLookDefaults)
            },
        )
    }

    pendingDelete?.let { target ->
        PresetDeleteConfirmModal(
            title = target.title,
            subtitle = target.subtitle,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                target.onConfirm()
            },
        )
    }

    looksState.profileBlocker?.let { blocker ->
        PictureProfileBlockerModal(
            blocker = blocker,
            onDismiss = onDismissBlocker,
        )
    }
}

@Composable
private fun PresetFilterBar(
    totalCount: Int,
    favoriteSelected: Boolean,
    categoryLabels: List<String>,
    selectedCategory: String?,
    showBottomDivider: Boolean,
    onSelectAll: () -> Unit,
    onToggleFavorites: () -> Unit,
    onSelectCategory: (String) -> Unit,
) {
    Column(modifier = Modifier.background(SonyAlphaPalette.ObsidianBg)) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                AlphaTabUnderline(
                    label = "All ($totalCount)",
                    selected = !favoriteSelected && selectedCategory == null,
                    onClick = onSelectAll,
                )
            }
            item {
                AlphaTabUnderline(
                    label = "Favorites",
                    selected = favoriteSelected,
                    onClick = onToggleFavorites,
                )
            }
            items(categoryLabels) { label ->
                AlphaTabUnderline(
                    label = label,
                    selected = selectedCategory == label,
                    onClick = { onSelectCategory(label) },
                )
            }
        }
        if (showBottomDivider) {
            AlphaDivider()
        }
    }
}

@Composable
private fun PresetEmptyState(
    hasAnySaved: Boolean,
    emptyMessage: String,
    totalCount: Int,
    onShowAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.ObsidianBg)
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = if (hasAnySaved) "No presets match the selected filter." else emptyMessage,
            fontSize = 13.sp,
            color = SonyAlphaPalette.TextMuted,
        )
        if (hasAnySaved) {
            AlphaTextLink(
                text = "Show All ($totalCount)",
                accent = true,
                onClick = onShowAll,
            )
        }
    }
}

/**
 * Shared preset card container used by both Creative Look and Picture Profile rows.
 */
@Composable
private fun PresetCardShell(
    title: String,
    isApplied: Boolean,
    isFavorite: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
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
                    text = title,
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
                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = if (isFavorite) "Unfavorite" else "Favorite",
                tint = if (isFavorite) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                onClick = onToggleFavorite,
            )
        }

        content()

        // Action Footer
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
        PictureProfilePreset.formatWhiteBalanceSummary(
            wbMode = preset.effectiveWbMode,
            kelvin = preset.whiteBalanceKelvin,
            abShift = preset.wbShiftAmberBlue,
            gmShift = preset.wbShiftGreenMagenta,
        )
    }

    val slotSpec = remember(preset) {
        when (preset.targetSlot) {
            CreativeLookSlot.ACTIVE -> "Active Look"
            else -> preset.targetSlot.label
        }
    }

    PresetCardShell(
        title = preset.name,
        isApplied = isApplied,
        isFavorite = preset.isFavorite,
        isBusy = isBusy,
        onClick = onClick,
        onApply = onApply,
        onToggleFavorite = onToggleFavorite,
        onDuplicate = onDuplicate,
        onDelete = onDelete,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .border(1.dp, SonyAlphaPalette.SubtleDivider)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresetSpecCell(
                label = "BASE LOOK",
                value = "${preset.baseLook.code} (${preset.baseLook.label})",
                highlighted = true,
                modifier = Modifier.weight(1.1f),
            )
            PresetSpecCell(
                label = "SLOT",
                value = slotSpec,
                highlighted = false,
                modifier = Modifier.weight(0.8f),
            )
            PresetSpecCell(
                label = "WHITE BAL",
                value = wbSpec,
                highlighted = false,
                modifier = Modifier.weight(1f),
            )
        }

        LookPaletteComparisonStrip(preset = preset, compact = true)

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
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PictureProfilePresetRow(
    profile: PictureProfilePreset,
    isApplied: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val wbSpec = remember(profile) {
        PictureProfilePreset.formatWhiteBalanceSummary(
            wbMode = profile.wbMode,
            kelvin = profile.whiteBalanceKelvin,
            abShift = profile.wbShiftAmberBlue,
            gmShift = profile.wbShiftGreenMagenta,
        )
    }
    val modeReq = when {
        profile.slot.requiresMovieOrSnq -> "Movie / S&Q"
        profile.slot == PictureProfileSlot.OFF -> "All (non-Auto)"
        else -> "P/A/S/M • Movie"
    }

    PresetCardShell(
        title = profile.name,
        isApplied = isApplied,
        isFavorite = profile.isFavorite,
        isBusy = isBusy,
        onClick = onClick,
        onApply = onApply,
        onToggleFavorite = onToggleFavorite,
        onDuplicate = onDuplicate,
        onDelete = onDelete,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .border(1.dp, SonyAlphaPalette.SubtleDivider)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresetSpecCell(
                label = "PROFILE",
                value = "${profile.slot.code} (${profile.slot.label})",
                highlighted = true,
                modifier = Modifier.weight(1.1f),
            )
            PresetSpecCell(
                label = "MODE REQ",
                value = modeReq,
                highlighted = false,
                modifier = Modifier.weight(0.9f),
            )
            PresetSpecCell(
                label = "WHITE BAL",
                value = wbSpec,
                highlighted = false,
                modifier = Modifier.weight(0.9f),
            )
        }

        Text(
            text = profile.slot.defaultSummary,
            fontSize = 12.sp,
            color = SonyAlphaPalette.TextMuted,
        )

        val tags = buildList {
            if (profile.slot.requiresMovieOrSnq) add("MOVIE / S&Q ONLY" to SonyAlphaPalette.BusyAmber)
            if (profile.slot.isLogPreset) add("CHECK BODY SUPPORT" to SonyAlphaPalette.BusyAmber)
            if (profile.slot != PictureProfileSlot.OFF) add("CREATIVE LOOK OFF" to SonyAlphaPalette.TextMuted)
        }
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tags.forEach { (badge, color) ->
                    AlphaStatusBadge(text = badge, accentColor = color)
                }
            }
        }
    }
}

@Composable
private fun PresetSpecCell(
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

@Composable
private fun PresetConnectionWarningModal(
    sectionLabel: String,
    warning: LookConnectionWarning,
    onDismiss: () -> Unit,
    onNavigateToCamera: () -> Unit,
) {
    AlphaModal(
        title = when (warning) {
            LookConnectionWarning.WIFI_NOT_CONNECTED -> "Wi-Fi Not Connected"
            LookConnectionWarning.USB_NOT_CONNECTED -> "USB Camera Not Connected"
        },
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (warning) {
                    LookConnectionWarning.WIFI_NOT_CONNECTED -> {
                        AlphaTextLink(text = "Cancel", onClick = onDismiss)
                        Spacer(modifier = Modifier.width(8.dp))
                        AlphaButton(text = "Go to Camera", primary = true, onClick = onNavigateToCamera)
                    }
                    LookConnectionWarning.USB_NOT_CONNECTED -> {
                        AlphaButton(text = "Got It", primary = true, onClick = onDismiss)
                    }
                }
            }
        },
    ) {
        Text(
            text = when (warning) {
                LookConnectionWarning.WIFI_NOT_CONNECTED ->
                    "Connect to your camera over Wi-Fi on the Connect tab first before applying or importing $sectionLabel."
                LookConnectionWarning.USB_NOT_CONNECTED ->
                    "No Sony camera detected over USB-C. Connect your camera with a USB-C data cable and set USB Connection Mode to PC Remote."
            },
            fontSize = 13.sp,
            color = SonyAlphaPalette.TextPrimary,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun PresetResetConfirmModal(
    isProfile: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlphaModal(
        title = if (isProfile) "Turn Picture Profile Off" else "Reset Camera to ST",
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(
                    text = if (isProfile) "Turn PP Off" else "Reset to ST (0)",
                    primary = true,
                    onClick = onConfirm,
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (isProfile) {
                    "Turns Picture Profile Off (0xD23F = 0) and restores White Balance to AWB (A0 / G0), re-enabling Creative Look."
                } else {
                    "Resets your camera's active Creative Look to Standard (ST) with tonal sliders at 0 and White Balance at AWB (A0 / G0)."
                },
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

@Composable
private fun PresetDeleteConfirmModal(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlphaModal(
        title = "Delete Preset?",
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Delete", primary = true, onClick = onConfirm)
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Delete \"$title\" ($subtitle)?",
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

@Composable
private fun PictureProfileBlockerModal(
    blocker: PictureProfileBlocker,
    onDismiss: () -> Unit,
) {
    AlphaModal(
        title = blocker.title,
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                AlphaButton(text = "Got It", primary = true, onClick = onDismiss)
            }
        },
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = blocker.message,
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelElevated)
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AlphaSectionLabel("How to Fix")
                Text(
                    text = blocker.fixHint,
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextPrimary,
                )
            }
            if (blocker.rawDetail.isNotBlank()) {
                Text(
                    text = blocker.rawDetail,
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        }
    }
}

/**
 * Shared White Balance mode, Kelvin, and A-B / G-M shift editor section reused across
 * both [CreativeLookEditorDialog] and [PictureProfileEditorDialog].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhiteBalanceEditorSection(
    wbMode: WhiteBalanceMode,
    wbKelvin: Int,
    wbAb: Double,
    wbGm: Double,
    onWbModeChange: (WhiteBalanceMode) -> Unit,
    onKelvinChange: (Int) -> Unit,
    onAbChange: (Double) -> Unit,
    onGmChange: (Double) -> Unit,
) {
    AlphaSectionLabel("White Balance")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        WhiteBalanceMode.entries.forEach { mode ->
            AlphaTabUnderline(
                label = mode.shortLabel,
                selected = wbMode == mode,
                onClick = { onWbModeChange(mode) },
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
            onValueChange = onKelvinChange,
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
                onAbChange(
                    CreativeLookPreset.snapShift(
                        it * CreativeLookPreset.WB_AB_STEP,
                        CreativeLookPreset.WB_AB_STEP,
                    ),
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
                onGmChange(
                    CreativeLookPreset.snapShift(
                        it * CreativeLookPreset.WB_GM_STEP,
                        CreativeLookPreset.WB_GM_STEP,
                    ),
                )
            },
        )
    }
}

private fun signed(value: Int): String = if (value > 0) "+$value" else value.toString()

/**
 * Split-pane Sony Alpha Creative Look editor reusing [WhiteBalanceEditorSection].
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

            WhiteBalanceEditorSection(
                wbMode = wbMode,
                wbKelvin = wbKelvin,
                wbAb = wbAb,
                wbGm = wbGm,
                onWbModeChange = { wbMode = it },
                onKelvinChange = { wbKelvin = it },
                onAbChange = { wbAb = it },
                onGmChange = { wbGm = it },
            )

            AlphaInputField(
                label = "NOTES",
                value = notes,
                onValueChange = { notes = it },
                singleLine = false,
            )
        }
    }
}

/**
 * Picture Profile preset editor reusing [AlphaModal] and [WhiteBalanceEditorSection].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PictureProfileEditorDialog(
    initial: PictureProfilePreset,
    onDismiss: () -> Unit,
    onSave: (PictureProfilePreset) -> Unit,
    onSaveAndApply: (PictureProfilePreset) -> Unit,
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var slot by remember(initial.id) { mutableStateOf(initial.slot) }
    var wbMode by remember(initial.id) { mutableStateOf(initial.wbMode) }
    var wbKelvin by remember(initial.id) { mutableStateOf(initial.whiteBalanceKelvin) }
    var wbAb by remember(initial.id) { mutableStateOf(initial.wbShiftAmberBlue) }
    var wbGm by remember(initial.id) { mutableStateOf(initial.wbShiftGreenMagenta) }
    var notes by remember(initial.id) { mutableStateOf(initial.notes) }

    val liveProfile = initial.copy(
        name = name.ifBlank { "Untitled Profile" },
        slot = slot,
        wbMode = wbMode,
        whiteBalanceKelvin = wbKelvin,
        wbShiftAmberBlue = wbAb,
        wbShiftGreenMagenta = wbGm,
        notes = notes,
    ).clamped()

    AlphaModal(
        title = "Picture Profile Studio",
        onDismiss = onDismiss,
        dismissOnClickOutside = false,
        modifier = Modifier.fillMaxHeight(0.84f),
        headerExtra = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${slot.code} — ${slot.label}",
                    fontSize = 13.sp,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = SonyAlphaPalette.TextPrimary,
                )
                Text(
                    text = slot.defaultSummary,
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
            }
        },
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Save", onClick = { onSave(liveProfile) })
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Save & Apply", primary = true, onClick = { onSaveAndApply(liveProfile) })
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

            AlphaSectionLabel("Target Picture Profile Slot (0xD23F)")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PictureProfileSlot.entries.forEach { candidate ->
                    AlphaTabUnderline(
                        label = candidate.code,
                        selected = slot == candidate,
                        onClick = { slot = candidate },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelElevated)
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AlphaSectionLabel("Camera Notes")
                Text(
                    text = "• Requires non-Auto mode (P/A/S/M, Movie, or S&Q), stopped recording, and Log Shooting / HLG Still turned Off.",
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
                Text(
                    text = "• Per-slot recipe parameters (Gamma, Black Level, Knee, Color Depth, Detail) require verified 0x9209 codes from Settings → Advanced Diagnostics → Dump 0x9209.",
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
            }

            AlphaDivider()

            WhiteBalanceEditorSection(
                wbMode = wbMode,
                wbKelvin = wbKelvin,
                wbAb = wbAb,
                wbGm = wbGm,
                onWbModeChange = { wbMode = it },
                onKelvinChange = { wbKelvin = it },
                onAbChange = { wbAb = it },
                onGmChange = { wbGm = it },
            )

            AlphaInputField(
                label = "NOTES",
                value = notes,
                onValueChange = { notes = it },
                singleLine = false,
            )
        }
    }
}
