package com.sonycompanion.app.looks

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaInputField
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSlider
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.LookPaletteComparisonStrip
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlin.math.roundToInt

/**
 * Shared White Balance mode, Kelvin, and A-B / G-M shift editor section reused across
 * both [CreativeLookEditorDialog] and [PictureProfileEditorDialog].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhiteBalanceEditorSection(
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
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
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var baseLook by rememberSaveable(initial.id) { mutableStateOf(initial.baseLook) }
    var slot by rememberSaveable(initial.id) { mutableStateOf(initial.targetSlot) }
    var contrast by rememberSaveable(initial.id) { mutableIntStateOf(initial.contrast) }
    var highlights by rememberSaveable(initial.id) { mutableIntStateOf(initial.highlights) }
    var shadows by rememberSaveable(initial.id) { mutableIntStateOf(initial.shadows) }
    var fade by rememberSaveable(initial.id) { mutableIntStateOf(initial.fade) }
    var saturation by rememberSaveable(initial.id) { mutableIntStateOf(initial.saturation) }
    var sharpness by rememberSaveable(initial.id) { mutableIntStateOf(initial.sharpness) }
    var sharpnessRange by rememberSaveable(initial.id) { mutableIntStateOf(initial.sharpnessRange) }
    var clarity by rememberSaveable(initial.id) { mutableIntStateOf(initial.clarity) }
    var wbMode by rememberSaveable(initial.id) { mutableStateOf(initial.effectiveWbMode) }
    var wbKelvin by rememberSaveable(initial.id) { mutableIntStateOf(initial.whiteBalanceKelvin) }
    var wbAb by rememberSaveable(initial.id) { mutableDoubleStateOf(initial.wbShiftAmberBlue) }
    var wbGm by rememberSaveable(initial.id) { mutableDoubleStateOf(initial.wbShiftGreenMagenta) }
    var notes by rememberSaveable(initial.id) { mutableStateOf(initial.notes) }

    val livePreset = remember(
        initial,
        name,
        baseLook,
        slot,
        contrast,
        highlights,
        shadows,
        fade,
        saturation,
        sharpness,
        sharpnessRange,
        clarity,
        wbMode,
        wbKelvin,
        wbAb,
        wbGm,
        notes,
    ) {
        initial.copy(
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
    }

    AlphaModal(
        title = if (initial.name == "New Look" || initial.name.isBlank()) "New Look" else "Edit Look",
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
                label = "Name",
                placeholder = "e.g. Classic Chrome",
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
                label = "Notes",
                placeholder = "Optional recipe notes",
                value = notes,
                onValueChange = { notes = it },
                singleLine = false,
            )
        }
    }
}
