# AGENTS.md

Master instructions and engineering reference for **SonyCompanion** (`com.sonycompanion.app`).

---

## 1. Mission, Goal & Philosophy

**SonyCompanion** is a local-first, zero-cloud Android companion application for Sony Alpha, ZV, Cinema Line, and Cyber-shot cameras (developed and validated primarily against the **ILCE-6700 / α6700**).

**Core goals:**
1. **Replace Sony Creators' App / Imaging Edge workflows cleanly with zero Sony account, telemetry, or cloud dependency.** Everything runs strictly between the Android device and camera over BLE, Wi-Fi (Direct AP or Shared LAN/Hotspot + optional SSH Access Authentication), or USB-C OTG.
2. **Non-blocking camera ergonomics.** Camera media browsing uses Sony's `RemoteTransfer` (`0x923B`–`0x923E`) protocol over a single persistent session (`MediaSessionActor`) rather than `0x9212` (`SDIO_SetContentsTransferMode`), so the camera body stays unlocked and ready to shoot while browsing/importing.
3. **Camera-agnostic & security-hardened.** Bonded device filters cover `ILCE-`, `ILME-`, `ZV-`, `DSC-`, `NEX-`, `SLT-`, and `SONY`; credentials are encrypted at rest via `AndroidKeyStore`; SSH host keys are TOFU-pinned; backups are disabled.
4. **Pro OLED-black Sony Alpha UI.** Sharp `0.dp` geometry, `#000000` OLED background, `#EB5A1E` Alpha Orange accents, single-source connection hub on the **Connect** tab.

---

## 2. Documentation Map (Read Before Making Changes)

To keep context focused, deep engineering references live under [`docs/`](docs/):

| Document | When to Read |
| :--- | :--- |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | Module dependencies, `MainViewModel` + `viewmodel/*` controller architecture, `MediaSessionActor` concurrency, Room DB schema/migrations, and security model (`SecretPrefsCipher`, SSH TOFU, `allowBackup=false`). |
| [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) | **Crucial before touching `:core:ble` or `:core:ptp`.** Documents exact Sony GATT UUIDs/payloads, Wi-Fi/SSH tunneling, `RemoteTransfer` vs `0x9212` binary formats, Creative Look/WB ordering, and **what we tried, what failed, and what works**. |
| [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md) | JDK/SDK toolchain, versioning formula, release keystore setup (local & GitHub Secrets), CI pipeline, and `AppUpdater` (`PackageInstaller` + pre-flight SHA-256 verification). |
| [`docs/UI_AND_CONVENTIONS.md`](docs/UI_AND_CONVENTIONS.md) | `SonyAlphaPalette`, `SonyCompanionTheme` primitives, edge-to-edge dark bar rules, Compose state/permission patterns, and testing checklist. |

---

## 3. Module & File Layout

