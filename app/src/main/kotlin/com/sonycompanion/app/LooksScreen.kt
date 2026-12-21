package com.sonycompanion.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.looks.LookConnectionWarning
import com.sonycompanion.app.looks.LookPresetRow
import com.sonycompanion.app.looks.PendingDeleteTarget
import com.sonycompanion.app.looks.PictureProfileBlockerModal
import com.sonycompanion.app.looks.PictureProfilePresetRow
import com.sonycompanion.app.looks.PresetConnectionWarningModal
import com.sonycompanion.app.looks.PresetDeleteConfirmModal
import com.sonycompanion.app.looks.PresetEmptyState
import com.sonycompanion.app.looks.PresetFilterBar
import com.sonycompanion.app.looks.PresetResetConfirmModal
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

private enum class LookFilterMode {
    ALL,
    FAVORITES,
}

@Composable
fun CreativeLooksScreen(
    modifier: Modifier = Modifier,
    presets: ImmutableList<CreativeLookPreset>,
    pictureProfiles: ImmutableList<PictureProfilePreset>,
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
    var filterMode by rememberSaveable { mutableStateOf(LookFilterMode.ALL) }
    var selectedBaseFilter by rememberSaveable { mutableStateOf<CreativeLookBase?>(null) }
    var selectedProfileGroupFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var connectionWarning by remember { mutableStateOf<LookConnectionWarning?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingDeleteTarget?>(null) }
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }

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
                    options = persistentListOf("CREATIVE LOOKS", "PICTURE PROFILES"),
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
                    options = persistentListOf("WI-FI", "USB"),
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

        // Scrollable adaptive preset grid (1 column compact, 2 columns >= 600dp) with clearance above '+' FAB
        val isMultiColumn = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) {
            600.dp.roundToPx()
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (isMultiColumn) 2 else 1),
            modifier = Modifier
                .weight(1f)
                .background(if (isMultiColumn) SonyAlphaPalette.SubtleDivider else SonyAlphaPalette.ObsidianBg),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            item(
                key = "filters",
                contentType = "filter_bar",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                PresetFilterBar(
                    totalCount = if (isProfiles) pictureProfiles.size else presets.size,
                    favoriteSelected = filterMode == LookFilterMode.FAVORITES,
                    categoryLabels = if (isProfiles) availableProfileGroups else availableBases.map { it.code },
                    selectedCategory = if (isProfiles) selectedProfileGroupFilter else selectedBaseFilter?.code,
                    showBottomDivider = !isMultiColumn,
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
                item(
                    key = "pp_info_strip",
                    contentType = "pp_info_strip",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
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
                    item(
                        key = "empty_profiles",
                        contentType = "empty_state",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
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
                    items(
                        items = displayedProfiles,
                        key = { it.id },
                        contentType = { "profile_card" },
                    ) { profile ->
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
                            if (!isMultiColumn) {
                                AlphaDivider()
                            }
                        }
                    }
                }
            } else {
                if (displayedLooks.isEmpty()) {
                    item(
                        key = "empty_filter",
                        contentType = "empty_state",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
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
                    items(
                        items = displayedLooks,
                        key = { it.id },
                        contentType = { "look_card" },
                    ) { preset ->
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
                            if (!isMultiColumn) {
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
