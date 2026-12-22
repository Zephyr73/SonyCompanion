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
| [`docs/UI_AND_CONVENTIONS.md`](docs/UI_AND_CONVENTIONS.md) | `SonyAlphaPalette`, `SonyCompanionTheme` primitives, bundled Inter + JetBrains Mono typography, custom `SonyIcons`, optical `ic_sony_alpha` alignment, Compose stability, and testing checklist. |
| [`docs/TESTING_AND_DEBUGGING.md`](docs/TESTING_AND_DEBUGGING.md) | Running JVM unit tests with fakes, Android Lint, LeakCanary/StrictMode checks, Compose compiler reports, and Advanced Diagnostics. |

### Where Do I Change X? (Quick Lookup for Contributors & AI Agents)

| Task | Primary Files | Verify With |
| :--- | :--- | :--- |
| Add/edit Live View HUD control | `SonyRemotePropCodec.kt`, `LiveViewController.kt`, `LiveViewComponents.kt` | `SonyRemotePropCodecTest` |
| Change Transfer grid/grouping/thumbs | `TransferCatalogPipeline.kt`, `TransferController.kt`, `MediaBitmapStore.kt`, `TransferScreen.kt` | `TransferCatalogPipelineTest` |
| Modify BLE GATT / GPS / Wi-Fi wake | `SonyBleConnector.kt`, `SonyBleScanner.kt`, `SonyGpsPayloadEncoder.kt`, `LocationSyncService.kt` | `SonyBleProtocolTest`, `SonyGpsPayloadEncoderTest` |
| Modify Wi-Fi PTP/IP or USB PTP | `PtpIpSession.kt`, `UsbPtpSession.kt`, `MediaSessionActor.kt`, `SonyRemoteSession.kt` | `MediaSessionActorLifecycleTest`, `SonyRemoteTransferParserTest` |
| Modify Creative Looks / WB | `SonyCreativeLookApplier.kt`, `SonyWhiteBalanceApplier.kt`, `LooksController.kt`, `LooksScreen.kt` | `SonyCreativeLookApplierTest` |
| Modify Picture Profiles / Blockers | `PictureProfilePreset.kt`, `SonyPictureProfileApplier.kt`, `PictureProfileEditorDialog.kt`, `LooksDialogs.kt` | `SonyPictureProfileApplierTest` |
| Modify Color Palette / Tone Curve | `SonyColorMath.kt`, `SonyLookColorPreview.kt` | `SonyLookColorSimulatorTest` |
| Modify JSON Backup / SAF I/O | `SonyCompanionDatabase.kt` (`PresetBackupCodec`), `di/SafTextIo.kt`, `SettingsScreen.kt` | `PresetBackupCodecTest` |
| Update Diagnostics / Redaction | `DiagnosticsModels.kt`, `DiagnosticsRecorder.kt`, `DiagnosticsController.kt`, `SettingsScreen.kt` | `DiagnosticsRecorderTest` |
| Update App UI Theme / Icons / Logo | `SonyCompanionTheme.kt`, `ui/SonyIcons.kt`, `res/drawable/ic_sony_alpha.xml`, `res/font/` | `:app:lintDebug`, `:app:assembleDebug` |

---

## 3. Module & File Layout

- **`build-logic/`** — Gradle convention plugins (`sonycompanion.android.application`, `sonycompanion.android.library`, `sonycompanion.android.compose`, `sonycompanion.jvm.library`, `sonycompanion.android.room`) centralizing SDK 36, Java 21, Compose stability config (`app/compose_compiler_config.conf`), and Room schema export.
- **`:app`** — Compose UI, DI (`AppContainer`, `CameraPreferencesStore`, `SafTextIo`), lifecycle services, security, and self-updater:
  - `di/` — `AppContainer.kt`, `CameraPreferencesStore.kt`, `SafTextIo.kt` (`"wt"` truncating SAF writes).
  - `diagnostics/` — `DiagnosticsRecorder.kt` (500-entry chronological ring buffer + PII redaction).
  - `media/` — `MediaBitmapStore.kt` (off-main-thread sampled JPEG decoding + bounded RAM LRU).
  - `ui/` — `SonyIcons.kt` (custom 24dp camera-native vector iconography), `ConnectionModals.kt` (`CameraConnectionRequiredModal`).
  - `looks/` — `LooksDialogs.kt`, `LooksEditorDialogs.kt`, `LooksPresetCards.kt`, `PictureProfileEditorDialog.kt`, `PictureProfileParamSections.kt`.
  - `SonyColorMath.kt` / `SonyLookColorPreview.kt` — Linear-light + OKLCH color simulation, 10-swatch strips, and aligned tone curve graph.
  - `MainActivity.kt` — Edge-to-edge dark system bars (`SystemBarStyle.dark`), optical `ic_sony_alpha` header alignment, 5-tab root (`Connect`, `Live`, `Transfer`, `Looks`, `Settings`) with landscape navigation rail on `Live`.
  - `MainViewModel.kt` + `viewmodel/` — Connection coordinator (`BLE`, Wi-Fi Direct/Shared Wi-Fi, USB-C OTG) delegating cleanly to `LiveViewController`, `TransferController`, `TransferCatalogPipeline`, `LooksController`, `DiagnosticsController`, and `UpdateController` via `CameraSessionHost`.
