# SonyCompanion

An open-source, zero-cloud Android companion app for Sony Alpha, ZV, Cinema Line, and Cyber-shot cameras (tested extensively on the **ILCE-6700 / α6700**). It handles Bluetooth GPS geotagging, BLE-to-Wi-Fi wake, non-blocking SD card media browsing & imports over Wi-Fi or USB-C OTG, and Sony Creative Look + White Balance preset management.

## Screenshots

| Camera | Transfer | Looks | Settings |
| :---: | :---: | :---: | :---: |
| ![Camera](docs/screenshots/camera.jpg) | ![Transfer](docs/screenshots/transfer.png) | ![Looks](docs/screenshots/looks.png) | ![Settings](docs/screenshots/settings.png) |

## Features

- **Bluetooth Link & Live GPS Sync**: Pair and bond over BLE, wake the camera's built-in Wi-Fi hotspot (`0xCC06`/`0xCC07`), and stream phone GPS coordinates via a foreground service.
- **Non-Blocking Media Transfer (Wi-Fi & USB OTG)**: Browse the camera SD card via Sony `RemoteTransfer` (`0x923B`–`0x923E`) over Wi-Fi (`192.168.122.1:15740`, optional SSH Access Authen. on port `22`) or USB-C OTG without locking the camera body from shooting. Inspect EXIF metadata and full-res JPEGs in the swipeable viewer, filter by JPEG / RAW / Video, and import directly into `Pictures/Imports` and `Movies/Imports`.
- **Creative Looks & White Balance Studio**: Store, edit, favorite, preview (8-swatch dual palette simulator), import/export JSON backups, and apply Sony Creative Look parameters (`FL`, `IN`, `SH`, `VV`, `VV2`, `PT`, `NT`, `ST`, `BW`, `SE` and custom slots) plus full White Balance modes (`AWB`, `Daylight`, `Shade`, `Cloudy`, `Tungsten`, `Fluor`, `Kelvin`, `A-B` / `G-M` shifts) over Wi-Fi or USB, with one-tap `Undo` and `Reset to ST (0)`.
- **QR & Auto-Discovery**: Scan Sony `W01:` / `WIFI:` QR codes or auto-discover the camera on Shared Wi-Fi / phone hotspots.
- **In-App Updates**: Check GitHub Releases in **Settings → App & Updates**, verify APK integrity and signing compatibility, and update directly via Android `PackageInstaller`.

> **Note on Creative Look Recipes:** SonyCompanion intentionally ships with an empty preset list and does not bundle any third-party Creative Look or film-simulation recipes. If you are looking for ready-made Sony film simulation recipes, please visit and support **Vereș Deni-Alex** on his website: [veresdenialex.com](https://www.veresdenialex.com/) ([Sony Film Simulation Blog](https://www.veresdenialex.com/sony-film-simulation-blog) · [Forum](https://www.veresdenialex.com/sony-film-simulations-forum)), and add or import your own presets in the **Looks** tab.

## Downloads

Pre-built APKs are published automatically to [GitHub Releases](../../releases) on every push to `main` using `MAJOR.MINOR.<commit-count>` versioning.

Requires **Android 10 (API 29)** or newer.

## Camera Setup Notes (Sony Alpha / α6700)

1. **Bluetooth / GPS**: Enable Bluetooth under *Network → Bluetooth → Bluetooth Function* and pair from the **Camera** tab (*Network → Bluetooth → Pairing*).
2. **Wi-Fi Transfer**: Enable *PC Remote Function*, or use **Wake via Bluetooth** once bonded over BLE. Keep **Access Authen. = On** under *Network → Network Option → Access Authen. Settings* and enter the exact username/password in Wi-Fi settings (especially on shared Wi-Fi networks, since raw PTP/IP is unauthenticated when Access Authen. is off).
3. **USB OTG**: Set the camera's *USB Connection Mode* to **PC Remote** (recommended—supports both Media Transfer & Creative Looks without locking the body) or **Mass Storage (MTP)** and connect via USB-C.

## Building from Source

- **JDK**: Java 21
- **Android SDK**: `compileSdk = 36`, `minSdk = 29`

```bash
./gradlew :app:assembleDebug
./gradlew testDebugUnitTest
```

For release builds and setting up persistent signing for in-place in-app updates (including on personal forks), see [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md).

## Documentation for Developers & AI Coding Agents

This repository ships comprehensive documentation so contributors and AI agents can immediately understand the architecture, Sony protocols, and hardware lessons learned:

- [`AGENTS.md`](AGENTS.md) — Master agent instructions, module layout, and non-negotiable invariants
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Module boundaries, `MediaSessionActor`, Room DB, and security model
- [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) — Deep Sony BLE / Wi-Fi / SSH / PTP / RemoteTransfer / Creative Look protocol manual (what failed, what works)
- [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md) — Versioning, release keystore setup, CI, and self-updater architecture
- [`docs/UI_AND_CONVENTIONS.md`](docs/UI_AND_CONVENTIONS.md) — Sony Alpha OLED theme, Compose conventions, and verification checklist

## Forking & License

This project is licensed under the [Apache License 2.0](LICENSE). You are free to clone, modify, and maintain personal forks for your own camera workflow.

*Note: AI coding assistants were used to help write and iterate on this codebase.*
