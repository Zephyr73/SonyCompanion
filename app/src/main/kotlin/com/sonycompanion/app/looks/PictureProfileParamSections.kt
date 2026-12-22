package com.sonycompanion.app.looks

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaSlider
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfileBlackGammaRange
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileDetailBwBalance
import com.sonycompanion.core.model.PictureProfileDetailMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileKneeSensitivity
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.ptp.PictureProfileCameraReadiness
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

private val BLACK_GAMMA_RANGE_LABELS: ImmutableList<String> =
    PictureProfileBlackGammaRange.entries.map { it.label }.toImmutableList()

private val KNEE_MODE_LABELS: ImmutableList<String> =
    PictureProfileKneeMode.entries.map { it.label }.toImmutableList()

private val KNEE_SENSITIVITY_LABELS: ImmutableList<String> =
    PictureProfileKneeSensitivity.entries.map { it.label }.toImmutableList()

private val DETAIL_MODE_LABELS: ImmutableList<String> =
    PictureProfileDetailMode.entries.map { it.label }.toImmutableList()

private val DETAIL_BW_LABELS: ImmutableList<String> =
    PictureProfileDetailBwBalance.entries.map { it.label.replace(" ", "") }.toImmutableList()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UserLutSelectorSection(
    selectedLutIndex: Int,
    onSelectLutIndex: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AlphaSectionLabel("User LUT")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AlphaTabUnderline(
                label = "Keep",
                selected = selectedLutIndex == 0,
                onClick = { onSelectLutIndex(0) },
            )
            for (idx in PictureProfilePreset.MIN_USER_LUT_INDEX..PictureProfilePreset.MAX_USER_LUT_INDEX) {
                AlphaTabUnderline(
                    label = "U$idx",
                    selected = selectedLutIndex == idx,
                    onClick = { onSelectLutIndex(idx) },
                )
            }
        }
        InfoNoteBox(
            "PPLUT1–4 require Movie or S&Q mode and lock Black Level / Gamma / Knee / Color / Detail sliders on camera.",
        )
    }
}

@Composable
internal fun PictureProfileRecipeSections(
    params: PictureProfileParameters,
    onParamsChange: (PictureProfileParameters) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToneAndColorSection(params = params, onParamsChange = onParamsChange)
        BlackGammaSection(params = params, onParamsChange = onParamsChange)
        KneeSection(params = params, onParamsChange = onParamsChange)
        ColorDepthSection(params = params, onParamsChange = onParamsChange)
        DetailSection(params = params, onParamsChange = onParamsChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToneAndColorSection(
    params: PictureProfileParameters,
    onParamsChange: (PictureProfileParameters) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(true) }
    val gammaOptions = remember(params.gamma) {
        PictureProfileGamma.entries.filter { !it.isLegacyOnly || it == params.gamma }.toImmutableList()
    }
    val colorOptions = remember(params.gamma) {
        PictureProfileColorMode.entriesForGamma(params.gamma).toImmutableList()
    }
    CollapsibleParamSection(
        title = "Tone, Gamma & Color",
        summary = "${params.gamma.label} • ${params.colorMode.label}",
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        AlphaSlider(
            label = "Black Level",
            value = params.blackLevel,
            range = PictureProfileParameters.BLACK_LEVEL_MIN..PictureProfileParameters.BLACK_LEVEL_MAX,
            onValueChange = { onParamsChange(params.copy(blackLevel = it)) },
        )
        AlphaSectionLabel("Gamma")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            gammaOptions.forEach { gamma ->
                AlphaTabUnderline(
                    label = gamma.label,
                    selected = params.gamma == gamma,
                    onClick = { onParamsChange(params.copy(gamma = gamma)) },
                )
            }
        }
        AlphaSectionLabel("Color Mode")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            colorOptions.forEach { mode ->
                AlphaTabUnderline(
                    label = mode.label,
                    selected = params.colorMode == mode,
                    onClick = { onParamsChange(params.copy(colorMode = mode)) },
                )
            }
        }
        AlphaSlider(
            label = "Saturation",
            value = params.saturation,
            range = PictureProfileParameters.SATURATION_MIN..PictureProfileParameters.SATURATION_MAX,
            onValueChange = { onParamsChange(params.copy(saturation = it)) },
        )
        AlphaSlider(
            label = "Color Phase",
            value = params.colorPhase,
            range = PictureProfileParameters.SIGNED_7_MIN..PictureProfileParameters.SIGNED_7_MAX,
            onValueChange = { onParamsChange(params.copy(colorPhase = it)) },
        )
    }
}