- **`:app`** — Compose UI, lifecycle services, security, and self-updater:
  - `MainActivity.kt` — Edge-to-edge dark system bars (`SystemBarStyle.dark`), USB attach `onNewIntent`, 5-tab root (`Connect`, `Live`, `Transfer`, `Looks`, `Settings`) with landscape navigation rail on `Live`.
  - `UiStateModels.kt` — Shared immutable UI state models (`TransferUiState`, `LiveViewUiState`, `ConnectionUiState`, `CreativeLooksUiState`, `DiagnosticsUiState`, `AppUpdateUiState`).
  - `MainViewModel.kt` + `viewmodel/` — Connection coordinator (`BLE`, Wi-Fi Direct/Shared Wi-Fi, USB-C OTG) delegating cleanly to `LiveViewController`, `TransferController`, `LooksController`, `DiagnosticsController`, and `UpdateController` via `CameraSessionHost`.
  - `CameraScreen.kt` — Single centralized connection hub on the **Connect** tab (BLE pairing/link, GPS toggle, BLE Wi-Fi wake, QR Wi-Fi join, Shared Wi-Fi / Hotspot connect, Wi-Fi & Access Authen. settings).
  - `LiveViewScreen.kt` + `liveview/` — Responsive Portrait (`LiveViewPortraitLayout`) and Landscape Monitor (`LiveViewLandscapeLayout`, side-drawer picker + thumb rail) Live View UI (`LiveViewComponents`).
  - `TransferScreen.kt` — Google Photos–style grid (`Day` / `Month` / `Year`, Month/Year fast scrubber, multi-select, `HorizontalPager` viewer + EXIF metadata panel).
  - `LooksScreen.kt` + `SonyLookColorPreview.kt` — Creative Look preset list, live 8-swatch dual comparison simulator, slider/WB editor, Undo snapshot, Reset to `ST (0)` + `AWB`.
  - `SettingsScreen.kt` — Auto-connect, Forget Camera, JSON preset backup/restore, in-app GitHub Release updater, Setup Guide, and channel-filtered `Advanced Diagnostics` (`BLE`, `USB`, `Wi-Fi / PTP`, `All`).
  - `LocationSyncService.kt` — Foreground service (`connectedDevice|location`) feeding phone GPS over BLE.
  - `AppUpdater.kt` + `UpdateInstallReceiver.kt` — GitHub Releases checker, integrity/ZIP verifier, SHA-256 certificate pre-flight check, `PackageInstaller.Session` installer, and `Downloads` fallback.
  - `SecretPrefsCipher.kt` — AES-256-GCM encryption via `AndroidKeyStore` for saved Wi-Fi & SSH passwords.
  - `SonyQrParser.kt` — Parser for Sony `W01:` and standard `WIFI:` QR payloads.
  - `SonyCompanionTheme.kt` — `SonyAlphaPalette`, `SonyFlatShapes`, and shared UI components.
- **`:core:model`** — Pure Kotlin `@Serializable` domain models (`CameraModels`, `CreativeLookPreset`, `CreativeLookBase`, `CreativeLookSlot`, `WhiteBalanceMode`, `CreativeLookBackupBundle`).
- **`:core:database`** — Room database v2 (`SonyCompanionDatabase`, `MIGRATION_1_2`, `CreativeLookDao`, `PairedCameraDao`, `StarterPresets`, `PresetBackupCodec`).
- **`:core:ble`** — BLE scanner (`SonyBleScanner` + `0x012D` TLV parser), GATT connector (`SonyBleConnector`), UUID constants (`SonyBleConstants`), and GPS binary encoder (`SonyGpsPayloadEncoder`).
- **`:core:ptp`** — `MediaSessionActor` (single-threaded 3-tier priority coordinator), `SonyRemoteSession` (`0x9201` PC Remote Live View + `0xD2E4`/`0xD2DC` Touch AF + `S1`/`S2` shutter), `SonyLiveViewParser` (`0xFFFFC002`), `SonyRemotePropCodec` (dial/mode gating & property formatting), `MediaThumbnailCache` (24 MB RAM + 64 MB disk LRU), `PtpIpSession` (TCP `15740` + JSch SSH port `22`), `UsbPtpSession` / `UsbPtpProbe` (Android USB Host bulk PTP), `SonyRemoteTransferParser` (`0x923B`/`0x923C`), `PtpObjectParser`, `SonyExtPropParser` (`0x9209`), `SonyCreativeLookApplier` (`0x9205`), `MediaMetadataExtractor` (ExifInterface + truncated-ARW TIFF IFD fallback), and `MediaStoreSaver` (`Pictures/Imports`, `Movies/Imports`).

---

## 4. Non-Negotiable Invariants for AI Agents

Before modifying code, verify every change against these hard-won constraints:

