# AGENTS.md

Guidelines for developing and maintaining **SonyCompanion**.

## Project Overview

SonyCompanion is a native Android companion app for Sony Alpha cameras (tested against the ILCE-6700 / α6700), built with Kotlin, Jetpack Compose, and Material 3.

Core capabilities:
- **Camera Link & GPS Geotagging (`:core:ble`, `LocationSyncService`)**: Scans, pairs/bonds, and connects to Sony cameras over Bluetooth LE, syncs phone GPS coordinates to the camera in a foreground service, and wakes/reads the camera's built-in Wi-Fi hotspot credentials (`0xCC06` SSID, `0xCC07` password, `0xCC0C` BSSID, `0xCC09` status).
- **Media Transfer (`:core:ptp`)**: Scans and downloads JPEG, RAW (ARW), and video files over Wi-Fi (`PtpIpSession`, port `15740` / SSH port `22` via JSch) or USB OTG (`UsbMtpClient` / `UsbPtpSession`), saving into Android `MediaStore` (`Pictures/SonyCompanion`, `Movies/SonyCompanion`).
- **Creative Look Presets (`:core:model`, `:core:database`, `LooksScreen`)**: Stores, edits, imports/exports (JSON), and applies Sony Creative Look parameters (`FL`, `IN`, `SH`, `VV`, `VV2`, `PT`, `NT`, `ST`, `BW`, `SE` and custom slots) over Wi-Fi or USB.

## Module Structure

- `:app` — Compose UI (`CameraScreen`, `TransferScreen`, `LooksScreen`, `SettingsScreen`), `MainViewModel`, `LocationSyncService`, `SonyQrParser`, `SonyCompanionTheme`.
- `:core:model` — Shared domain models (`CameraModels`, `CreativeLookPreset`).
- `:core:database` — Room database (`SonyCompanionDatabase`, `Daos`, `Entities`), starter presets, and JSON backup codec.
- `:core:ble` — BLE scanner (`SonyBleScanner`), GATT connector (`SonyBleConnector`), UUID constants (`SonyBleConstants`), and GPS payload encoder (`SonyGpsPayloadEncoder`).
- `:core:ptp` — PTP/IP (`PtpIpSession`), USB PTP/MTP (`UsbMtpClient`, `UsbPtpSession`, `UsbPtpProbe`), Sony extended property parser (`SonyExtPropParser`), Creative Look applier (`SonyCreativeLookApplier`), and `MediaStoreSaver`.

## Build & Toolchain

- **JDK**: Java 21 (Gradle 8.11.1 and AGP 8.10.1 do not support Java 25+).
- **SDK**: `minSdk = 29`, `compileSdk = 36`, `targetSdk = 36`.
- **Versioning**: `VERSION_MAJOR` and `VERSION_MINOR` live in `gradle.properties`. `VERSION_PATCH` defaults to `0` locally and is set to `git rev-list --count HEAD` in CI:
  `versionCode = major * 1_000_000 + minor * 10_000 + patch`
- **Build commands**:
  - Debug APK: `./gradlew :app:assembleDebug`
  - Unit tests: `./gradlew testDebugUnitTest`
  - Custom patch version: `./gradlew :app:assembleDebug -PVERSION_PATCH=12`

## UI & Code Conventions

- **Theme**: Use `SonyAlphaPalette` and the shared components in `SonyCompanionTheme.kt` (`AlphaSectionLabel`, `AlphaButton`, `AlphaDivider`, `AlphaTextLink`, `AlphaSegmentedToggle`).
- **Palette**: OLED black (`#000000`), graphite panels (`#0E0E0E`, `#191919`, `#262626`), hairline borders (`#2B2B2B`), Alpha Orange (`#EB5A1E`). Corners are intentionally sharp (`0.dp` via `SonyFlatShapes`).
- **State**: Keep UI state in `MainViewModel` as `StateFlow`s collected with `collectAsStateWithLifecycle()`. Avoid placing protocol/socket logic in composables.
- **Permissions**: Runtime BLE, fine location, and notification permissions must be requested from UI launchers before starting scans or `LocationSyncService`.

## Repository Hygiene

- Never commit proprietary Sony SDK archives or binaries (`CrSDK*`, `sony-sdk/`, `*.so`, `*.dll`), keystores (`*.jks`, `*.keystore`, `keystore.properties`, `signing.properties`), or `local.properties`.
- Never hardcode personal SSIDs, passwords, MAC addresses, camera serials, or user file paths in source or docs.

## GitHub Releases & Changelogs

- Always update `CHANGELOG.md` with clear, human-readable text (grouped under **Added** / **Changed** / **Fixed**) describing what was modified in plain language—never rely solely on raw git commit messages.
- Every GitHub release must include clear, human-readable release notes describing what was added, changed, or fixed (matching `CHANGELOG.md`).
- Never publish or leave a GitHub release with empty notes, raw git-only changelogs, or an unexplained version bump. When creating or updating a release (or after CI creates one on push to `main`), ensure its body lists the human-readable changes using `gh release create --notes` or `gh release edit --notes`.
