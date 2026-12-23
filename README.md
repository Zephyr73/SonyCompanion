# SonyCompanion

An open-source, zero-cloud Android companion app for Sony Alpha, ZV, Cinema Line, and Cyber-shot cameras (tested extensively on the **ILCE-6700 / α6700**). It handles Bluetooth GPS geotagging, BLE-to-Wi-Fi wake, **PC Remote Live View**, non-blocking SD card media browsing & imports over Wi-Fi or USB-C OTG, **Creative Look & Picture Profile** management, and developer-grade protocol diagnostics.

## Screenshots

| Connect | Live | Transfer | Looks | Settings |
| :---: | :---: | :---: | :---: | :---: |
| ![Connect](docs/screenshots/camera.png) | ![Live](docs/screenshots/live.png) | ![Transfer](docs/screenshots/transfer.png) | ![Looks](docs/screenshots/looks.png) | ![Settings](docs/screenshots/settings.png) |

## Features

- **Bluetooth Link & Live GPS Sync**: Pair and bond over BLE, wake the camera's built-in Wi-Fi hotspot (`0xCC06`/`0xCC07`/`0xCC08`), and stream phone GPS coordinates via a foreground service.
- **PC Remote Live View**: Stream a 30fps viewfinder over Wi-Fi or USB-C with Touch AF, exposure/focus/WB HUD controls, Photo/Video shutter & recording triggers, and an adaptive landscape navigation rail.
- **Non-Blocking Media Transfer (Wi-Fi & USB OTG)**: Browse dual-slot SD cards via Sony `RemoteTransfer` (`0x923B`–`0x923E`) over Wi-Fi (`192.168.122.1:15740`, optional SSH Access Authen. on port `22`) or USB-C OTG without locking the camera body from shooting. Inspect EXIF metadata and pinch-to-zoom JPEGs in the swipeable viewer, filter by JPEG / RAW / Video, and import directly into `Pictures/Imports` and `Movies/Imports`.
- **Creative Looks & Picture Profiles Studio**: Store, edit, favorite, filter, preview (10-swatch ColorChecker-inspired **linear-light + OKLCH** simulator with live tone-curve graph), import/export v4 JSON backups, and apply both **Creative Looks** (`FL`, `IN`, `SH`, `VV`, `VV2`, `PT`, `NT`, `ST`, `BW`, `SE`, custom slots) and **Picture Profiles** (`PP1`–`PP11`, `PPLUT1`–`PPLUT4`, 25 customizable sub-parameters, User LUT `1–16`) plus full White Balance modes (`AWB`, presets, `Kelvin`, `0.5`-step `A-B` / `0.25`-step `G-M` shifts). Includes live camera readiness checks, actionable blocker modals, and one-tap `Undo` / `Reset`.
- **Pure-FOSS QR Scanning & Auto-Discovery**: Scan Sony `W01:` / `WIFI:` QR codes locally using **CameraX + ZXing** (zero Google Play Services, Firebase, or telemetry SDKs) or auto-discover the camera on Shared Wi-Fi / phone hotspots.
- **Developer Advanced Diagnostics**: Channel-scoped telemetry (`All`, `BLE`, `USB`, `Wi-Fi / PTP`), Build/Device/Runtime overview, in-place BLE scanning & bonded device inspection, Wi-Fi host discovery, USB/Wi-Fi readiness & `0x9209` property dumps, SSH TOFU `known_hosts` management, severity/search event filtering, and privacy-redacted report exports.
- **Verified In-App Updates**: Check GitHub Releases in **Settings → App & Tools**, review key highlights in the **Show Changelog** popup (with links to the full GitHub Release and `CHANGELOG.md`), verify `.apk.sha256` checksums and signing certificates, and install via Android `PackageInstaller`.
- **In-App Help & Camera Guide**: Tap **`?`** in the top bar of any tab (or open **Settings → App & Camera Guide**) for a step-by-step setup and workflow walkthrough.

