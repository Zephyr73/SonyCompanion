package com.sonycompanion.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaSectionLabel
import com.sonycompanion.app.SonyAlphaPalette

@Composable
fun CameraSetupGuideDialog(onDismiss: () -> Unit) {
    AlphaModal(
        title = "SonyCompanion Guide",
        onDismiss = onDismiss,
        footer = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                AlphaButton(text = "Got It", primary = true, onClick = onDismiss)
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AlphaSectionLabel("1. Bluetooth Pairing & GPS")
            Text(
                "• On your camera, enable Menu → Network → Bluetooth → Bluetooth Function = On and Location Info. Link = On.\n" +
                    "• Open Menu → Network → Bluetooth → Pairing on the camera, then tap 'Pair Camera' on the Connect tab.\n" +
                    "• Keep Bluetooth On for background GPS geotagging, and leave PC Remote & Wi-Fi Connect Off while shooting to save battery.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("2. Connecting Over Wi-Fi")
            Text(
                "• Wake via Bluetooth: After pairing, tap 'Wake via Bluetooth' on the Connect tab to start the camera hotspot automatically. (If prompted on first use, open Menu → Network → Cnct./PC Remote once on the camera.)\n" +
                    "• QR Code: Turn PC Remote = On, open Wi-Fi Direct Info. on the camera, and tap 'Scan QR' on the Connect tab.\n" +
                    "• Shared Wi-Fi / Hotspot: Connect your camera to your phone hotspot or router via Menu → Network → Wi-Fi → Wi-Fi Connect, set PC Remote = On, set IP to 'auto' in the Wi-Fi Settings icon, then tap 'Connect Shared Wi-Fi'.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("3. Access Authentication (SSH Port 22)")
            Text(
                "• Modern Sony cameras turn Access Authen. On by default to encrypt PC Remote connections.\n" +
                    "• Either tap the Wi-Fi Settings icon on the Connect tab and enter the exact case-sensitive Username & Password from Menu → Network → Network Option → Access Authen. Info, or set Access Authen. = Off on the camera.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("4. Live View & Remote Shooting")
            Text(
                "• Once connected over Wi-Fi or USB-C (PC Remote), switching to the Live tab starts the viewfinder feed automatically and stops it as soon as you leave the tab or background the app.\n" +
                    "• Tap anywhere on the live image to Touch AF, tap 'AF' to half-press focus, or rotate your phone horizontally for the monitor layout.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("5. Media Transfer & USB-C")
            Text(
                "• On the Transfer tab, tap 'Scan SD' and choose USB-C Cable or Wi-Fi (after connecting Wi-Fi on the Connect tab).\n" +
                    "• For USB-C OTG transfers, connect a data-capable USB-C cable and set Menu → Setup → USB → USB Connection Mode to Mass Storage (MTP) or PC Remote.\n" +
                    "• Use the Transfer settings icon to filter JPEG, RAW, JPEG + RAW, and MP4 videos.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("6. Creative Looks")
            Text(
                "• Choose WI-FI (connect on the Connect tab first) or USB (camera in PC Remote mode) at the top of the Looks tab.\n" +
                    "• Before applying a preset, SonyCompanion snapshots your camera's active look so 'Undo' restores it. 'Reset' restores Standard (ST) with tonal sliders at 0 and Auto White Balance.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("7. Troubleshooting")
            Text(
                "• Force-close Sony Creators' App or Imaging Edge Mobile before connecting so it does not hold the Bluetooth or Wi-Fi link.\n" +
                    "• Exclude SonyCompanion from VPN or split-tunnel apps (such as Tailscale) if local Wi-Fi camera discovery fails.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}
