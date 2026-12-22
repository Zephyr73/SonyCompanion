package com.sonycompanion.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.sonycompanion.app.looks.FilterOptionItem
import com.sonycompanion.app.looks.LookFilterMode
import com.sonycompanion.app.looks.LookPresetRow
import com.sonycompanion.app.looks.LooksTopToolbar
import com.sonycompanion.app.looks.PendingDeleteTarget
import com.sonycompanion.app.looks.PictureProfileBlockerModal
import com.sonycompanion.app.looks.PictureProfilePresetRow
import com.sonycompanion.app.looks.PresetDeleteConfirmModal
import com.sonycompanion.app.looks.PresetEmptyState
import com.sonycompanion.app.looks.PresetResetConfirmModal
import com.sonycompanion.app.ui.CameraConnectionRequiredModal
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay

private const val STATUS_AUTO_DISMISS_OK_MS = 2_800L
private const val STATUS_AUTO_DISMISS_ERR_MS = 5_000L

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
    onCheckCameraReadiness: () -> Unit = {},
    onInvalidateReadiness: () -> Unit = {},
    onRetryBlocked: () -> Unit = {},
    onDisablePpAndRetry: () -> Unit = {},
    onDisableHlgAndRetry: () -> Unit = {},
    onApplyBlockedProfileOnSlot: (PictureProfileSlot) -> Unit = {},
) {
    val isProfiles = looksState.activeSection == LooksSection.PICTURE_PROFILES
    var filterMode by rememberSaveable { mutableStateOf(LookFilterMode.ALL) }
    var selectedBaseFilter by rememberSaveable { mutableStateOf<CreativeLookBase?>(null) }
    var selectedProfileGroupFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var showWifiWarning by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<PendingDeleteTarget?>(null) }
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }

    val lookCategoryOptions = remember(presets) {
        val counts = presets.groupingBy { it.baseLook }.eachCount()
        CreativeLookBase.entries
            .mapNotNull { base ->
                counts[base]?.let { count ->
                    FilterOptionItem(
                        key = base.code,
                        label = "${base.code} — ${base.label}",
                        count = count,
                    )
                }
            }
            .toImmutableList()
    }
    val profileCategoryOptions = remember(pictureProfiles) {
        pictureProfiles
            .groupingBy { it.slot.groupLabel }
            .eachCount()
            .entries
            .map { (group, count) ->
                FilterOptionItem(key = group, label = group, count = count)
            }
            .toImmutableList()
    }
    val lookFavoriteCount = remember(presets) { presets.count { it.isFavorite } }
    val profileFavoriteCount = remember(pictureProfiles) { pictureProfiles.count { it.isFavorite } }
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
    val targetConnected = if (looksState.applyTarget == LookApplyTarget.WIFI) {
        wifiConnected
    } else {
        connection.isUsbCameraConnected
    }

    LaunchedEffect(targetConnected) {
        if (!targetConnected && looksState.cameraReadiness != null) {
            onInvalidateReadiness()
        }
    }
    LaunchedEffect(targetConnected, looksState.applyTarget) {
        if (targetConnected && looksState.cameraReadiness == null && !looksState.isBusy) {
            onCheckCameraReadiness()
        }
    }
    LaunchedEffect(looksState.statusSequence, looksState.isBusy) {
        if (!looksState.isBusy && looksState.statusText.isNotBlank()) {
            delay(if (looksState.statusIsError) STATUS_AUTO_DISMISS_ERR_MS else STATUS_AUTO_DISMISS_OK_MS)
            onDismissStatus()
        }
    }

    fun runWithConnectionCheck(action: () -> Unit) {
        when (looksState.applyTarget) {
            LookApplyTarget.WIFI -> if (!wifiConnected) {
                showWifiWarning = true
            } else {
                action()
            }
            LookApplyTarget.USB -> {
                onRefreshUsb()
                action()
            }
        }
    }

    val activeUndoLabel = if (isProfiles) {
        looksState.baselineCameraProfile?.let { "Undo" }
    } else {
        looksState.baselineCameraLook?.let { "Undo" }
    }
    val activeTabBlocker = if (isProfiles) {
        looksState.cameraReadiness?.globalBlocker
    } else {
        looksState.cameraReadiness?.lookBlocker
    }

    Column(modifier = modifier.fillMaxSize()) {
        LooksTopToolbar(
            isProfiles = isProfiles,
            looksState = looksState,
            targetConnected = targetConnected,
            activeUndoLabel = activeUndoLabel,
            filterMode = filterMode,
            totalCount = if (isProfiles) pictureProfiles.size else presets.size,
            favoriteCount = if (isProfiles) profileFavoriteCount else lookFavoriteCount,
            filteredCount = if (isProfiles) displayedProfiles.size else displayedLooks.size,
            categoryOptions = if (isProfiles) profileCategoryOptions else lookCategoryOptions,
            selectedCategory = if (isProfiles) selectedProfileGroupFilter else selectedBaseFilter?.code,
            activeTabBlocker = activeTabBlocker,
            onSelectSection = { next ->
                if (next != looksState.activeSection) {
                    filterMode = LookFilterMode.ALL
                    selectedBaseFilter = null
                    selectedProfileGroupFilter = null
                    onSelectSection(next)
                }
            },
            onSelectTarget = { target ->
                if (target == LookApplyTarget.USB) onRefreshUsb()
                onSelectApplyTarget(target)
            },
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
            onImport = { runWithConnectionCheck(onImportFromCamera) },
            onUndo = { runWithConnectionCheck(if (isProfiles) onRevertProfile else onRevertLook) },
            onReset = { runWithConnectionCheck { showResetConfirm = true } },
            onDismissStatus = onDismissStatus,
            onRefreshReadiness = { runWithConnectionCheck(onCheckCameraReadiness) },
            onDisablePp = { runWithConnectionCheck(onDisablePpAndRetry) },
            onDisableHlg = { runWithConnectionCheck(onDisableHlgAndRetry) },
        )

        val isMultiColumn = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) {
            600.dp.roundToPx()
        }
        val gridState = rememberLazyGridState()
        val hasDisplayedItems = if (isProfiles) displayedProfiles.isNotEmpty() else displayedLooks.isNotEmpty()
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(if (isMultiColumn) 2 else 1),
            modifier = Modifier
                .weight(1f)
                .background(if (hasDisplayedItems) SonyAlphaPalette.SubtleDivider else SonyAlphaPalette.ObsidianBg),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            if (isProfiles) {
                if (displayedProfiles.isEmpty()) {
                    item(key = "empty_profiles", contentType = "empty_state", span = { GridItemSpan(maxLineSpan) }) {
                        PresetEmptyState(
                            hasAnySaved = pictureProfiles.isNotEmpty(),
                            emptyMessage = "No profiles saved yet. Tap + New Profile or Import.",
                            totalCount = pictureProfiles.size,
                            onShowAll = {
                                filterMode = LookFilterMode.ALL
                                selectedProfileGroupFilter = null
                            },
                        )
                    }
                } else {
                    items(items = displayedProfiles, key = { it.id }, contentType = { "profile_card" }) { profile ->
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
                    }
                }
            } else {
                if (displayedLooks.isEmpty()) {
                    item(key = "empty_filter", contentType = "empty_state", span = { GridItemSpan(maxLineSpan) }) {
                        PresetEmptyState(
                            hasAnySaved = presets.isNotEmpty(),
                            emptyMessage = "No looks saved yet. Tap + New Look or Import.",
                            totalCount = presets.size,
                            onShowAll = {
                                filterMode = LookFilterMode.ALL
                                selectedBaseFilter = null
                            },
                        )
                    }
                } else {
                    items(items = displayedLooks, key = { it.id }, contentType = { "look_card" }) { preset ->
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
                    }
                }
            }
        }
    }

    if (showWifiWarning) {
        CameraConnectionRequiredModal(
            title = "Wi-Fi Not Connected",
            message = "Connect to your camera over Wi-Fi on the Connect tab first before applying or importing ${looksState.activeSection.label}.",
            onDismiss = { showWifiWarning = false },
            onGoToConnect = {
                showWifiWarning = false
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

    looksState.activeBlocker?.let { blocker ->
        PictureProfileBlockerModal(
            blocker = blocker,
            onDismiss = onDismissBlocker,
            canRetry = looksState.pendingBlockedLook != null || looksState.pendingBlockedProfile != null,
            onRetry = onRetryBlocked,
            onDisablePpAndRetry = onDisablePpAndRetry,
            onDisableHlgAndRetry = onDisableHlgAndRetry,
            onPickFallbackSlot = onApplyBlockedProfileOnSlot,
        )
    }
}
