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
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | Module dependencies, `MainViewModel` + `viewmodel/*` controller architecture, `MediaSessionActor` concurrency, Room DB schema/migrations, and security model (`SecretPrefsCipher`, SSH TOFU, `allowBackup=false`, FOSS guarantees). |
| [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) | **Crucial before touching `:core:ble` or `:core:ptp`.** Documents exact Sony GATT UUIDs/payloads, Wi-Fi/SSH tunneling, `RemoteTransfer` vs `0x9212`, Live View (`0xFFFFC002`), Creative Look/WB ordering, Picture Profiles (`0xD23F`/`0xD0E0`–`0xD0F8`), and **what we tried, what failed, and what works**. |
| [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md) | JDK/SDK toolchain, versioning formula, release keystore setup (local & GitHub Secrets), CI FOSS/quality gates, fork quick-start, and `AppUpdater` (`PackageInstaller` + pre-flight SHA-256 verification). |
| [`docs/UI_AND_CONVENTIONS.md`](docs/UI_AND_CONVENTIONS.md) | `SonyAlphaPalette`, `SonyCompanionTheme` primitives, bundled Inter + JetBrains Mono typography, custom `SonyIcons`, optical `ic_sony_alpha` alignment, Compose stability, and testing checklist. |
| [`docs/TESTING_AND_DEBUGGING.md`](docs/TESTING_AND_DEBUGGING.md) | Running JVM/Robolectric/Compose UI tests with fakes, JaCoCo coverage, Android Lint, LeakCanary/StrictMode checks, Compose compiler reports, and Advanced Diagnostics. |

### Where Do I Change X? (Quick Lookup for Contributors & AI Agents)

| Task | Primary Files | Verify With |
| :--- | :--- | :--- |
| Add/edit Live View HUD control | `SonyRemotePropCodec.kt`, `LiveViewController.kt`, `LiveViewComponents.kt`, `LiveViewPortraitLayout.kt`, `LiveViewLandscapeLayout.kt` | `SonyRemotePropCodecTest`, `SonyRemoteSessionTest` |
| Change Transfer grid/grouping/thumbs | `TransferCatalogPipeline.kt`, `TransferController.kt`, `MediaBitmapStore.kt`, `TransferScreen.kt`, `transfer/TransferToolbar.kt`, `transfer/TransferFastScrollbar.kt` | `TransferCatalogPipelineTest`, `TransferControllerTest`, `TransferToolbarTest` |
| Modify BLE GATT / GPS / Wi-Fi wake | `SonyBleConnector.kt`, `SonyBleWifiWakeController.kt`, `SonyBleLocationChannel.kt`, `BleGattQueue.kt`, `BleCredentialParser.kt`, `SonyBleScanner.kt`, `SonyGpsPayloadEncoder.kt`, `LocationSyncService.kt` | `SonyBleProtocolTest`, `SonyGpsPayloadEncoderTest` |
| Modify Wi-Fi PTP/IP or USB PTP | `PtpIpSession.kt`, `PtpIpDiscovery.kt`, `UsbPtpSession.kt`, `MediaSessionActor.kt`, `MediaCatalogScanner.kt`, `SonyRemoteSession.kt` | `MediaSessionActorLifecycleTest`, `MediaSessionActorSchedulerTest`, `PtpIpDiscoveryTest`, `PtpIpSessionTest` |
| Modify Creative Looks / WB | `SonyCreativeLookApplier.kt`, `SonyWhiteBalanceApplier.kt`, `LooksController.kt`, `LooksScreen.kt`, `looks/LooksToolbar.kt` | `SonyCreativeLookApplierTest`, `LooksControllerTest`, `ComposeUiSmokeTest` |
| Modify Picture Profiles / Blockers | `PictureProfilePreset.kt`, `SonyCameraColorGuard.kt`, `SonyPictureProfileApplier.kt`, `PictureProfileEditorDialog.kt`, `PictureProfileParamSections.kt`, `LooksDialogs.kt` | `SonyPictureProfileApplierTest`, `SonyCameraColorGuardTest`, `ComposeUiSmokeTest` |
| Modify Color Palette / Tone Curve | `SonyColorMath.kt`, `SonyLookColorPreview.kt` | `SonyLookColorSimulatorTest` |
| Modify JSON Backup / SAF I/O | `SonyCompanionDatabase.kt` (`PresetBackupCodec`), `di/SafTextIo.kt`, `SettingsScreen.kt` | `PresetBackupCodecTest`, `SonyCompanionDatabaseMigrationTest` |
| Modify Root Nav / Refresh Rate / Permissions | `MainActivity.kt`, `navigation/SonyCompanionRoot.kt`, `navigation/RootNavigationChrome.kt`, `navigation/TabRoutes.kt`, `ui/PermissionRequester.kt` | `ComposeUiSmokeTest`, `:app:lintDebug` |
| Modify QR Scanner / In-App Updater | `qr/QrScannerDialog.kt`, `SonyQrParser.kt`, `AppUpdater.kt`, `UpdateController.kt`, `UpdateInstallReceiver.kt`, `settings/ReleaseChangelogDialog.kt`, `settings/ReleaseNotesFormatter.kt` | `QrScannerDecoderTest`, `SonyQrParserTest`, `AppUpdaterTest`, `ReleaseNotesFormatterTest` |
| Update Diagnostics / Redaction / Probes | `DiagnosticsModels.kt`, `DiagnosticsRecorder.kt`, `DiagnosticsController.kt`, `CameraSessionHost.kt` (`SshKnownHostsStore`), `settings/AdvancedDiagnosticsView.kt`, `settings/DiagnosticsComponents.kt`, `SettingsScreen.kt` | `DiagnosticsRecorderTest`, `ComposeUiSmokeTest` |
| Update App UI Theme / Icons / Logo | `SonyCompanionTheme.kt`, `AlphaComponents.kt`, `ui/SonyIcons.kt`, `res/drawable/ic_sony_alpha.xml`, `res/font/` | `:app:lintDebug`, `:app:assembleDebug` |

