package com.sonycompanion.app.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.DiagnosticsCategory
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.DiagSeverity
import kotlinx.collections.immutable.ImmutableList

@Immutable
data class DiagnosticsActions(
    val onInspectUsb: () -> Unit = {},
    val onQueryUsbPtp: () -> Unit = {},
    val onProbeUsbReadiness: () -> Unit = {},
    val onProbePcRemote: () -> Unit = {},
    val onProbeUsbSd: () -> Unit = {},
    val onTestWifiHost: () -> Unit = {},
    val onProbeWifiReadiness: () -> Unit = {},
    val onProbeWifiProps: () -> Unit = {},
    val onProbeWifiSd: () -> Unit = {},
    val onStartBleScan: () -> Unit = {},
    val onStopBleScan: () -> Unit = {},
    val onInspectBondedBle: () -> Unit = {},
    val onWakeWifiViaBle: () -> Unit = {},
    val onClearSshKnownHosts: () -> Unit = {},
    val onResetActiveSessions: () -> Unit = {},
    val onCancelActiveProbe: () -> Unit = {},
    val onBuildDiagnosticsReport: (DiagnosticsCategory, Boolean) -> String = { _, _ -> "" },
    val onClearDiagnostics: () -> Unit = {},
    val onClearThumbnailCache: () -> Unit = {},
    val onRefreshStats: () -> Unit = {},
    val onShowBanner: (String) -> Unit = {},
)

internal enum class DiagSeverityFilter(val label: String) {
    ALL("All"),
    WARN_PLUS("Warn+"),
    ERRORS("Errors"),
    PROTO("Proto");

    fun matches(severity: DiagSeverity): Boolean = when (this) {
        ALL -> true
        WARN_PLUS -> severity == DiagSeverity.WARN || severity == DiagSeverity.ERROR
        ERRORS -> severity == DiagSeverity.ERROR
        PROTO -> severity == DiagSeverity.PROTO
    }
}

@Composable
internal fun DiagTelemetryGrid(
    rows: ImmutableList<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.SubtleDivider)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        rows.forEach { (key, value) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = key,
                    fontSize = 11.sp,
                    color = SonyAlphaPalette.TextMuted,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = value,
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextPrimary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun DiagEventStreamSection(
    title: String,
    entries: ImmutableList<DiagEntry>,
    totalBufferCount: Int,
    emptyText: String,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier,
    redactSensitive: Boolean = true,
) {
    var severityFilter by rememberSaveable(title) { mutableStateOf(DiagSeverityFilter.ALL) }
    var searchQuery by rememberSaveable(title) { mutableStateOf("") }

    val filteredEntries = remember(entries, severityFilter, searchQuery) {
        val needle = searchQuery.trim()
        entries.filter { entry ->
            severityFilter.matches(entry.severity) && (
                needle.isEmpty() ||
                    entry.tag.contains(needle, ignoreCase = true) ||
                    entry.message.contains(needle, ignoreCase = true) ||
                    entry.channel.name.contains(needle, ignoreCase = true)
                )
        }
    }
    val formattedText = remember(filteredEntries) {
        DiagnosticsRecorder.formatEntryList(filteredEntries)
    }
    val copyText = remember(filteredEntries, redactSensitive) {
        DiagnosticsRecorder.formatEntryList(filteredEntries, redactSensitive = redactSensitive)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$title (${filteredEntries.size}/${entries.size} · buf $totalBufferCount/${DiagnosticsRecorder.DEFAULT_MAX_ENTRIES})",
                fontSize = 11.sp,
                fontFamily = JetBrainsMonoFamily,
                color = SonyAlphaPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (formattedText.isNotBlank()) {
                AlphaTextLink(
                    text = "Copy",
                    accent = true,
                    onClick = { onCopyText(copyText) },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DiagSeverityFilter.entries.forEach { option ->
                val selected = severityFilter == option
                Box(
                    modifier = Modifier
                        .height(28.dp)
                        .background(
                            if (selected) SonyAlphaPalette.AlphaOrangeSoft else SonyAlphaPalette.PanelElevated,
                        )
                        .border(
                            1.dp,
                            if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.HairlineBorder,
                        )
                        .clickable { severityFilter = option }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(SonyAlphaPalette.ObsidianBg)
                .border(1.dp, SonyAlphaPalette.HairlineBorder)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = "Filter tag or message…",
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.TextMuted.copy(alpha = 0.6f),
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.TextPrimary,
                    ),
                    cursorBrush = SolidColor(SonyAlphaPalette.AlphaOrange),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searchQuery.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Clear search",
                    tint = SonyAlphaPalette.TextMuted,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { searchQuery = "" },
                )
            }
        }

        LogOutputCard(
            emptyText = if (entries.isEmpty()) emptyText else "No events match current filter.",
            logText = formattedText,
        )
    }
}

@Composable
internal fun LogOutputCard(
    emptyText: String,
    logText: String,
    modifier: Modifier = Modifier,
) {
    SelectionContainer(modifier = modifier.fillMaxWidth()) {
        Text(
            text = logText.ifBlank { emptyText },
            fontSize = 11.sp,
            fontFamily = JetBrainsMonoFamily,
            style = TextStyle(fontFeatureSettings = "\"liga\" 0, \"calt\" 0"),
            color = if (logText.isBlank()) {
                SonyAlphaPalette.TextMuted.copy(alpha = 0.7f)
            } else {
                SonyAlphaPalette.TextMuted
            },
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.PanelDark)
                .border(1.dp, SonyAlphaPalette.SubtleDivider)
                .padding(10.dp),
        )
    }
}

@Composable
internal fun DiagExpandableLogViewer(
    title: String,
    log: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    onCopy: (() -> Unit)? = null,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .background(SonyAlphaPalette.PanelDark),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontFamily = JetBrainsMonoFamily,
                color = SonyAlphaPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (expanded && onCopy != null && log.isNotBlank()) {
                AlphaTextLink(text = "Copy", accent = true, onClick = onCopy)
                Spacer(modifier = Modifier.width(6.dp))
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = SonyAlphaPalette.TextMuted,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            SelectionContainer {
                Text(
                    text = log.ifBlank { placeholder },
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    style = TextStyle(fontFeatureSettings = "\"liga\" 0, \"calt\" 0"),
                    color = if (log.isBlank()) {
                        SonyAlphaPalette.TextMuted.copy(alpha = 0.7f)
                    } else {
                        SonyAlphaPalette.TextMuted
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                )
            }
        }
    }
}

@Composable
internal fun DiagBleDiscoveredList(
    devices: ImmutableList<DiscoveredSonyBleDevice>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SonyAlphaPalette.PanelDark)
            .border(1.dp, SonyAlphaPalette.SubtleDivider)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Discovered BLE Cameras (${devices.size})",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = SonyAlphaPalette.TextPrimary,
        )
        devices.forEach { dev ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.ObsidianBg)
                    .border(1.dp, SonyAlphaPalette.SubtleDivider)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = dev.name,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SonyAlphaPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${dev.rssi} dBm",
                        fontSize = 11.sp,
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.AlphaOrange,
                    )
                }
                Text(
                    text = "${dev.address} · [${dev.advFlags.summary.ifBlank { "no flags" }}]",
                    fontSize = 10.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextMuted,
                )
                if (dev.manufacturerDataHex.isNotBlank()) {
                    Text(
                        text = "0x012D: ${dev.manufacturerDataHex}",
                        fontSize = 10.sp,
                        fontFamily = JetBrainsMonoFamily,
                        color = SonyAlphaPalette.TextMuted.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}