> **Note on Creative Look Recipes:** SonyCompanion intentionally ships with an empty preset list and does not bundle any third-party Creative Look or film-simulation recipes. If you are looking for ready-made Sony film simulation recipes, please visit and support **Vereș Deni-Alex** on his website: [veresdenialex.com](https://www.veresdenialex.com/) ([Sony Film Simulation Blog](https://www.veresdenialex.com/sony-film-simulation-blog) · [Forum](https://www.veresdenialex.com/sony-film-simulations-forum)), and add or import your own presets in the **Looks** tab.

## Downloads

Pre-built APKs (plus `.apk.sha256` checksums) are published automatically to [GitHub Releases](../../releases) on every push to `main` using `MAJOR.MINOR.<commit-count>` versioning.

Requires **Android 10 (API 29)** or newer. Debug builds use `com.sonycompanion.app.debug` so they install side-by-side with release builds (`com.sonycompanion.app`).

## Camera Setup Notes (Sony Alpha / α6700)

1. **Bluetooth / GPS**: Enable Bluetooth under *Network → Bluetooth → Bluetooth Function* and pair from the **Connect** tab (*Network → Bluetooth → Pairing*).
2. **Wi-Fi Transfer / Live View**: Enable *PC Remote Function*, or use **Wake via Bluetooth** once bonded over BLE. Keep **Access Authen. = On** under *Network → Network Option → Access Authen. Settings* and enter the exact username/password in Wi-Fi settings (especially on shared Wi-Fi networks, since raw PTP/IP is unauthenticated when Access Authen. is off).
3. **USB OTG**: Set the camera's *USB Connection Mode* to **PC Remote** (recommended—supports Live View, Media Transfer, Creative Looks, and Picture Profiles without locking the body) or **Mass Storage (MTP)** and connect via USB-C.

## Building from Source

- **JDK**: Java 21
- **Android SDK**: `compileSdk = 36`, `minSdk = 29`, `targetSdk = 36`

```bash
# Build side-by-side Debug APK (com.sonycompanion.app.debug)
./gradlew :app:assembleDebug

# Run all JVM & Robolectric unit/UI tests across all modules
./gradlew :core:model:test testDebugUnitTest --no-daemon

# Static analysis (Detekt + Compose rules) and Android Lint
./gradlew detekt --no-daemon
./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon
```

For release builds, CI quality gates, and setting up persistent signing for in-place in-app updates (including on personal forks), see [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md).

## Documentation for Developers & AI Coding Agents

This repository ships comprehensive documentation so contributors, forkers, and AI coding agents can immediately understand the architecture, Sony protocols, and hardware lessons learned:

- [`AGENTS.md`](AGENTS.md) — Master agent instructions, exact module/file map, and non-negotiable invariants
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Module boundaries, `MediaSessionActor`, Room DB v5, and security model
- [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) — Deep Sony BLE / Wi-Fi / SSH / PTP / RemoteTransfer / Live View / Creative Look / Picture Profile protocol manual
- [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md) — Versioning, release keystore setup, CI FOSS gates, fork quick-start, and self-updater architecture
- [`docs/UI_AND_CONVENTIONS.md`](docs/UI_AND_CONVENTIONS.md) — Sony Alpha OLED theme, Compose conventions, and verification checklist
- [`docs/TESTING_AND_DEBUGGING.md`](docs/TESTING_AND_DEBUGGING.md) — JVM/Robolectric/Compose UI tests, JaCoCo coverage, LeakCanary/StrictMode, and Advanced Diagnostics guide
- [`CHANGELOG.md`](CHANGELOG.md) — Release history and detailed unreleased changes
- [`CONTRIBUTING.md`](CONTRIBUTING.md) — Branching workflow, verification commands, and contributor rules
- [`SECURITY.md`](SECURITY.md) — Supported versions, private vulnerability reporting, and security design
- [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) — Open-source library attributions

## Support

SonyCompanion is free, open-source, and has zero ads or tracking. If it helps your camera workflow, you can support ongoing development on [Ko-fi](https://ko-fi.com/tasrif).

## Forking & License

This project is licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE). You are free to clone, fork, and modify it for your own workflow; any distributed modifications must preserve attribution and remain licensed under GPL-3.0.

*Note: AI coding assistants were used to help write and iterate on this codebase.*