@Composable
private fun BlackGammaSection(
    params: PictureProfileParameters,
    onParamsChange: (PictureProfileParameters) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val levelText = if (params.gamma.isHlg) "0 (HLG)" else CreativeLookPreset.formatSigned(params.blackGammaLevel)
    CollapsibleParamSection(
        title = "Black Gamma",
        summary = "${params.blackGammaRange.label} • $levelText",
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        AlphaSectionLabel("Range")
        val ranges = PictureProfileBlackGammaRange.entries
        AlphaSegmentedToggle(
            options = BLACK_GAMMA_RANGE_LABELS,
            selectedIndex = ranges.indexOf(params.blackGammaRange).coerceAtLeast(0),
            onSelect = { idx -> onParamsChange(params.copy(blackGammaRange = ranges[idx])) },
        )
        AlphaSlider(
            label = "Level",
            value = if (params.gamma.isHlg) 0 else params.blackGammaLevel,
            range = PictureProfileParameters.SIGNED_7_MIN..PictureProfileParameters.SIGNED_7_MAX,
            enabled = !params.gamma.isHlg,
            onValueChange = { onParamsChange(params.copy(blackGammaLevel = it)) },
        )
        if (params.gamma.isHlg) {
            InfoNoteBox("Black Gamma Level is locked to 0 by the camera while using HLG gamma.")
        }
    }
}

@Composable
private fun KneeSection(
    params: PictureProfileParameters,
    onParamsChange: (PictureProfileParameters) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val summary = if (params.kneeMode == PictureProfileKneeMode.AUTO) {
        "Auto • ${PictureProfileParameters.formatKneePoint(params.kneeAutoMaxPoint)}"
    } else {
        val slopeText = if (params.kneeManualSlope == 5) "Off" else CreativeLookPreset.formatSigned(params.kneeManualSlope)
        "${PictureProfileParameters.formatKneePoint(params.kneeManualPoint)} / $slopeText"
    }
    CollapsibleParamSection(
        title = "Knee",
        summary = summary,
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        AlphaSectionLabel("Mode")
        val modes = PictureProfileKneeMode.entries
        AlphaSegmentedToggle(
            options = KNEE_MODE_LABELS,
            selectedIndex = modes.indexOf(params.kneeMode).coerceAtLeast(0),
            onSelect = { idx -> onParamsChange(params.copy(kneeMode = modes[idx])) },
        )
        if (params.gamma.disablesAutoKnee && params.kneeMode == PictureProfileKneeMode.AUTO) {
            InfoNoteBox("On ${params.gamma.label} gamma, Knee Auto is disabled by the camera. Switch to Manual to shape highlights.")
        }
        if (params.kneeMode == PictureProfileKneeMode.AUTO) {
            AlphaSlider(
                label = "Max Point",
                value = params.kneeAutoMaxPoint,
                range = PictureProfileParameters.KNEE_AUTO_MIN..PictureProfileParameters.KNEE_AUTO_MAX,
                stepSize = PictureProfileParameters.KNEE_STEP,
                showStepButtons = true,
                valueFormatter = PictureProfileParameters::formatKneePoint,
                onValueChange = { onParamsChange(params.copy(kneeAutoMaxPoint = it)) },
            )
            AlphaSectionLabel("Sensitivity")
            val sens = PictureProfileKneeSensitivity.entries
            AlphaSegmentedToggle(
                options = KNEE_SENSITIVITY_LABELS,
                selectedIndex = sens.indexOf(params.kneeAutoSensitivity).coerceAtLeast(0),
                onSelect = { idx -> onParamsChange(params.copy(kneeAutoSensitivity = sens[idx])) },
            )
        } else {
            AlphaSlider(
                label = "Manual Point",
                value = params.kneeManualPoint,
                range = PictureProfileParameters.KNEE_MANUAL_MIN..PictureProfileParameters.KNEE_MANUAL_MAX,
                stepSize = PictureProfileParameters.KNEE_STEP,
                showStepButtons = true,
                valueFormatter = PictureProfileParameters::formatKneePoint,
                onValueChange = { onParamsChange(params.copy(kneeManualPoint = it)) },
            )
            AlphaSlider(
                label = "Manual Slope",
                value = params.kneeManualSlope,
                range = PictureProfileParameters.KNEE_SLOPE_MIN..PictureProfileParameters.KNEE_SLOPE_MAX,
                showStepButtons = true,
                valueFormatter = { if (it == 5) "+5 (Off)" else CreativeLookPreset.formatSigned(it) },
                onValueChange = { onParamsChange(params.copy(kneeManualSlope = it)) },
            )
        }
    }
}

