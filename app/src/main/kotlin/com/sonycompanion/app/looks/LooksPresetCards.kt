package com.sonycompanion.app.looks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaStatusIndicator
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.LookPaletteComparisonStrip
import com.sonycompanion.app.PictureProfilePaletteComparisonStrip
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun PresetEmptyState(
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
internal fun PresetCardShell(
    title: String,
    isApplied: Boolean,
    isFavorite: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    showEndDivider: Boolean = false,
    footerStart: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val accentStripeColor = if (isApplied) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.ObsidianBg
    val dividerColor = SonyAlphaPalette.SubtleDivider

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isApplied) SonyAlphaPalette.PanelDark else SonyAlphaPalette.ObsidianBg)
            .drawBehind {
                val borderPx = 1.dp.toPx()
                drawRect(
                    color = accentStripeColor,
                    size = Size(width = 3.dp.toPx(), height = size.height),
                )
                drawLine(
                    color = dividerColor,
                    start = Offset(0f, size.height - borderPx / 2f),
                    end = Offset(size.width, size.height - borderPx / 2f),
                    strokeWidth = borderPx,
                )
                if (showEndDivider) {
                    drawLine(
                        color = dividerColor,
                        start = Offset(size.width - borderPx / 2f, 0f),
                        end = Offset(size.width - borderPx / 2f, size.height),
                        strokeWidth = borderPx,
                    )
                }
            }
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
                    fontSize = 15.sp,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = SonyAlphaPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                )
                if (isApplied) {
                    AlphaStatusIndicator(text = "Applied", accentColor = SonyAlphaPalette.AlphaOrange)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlphaIconButton(
                    icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (isFavorite) "Unfavorite" else "Favorite",
                    tint = if (isFavorite) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                    onClick = onToggleFavorite,
                )
                Box {
                    AlphaIconButton(
                        icon = Icons.Default.MoreVert,
                        contentDescription = "Preset actions",
                        tint = SonyAlphaPalette.TextMuted,
                        onClick = { menuExpanded = true },
                    )
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = SonyAlphaPalette.PanelDark,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, SonyAlphaPalette.HairlineBorder),
                    ) {
                        DropdownMenuItem(
                            text = { Text("Edit", fontSize = 13.sp, fontFamily = InterFontFamily, color = SonyAlphaPalette.TextPrimary) },
                            onClick = {
                                menuExpanded = false
                                onClick()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Duplicate", fontSize = 13.sp, fontFamily = InterFontFamily, color = SonyAlphaPalette.TextPrimary) },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        AlphaDivider()
                        DropdownMenuItem(
                            text = { Text("Delete", fontSize = 13.sp, fontFamily = InterFontFamily, color = SonyAlphaPalette.AlertRed) },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                footerStart?.invoke()
            }
            AlphaButton(
                text = if (isApplied) "Reapply" else "Apply",
                primary = false,
                enabled = !isBusy,
                onClick = onApply,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LookPresetRow(
    preset: CreativeLookPreset,
    isApplied: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    showEndDivider: Boolean = false,
) {
    val activeAdjustments = remember(preset) {
        buildList {
            if (preset.contrast != 0) add("Contrast" to CreativeLookPreset.formatSigned(preset.contrast))
            if (preset.highlights != 0) add("Highlights" to CreativeLookPreset.formatSigned(preset.highlights))
            if (preset.shadows != 0) add("Shadows" to CreativeLookPreset.formatSigned(preset.shadows))
            if (preset.fade != 0) add("Fade" to "+${preset.fade}")
            if (preset.saturation != 0) add("Sat" to CreativeLookPreset.formatSigned(preset.saturation))
            if (preset.sharpness != 0 && preset.sharpness != 3) add("Sharp" to preset.sharpness.toString())
            if (preset.clarity != 0) add("Clarity" to "+${preset.clarity}")
        }.toImmutableList()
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
        showEndDivider = showEndDivider,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresetSpecCell(
                label = "BASE LOOK",
                value = "${preset.baseLook.code} (${preset.baseLook.label})",
                highlighted = true,
                modifier = Modifier.weight(1.1f),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.SubtleDivider),
            )
            PresetSpecCell(
                label = "SLOT",
                value = slotSpec,
                highlighted = false,
                modifier = Modifier.weight(0.8f),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.SubtleDivider),
            )
            PresetSpecCell(
                label = "WHITE BAL",
                value = wbSpec,
                highlighted = false,
                modifier = Modifier.weight(1f),
            )
        }

        LookPaletteComparisonStrip(preset = preset, compact = true)

        if (activeAdjustments.isNotEmpty()) {
            PresetAdjustmentsFlowRow(items = activeAdjustments)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PictureProfilePresetRow(
    profile: PictureProfilePreset,
    isApplied: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    showEndDivider: Boolean = false,
) {
    val isCustom = profile.customizeParameters &&
        profile.slot != PictureProfileSlot.OFF &&
        !profile.slot.isLutSlot
    val wbSpec = remember(profile) {
        PictureProfilePreset.formatWhiteBalanceSummary(
            wbMode = profile.wbMode,
            kelvin = profile.whiteBalanceKelvin,
            abShift = profile.wbShiftAmberBlue,
            gmShift = profile.wbShiftGreenMagenta,
        )
    }
    val middleLabel = if (isCustom) "GAMMA / COLOR" else "MODE REQ"
    val middleValue = when {
        isCustom -> "${profile.parameters.gamma.label} / ${profile.parameters.colorMode.label}"
        profile.slot.requiresMovieOrSnq && profile.userLutIndex != null -> "User LUT ${profile.userLutIndex}"
        profile.slot.requiresMovieOrSnq -> "Movie / S&Q"
        profile.slot == PictureProfileSlot.OFF -> "All (non-Auto)"
        else -> "P/A/S/M • Movie"
    }
    val paramPills = remember(profile) {
        if (!isCustom) {
            kotlinx.collections.immutable.persistentListOf()
        } else {
            val p = profile.parameters
            buildList {
                if (p.blackLevel != 0) add("Black" to CreativeLookPreset.formatSigned(p.blackLevel))
                if (p.saturation != 0) add("Sat" to CreativeLookPreset.formatSigned(p.saturation))
                if (p.colorPhase != 0) add("Phase" to CreativeLookPreset.formatSigned(p.colorPhase))
                if (p.detailLevel != 0) add("Detail" to CreativeLookPreset.formatSigned(p.detailLevel))
                if (p.hasAnyColorDepth()) add("Depth" to "Custom")
                if (p.kneeMode == PictureProfileKneeMode.MANUAL) {
                    add("Knee" to PictureProfileParameters.formatKneePoint(p.kneeManualPoint))
                }
            }.toImmutableList()
        }
    }

    val tags = remember(profile.slot) {
        buildList {
            if (profile.slot.requiresMovieOrSnq) add("Movie / S&Q only" to SonyAlphaPalette.BusyAmber)
            if (profile.slot.isLogPreset) add("Check camera" to SonyAlphaPalette.BusyAmber)
        }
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
        showEndDivider = showEndDivider,
        footerStart = if (tags.isNotEmpty()) {
            {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tags.forEach { (label, color) ->
                        AlphaStatusIndicator(text = label, accentColor = color)
                    }
                }
            }
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresetSpecCell(
                label = "PROFILE",
                value = "${profile.slot.code} (${profile.slot.label})",
                highlighted = true,
                modifier = Modifier.weight(1.05f),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.SubtleDivider),
            )
            PresetSpecCell(
                label = middleLabel,
                value = middleValue,
                highlighted = isCustom,
                modifier = Modifier.weight(1.2f),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.SubtleDivider),
            )
            PresetSpecCell(
                label = "WHITE BAL",
                value = wbSpec,
                highlighted = false,
                modifier = Modifier.weight(0.85f),
            )
        }

        if (profile.slot != PictureProfileSlot.OFF && !profile.slot.isLutSlot) {
            PictureProfilePaletteComparisonStrip(
                preset = profile,
                compact = true,
            )
        }

        if (isCustom && paramPills.isNotEmpty()) {
            PresetAdjustmentsFlowRow(items = paramPills)
        } else if (!isCustom && profile.slot.defaultSummary.isNotBlank()) {
            Text(
                text = profile.slot.defaultSummary,
                fontSize = 12.sp,
                fontFamily = InterFontFamily,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetAdjustmentsFlowRow(items: ImmutableList<Pair<String, String>>) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { (param, valText) ->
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
            lineHeight = 14.sp,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            color = if (highlighted) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextPrimary.copy(alpha = 0.9f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}
