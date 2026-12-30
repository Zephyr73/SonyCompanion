package com.sonycompanion.app.transfer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaInputField
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.AlphaSegmentedToggle
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.ImportFormatPreference
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyToggleSwitch
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.app.qr.rememberWifiQrScanner
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun WifiTransferPromptDialog(
    initial: TransferSettings,
    confirmLabel: String = "Connect & Scan",
    onDismiss: () -> Unit,
    onConnect: (TransferSettings) -> Unit,
) {
    var hostIp by rememberSaveable(initial) { mutableStateOf(initial.wifiHostIp.ifBlank { PtpConstants.DEFAULT_CAMERA_DIRECT_IP }) }
    var ssid by rememberSaveable(initial) { mutableStateOf(initial.wifiSsid) }
    var wifiPw by rememberSaveable(initial) { mutableStateOf(initial.wifiPassword) }
    var useSsh by rememberSaveable(initial) { mutableStateOf(initial.useAccessAuthenSsh) }
    var sshUser by rememberSaveable(initial) { mutableStateOf(initial.sshUsername) }
    var sshPw by rememberSaveable(initial) { mutableStateOf(initial.sshPassword) }
    var qrStatus by rememberSaveable(initial) { mutableStateOf("") }

    val qrScanner = rememberWifiQrScanner(
        onQrParsed = { parsed ->
            hostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP
            ssid = parsed.ssid
            wifiPw = parsed.password
            qrStatus = "Scanned '${parsed.ssid}'."
        },
        onFeedback = { message ->
            qrStatus = message
        },
    )
    val trimmedHostIp = hostIp.trim()
    val isAutoDiscovery = trimmedHostIp.equals("auto", ignoreCase = true) || trimmedHostIp.isEmpty()
    val isSharedWifiMode = ssid.isBlank() &&
        !trimmedHostIp.equals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, ignoreCase = true)
    val sshCredentialsIncomplete = useSsh && (sshUser.trim().isEmpty() || sshPw.isEmpty())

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
                    enabled = !sshCredentialsIncomplete,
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
                onClick = { qrScanner.launchScan() },
            )
            if (qrStatus.isNotEmpty()) {
                Text(qrStatus, fontSize = 12.sp, color = SonyAlphaPalette.AlphaOrange)
            }

            AlphaSegmentedToggle(
                options = persistentListOf("Shared Wi-Fi", "Camera Hotspot"),
                selectedIndex = if (isSharedWifiMode) 0 else 1,
                onSelect = { idx ->
                    if (idx == 0) {
                        hostIp = "auto"
                        ssid = ""
                        wifiPw = ""
                    } else {
                        hostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP
                    }
                },
            )

            Text(
                text = if (isSharedWifiMode) {
                    "Enable PC Remote and connect camera to your hotspot or router."
                } else {
                    "Enable PC Remote with Wi-Fi Direct, or scan the camera QR code."
                },
                fontSize = 12.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaInputField(
                label = "Camera IP",
                placeholder = "auto or 192.168.122.1",
                value = hostIp,
                onValueChange = { hostIp = it },
            )
            if (!isAutoDiscovery) {
                AlphaInputField(
                    label = "Hotspot SSID (optional)",
                    placeholder = "DIRECT-xxxx:ILCE-6700",
                    value = ssid,
                    onValueChange = { ssid = it },
                )
                if (ssid.isNotBlank()) {
                    AlphaInputField(
                        label = "Hotspot password",
                        placeholder = "Camera Wi-Fi password",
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
            if (useSsh) {
                AlphaInputField(
                    label = "Access Authen. username",
                    placeholder = "Camera username",
                    value = sshUser,
                    onValueChange = { sshUser = it },
                )
                AlphaInputField(
                    label = "Access Authen. password",
                    placeholder = "Case-sensitive password",
                    value = sshPw,
                    onValueChange = { sshPw = it },
                    isPassword = true,
                )
                if (sshCredentialsIncomplete) {
                    Text(
                        text = "Enter both Access Authen. username and password, or turn SSH off.",
                        fontSize = 11.sp,
                        color = SonyAlphaPalette.BusyAmber,
                    )
                }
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
    var selectedFormat by rememberSaveable(initial) { mutableStateOf(initial.importFormat) }
    var includeVideos by rememberSaveable(initial) { mutableStateOf(initial.includeVideos) }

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
