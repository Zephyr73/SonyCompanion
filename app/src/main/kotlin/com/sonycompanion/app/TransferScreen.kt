package com.sonycompanion.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.PtpConstants
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class MediaSection(
    val title: String,
    val items: List<CameraMediaItem>,
)

@Composable
fun TransferScreen(
    modifier: Modifier = Modifier,
    state: TransferUiState,
    onScanViaUsb: () -> Unit,
    onScanViaWifi: (TransferSettings) -> Unit,
    onGroupByChange: (MediaGroupBy) -> Unit,
    onUpdateSettings: (TransferSettings) -> Unit,
    onToggleSelect: (Int) -> Unit,
    onToggleGroupSelect: (List<Int>) -> Unit,
    onDownloadSelected: () -> Unit,
) {
    var showMethodDialog by remember { mutableStateOf(false) }
    var showWifiConfigDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }

    val filteredItems = remember(state.items, state.settings) {
        state.items.filter { item ->
            when (item.kind) {
                CameraMediaKind.JPEG -> state.settings.importFormat == ImportFormatPreference.JPEG_ONLY ||
                    state.settings.importFormat == ImportFormatPreference.JPEG_AND_RAW
                CameraMediaKind.RAW -> state.settings.importFormat == ImportFormatPreference.RAW_ONLY ||
                    state.settings.importFormat == ImportFormatPreference.JPEG_AND_RAW
                CameraMediaKind.VIDEO -> state.settings.includeVideos
                CameraMediaKind.OTHER -> false
            }
        }
    }

    val sections = remember(filteredItems, state.groupBy) {
        groupMediaItems(filteredItems, state.groupBy)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Minimal top controls
        Column(modifier = Modifier.fillMaxWidth().background(SonyAlphaPalette.PanelDark)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AlphaButton(
                        text = if (state.isScanning) "Scanning…" else "Scan SD Card",
                        primary = true,
                        enabled = !state.isScanning && !state.isDownloading,
                        onClick = { showMethodDialog = true },
                    )
                    if (state.selectedHandles.isNotEmpty()) {
                        AlphaButton(
                            text = "Save (${state.selectedHandles.size})",
                            enabled = !state.isDownloading,
                            onClick = onDownloadSelected,
                        )
                    }
                }
                AlphaTextLink(text = "Settings", onClick = { showSettingsDialog = true })
            }

            Column(
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${state.statusText} • ${state.settings.importFormat.label}",
                    fontSize = 12.sp,
                    color = SonyAlphaPalette.TextMuted,
                )
                if (state.downloadProgressText.isNotEmpty()) {
                    Text(
                        text = state.downloadProgressText,
                        fontSize = 12.sp,
                        color = SonyAlphaPalette.AlphaOrange,
                    )
                }
            }

            if (state.isScanning || state.isDownloading) {
                AlphaProgressBar()
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                MediaGroupBy.entries.forEach { mode ->
                    AlphaTabUnderline(
                        label = "By ${mode.label}",
                        selected = state.groupBy == mode,
                        onClick = { onGroupByChange(mode) },
                    )
                }
            }
            AlphaDivider()
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 124.dp),
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sections.forEach { section ->
                val groupHandles = section.items.map { it.objectHandle }
                val allSelected = groupHandles.isNotEmpty() && groupHandles.all { it in state.selectedHandles }

                item(
                    key = "hdr-${section.title}",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${section.title} (${section.items.size})",
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = SonyAlphaPalette.TextPrimary,
                        )
                        AlphaTextLink(
                            text = if (allSelected) "Deselect" else "Select All",
                            accent = allSelected,
                            onClick = { onToggleGroupSelect(groupHandles) },
                        )
                    }
                }

                items(section.items, key = { it.objectHandle }) { item ->
                    MediaThumbTile(
                        item = item,
                        selected = item.objectHandle in state.selectedHandles,
                        onClick = { onToggleSelect(item.objectHandle) },
                    )
                }
            }
        }
    }

    if (showMethodDialog) {
        AlphaModal(
            title = "Select Source",
            onDismiss = { showMethodDialog = false },
            footer = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AlphaTextLink(text = "Cancel", onClick = { showMethodDialog = false })
                }
            },
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AlphaButton(
                    text = "USB-C Cable (MTP)",
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMethodDialog = false
                        onScanViaUsb()
                    },
                )
                AlphaButton(
                    text = when {
                        state.settings.wifiSsid.isNotBlank() -> "Wi-Fi (${state.settings.wifiSsid})"
                        state.settings.wifiHostIp.equals("auto", ignoreCase = true) -> "Phone Hotspot / Wi-Fi (Auto)"
                        else -> "Wi-Fi / Camera Hotspot"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMethodDialog = false
                        if (state.settings.wifiSsid.isNotBlank() ||
                            state.settings.wifiHostIp.equals("auto", ignoreCase = true)
                        ) {
                            onScanViaWifi(state.settings)
                        } else {
                            showWifiConfigDialog = true
                        }
                    },
                )
                AlphaButton(
                    text = "Configure Wi-Fi / Access Authen.",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMethodDialog = false
                        showWifiConfigDialog = true
                    },
                )
            }
        }
    }

    if (showWifiConfigDialog) {
        WifiTransferPromptDialog(
            initial = state.settings,
            onDismiss = { showWifiConfigDialog = false },
            onConnect = { updated ->
                showWifiConfigDialog = false
                onScanViaWifi(updated)
            },
        )
    }

    if (showSettingsDialog) {
        TransferSettingsDialog(
            initial = state.settings,
            onDismiss = { showSettingsDialog = false },
            onEditWifiHotspot = {
                showSettingsDialog = false
                showWifiConfigDialog = true
            },
            onSave = { updated ->
                showSettingsDialog = false
                onUpdateSettings(updated)
            },
        )
    }
}

