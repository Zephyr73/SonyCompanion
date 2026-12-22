package com.sonycompanion.app.looks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaStatusBadge
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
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

@Composable
internal fun PresetFilterBar(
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AlphaTabUnderline(
                label = "All ($totalCount)",
                selected = !favoriteSelected && selectedCategory == null,
                onClick = onSelectAll,
            )
            AlphaTabUnderline(
                label = "Favorites",
                selected = favoriteSelected,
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
        if (showBottomDivider) {
            AlphaDivider()
        }
    }
}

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
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
internal fun LookPresetRow(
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
            if (preset.contrast != 0) add("Contrast" to CreativeLookPreset.formatSigned(preset.contrast))
            if (preset.highlights != 0) add("Highlights" to CreativeLookPreset.formatSigned(preset.highlights))
            if (preset.shadows != 0) add("Shadows" to CreativeLookPreset.formatSigned(preset.shadows))
            if (preset.fade != 0) add("Fade" to "+${preset.fade}")
            if (preset.saturation != 0) add("Sat" to CreativeLookPreset.formatSigned(preset.saturation))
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
internal fun PictureProfilePresetRow(
    profile: PictureProfilePreset,
    isApplied: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onApply: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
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
            emptyList()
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
            }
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
                modifier = Modifier.weight(1.0f),
            )
            PresetSpecCell(
                label = middleLabel,
                value = middleValue,
                highlighted = isCustom,
                modifier = Modifier.weight(1.1f),
            )
            PresetSpecCell(
                label = "WHITE BAL",
                value = wbSpec,
                highlighted = false,
                modifier = Modifier.weight(0.9f),
            )
        }

        if (profile.slot != PictureProfileSlot.OFF && !profile.slot.isLutSlot) {
            PictureProfilePaletteComparisonStrip(
                preset = profile,
                compact = true,
            )
        }

        if (isCustom && paramPills.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                paramPills.forEach { (param, valText) ->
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
        } else {
            Text(
                text = if (isCustom) "Custom recipe (default slider values)" else profile.slot.defaultSummary,
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }

        val tags = buildList {
            if (profile.slot.requiresMovieOrSnq) add("MOVIE ONLY" to SonyAlphaPalette.BusyAmber)
            if (profile.slot.isLogPreset) add("CHECK CAMERA" to SonyAlphaPalette.BusyAmber)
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