@Composable
private fun ColorDepthSection(
    params: PictureProfileParameters,
    onParamsChange: (PictureProfileParameters) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val activeSummary = remember(params) {
        if (params.hasAnyColorDepth()) {
            listOf(
                "R" to params.colorDepthRed,
                "G" to params.colorDepthGreen,
                "B" to params.colorDepthBlue,
                "C" to params.colorDepthCyan,
                "M" to params.colorDepthMagenta,
                "Y" to params.colorDepthYellow,
            ).filter { it.second != 0 }.joinToString(" ") { "${it.first}${CreativeLookPreset.formatSigned(it.second)}" }
        } else {
            "All 0"
        }
    }
    val range = PictureProfileParameters.SIGNED_7_MIN..PictureProfileParameters.SIGNED_7_MAX
    CollapsibleParamSection(
        title = "Color Depth (6-Channel)",
        summary = activeSummary,
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        AlphaSlider("Red (R)", params.colorDepthRed, range, showStepButtons = true) {
            onParamsChange(params.copy(colorDepthRed = it))
        }
        AlphaSlider("Green (G)", params.colorDepthGreen, range, showStepButtons = true) {
            onParamsChange(params.copy(colorDepthGreen = it))
        }
        AlphaSlider("Blue (B)", params.colorDepthBlue, range, showStepButtons = true) {
            onParamsChange(params.copy(colorDepthBlue = it))
        }
        AlphaSlider("Cyan (C)", params.colorDepthCyan, range, showStepButtons = true) {
            onParamsChange(params.copy(colorDepthCyan = it))
        }
        AlphaSlider("Magenta (M)", params.colorDepthMagenta, range, showStepButtons = true) {
            onParamsChange(params.copy(colorDepthMagenta = it))
        }
        AlphaSlider("Yellow (Y)", params.colorDepthYellow, range, showStepButtons = true) {
            onParamsChange(params.copy(colorDepthYellow = it))
        }
    }
}

@Composable
private fun DetailSection(
    params: PictureProfileParameters,
    onParamsChange: (PictureProfileParameters) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val summary = "${CreativeLookPreset.formatSigned(params.detailLevel)} • ${params.detailAdjustMode.label}"
    CollapsibleParamSection(
        title = "Detail",
        summary = summary,
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        AlphaSlider(
            label = "Level",
            value = params.detailLevel,
            range = PictureProfileParameters.SIGNED_7_MIN..PictureProfileParameters.SIGNED_7_MAX,
            showStepButtons = true,
            onValueChange = { onParamsChange(params.copy(detailLevel = it)) },
        )
        AlphaSectionLabel("Adjust Mode")
        val modes = PictureProfileDetailMode.entries
        AlphaSegmentedToggle(
            options = DETAIL_MODE_LABELS,
            selectedIndex = modes.indexOf(params.detailAdjustMode).coerceAtLeast(0),
            onSelect = { idx -> onParamsChange(params.copy(detailAdjustMode = modes[idx])) },
        )
        if (params.detailAdjustMode == PictureProfileDetailMode.MANUAL) {
            AlphaSlider(
                label = "V/H Balance",
                value = params.detailVhBalance,
                range = PictureProfileParameters.DETAIL_VH_MIN..PictureProfileParameters.DETAIL_VH_MAX,
                showStepButtons = true,
                onValueChange = { onParamsChange(params.copy(detailVhBalance = it)) },
            )
            AlphaSectionLabel("B/W Balance")
            val bwBalances = PictureProfileDetailBwBalance.entries
            AlphaSegmentedToggle(
                options = DETAIL_BW_LABELS,
                selectedIndex = bwBalances.indexOf(params.detailBwBalance).coerceAtLeast(0),
                onSelect = { idx -> onParamsChange(params.copy(detailBwBalance = bwBalances[idx])) },
            )
            AlphaSlider(
                label = "Limit",
                value = params.detailLimit,
                range = 0..PictureProfileParameters.SIGNED_7_MAX,
                showStepButtons = true,
                onValueChange = { onParamsChange(params.copy(detailLimit = it)) },
            )
            AlphaSlider(
                label = "Crispening",
                value = params.detailCrispening,
                range = 0..PictureProfileParameters.SIGNED_7_MAX,
                showStepButtons = true,
                onValueChange = { onParamsChange(params.copy(detailCrispening = it)) },
            )
            AlphaSlider(
                label = "Hi-Light Detail",
                value = params.detailHiLight,
                range = 0..PictureProfileParameters.DETAIL_HILIGHT_MAX,
                showStepButtons = true,
                onValueChange = { onParamsChange(params.copy(detailHiLight = it)) },
            )
        }
    }
}

@Composable
private fun CollapsibleParamSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                color = if (expanded) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = summary,
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextMuted,
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = SonyAlphaPalette.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.ObsidianBg)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun EditorReadinessNotice(
    slot: PictureProfileSlot,
    readiness: PictureProfileCameraReadiness?,
    onCheckReadiness: (() -> Unit)?,
) {
    val blocker = readiness?.blockerFor(slot) ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelElevated)
            .border(1.dp, SonyAlphaPalette.BusyAmber)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = blocker.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = SonyAlphaPalette.BusyAmber,
            )
            if (onCheckReadiness != null) {
                AlphaTextLink(text = "Refresh", onClick = onCheckReadiness)
            }
        }
        Text(text = blocker.fixHint, fontSize = 11.sp, color = SonyAlphaPalette.TextMuted)
    }
}

@Composable
internal fun InfoNoteBox(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = SonyAlphaPalette.TextMuted,
        modifier = Modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelElevated)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .padding(10.dp),
    )
}