1. **One PTP session at a time on the camera.**
   Sony Alpha bodies reject concurrent PTP/IP connections with `PKT_INIT_COMMAND failed (type=5)` (`Init_Fail`) and lose USB interface claims if stolen.
   - Always call `prepareExclusivePtpSession()` (`closeMediaSessionIfOpen()` + `ensureRemoteSessionClosed()`) via `CameraSessionHost` before opening `SonyRemoteSession`, Transfer scans, Creative Looks (`executeLookWrite`, `importCreativeLookFromCamera`, `probeCreativeLookOnCamera`), Diagnostics probes, or `disconnectWifiDirect()`.
   - Re-open lazily via `mediaActor.reattachEndpoint { ... }` when returning to Transfer Viewer/Download so the catalog isn't wiped.
2. **Do not re-introduce `0x9212` for browsing on RemoteTransfer cameras.**
   Calling `0x9212` (`SDIO_SetContentsTransferMode`) locks the camera body (*"Importing in camera images..."*) and disables shooting. Only fall back to `0x9212` / `LegacyPtp` when `PtpDeviceInfo.supportsRemoteTransfer` is `false`.
3. **Preserve `0x5005` White Balance sequencing.**
   In `SonyCreativeLookApplier.applyPreset()`, write `0x5005` (`WhiteBalance`) first, wait ~80 ms, and **re-fetch `0x9209`** before writing `0xD20F` (`ColorTemp`) and `0xD21C`/`0xD210` (`A-B`/`G-M` shifts); otherwise `0xD20F` remains `isEnabled=0` and is rejected.
4. **Never clobber user Shared Wi-Fi (`"auto"`) settings from passive BLE updates.**
   `MainViewModel`'s BLE credential collector must use `distinctUntilChanged()` on `wifiHotspotSsid to wifiHotspotPassword` and skip overwriting `wifiHostIp` when `wifiHostIp.equals("auto", ignoreCase = true) && wifiSsid.isBlank()`.
5. **Android 14+ Foreground Service permission gating (`targetSdk = 36`).**
   `LocationSyncService` declares `connectedDevice|location`. Always use `ServiceCompat.startForeground` and include `FOREGROUND_SERVICE_TYPE_LOCATION` **only** when location permission is granted and GPS sync is enabled.
6. **Never break Room DB schema compatibility or `applicationId` / release signing.**
   Keep `PairedCameraEntity` / `paired_cameras` intact (or write an explicit Room `Migration`) and preserve persistent signing config + `BuildConfig.GITHUB_OWNER_REPO` support in `app/build.gradle.kts` so in-app updates work in-place.
7. **Always guard `CancellationException` cleanly.**
   Never swallow `CancellationException` inside `runCatching` inside suspend/actor flows (especially `MediaSessionActor.fetchViewerData` and `downloadObjects`).

---

## 5. Build, Lint & Test Commands

- **JDK**: Java **21** required (`compileSdk = 36`, `minSdk = 29`, `targetSdk = 36`).
- **Debug APK**: `./gradlew :app:assembleDebug`
- **Release APK** (uses `keystore.properties` or `SIGNING_*` env vars when present): `./gradlew :app:assembleRelease`
- **All Unit Tests**: `./gradlew testDebugUnitTest`
- **Android Lint**: `./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug`

---

## 6. Repository Hygiene, Changelogs & Releases

- **Never commit**: proprietary Sony SDK archives/binaries (`CrSDK*`, `sony-sdk/`, `*.so`, `*.dll`), signing keystores/configs (`*.jks`, `*.keystore`, `keystore.properties`, `signing.properties`), `local.properties`, or personal SSIDs, passwords, MACs, serial numbers, or local file paths.
- **Always update `CHANGELOG.md`** with clear, human-readable entries grouped under `Added` / `Changed` / `Fixed`.
- **GitHub Releases**: Every GitHub Release must have human-readable release notes matching `CHANGELOG.md` (`.github/workflows/android-apk.yml` reads matching version headers from `CHANGELOG.md` and falls back to `--generate-notes`; use `gh release edit --notes` if creating/amending manually).
