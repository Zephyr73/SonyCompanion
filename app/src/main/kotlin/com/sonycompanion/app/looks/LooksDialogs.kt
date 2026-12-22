package com.sonycompanion.app.looks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileBlockerCode

internal enum class LookConnectionWarning {
    WIFI_NOT_CONNECTED,
}

internal data class PendingDeleteTarget(
    val title: String,
    val subtitle: String,
    val onConfirm: () -> Unit,
)

@Composable
internal fun PresetConnectionWarningModal(
    sectionLabel: String,
    warning: LookConnectionWarning,
    onDismiss: () -> Unit,
    onNavigateToCamera: () -> Unit,
) {
    when (warning) {
        LookConnectionWarning.WIFI_NOT_CONNECTED -> Unit
    }
    AlphaModal(
        title = "Wi-Fi Not Connected",
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Go to Connect", primary = true, onClick = onNavigateToCamera)
            }
        },
    ) {
        Text(
            text = "Connect to your camera over Wi-Fi on the Connect tab first before applying or importing $sectionLabel.",
            fontSize = 13.sp,
            color = SonyAlphaPalette.TextPrimary,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
internal fun PresetResetConfirmModal(
    isProfile: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlphaModal(
        title = if (isProfile) "Turn Picture Profile Off" else "Reset Camera to ST",
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(
                    text = if (isProfile) "Turn PP Off" else "Reset to ST (0)",
                    primary = true,
                    onClick = onConfirm,
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (isProfile) {
                    "Turns Picture Profile Off (0xD23F = 0) and restores White Balance to AWB (A0 / G0), re-enabling Creative Look."
                } else {
                    "Resets your camera's active Creative Look to Standard (ST) with tonal sliders at 0 and White Balance at AWB (A0 / G0)."
                },
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
            )
            Text(
                text = "Use Undo instead if you only want to return to the settings active before your last Apply.",
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@Composable
internal fun PresetDeleteConfirmModal(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlphaModal(
        title = "Delete Preset?",
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlphaTextLink(text = "Cancel", onClick = onDismiss)
                Spacer(modifier = Modifier.width(8.dp))
                AlphaButton(text = "Delete", primary = true, onClick = onConfirm)
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Delete \"$title\" ($subtitle)?",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
            )
            Text(
                text = "This removes the preset from your saved library on this device.",
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PictureProfileBlockerModal(
    blocker: PictureProfileBlocker,
    onDismiss: () -> Unit,
    canRetry: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onDisablePpAndRetry: (() -> Unit)? = null,
    onDisableHlgAndRetry: (() -> Unit)? = null,
    onPickFallbackSlot: ((PictureProfileSlot) -> Unit)? = null,
) {
    val fallbackSlots = blocker.supportedSlots.filter { it != PictureProfileSlot.OFF }
    var showDetails by remember(blocker) { mutableStateOf(false) }

    AlphaModal(
        title = blocker.title,
        onDismiss = onDismiss,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    blocker.code == PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE &&
                        blocker.canDisablePictureProfile &&
                        onDisablePpAndRetry != null -> {
                        AlphaTextLink(text = "Cancel", onClick = onDismiss)
                        Spacer(modifier = Modifier.width(8.dp))
                        AlphaButton(
                            text = "Turn Off PP & Apply",
                            primary = true,
                            onClick = onDisablePpAndRetry,
                        )
                    }
                    blocker.code == PictureProfileBlockerCode.HLG_STILL_ACTIVE &&
                        blocker.canDisableHlgStill &&
                        onDisableHlgAndRetry != null -> {
                        AlphaTextLink(text = "Cancel", onClick = onDismiss)
                        Spacer(modifier = Modifier.width(8.dp))
                        AlphaButton(
                            text = "Turn Off HLG & Apply",
                            primary = true,
                            onClick = onDisableHlgAndRetry,
                        )
                    }
                    canRetry &&
                        onRetry != null &&
                        blocker.code != PictureProfileBlockerCode.SLOT_NOT_AVAILABLE -> {
                        AlphaTextLink(text = "Close", onClick = onDismiss)
                        Spacer(modifier = Modifier.width(8.dp))
                        AlphaButton(
                            text = "Retry",
                            primary = true,
                            onClick = onRetry,
                        )
                    }
                    else -> {
                        AlphaButton(text = "Got It", primary = true, onClick = onDismiss)
                    }
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = blocker.message,
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelElevated)
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AlphaSectionLabel("How to Fix")
                Text(
                    text = blocker.fixHint,
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextPrimary,
                )
            }
            if (blocker.code == PictureProfileBlockerCode.SLOT_NOT_AVAILABLE &&
                fallbackSlots.isNotEmpty() &&
                onPickFallbackSlot != null
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SonyAlphaPalette.PanelDark)
                        .border(1.dp, SonyAlphaPalette.HairlineBorder)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AlphaSectionLabel("Choose Another Slot")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        fallbackSlots.forEach { fallback ->
                            AlphaTabUnderline(
                                label = fallback.code,
                                selected = false,
                                onClick = { onPickFallbackSlot(fallback) },
                            )
                        }
                    }
                }
            }
            if (blocker.rawDetail.isNotBlank()) {
                AlphaTextLink(
                    text = if (showDetails) "Hide details" else "Technical details",
                    onClick = { showDetails = !showDetails },
                )
                if (showDetails) {
                    Text(
                        text = blocker.rawDetail,
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.TextMuted,
                    )
                }
            }
        }
    }
}
