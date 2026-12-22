package com.sonycompanion.app.looks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.PictureProfilePaletteComparisonStrip
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyToggleSwitch
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.SonyJson
import com.sonycompanion.core.ptp.PictureProfileCameraReadiness

private val PictureProfileParametersSaver: Saver<PictureProfileParameters, String> = Saver(
    save = { SonyJson.Default.encodeToString(it) },
    restore = { raw ->
        runCatching { SonyJson.Default.decodeFromString<PictureProfileParameters>(raw) }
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

    val liveProfile = remember(
        initial,
        name,
        slot,
        customizeParams,
        params,
        userLutIndex,
        wbMode,
        wbKelvin,
        wbAb,
        wbGm,
        notes,
    ) {
        initial.copy(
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
    }

    val subtitle = when {
        slot.isLutSlot && liveProfile.userLutIndex != null -> "User LUT ${liveProfile.userLutIndex} • Movie / S&Q"
        liveProfile.customizeParameters -> "${liveProfile.parameters.gamma.label} • ${liveProfile.parameters.colorMode.label}"
        else -> slot.defaultSummary
    }

    AlphaModal(
        title = if (initial.name == "New Profile" || initial.name.isBlank()) "New Profile" else "Edit Profile",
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
                label = "Name",
                placeholder = "e.g. S-Cinetone Portrait",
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
                label = "Notes",
                placeholder = "Optional profile notes",
                value = notes,
                onValueChange = { notes = it },
                singleLine = false,
            )
        }
    }
}