- **`:core:model`** — Pure JVM Kotlin (`org.jetbrains.kotlin.jvm`) `@Serializable` domain & diagnostics models (`CameraModels`, `CreativeLookPreset`, `PictureProfilePreset`, `DiagnosticsModels`, `SonyJson`).
- **`:core:database`** — Room database v5 (`SonyCompanionDatabase` with exported schema JSONs under `schemas/`, `MIGRATION_1_2`–`MIGRATION_4_5`, `CreativeLookDao`, `PictureProfileDao`, `PairedCameraDao`, `StarterPresets`, `PresetBackupCodec` v4 with BOM + trailing-bytes recovery).
- **`:core:ble`** — BLE scanner (`SonyBleScanner` + `0x012D` TLV parser), GATT connector (`SonyBleConnector`, `SonyBleWifiWakeController`, `SonyBleLocationChannel`), UUID constants (`SonyBleConstants`), and GPS binary encoder (`SonyGpsPayloadEncoder`).
- **`:core:ptp`** — `MediaSessionActor` (`MediaCatalogScanner`, `MediaViewerFetcher`, `MediaDownloadRunner`, single-threaded 3-tier priority coordinator with `shutdown()`), `SonyRemoteSession` (`0x9201` PC Remote Live View + zero-copy `SonyLiveViewFrame` + 500ms telemetry throttle + `shutdown()`), `SonyLiveViewParser`, `SonyRemotePropCodec`, `MediaThumbnailCache`, `PtpIpSession`, `UsbPtpSession` / `UsbPtpProbe`, `SonySdioProtocol`, `SonyRemoteTransferParser`, `PtpObjectParser`, `SonyExtPropParser`, `SonyCameraColorGuard`, `SonyPropDumpFormatter`, `SonyCreativeLookApplier`, `SonyPictureProfileApplier`, `SonyWhiteBalanceApplier`, `MediaMetadataExtractor`, and `MediaStoreSaver`.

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
8. **Keep `StarterPresets.defaults()` empty in git and public/release builds; inject `local-creative-looks.md` only for local phone builds.**
   - `StarterPresets.defaults()` in `core/database/src/main/kotlin/com/sonycompanion/core/database/SonyCompanionDatabase.kt` MUST always return `emptyList()` in the repository and in public/CI/release builds. Never commit or push third-party recipes, `local-creative-looks.md`, or `*.pdf` recipe files.
   - **Local developer phone builds only**: When the user asks to build or install the app to their phone for local development and `local-creative-looks.md` exists in the repo root, temporarily populate `StarterPresets.defaults()` from `local-creative-looks.md` (with `CURRENT_VERSION = 4` so `LooksController.seedStarterPresetsIfNeeded()` seeds them), build and install to the phone, and **immediately revert** `SonyCompanionDatabase.kt` back to `emptyList()` (`CURRENT_VERSION = 3`) before finishing or committing.
9. **Prefer `0x500E` over `0xD201` for shooting-mode detection, and use `"wt"` for Android 10+ SAF overwrites.**
   - On ILCE-6700, `0xD201` reports DRO instead of Exposure Mode — always read `0x500E` first (see [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) §5).
   - Always open SAF output streams with `"wt"` via `SafTextIo.writeUtf8` so overwriting shorter files truncates cleanly (see [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) §4).

---

## 5. Build, Lint & Test Commands

- **JDK**: Java **21** required (`compileSdk = 36`, `minSdk = 29`, `targetSdk = 36`).
- **Debug APK**: `./gradlew :app:assembleDebug`
- **Release APK** (uses `keystore.properties` or `SIGNING_*` env vars when present): `./gradlew :app:assembleRelease`
- **All Unit Tests**: `./gradlew :core:model:test testDebugUnitTest --no-daemon`
- **Android Lint**: `./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon`

---

## 6. Repository Hygiene, Changelogs & Releases

- **Never commit**: proprietary Sony SDK archives/binaries (`CrSDK*`, `sony-sdk/`, `*.so`, `*.dll`), signing keystores/configs (`*.jks`, `*.keystore`, `keystore.properties`, `signing.properties`), `local.properties`, local recipe files (`local-creative-looks.md`, `*.pdf`), or personal SSIDs, passwords, MACs, serial numbers, or local file paths.
- **Always update `CHANGELOG.md`** with clear, human-readable entries grouped under `Added` / `Changed` / `Fixed`.
- **GitHub Releases**: Every GitHub Release must have human-readable release notes matching `CHANGELOG.md` (`.github/workflows/android-apk.yml` reads matching version headers from `CHANGELOG.md` and falls back to `--generate-notes`; use `gh release edit --notes` if creating/amending manually).
