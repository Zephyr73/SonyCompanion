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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaInputField
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaSlider
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.PictureProfilePaletteComparisonStrip
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyToggleSwitch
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
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.Json

private val ppSaverJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private val PictureProfileParametersSaver: Saver<PictureProfileParameters, String> = Saver(
    save = { ppSaverJson.encodeToString(it) },
    restore = { raw ->
        runCatching { ppSaverJson.decodeFromString<PictureProfileParameters>(raw) }
            .getOrDefault(PictureProfileParameters())
    },
)

/**
 * Full Sony Alpha Picture Profile editor supporting slot selection (`0xD23F`),
 * PPLUT User LUT selection (`0xD0CC`), all 25 sub-parameters (`0xD0E0`–`0xD0F8`),
 * and White Balance (`0x5005` / `0xD20F` / `0xD21C` / `0xD210`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PictureProfileEditorDialog(
    initial: PictureProfilePreset,
    onDismiss: () -> Unit,
    onSave: (PictureProfilePreset) -> Unit,
    onSaveAndApply: (PictureProfilePreset) -> Unit,
    readiness: PictureProfileCameraReadiness? = null,
    onCheckReadiness: (() -> Unit)? = null,
) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var slot by rememberSaveable(initial.id) { mutableStateOf(initial.slot) }
    var customizeParams by rememberSaveable(initial.id) { mutableStateOf(initial.customizeParameters) }
    var params by rememberSaveable(initial.id, stateSaver = PictureProfileParametersSaver) {
        mutableStateOf(initial.parameters.clamped())
    }
    var userLutIndex by rememberSaveable(initial.id) { mutableIntStateOf(initial.userLutIndex ?: 0) }
    var wbMode by rememberSaveable(initial.id) { mutableStateOf(initial.wbMode) }
    var wbKelvin by rememberSaveable(initial.id) { mutableIntStateOf(initial.whiteBalanceKelvin) }
    var wbAb by rememberSaveable(initial.id) { mutableDoubleStateOf(initial.wbShiftAmberBlue) }
    var wbGm by rememberSaveable(initial.id) { mutableDoubleStateOf(initial.wbShiftGreenMagenta) }
    var notes by rememberSaveable(initial.id) { mutableStateOf(initial.notes) }

    val liveProfile = initial.copy(
        name = name.ifBlank { "Untitled Profile" },
        slot = slot,
        customizeParameters = customizeParams && slot != PictureProfileSlot.OFF && !slot.isLutSlot,
        parameters = params,
        userLutIndex = userLutIndex.takeIf { slot.isLutSlot && it in 1..PictureProfilePreset.MAX_USER_LUT_INDEX },
        wbMode = wbMode,
        whiteBalanceKelvin = wbKelvin,
        wbShiftAmberBlue = wbAb,
        wbShiftGreenMagenta = wbGm,
        notes = notes,
    ).clamped()

    val subtitle = when {
        slot.isLutSlot && liveProfile.userLutIndex != null -> "User LUT ${liveProfile.userLutIndex} • Movie / S&Q"
        liveProfile.customizeParameters -> "${liveProfile.parameters.gamma.label} • ${liveProfile.parameters.colorMode.label}"
        else -> slot.defaultSummary
    }

    AlphaModal(
        title = "Picture Profile Studio",
        onDismiss = onDismiss,
        dismissOnClickOutside = false,
        modifier = Modifier.fillMaxHeight(0.90f),
        headerExtra = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${slot.code} — ${slot.label}",
                        fontSize = 13.sp,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = SonyAlphaPalette.TextPrimary,
                    )
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        color = SonyAlphaPalette.TextMuted,
                    )
                }
                if (slot != PictureProfileSlot.OFF && !slot.isLutSlot) {
                    PictureProfilePaletteComparisonStrip(
                        preset = liveProfile,
                        compact = false,
                    )
                }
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

            AlphaSectionLabel("Picture Profile Slot")
            val knownSupported = readiness?.supportedSlots.orEmpty()
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PictureProfileSlot.entries.forEach { candidate ->
                    val isUnsupported = knownSupported.isNotEmpty() && candidate !in knownSupported
                    AlphaTabUnderline(
                        label = candidate.code,
                        selected = slot == candidate,
                        modifier = Modifier.alpha(if (isUnsupported) 0.38f else 1f),
                        onClick = { slot = candidate },
                    )
                }
            }
            EditorReadinessNotice(
                slot = slot,
                readiness = readiness,
                onCheckReadiness = onCheckReadiness,
            )

            if (slot.isLutSlot) {
                UserLutSelectorSection(
                    selectedLutIndex = userLutIndex,
                    onSelectLutIndex = { userLutIndex = it },
                )
            } else if (slot != PictureProfileSlot.OFF) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelElevated)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Customize Parameters",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        Text(
                            text = if (customizeParams) {
                                "Gamma, Color, Knee & Detail"
                            } else {
                                "Only switches ${slot.code} + optional WB"
                            },
                            fontSize = 11.sp,
                            color = SonyAlphaPalette.TextMuted,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (customizeParams) {
                            AlphaTextLink(
                                text = "Slot Defaults",
                                onClick = { params = PictureProfileParameters.defaultsForSlot(slot) },
                            )
                        }
                        SonyToggleSwitch(
                            checked = customizeParams,
                            onCheckedChange = { customizeParams = it },
                        )
                    }
                }

                if (customizeParams) {
                    PictureProfileRecipeSections(
                        params = params,
                        onParamsChange = { params = it.clamped() },
                    )
                }
            } else {
                InfoNoteBox("Picture Profile Off re-enables Creative Look, DRO, and Auto HDR on the camera.")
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserLutSelectorSection(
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
private fun PictureProfileRecipeSections(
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
    val gammaOptions = PictureProfileGamma.entries.filter { !it.isLegacyOnly || it == params.gamma }
    val colorOptions = PictureProfileColorMode.entriesForGamma(params.gamma)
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
            options = ranges.map { it.label }.toImmutableList(),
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
            options = persistentListOf(modes[0].label, modes[1].label),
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
                options = sens.map { it.label }.toImmutableList(),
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
    val activeSummary = if (params.hasAnyColorDepth()) {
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
            options = persistentListOf(modes[0].label, modes[1].label),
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
                options = bwBalances.map { it.label.replace(" ", "") }.toImmutableList(),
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
private fun EditorReadinessNotice(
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
private fun InfoNoteBox(text: String) {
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