---

## 3. Module & File Layout

- **`build-logic/`** — Gradle convention plugins (`sonycompanion.android.application`, `sonycompanion.android.library`, `sonycompanion.android.compose`, `sonycompanion.jvm.library`, `sonycompanion.android.room`) centralizing SDK 36, Java 21, Compose stability config (`app/compose_compiler_config.conf`), and Room schema export.
- **`:app`** — Compose UI, DI (`AppContainer`, `CameraPreferencesStore`, `SafTextIo`), lifecycle services, security, and self-updater:
  - `camera/` — `ConnectionCards.kt`.
  - `di/` — `AppContainer.kt`, `CameraPreferencesStore.kt`, `SafTextIo.kt` (`"wt"` truncating SAF writes).
  - `diagnostics/` — `DiagnosticsRecorder.kt` (500-entry chronological ring buffer + multi-channel filtering + PII redaction).
  - `liveview/` — `LiveViewComponents.kt`, `LiveViewPortraitLayout.kt`, `LiveViewLandscapeLayout.kt`.
  - `looks/` — `LooksToolbar.kt` (two-row filter dropdown + aligned action toolbar), `LooksDialogs.kt`, `LooksEditorDialogs.kt`, `LooksPresetCards.kt`, `PictureProfileEditorDialog.kt`, `PictureProfileParamSections.kt`.
  - `media/` — `MediaBitmapStore.kt` (off-main-thread sampled JPEG decoding + bounded RAM LRU).
  - `navigation/` — `SonyCompanionRoot.kt` (5-tab root with adaptive landscape navigation rail on `Live`), `RootNavigationChrome.kt`, `TabRoutes.kt`.
  - `qr/` — `QrScannerDialog.kt` (pure-FOSS CameraX + ZXing QR scanner).
  - `settings/` — `AdvancedDiagnosticsView.kt`, `DiagnosticsComponents.kt`, `CameraSetupGuideDialog.kt`, `ReleaseChangelogDialog.kt`, `ReleaseNotesFormatter.kt`.
  - `transfer/` — `MediaViewerOverlay.kt`, `TransferDialogs.kt`, `TransferFastScrollbar.kt`, `TransferToolbar.kt`.
  - `ui/` — `SonyIcons.kt` (custom 24dp camera-native vector iconography), `ConnectionModals.kt` (`CameraConnectionRequiredModal`), `PermissionRequester.kt` (`rememberPermissionFlow`).
  - `AlphaComponents.kt` — Shared Sony Alpha OLED flat UI primitives.
  - `SonyColorMath.kt` / `SonyLookColorPreview.kt` — Linear-light + OKLCH color simulation, 10-swatch strips, and aligned tone curve graph.
  - `MainActivity.kt` — Minimal entry point: edge-to-edge dark system bars (`SystemBarStyle.dark`), Android 15+ Adaptive Refresh Rate (ARR) / peak-Hz soft hint, USB attach intents, and hosting `SonyCompanionRoot`.
  - `MainViewModel.kt` + `viewmodel/` — Coordinator implementing `CameraSessionHost` (including `SshKnownHostsStore`), delegating cleanly to `CameraConnectionController`, `LiveViewController`, `TransferController`, `TransferCatalogPipeline`, `LooksController`, `DiagnosticsController`, and `UpdateController`.
