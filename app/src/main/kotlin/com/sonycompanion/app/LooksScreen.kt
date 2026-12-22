package com.sonycompanion.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.looks.LookPresetRow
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
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileBlockerCode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay

private enum class LookFilterMode {
    ALL,
    FAVORITES,
}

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

    val availableBaseCodes = remember(presets) {
        presets.map { it.baseLook.code }.distinct().toImmutableList()
    }
    val availableProfileGroups = remember(pictureProfiles) {
        pictureProfiles.map { it.slot.groupLabel }.distinct().toImmutableList()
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
            activeUndoLabel = activeUndoLabel,
            filterMode = filterMode,
            totalCount = if (isProfiles) pictureProfiles.size else presets.size,
            categoryLabels = if (isProfiles) availableProfileGroups else availableBaseCodes,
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
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (isMultiColumn) 2 else 1),
            modifier = Modifier
                .weight(1f)
                .background(if (isMultiColumn) SonyAlphaPalette.SubtleDivider else SonyAlphaPalette.ObsidianBg),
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
                            if (!isMultiColumn) AlphaDivider()
                        }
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
                            if (!isMultiColumn) AlphaDivider()
                        }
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

@Composable
private fun LooksTopToolbar(
    isProfiles: Boolean,
    looksState: CreativeLooksUiState,
    activeUndoLabel: String?,
    filterMode: LookFilterMode,
    totalCount: Int,
    categoryLabels: ImmutableList<String>,
    selectedCategory: String?,
    activeTabBlocker: PictureProfileBlocker?,
    onSelectSection: (LooksSection) -> Unit,
    onSelectTarget: (LookApplyTarget) -> Unit,
    onSelectAll: () -> Unit,
    onToggleFavorites: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onImport: () -> Unit,
    onUndo: () -> Unit,
    onReset: () -> Unit,
    onDismissStatus: () -> Unit,
    onRefreshReadiness: () -> Unit,
    onDisablePp: () -> Unit,
    onDisableHlg: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().background(SonyAlphaPalette.PanelDark)) {
        // Row 1: Single merged line for Looks/Profiles + Wi-Fi/USB
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlphaSegmentedToggle(
                options = persistentListOf("LOOKS", "PROFILES"),
                selectedIndex = if (isProfiles) 1 else 0,
                compact = true,
                onSelect = { idx ->
                    onSelectSection(if (idx == 0) LooksSection.CREATIVE_LOOKS else LooksSection.PICTURE_PROFILES)
                },
            )
            Spacer(modifier = Modifier.weight(1f))
            AlphaSegmentedToggle(
                options = persistentListOf("WI-FI", "USB"),
                selectedIndex = if (looksState.applyTarget == LookApplyTarget.WIFI) 0 else 1,
                compact = true,
                onSelect = { idx ->
                    onSelectTarget(if (idx == 0) LookApplyTarget.WIFI else LookApplyTarget.USB)
                },
            )
        }
        AlphaDivider()

        // Row 2: Slim filters on the left + compact quick actions on the right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTabUnderline(
                    label = "All ($totalCount)",
                    selected = filterMode != LookFilterMode.FAVORITES && selectedCategory == null,
                    onClick = onSelectAll,
                )
                AlphaTabUnderline(
                    label = "★",
                    selected = filterMode == LookFilterMode.FAVORITES,
                    onClick = onToggleFavorites,
                )
                categoryLabels.forEach { label ->
                    AlphaTabUnderline(
                        label = label,
                        selected = selectedCategory == label,
                        onClick = { onSelectCategory(label) },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Import", enabled = !looksState.isBusy, onClick = onImport)
                if (activeUndoLabel != null) {
                    AlphaTextLink(text = activeUndoLabel, enabled = !looksState.isBusy, accent = true, onClick = onUndo)
                }
                AlphaTextLink(text = if (isProfiles) "Off" else "Reset", enabled = !looksState.isBusy, onClick = onReset)
            }
        }

        AnimatedVisibility(visible = looksState.isBusy) {
            AlphaProgressBar()
        }

        // Compact auto-dismissing status strip
        AnimatedVisibility(
            visible = looksState.statusText.isNotBlank(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            val accent = if (looksState.statusIsError) SonyAlphaPalette.BusyAmber else SonyAlphaPalette.AlphaOrange
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelElevated)
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.width(2.dp).height(28.dp).background(accent))
                Text(
                    text = looksState.statusText,
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp),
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

        // Inline blocker notice — ONLY shown when the active tab is genuinely blocked
        AnimatedVisibility(
            visible = activeTabBlocker != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            activeTabBlocker?.let { blocker ->
                CompactInlineBlockerStrip(
                    blocker = blocker,
                    isBusy = looksState.isBusy,
                    onDisablePp = onDisablePp,
                    onDisableHlg = onDisableHlg,
                    onRefresh = onRefreshReadiness,
                )
            }
        }
        AlphaDivider()
    }
}

@Composable
private fun CompactInlineBlockerStrip(
    blocker: PictureProfileBlocker,
    isBusy: Boolean,
    onDisablePp: () -> Unit,
    onDisableHlg: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelElevated)
            .border(1.dp, SonyAlphaPalette.BusyAmber.copy(alpha = 0.55f))
            .padding(start = 14.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = blocker.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = SonyAlphaPalette.BusyAmber,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = blocker.message,
                fontSize = 11.sp,
                color = SonyAlphaPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            blocker.code == PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE &&
                blocker.canDisablePictureProfile -> {
                AlphaTextLink(text = "Turn Off PP", enabled = !isBusy, accent = true, onClick = onDisablePp)
            }
            blocker.code == PictureProfileBlockerCode.HLG_STILL_ACTIVE &&
                blocker.canDisableHlgStill -> {
                AlphaTextLink(text = "Turn Off HLG", enabled = !isBusy, accent = true, onClick = onDisableHlg)
            }
            else -> {
                AlphaTextLink(text = "Refresh", enabled = !isBusy, onClick = onRefresh)
            }
        }
    }
}
