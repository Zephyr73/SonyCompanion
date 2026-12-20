package com.sonycompanion.app.transfer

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaInputField
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaTabUnderline
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.ImportFormatPreference
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyQrParser
import com.sonycompanion.app.SonyToggleSwitch
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.collections.immutable.toImmutableList

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WifiTransferPromptDialog(
    initial: TransferSettings,
    confirmLabel: String = "Connect & Scan",
    onDismiss: () -> Unit,
    onConnect: (TransferSettings) -> Unit,
) {
    var hostIp by remember(initial) { mutableStateOf(initial.wifiHostIp.ifBlank { PtpConstants.DEFAULT_CAMERA_DIRECT_IP }) }
    var ssid by remember(initial) { mutableStateOf(initial.wifiSsid) }
    var wifiPw by remember(initial) { mutableStateOf(initial.wifiPassword) }
    var useSsh by remember(initial) { mutableStateOf(initial.useAccessAuthenSsh) }
    var sshUser by remember(initial) { mutableStateOf(initial.sshUsername) }
    var sshPw by remember(initial) { mutableStateOf(initial.sshPassword) }
    var qrStatus by remember(initial) { mutableStateOf("") }

    val context = LocalContext.current
    val isAutoDiscovery = hostIp.equals("auto", ignoreCase = true) || hostIp.isBlank()

    AlphaModal(
        title = "Wi-Fi & Access Settings",
        onDismiss = onDismiss,
        dismissOnClickOutside = false,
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
                    "Shared Wi-Fi / Hotspot: Camera Menu > Network > Cnct./PC Remote > PC Remote [ON] + Wi-Fi Connect."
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
                "Enter User & Password from Access Authen. Info (case-sensitive), or set Access Authen. = Off on your camera.",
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
internal fun TransferSettingsDialog(
    initial: TransferSettings,
    onDismiss: () -> Unit,
    onSave: (TransferSettings) -> Unit,
) {
    var selectedFormat by remember(initial) { mutableStateOf(initial.importFormat) }
    var includeVideos by remember(initial) { mutableStateOf(initial.includeVideos) }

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
                }.toImmutableList(),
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
        }
    }
}