- **`:core:model`** — Pure JVM Kotlin (`org.jetbrains.kotlin.jvm`) `@Serializable` domain & utility layer: `AppDispatchers`, `CoroutineUtils` (`runCatchingCancellable`), `CreativeLookPreset`, `PictureProfilePreset`, `DiagnosticsModels`, and `SonyJson`.
- **`:core:database`** — Room database v5 (`SonyCompanionDatabase` with exported schema JSONs under `schemas/`, `MIGRATION_1_2`–`MIGRATION_4_5`, `Daos.kt`, `Entities.kt`, `StarterPresets`, `PresetBackupCodec` v4 with BOM + trailing-bytes recovery).
- **`:core:ble`** — BLE scanner (`SonyBleScanner` + `0x012D` TLV parser), GATT connector (`SonyBleConnector`, `SonyBleWifiWakeController`, `SonyBleLocationChannel`, `BleGattQueue`, `BleCredentialParser`), UUID constants (`SonyBleConstants`), and GPS binary encoder (`SonyGpsPayloadEncoder`).
- **`:core:ptp`** — `MediaSessionActor` (`MediaCatalogScanner`, `MediaViewerFetcher`, `MediaDownloadRunner`, single-threaded 3-tier priority coordinator with `shutdown()`), `SonyRemoteSession` (`0x9201` PC Remote Live View + zero-copy `SonyLiveViewFrame` + 500ms telemetry throttle + `shutdown()`), `SonyLiveViewParser`, `SonyRemotePropCodec`, `MediaThumbnailCache`, `MediaComparators`, `PtpIpSession`, `PtpIpDiscovery`, `UsbPtpSession` / `UsbPtpProbe`, `SonySdioProtocol`, `SonyRemoteTransferParser`, `PtpObjectParser`, `SonyExtPropParser`, `SonyCameraColorGuard`, `SonyPropDumpFormatter`, `SonyCreativeLookApplier`, `SonyPictureProfileApplier`, `SonyWhiteBalanceApplier`, `MediaMetadataExtractor`, and `MediaStoreSaver`.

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
   - On ILCE-6700, `0xD201` reports DRO instead of Exposure Mode — always read `0x500E` first (see [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) §6).
   - Always open SAF output streams with `"wt"` via `SafTextIo.writeUtf8` so overwriting shorter files truncates cleanly (see [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) §4).
10. **Pure-FOSS compliance & side-by-side package IDs.**
    - Never introduce `com.google.android.gms`, `com.google.firebase`, or `com.android.billingclient` dependencies. Keep `dependenciesInfo { includeInApk = false; includeInBundle = false }` in `app/build.gradle.kts` (enforced by CI).
    - Debug builds use `applicationIdSuffix = ".debug"` (`com.sonycompanion.app.debug`) so dev installs never overwrite release installs (`com.sonycompanion.app`).
11. **Detekt `LargeClass` (700-line cap) & injected `AppDispatchers`.**
    - Keep classes ≤ 700 lines (`config/detekt/detekt.yml`; `CameraConnectionController.kt` sits at 695 lines — extract helpers rather than growing it).
    - Never hardcode `Dispatchers.IO`/`Dispatchers.Default` (`coroutines:InjectDispatcher`); inject `AppDispatchers`. All public/internal composables must satisfy `nlopez/compose-rules` (`Modifier` defaults, no wildcard/unused imports).
12. **Windows PowerShell 5.1 shell conventions.**
    - On Windows dev machines, use `;` with `$LASTEXITCODE` checks instead of `&&`/`||`, and capture screenshots via `adb shell screencap -p /data/local/tmp/screen.png` + `adb pull` (never PowerShell `>` binary redirection).

---

## 5. Build, Lint & Test Commands

- **JDK**: Java **21** required (`compileSdk = 36`, `minSdk = 29`, `targetSdk = 36`).
- **Debug APK**: `./gradlew :app:assembleDebug`
- **Release APK** (uses `keystore.properties` or `SIGNING_*` env vars when present): `./gradlew :app:assembleRelease`
- **All Unit & UI Tests**: `./gradlew :core:model:test testDebugUnitTest --no-daemon` *(add `-Pcoverage=true` with `jacocoTestReport`/`createDebugUnitTestCoverageReport` for coverage)*
- **Detekt (local & CI type-resolved)**:
  - `./gradlew detekt --no-daemon`
  - `./gradlew :core:model:detektMain :core:ble:detektDebug :core:ptp:detektDebug :core:database:detektDebug :app:detektDebug --no-daemon`
- **Android Lint**: `./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon`

---

## 6. Repository Hygiene, Changelogs & Releases

- **Never commit**: proprietary Sony SDK archives/binaries (`CrSDK*`, `sony-sdk/`, `*.so`, `*.dll`), local firmware RE notes (`docs/A6700-FIRMWARE/`, `BODYDATA.DAT`), signing keystores/configs (`*.jks`, `*.keystore`, `keystore.properties`, `signing.properties`), `local.properties`, local recipe files (`local-creative-looks.md`, `*.pdf`), or personal SSIDs, passwords, MACs, serial numbers, or local file paths.
- **Keep docs living & self-correcting**: Whenever new hardware/protocol findings are discovered or a previous conclusion/assumption is disproven, immediately update [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) (and any other affected `docs/*.md`, plus local gitignored research notes such as `docs/A6700-FIRMWARE/` when present) rather than leaving stale or contradicted notes behind.
- **Always update `CHANGELOG.md`** with clear, human-readable entries grouped under `Added` / `Changed` / `Fixed`.
- **Versioning**: Only the user changes `VERSION_MAJOR` or `VERSION_MINOR` in `gradle.properties`. The `CHANGELOG.md` release heading must match the built version.
- **GitHub Releases**: Every GitHub Release must have human-readable release notes matching `CHANGELOG.md` (`.github/workflows/android-apk.yml` reads matching version headers from `CHANGELOG.md` and falls back to `--generate-notes`; use `gh release edit --notes` if creating/amending manually).
