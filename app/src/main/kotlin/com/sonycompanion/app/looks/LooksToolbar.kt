package com.sonycompanion.app.looks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaProgressBar
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.CreativeLooksUiState
import com.sonycompanion.app.LookApplyTarget
import com.sonycompanion.app.LooksSection
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileBlockerCode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

internal enum class LookFilterMode {
    ALL,
    FAVORITES,
}

internal data class FilterOptionItem(
    val key: String,
    val label: String,
    val count: Int,
)

private val CONTROL_HEIGHT = 34.dp

@Composable
internal fun LooksTopToolbar(
    isProfiles: Boolean,
    looksState: CreativeLooksUiState,
    targetConnected: Boolean,
    activeUndoLabel: String?,
    filterMode: LookFilterMode,
    totalCount: Int,
    favoriteCount: Int,
    filteredCount: Int,
    categoryOptions: ImmutableList<FilterOptionItem>,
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
    modifier: Modifier = Modifier,
) {
    var filterMenuExpanded by remember { mutableStateOf(false) }
    var actionsMenuExpanded by remember { mutableStateOf(false) }

    val hasActiveFilter = filterMode == LookFilterMode.FAVORITES || selectedCategory != null
    val filterTriggerLabel = when {
        filterMode == LookFilterMode.FAVORITES && selectedCategory != null -> "$selectedCategory ($filteredCount)"
        filterMode == LookFilterMode.FAVORITES -> "Favorites ($filteredCount)"
        selectedCategory != null -> "$selectedCategory ($filteredCount)"
        else -> "Filter: All ($totalCount)"
    }
    val connectionDesc = if (targetConnected) {
        "${looksState.applyTarget.label} connected"
    } else {
        "${looksState.applyTarget.label} disconnected"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark),
    ) {
        // Row 1: Section & transport toggles with live target connection dot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(
                            if (targetConnected) {
                                SonyAlphaPalette.ReadyGreen
                            } else {
                                SonyAlphaPalette.TextMuted.copy(alpha = 0.35f)
                            },
                        )
                        .semantics { contentDescription = connectionDesc },
                )
                AlphaSegmentedToggle(
                    options = persistentListOf("WI-FI", "USB"),
                    selectedIndex = if (looksState.applyTarget == LookApplyTarget.WIFI) 0 else 1,
                    compact = true,
                    onSelect = { idx ->
                        onSelectTarget(if (idx == 0) LookApplyTarget.WIFI else LookApplyTarget.USB)
                    },
                )
            }
        }
        AlphaDivider()

        // Row 2: Single-baseline Filter dropdown + aligned camera actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box {
                    val accentColor = if (hasActiveFilter) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder
                    val textColor = if (hasActiveFilter) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary
                    val iconColor = if (hasActiveFilter) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted
                    Row(
                        modifier = Modifier
                            .height(CONTROL_HEIGHT)
                            .background(SonyAlphaPalette.PanelElevated)
                            .border(1.dp, accentColor)
                            .clickable { filterMenuExpanded = true }
                            .padding(start = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (filterMode == LookFilterMode.FAVORITES) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = iconColor,
                            )
                        }
                        Text(
                            text = filterTriggerLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Open filter menu",
                            modifier = Modifier.size(16.dp),
                            tint = iconColor,
                        )
                    }

                    DropdownMenu(
                        expanded = filterMenuExpanded,
                        onDismissRequest = { filterMenuExpanded = false },
                        containerColor = SonyAlphaPalette.PanelDark,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, SonyAlphaPalette.HairlineBorder),
                    ) {
                        FilterDropdownItem(
                            label = "All ($totalCount)",
                            selected = !hasActiveFilter,
                            onClick = {
                                filterMenuExpanded = false
                                onSelectAll()
                            },
                        )
                        FilterDropdownItem(
                            label = "Favorites ($favoriteCount)",
                            selected = filterMode == LookFilterMode.FAVORITES,
                            leadingStar = true,
                            onClick = {
                                filterMenuExpanded = false
                                onToggleFavorites()
                            },
                        )
                        if (categoryOptions.isNotEmpty()) {
                            AlphaDivider()
                            Text(
                                text = if (isProfiles) "PROFILE GROUP" else "BASE LOOK",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp,
                                color = SonyAlphaPalette.TextMuted,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                            categoryOptions.forEach { option ->
                                FilterDropdownItem(
                                    label = "${option.label} (${option.count})",
                                    selected = selectedCategory == option.key,
                                    onClick = {
                                        filterMenuExpanded = false
                                        onSelectCategory(option.key)
                                    },
                                )
                            }
                        }
                    }
                }

                if (hasActiveFilter) {
                    Box(
                        modifier = Modifier
                            .size(CONTROL_HEIGHT)
                            .background(SonyAlphaPalette.PanelElevated)
                            .border(1.dp, SonyAlphaPalette.HairlineBorder)
                            .clickable(onClick = onSelectAll),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear filter",
                            modifier = Modifier.size(14.dp),
                            tint = SonyAlphaPalette.TextMuted,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val actionTint = if (looksState.isBusy) {
                    SonyAlphaPalette.TextMuted.copy(alpha = 0.4f)
                } else {
                    SonyAlphaPalette.TextPrimary
                }
                Row(
                    modifier = Modifier
                        .height(CONTROL_HEIGHT)
                        .background(SonyAlphaPalette.PanelElevated)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .clickable(enabled = !looksState.isBusy, onClick = onImport)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = actionTint,
                    )
                    Text(
                        text = "Import",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = actionTint,
                        maxLines = 1,
                    )
                }

                if (activeUndoLabel != null) {
                    Box(
                        modifier = Modifier
                            .height(CONTROL_HEIGHT)
                            .background(SonyAlphaPalette.PanelElevated)
                            .border(1.dp, SonyAlphaPalette.AlphaOrange.copy(alpha = 0.65f))
                            .clickable(enabled = !looksState.isBusy, onClick = onUndo)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = activeUndoLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SonyAlphaPalette.AlphaOrange,
                            maxLines = 1,
                        )
                    }
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(CONTROL_HEIGHT)
                            .background(SonyAlphaPalette.PanelElevated)
                            .border(1.dp, SonyAlphaPalette.HairlineBorder)
                            .clickable(enabled = !looksState.isBusy) { actionsMenuExpanded = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More camera actions",
                            modifier = Modifier.size(16.dp),
                            tint = actionTint,
                        )
                    }

                    DropdownMenu(
                        expanded = actionsMenuExpanded,
                        onDismissRequest = { actionsMenuExpanded = false },
                        containerColor = SonyAlphaPalette.PanelDark,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, SonyAlphaPalette.HairlineBorder),
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Check Camera Status",
                                    fontSize = 13.sp,
                                    color = SonyAlphaPalette.TextPrimary,
                                )
                            },
                            onClick = {
                                actionsMenuExpanded = false
                                onRefreshReadiness()
                            },
                        )
                        AlphaDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isProfiles) "Turn Picture Profile Off" else "Reset Camera to ST",
                                    fontSize = 13.sp,
                                    color = SonyAlphaPalette.BusyAmber,
                                )
                            },
                            onClick = {
                                actionsMenuExpanded = false
                                onReset()
                            },
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = looksState.isBusy) {
            AlphaProgressBar()
        }

        AnimatedVisibility(
            visible = looksState.statusText.isNotBlank(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            val accent = if (looksState.statusIsError) SonyAlphaPalette.BusyAmber else SonyAlphaPalette.AlphaOrange
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .background(SonyAlphaPalette.PanelElevated)
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(accent),
                )
                Text(
                    text = looksState.statusText,
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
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
private fun FilterDropdownItem(
    label: String,
    selected: Boolean,
    leadingStar: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (leadingStar) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                        )
                    }
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                    )
                }
                if (selected) {
                    Spacer(modifier = Modifier.width(12.dp))
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = SonyAlphaPalette.AlphaOrange,
                    )
                }
            }
        },
        onClick = onClick,
    )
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
            .background(SonyAlphaPalette.PanelElevated),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(40.dp)
                .background(SonyAlphaPalette.BusyAmber),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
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
        Box(modifier = Modifier.padding(end = 6.dp)) {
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
}
