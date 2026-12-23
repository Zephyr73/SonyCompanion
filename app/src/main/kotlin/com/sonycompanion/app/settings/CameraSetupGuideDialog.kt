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
fun CameraSetupGuideDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlphaModal(
        title = "SonyCompanion Guide",
        onDismiss = onDismiss,
        modifier = modifier,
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
            AlphaSectionLabel("1. Connect — Bluetooth & GPS Sync")
            Text(
                "• On your camera, enable Menu → Network → Bluetooth → Bluetooth Function = On and Location Info. Link = On.\n" +
                    "• Open Menu → Network → Bluetooth → Pairing on the camera, then tap 'Connect' or 'Pair another camera' on the Connect tab.\n" +
                    "• Leave Bluetooth On for automatic background GPS geotagging while keeping PC Remote and Wi-Fi Off to save camera battery.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("2. Connect — Wi-Fi & Access Authen. (SSH Port 22)")
            Text(
                "• Wake via Bluetooth: After pairing, tap 'Wake via Bluetooth' on the Connect tab to wake the camera hotspot automatically. (On first use, open Menu → Network → Cnct./PC Remote once on the camera.)\n" +
                    "• QR Code: Turn PC Remote = On, display Wi-Fi Direct Info. on the camera, and tap 'Scan QR' (local CameraX + ZXing scanner — no cloud services).\n" +
                    "• Shared Wi-Fi / Hotspot: Join your phone hotspot or router from the camera, set PC Remote = On, open the Wi-Fi Settings gear icon, set Camera IP to 'auto', then tap 'Connect Wi-Fi'.\n" +
                    "• Access Authen. (SSH): BLE-woken Wi-Fi Direct stays on WPA2 + direct port 15740. Over Shared Wi-Fi / LAN PC Remote, modern Sony bodies open SSH port 22 when Access Authen. is On — enter the exact case-sensitive Username & Password from Menu → Network → Network Option → Access Authen. Info in the Wi-Fi Settings icon, or set Access Authen. = Off on the camera.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("3. Live View & Remote Control")
            Text(
                "• With Wi-Fi connected or USB-C attached in PC Remote mode, opening the Live tab starts the viewfinder stream automatically and stops it when you leave the tab.\n" +
                    "• Tap anywhere on the live image for Touch AF, tap 'AF' to half-press focus, tap F / ISO / WB pills to adjust settings inline, toggle the rule-of-thirds grid, or rotate your phone horizontally for the landscape monitor rail.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("4. Non-Blocking Media Transfer")
            Text(
                "• On the Transfer tab, tap 'Scan SD' and choose USB-C or Wi-Fi (connect Wi-Fi on the Connect tab first).\n" +
                    "• Recommended USB mode: set Menu → Setup → USB → USB Connection Mode to PC Remote so browsing uses Sony RemoteTransfer without locking the camera body (dual-slot SD supported). Mass Storage (MTP) also works for standard browsing.\n" +
                    "• Tap any photo to open the pinch-to-zoom viewer with EXIF metadata, group by Day / Month / Year, filter JPEG / RAW / Video in Transfer settings, and import directly into Pictures/Imports or Movies/Imports.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("5. Creative Looks & Picture Profiles")
            Text(
                "• Switch between LOOKS and PROFILES on the top-left, and choose WI-FI or USB on the top-right (the square dot turns green when connected).\n" +
                    "• Use 'Filter:' to filter by All, Favorites, Base Look (ST–SE), or Picture Profile group, with a quick-clear × button.\n" +
                    "• Use 'Import' to pull the camera's active Look/Profile, 'Undo' to restore the snapshot taken right before applying, and the ⋮ menu for 'Check Camera Status' or 'Reset Camera to ST' / 'Turn Picture Profile Off'.\n" +
                    "• Picture Profiles support PP1–PP11 with 25 customizable parameters (Gamma, Knee, Black Gamma, Color Mode/Depth, Detail), plus Movie/S&Q PPLUT1–4 with User LUT 1–16.\n" +
                    "• Sony cameras lock Creative Looks when a Picture Profile, HLG Still Image, or Log Shooting is On. When blocked, SonyCompanion shows a plain-language modal with one-tap fixes like 'Turn Off PP & Apply' or 'Turn Off HLG & Apply'.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("6. Settings, Backups & Advanced Diagnostics")
            Text(
                "• Export/Import your full Creative Looks & Picture Profiles library as JSON backups (compatible with v1–v4 formats).\n" +
                    "• Check for signed GitHub Release updates right inside Settings → App & Updates (verified with SHA-256 and signing checks).\n" +
                    "• Open Settings → Advanced Diagnostics for Build/Device/Runtime overview, in-place BLE scanning & bonded inspection, Wi-Fi host discovery, USB/Wi-Fi Readiness & 0x9209 property dumps, severity/search event filters, 'Clear SSH Keys' (without unpairing BLE), 'Reset Sessions', and privacy-redacted exports.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )

            AlphaSectionLabel("7. Troubleshooting")
            Text(
                "• Force-close Sony Creators' App or Imaging Edge Mobile so it doesn't hold Bluetooth or Wi-Fi.\n" +
                    "• Exclude SonyCompanion from VPN / split-tunnel apps (such as Tailscale) if Shared Wi-Fi camera discovery fails.\n" +
                    "• If USB says missing endpoints, switch camera USB Connection Mode from Live Streaming/MSC to PC Remote.\n" +
                    "• If SSH rejects a changed host key after switching cameras, tap 'Clear SSH Keys' in Advanced Diagnostics → Wi-Fi / PTP.\n" +
                    "• Creative Looks & Picture Profiles cannot be changed while recording, in Auto/Auto+/SCN modes, or while Log Shooting is active.",
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}