@Composable
private fun MediaThumbTile(
    item: CameraMediaItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val thumbBitmap = remember(item.objectHandle, item.thumbnailBytes) {
        item.thumbnailBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    val sizeMb = "%.1f MB".format(item.sizeBytes / (1024.0 * 1024.0))

    Column(
        modifier = Modifier
            .background(SonyAlphaPalette.PanelDark)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.SubtleDivider,
            )
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f),
            contentAlignment = Alignment.TopEnd,
        ) {
            if (thumbBitmap != null) {
                Image(
                    bitmap = thumbBitmap,
                    contentDescription = item.filename,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        item.kind.name,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SonyAlphaPalette.TextMuted,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .padding(6.dp)
                    .size(16.dp)
                    .background(if (selected) SonyAlphaPalette.AlphaOrange else Color.Black.copy(alpha = 0.6f))
                    .border(1.dp, if (selected) SonyAlphaPalette.AlphaOrange else Color.White.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Text("✓", fontSize = 10.sp, color = Color.White)
                }
            }
        }
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                item.filename,
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${item.kind.name} • $sizeMb",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WifiTransferPromptDialog(
    initial: TransferSettings,
    confirmLabel: String = "Connect & Scan",
    onDismiss: () -> Unit,
    onConnect: (TransferSettings) -> Unit,
) {
    var hostIp by remember { mutableStateOf(initial.wifiHostIp.ifBlank { PtpConstants.DEFAULT_CAMERA_DIRECT_IP }) }
    var ssid by remember { mutableStateOf(initial.wifiSsid) }
    var wifiPw by remember { mutableStateOf(initial.wifiPassword) }
    var useSsh by remember { mutableStateOf(initial.useAccessAuthenSsh) }
    var sshUser by remember { mutableStateOf(initial.sshUsername) }
    var sshPw by remember { mutableStateOf(initial.sshPassword) }
    var qrStatus by remember { mutableStateOf("") }

    val context = LocalContext.current
    val isAutoDiscovery = hostIp.equals("auto", ignoreCase = true) || hostIp.isBlank()

    AlphaModal(
        title = "Wi-Fi & Access Settings",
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
                    text = confirmLabel,
                    primary = true,
                    onClick = {
                        onConnect(
                            initial.copy(
                                wifiSsid = if (isAutoDiscovery) "" else ssid.trim(),
                                wifiPassword = if (isAutoDiscovery) "" else wifiPw,
                                wifiHostIp = hostIp.trim().ifBlank { "auto" },
                                useAccessAuthenSsh = useSsh,
                                sshUsername = sshUser.trim(),
                                sshPassword = sshPw,
                            ),
                        )
                    },
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlphaButton(
                text = "Scan Camera Wi-Fi QR Code",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val options = GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .enableAutoZoom()
                        .build()
                    GmsBarcodeScanning.getClient(context, options)
                        .startScan()
                        .addOnSuccessListener { barcode ->
                            val parsed = SonyQrParser.parse(barcode.rawValue)
                            if (parsed != null) {
                                hostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP
                                ssid = parsed.ssid
                                wifiPw = parsed.password
                                qrStatus = "Scanned '${parsed.ssid}'."
                            } else {
                                qrStatus = "Unsupported QR (${barcode.rawValue})."
                            }
                        }
                        .addOnFailureListener { e ->
                            qrStatus = "QR scan failed: ${e.message}"
                        }
                },
            )
            if (qrStatus.isNotEmpty()) {
                Text(qrStatus, fontSize = 12.sp, color = SonyAlphaPalette.AlphaOrange)
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AlphaTabUnderline(
                    label = "Phone Hotspot / LAN",
                    selected = isAutoDiscovery && ssid.isBlank(),
                    onClick = {
                        hostIp = "auto"
                        ssid = ""
                        wifiPw = ""
                    },
                )
                AlphaTabUnderline(
                    label = "Camera Hotspot",
                    selected = !isAutoDiscovery,
                    onClick = { hostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP },
                )
            }

            Text(
                text = if (isAutoDiscovery && ssid.isBlank()) {
                    "Shared Wi-Fi / Hotspot: A6700 Menu > Network > Cnct./PC Remote > PC Remote [ON] + Wi-Fi Connect."
                } else {
                    "Camera Hotspot (192.168.122.1): PC Remote [ON] + Wi-Fi Direct, then scan QR or leave SSID blank if already joined."
                },
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaInputField(
                label = "CAMERA IP ('auto' OR 192.168.122.1)",
                value = hostIp,
                onValueChange = { hostIp = it },
            )
            if (!isAutoDiscovery) {
                AlphaInputField(
                    label = "HOTSPOT SSID (OPTIONAL)",
                    value = ssid,
                    onValueChange = { ssid = it },
                )
                if (ssid.isNotBlank()) {
                    AlphaInputField(
                        label = "HOTSPOT PASSWORD",
                        value = wifiPw,
                        onValueChange = { wifiPw = it },
                        isPassword = true,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Access Authen. (SSH Port 22)", fontSize = 13.sp, color = SonyAlphaPalette.TextPrimary)
                SonyToggleSwitch(checked = useSsh, onCheckedChange = { useSsh = it })
            }
            Text(
                "Enter User & Password from Access Authen. Info (case-sensitive), or set Access Authen. = Off on A6700.",
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )
            if (useSsh) {
                AlphaInputField(
                    label = "ACCESS AUTHEN. USERNAME",
                    value = sshUser,
                    onValueChange = { sshUser = it },
                )
                AlphaInputField(
                    label = "ACCESS AUTHEN. PASSWORD",
                    value = sshPw,
                    onValueChange = { sshPw = it },
                    isPassword = true,
                )
            }
        }
    }
}

@Composable
private fun TransferSettingsDialog(
    initial: TransferSettings,
    onDismiss: () -> Unit,
    onEditWifiHotspot: () -> Unit,
    onSave: (TransferSettings) -> Unit,
) {
    var selectedFormat by remember { mutableStateOf(initial.importFormat) }
    var includeVideos by remember { mutableStateOf(initial.includeVideos) }

    AlphaModal(
        title = "Transfer Settings",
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
                    text = "Save",
                    primary = true,
                    onClick = { onSave(initial.copy(importFormat = selectedFormat, includeVideos = includeVideos)) },
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaSectionLabel("Import Format")
            AlphaSegmentedToggle(
                options = ImportFormatPreference.entries.map {
                    when (it) {
                        ImportFormatPreference.JPEG_ONLY -> "JPEG"
                        ImportFormatPreference.RAW_ONLY -> "RAW"
                        ImportFormatPreference.JPEG_AND_RAW -> "JPEG + RAW"
                    }
                },
                selectedIndex = ImportFormatPreference.entries.indexOf(selectedFormat),
                onSelect = { idx -> selectedFormat = ImportFormatPreference.entries[idx] },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Include Videos (MP4)", fontSize = 13.sp, color = SonyAlphaPalette.TextPrimary)
                SonyToggleSwitch(checked = includeVideos, onCheckedChange = { includeVideos = it })
            }

            AlphaButton(
                text = "Configure Wi-Fi / Access Authen.",
                modifier = Modifier.fillMaxWidth(),
                onClick = onEditWifiHotspot,
            )
        }
    }
}

private fun groupMediaItems(
    items: List<CameraMediaItem>,
    groupBy: MediaGroupBy,
): List<MediaSection> {
    val dayFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
    val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
    val yearFmt = DateTimeFormatter.ofPattern("yyyy", Locale.getDefault())

    val grouped = linkedMapOf<String, MutableList<CameraMediaItem>>()
    for (item in items) {
        val date = parseCaptureDate(item.captureDateRaw)
        val key = when {
            date == null -> "Unknown Date"
            groupBy == MediaGroupBy.DAY -> date.format(dayFmt)
            groupBy == MediaGroupBy.MONTH -> date.format(monthFmt)
            else -> date.format(yearFmt)
        }
        grouped.getOrPut(key) { mutableListOf() }.add(item)
    }
    return grouped.map { (title, list) -> MediaSection(title, list) }
}

private fun parseCaptureDate(raw: String): LocalDate? {
    if (raw.length < 8) return null
    val yyyymmdd = raw.substring(0, 8)
    return runCatching { LocalDate.parse(yyyymmdd, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
}
