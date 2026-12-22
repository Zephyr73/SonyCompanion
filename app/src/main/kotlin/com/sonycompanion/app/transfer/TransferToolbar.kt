package com.sonycompanion.app.transfer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaProgressBar
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.MediaGroupBy
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyTelemetryStyle
import com.sonycompanion.app.TransferMethod
import com.sonycompanion.app.TransferUiState
import java.text.NumberFormat
import java.util.Locale

@Composable
internal fun TransferTopToolbar(
    state: TransferUiState,
    filteredCount: Int,
    isMultiSelect: Boolean,
    onScanClick: () -> Unit,
    onToggleSelectMode: () -> Unit,
    onOpenSettings: () -> Unit,
    onGroupByChange: (MediaGroupBy) -> Unit,
    onToggleSortOrder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasMedia = filteredCount > 0 || state.items.isNotEmpty()
    val notice = resolveTransferNotice(state)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                when {
                    isMultiSelect -> {
                        val selectedCount = state.selectedHandles.size
                        Text(
                            text = if (selectedCount > 0) "$selectedCount selected" else "Select items",
                            fontSize = 13.sp,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selectedCount > 0) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    hasMedia -> {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .clickable(onClick = onOpenSettings),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(
                                        if (state.isScanning || state.isDownloading) {
                                            SonyAlphaPalette.AlphaOrange
                                        } else {
                                            SonyAlphaPalette.ReadyGreen
                                        },
                                    ),
                            )
                            Text(
                                text = formatTransferSummary(state.activeMethod, filteredCount, state.items.size),
                                style = SonyTelemetryStyle,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SonyAlphaPalette.TextPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = state.settings.importFormat.label,
                                fontSize = 12.sp,
                                fontFamily = InterFontFamily,
                                color = SonyAlphaPalette.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = if (state.isScanning) "Scanning…" else state.settings.importFormat.label,
                            fontSize = 12.sp,
                            fontFamily = InterFontFamily,
                            color = SonyAlphaPalette.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (filteredCount > 0) {
                    AlphaButton(
                        text = if (isMultiSelect) "Done" else "Select",
                        primary = isMultiSelect,
                        onClick = onToggleSelectMode,
                    )
                }
                if (hasMedia) {
                    AlphaIconButton(
                        icon = Icons.Default.Refresh,
                        contentDescription = "Scan SD",
                        tint = SonyAlphaPalette.TextMuted,
                        enabled = !state.isScanning && !state.isDownloading,
                        onClick = onScanClick,
                    )
                }
                AlphaIconButton(
                    icon = Icons.Default.Tune,
                    contentDescription = "Transfer Settings",
                    tint = SonyAlphaPalette.TextMuted,
                    onClick = onOpenSettings,
                )
            }
        }

        if (notice != null) {
            val (text, isAccent) = notice
            Text(
                text = text,
                fontSize = 11.sp,
                fontFamily = InterFontFamily,
                color = if (isAccent) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 6.dp),
            )
        }

        AnimatedVisibility(visible = state.isScanning || state.isDownloading) {
            AlphaProgressBar()
        }

        if (state.items.isNotEmpty() || state.isScanning) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MediaGroupBy.entries.forEach { mode ->
                    AlphaTabUnderline(
                        label = mode.label,
                        selected = state.groupBy == mode,
                        onClick = { onGroupByChange(mode) },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                AlphaTextLink(
                    text = if (state.sortDescending) "Newest" else "Oldest",
                    icon = if (state.sortDescending) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                    accent = false,
                    onClick = onToggleSortOrder,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        AlphaDivider()
    }
}

internal fun formatTransferSummary(
    activeMethod: TransferMethod?,
    filteredCount: Int,
    totalCount: Int,
): String {
    val fmt = NumberFormat.getIntegerInstance(Locale.US)
    val countText = if (totalCount > 0 && filteredCount != totalCount) {
        "${fmt.format(filteredCount)} / ${fmt.format(totalCount)}"
    } else {
        fmt.format(filteredCount)
    }
    val methodLabel = when (activeMethod) {
        TransferMethod.WIFI -> "Wi-Fi"
        TransferMethod.USB -> "USB"
        null -> null
    }
    return if (methodLabel != null) "$methodLabel · $countText" else countText
}

internal fun resolveTransferNotice(state: TransferUiState): Pair<String, Boolean>? {
    if (state.downloadProgressText.isNotBlank()) {
        return state.downloadProgressText to true
    }
    if (state.isScanning && state.statusText.isNotBlank()) {
        return state.statusText to false
    }
    if (!state.isScanning && isTransferErrorNotice(state.statusText)) {
        return state.statusText to true
    }
    return null
}

private fun isTransferErrorNotice(statusText: String): Boolean {
    val trimmed = statusText.trim()
    if (trimmed.isEmpty()) return false
    val lower = trimmed.lowercase(Locale.US)
    if (lower.startsWith("found ") || lower.contains(": found ") || lower.startsWith("tap scan")) {
        return false
    }
    return lower.contains("failed") ||
        lower.contains("disconnected") ||
        lower.contains("denied") ||
        lower.contains("error") ||
        lower.contains("cannot ") ||
        lower.contains("unable ") ||
        lower.contains("timed out") ||
        lower.startsWith("no ")
}
