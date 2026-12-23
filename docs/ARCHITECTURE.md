# SonyCompanion Architecture

This document describes the module boundaries, state management, concurrency model, persistence layer, and security architecture of **SonyCompanion**.

---

## 1. Module Dependency Graph

```text
          ┌──────────────────────────────┐
          │            :app              │  Compose UI, MainViewModel, LocationSyncService,
          │  (com.sonycompanion.app)     │  AppUpdater, SecretPrefsCipher, SonyQrParser
          └──────┬───────┬───────┬───────┘
                 │       │       │
        ┌────────┘       │       └────────┐
        ▼                ▼                ▼
  ┌───────────┐   ┌─────────────┐   ┌───────────┐
  │ :core:ble │   │ :core:ptp   │   │:core:db   │  Room v5, Daos, StarterPresets,
  │           │   │             │   │           │  PresetBackupCodec (v4)
  └─────┬─────┘   └──────┬──────┘   └─────┬─────┘
        │                │                │
        └────────────────┼────────────────┘
                         ▼
                 ┌───────────────┐
                 │  :core:model  │  Pure Kotlin @Serializable models & AppDispatchers
                 └───────────────┘
```

- **`:core:model`** has zero Android framework dependencies (`kotlin("jvm")`)—only `kotlinx.serialization.json`, `SonyJson` (shared `ignoreUnknownKeys` + `encodeDefaults` configs), `AppDispatchers` (with lazy `Dispatchers.Main.immediate` resolution), `CoroutineUtils` (`runCatchingCancellable`), and domain/diagnostics models (`CreativeLookPreset`, `PictureProfilePreset`, `DiagnosticsModels`).
- **`:core:database`** depends only on `:core:model`, Room (`2.7.1` via KSP with `exportSchema = true` into `core/database/schemas/`), and `kotlinx.serialization`.
- **`:core:ble`** wraps Android BLE scanning (`0x012D`) and GATT operations (`8000DD00` via `SonyBleLocationChannel`, `8000CC00` via `SonyBleWifiWakeController`, `BleCredentialParser`, `BleGattQueue`), emitting `StateFlow<BleConnectionState>` and structured events to `DiagnosticsSink`.
- **`:core:ptp`** owns all Wi-Fi PTP/IP (TCP `15740` + JSch SSH port `22`, `PtpIpDiscovery`), USB Host bulk PTP, `SonySdioProtocol`, `MediaSessionActor` (`MediaCatalogScanner`, `MediaViewerFetcher`, `MediaDownloadRunner`), `MediaComparators`, `SonyRemoteSession`, `SonyLiveViewParser`, `SonyRemotePropCodec`, EXIF parsing, `MediaStoreSaver`, acyclic `SonyCameraColorGuard` + `SonyPropDumpFormatter`, `SonyCreativeLookApplier`, `SonyPictureProfileApplier`, and shared `SonyWhiteBalanceApplier`.
- **`:app`** wires everything together in `AppContainer` (`SonyCompanionApp.container`, `SafTextIo`, `CameraPreferencesStore`) and `MainViewModel` (`MainViewModel.factory`), with `MainActivity` serving strictly as a minimal edge-to-edge + Android 15+ Adaptive Refresh Rate (ARR) / peak-Hz entry point hosting `SonyCompanionRoot`. UI is organized into modular packages: `AlphaComponents.kt`, `SonyColorMath.kt` / `SonyLookColorPreview.kt` (`SonyLookColorSimulator`), `ui/{SonyIcons,ConnectionModals,PermissionRequester}.kt`, `navigation/{SonyCompanionRoot,RootNavigationChrome,TabRoutes}.kt`, `camera/ConnectionCards.kt`, `liveview/{LiveViewComponents,LiveViewPortraitLayout,LiveViewLandscapeLayout}.kt`, `looks/{LooksToolbar,LooksDialogs,LooksEditorDialogs,LooksPresetCards,PictureProfileEditorDialog,PictureProfileParamSections}.kt`, `transfer/{MediaViewerOverlay,TransferDialogs,TransferFastScrollbar,TransferToolbar}.kt`, `qr/QrScannerDialog.kt`, and `settings/{AdvancedDiagnosticsView,DiagnosticsComponents,CameraSetupGuideDialog,ReleaseChangelogDialog,ReleaseNotesFormatter}.kt`.

---

## 2. State Management (`MainViewModel` & Controllers)

Reactive UI state is exposed via `MainViewModel` (`AndroidViewModel`) as `StateFlow`s collected in Compose via `collectAsStateWithLifecycle()` (hosted in `navigation/SonyCompanionRoot.kt`, with `navigation/TabRoutes.kt` and `navigation/RootNavigationChrome.kt`). Under Compose Strong Skipping Mode (`app/compose_compiler_config.conf`), large gallery collections (`TransferUiState.items`/`filteredItems`/`sections`/`scrollAnchors`, `MediaSectionUi.items`/`handles`) intentionally use standard `List<T>` (`O(1)` referential checks) while multi-screen navigation uses `PredictiveBackHandler` (`SettingsScreen`, `TransferScreen`). Domain logic is split across six focused internal controllers in `com.sonycompanion.app.viewmodel` sharing a `CameraSessionHost` interface (`CameraConnectionController`, `LiveViewController`, `TransferController`, `LooksController`, `DiagnosticsController`, `UpdateController`):

| StateFlow | Owner | Type | Responsibility |
| :--- | :--- | :--- | :--- |
| `presets` | `LooksController` | `StateFlow<ImmutableList<CreativeLookPreset>>` | Live Room query (`ORDER BY isFavorite DESC, updatedAtEpochMs DESC`). |
| `pictureProfiles` | `LooksController` | `StateFlow<ImmutableList<PictureProfilePreset>>` | Live Room query for Picture Profile presets (`PP1`–`PP11`, `PPLUT1`–`PPLUT4`). |
| `bleConnection` | `MainViewModel` | `StateFlow<BleConnectionState>` | Directly mirrors `SonyBleConnector.state` (link state, bond state, GPS count, CC06/CC07/CC09/CC0C Wi-Fi wake state). |
| `connection` | `CameraConnectionController` | `StateFlow<ConnectionUiState>` | Saved camera address/name, auto-connect & GPS toggles, active Wi-Fi SSID/status, USB attachment status. |
| `liveView` | `LiveViewController` | `StateFlow<LiveViewUiState>` | Exposure/AF HUD properties, mode/dial gating, Touch AF reticle, and throttled (500ms) FPS/latency telemetry. |
| `liveViewFrame` | `LiveViewController` | `StateFlow<LiveViewFrameBitmap>` | Isolated 30fps triple-buffered `inBitmap` stream collected only by `ViewfinderBitmapLayer`. |
| `transfer` | `TransferController` | `StateFlow<TransferUiState>` | Active transport (`USB`/`WIFI`), off-thread `TransferCatalogPipeline` (`filteredItems`, `sections`, `scrollAnchors`), `selectedHandles`, bounded `MediaBitmapStore` previews, and `TransferSettings`. |
| `looks` | `LooksController` | `StateFlow<CreativeLooksUiState>` | Active section (`CREATIVE_LOOKS`/`PICTURE_PROFILES`), target (`WIFI`/`USB`), `cameraReadiness`, `activeBlocker`, `pendingBlockedLook`/`pendingBlockedProfile`, pre-apply Undo baselines (`baselineCameraLook`/`baselineCameraProfile`), busy flag, and auto-dismissing status sequence (`statusText`, `statusIsError`, `statusSequence`). |
| `diagnostics` | `DiagnosticsController` | `StateFlow<DiagnosticsUiState>` | BLE scan results, probe logs, `activeProbeLabel`, `sshKnownHosts` (`SshKnownHostsStore`), `debugDumpFiles` (`BuildConfig.DEBUG`), thumbnail cache size, status banner. Chronological `DiagnosticsRecorder` ring-buffer entries (500 cap, multi-channel filtered) are exposed separately via lazy `diagnosticEntries: StateFlow<ImmutableList<DiagEntry>>` (`WhileSubscribed(5_000L)`). |
| `updateState` | `UpdateController` | `StateFlow<AppUpdateUiState>` | Current version, latest GitHub `ReleaseInfo`, download progress, `downloadedApkPath`, `PackageInstaller` outcomes, permission & signature mismatch states. |

---

## 3. Single-Session Concurrency & `MediaSessionActor`

### Why an Actor Exists
Sony Alpha cameras enforce strict transport constraints:
- **Wi-Fi PTP/IP** permits **only one** active `InitCommand` session at a time. Opening a second socket while the gallery holds one causes `PTP/IP InitCommand failed (type=5)`.
- **USB Host** binds one exclusive `UsbDeviceConnection.claimInterface(..., true)` handle per session.

Previously, scanning, thumbnail loading, viewer previews, and downloads opened overlapping sessions or blocked sequentially on Pass 2 thumbnails, causing `type=5` collisions and stalled UI.

### How `MediaSessionActor` Works
`MediaSessionActor` runs a single-threaded event loop (`Executors.newSingleThreadExecutor("SonyMediaActor")`) managing one persistent `PtpEndpoint` (`PtpIpSession.openMediaEndpoint` or `UsbPtpSession.openMediaEndpoint`) with a **3-tier priority scheduler**:

1. **Priority 1 (`immediateQueue` — Immediate):**
   - `CustomSessionTask`: `startSession` / `reattachEndpoint`
   - `ViewerTask`: Screennail (`0x923E` type `2`) -> quick callback -> full JPEG or 512 KB header (`0x923D`/`0x101B`) -> EXIF extraction (`MediaMetadataExtractor`). Checks `done.isCancelled` before and between steps so fast swiping in `HorizontalPager` cancels stale downloads cleanly.
   - `DownloadBatchTask`: Streams full objects straight into `MediaStoreSaver.saveWithStreamBlocking` with zero temp files.
2. **Priority 2 (`visibleItemsRef` — Viewport):**
   - Fetches thumbnails (`0x923E` type `1` or `0x100A`) only for handles currently visible in `TransferScreen`'s `LazyVerticalGrid`, backed by `MediaThumbnailCache` (24 MB in-memory `LruCache` + 64 MB disk LRU in `cacheDir/media_thumbs`).
3. **Priority 3 (Background Catalog):**
   - Chunked metadata pagination (`0x923B`/`0x923C` in 8-date newest-first windows of 100 items, or 24-handle MTP chunks) yielding back to Priority 1 & 2 after every chunk.

### Cross-Feature Session Yielding
Whenever the user triggers **Live View**, **Creative Looks / Picture Profiles** (`Apply`, `Import`, `Undo`, `Reset`), **Diagnostics probes**, or **Wi-Fi Disconnect**, controllers call `host.prepareExclusivePtpSession()` (`closeMediaSessionAndWait()` + `ensureRemoteSessionClosed()` via `CameraSessionHost`) so the camera's single PTP slot is cleanly released before opening the next session. If the user returns to Transfer and opens a photo or taps Import, `ensureMediaSessionReady()` transparently calls `mediaActor.reattachEndpoint { ... }` without wiping or re-scanning the already-loaded catalog.

---

## 4. Persistence & Database

### Room Database (`SonyCompanionDatabase`, v5)
- **`creative_look_presets` (`CreativeLookPresetEntity`)**:
  - Stores all 8 Creative Look parameters (`contrast`, `highlights`, `shadows`, `fade`, `saturation`, `sharpness`, `sharpnessRange`, `clarity`), `baseLook`, `targetSlot`, `wbMode`, legacy `includeWhiteBalance`, `whiteBalanceKelvin`, fractional `wbShiftAmberBlue` (0.5 steps, `-7.0..+7.0`), `wbShiftGreenMagenta` (0.25 steps, `-7.0..+7.0`), `notes`, `tagsCsv`, `isFavorite`, `isStarter`.
  - **`MIGRATION_1_2`** added `wbMode TEXT NOT NULL DEFAULT 'KEEP_CAMERA'` and backfilled `'KELVIN'` where `includeWhiteBalance = 1`.
  - **`MIGRATION_2_3`** rebuilds `creative_look_presets` with `REAL` columns for `wbShiftAmberBlue` and `wbShiftGreenMagenta`, preserving existing integer shift values via `CAST(... AS REAL)`.
  - **`MIGRATION_3_4`** adds `picture_profile_presets` (`PictureProfilePresetEntity`) for `PP1`–`PP11` and `PPLUT1`–`PPLUT4`.
  - **`MIGRATION_4_5`** adds `customizeParameters INTEGER NOT NULL DEFAULT 0`, `parametersJson TEXT NOT NULL DEFAULT ''`, and `userLutIndex INTEGER` to `picture_profile_presets` (exported schema `core/database/schemas/com.sonycompanion.core.database.SonyCompanionDatabase/5.json`).
- **`paired_cameras` (`PairedCameraEntity`)**:
  - Retained in schema v5 for migration compatibility. Keep it in `@Database` unless writing an explicit Room migration.
- **`StarterPresets`**:
  - Public and repository builds intentionally ship `emptyList()` (no pre-existing third-party presets). `LooksController.seedStarterPresetsIfNeeded()` never deletes or overwrites existing presets in Room when updating, only inserting missing starter IDs when a non-empty `defaults()` list bumps `StarterPresets.CURRENT_VERSION`.
  - Note: `SharedPreferences` (`sony_companion_prefs`) retains `starter_presets_version` so local developer builds using an external `local-creative-looks.md` note can seed presets into a personal device without shipping them in git.
- **`PresetBackupCodec` (`schemaVersion = 4`)**:
  - Exports/imports `CreativeLookBackupBundle` (`presets` + `pictureProfiles`, including full 25-parameter PP customization and `userLutIndex`) with `ignoreUnknownKeys = true` and backward compatibility for v1–v3 backups via `CreativeLookPreset.effectiveWbMode` and `.clamped()`.
  - Strips any leading UTF-8 BOM (`\uFEFF`) and falls back to extracting the first balanced top-level JSON object (ignoring braces/quotes inside strings) to recover backups previously corrupted by non-truncating SAF overwrites.
- **`SafTextIo.writeUtf8` (Android 10+ SAF Safety)**:
  - Opens SAF output streams with `"wt"` (write + truncate) mode, falling back to default `openOutputStream(uri)` only when a provider rejects `"wt"`, preventing stale tail bytes when overwriting shorter files. `SettingsScreen` launches JSON imports with `application/json`, `text/plain`, and `application/octet-stream`.

### `SharedPreferences` (`sony_companion_prefs`)
Stores connection preferences (`saved_camera_address`, `saved_camera_name`, `auto_connect_ble`, `gps_sync_enabled`, `starter_presets_version`) and `TransferSettings` (`import_format`, `include_videos`, `wifi_ssid`, `wifi_password`, `wifi_host_ip`, `use_access_authen`, `ssh_username`, `ssh_password`).

---

## 5. Security & Privacy Architecture

1. **Encrypted Passwords at Rest (`SecretPrefsCipher`)**:
   - `wifi_password` and `ssh_password` are encrypted with an AES-256-GCM key stored in `AndroidKeyStore` (`sony_companion_prefs_v1`, prefixed with `v1:`). Legacy plaintext entries are automatically upgraded on read.
2. **Backups Disabled**:
   - `AndroidManifest.xml` sets `android:allowBackup="false"` so neither encrypted preferences (whose KeyStore keys don't migrate cleanly) nor camera credentials leak to cloud backups.
3. **SSH Host-Key Pinning (TOFU)**:
   - `PtpIpSession` uses JSch with `filesDir/ssh_known_hosts` and `StrictHostKeyChecking = ask` + `UserInfo` TOFU callback: unknown keys are pinned on first connect, and changed keys fail with an explicit spoofing/camera-switch warning. Pins can be inspected and cleared selectively via **Settings → Advanced Diagnostics → Clear SSH Keys** (`SshKnownHostsStore.clear()`) without forgetting BLE pairing, or cleared alongside BLE pairing via **Forget Saved Camera**.
4. **MediaStore Filename Sanitization**:
   - `MediaStoreSaver.sanitizeFilename` strips directory separators, leading dots, and control chars before inserting into `MediaStore`.
5. **Hardened Broadcast Receivers & Intents (`CameraConnectionController`, `UpdateInstallReceiver`)**:
   - `ACTION_USB_PERMISSION` is package-targeted and registered with `ContextCompat.RECEIVER_NOT_EXPORTED`, while OS protected hardware broadcasts (`ACTION_USB_DEVICE_ATTACHED`/`DETACHED`, `LocationManager.MODE_CHANGED_ACTION`) use `ContextCompat.RECEIVER_EXPORTED`.
   - `IntentCompat.getParcelableExtra` is used for `UsbDevice` and `Intent.EXTRA_INTENT`; `UpdateInstallReceiver` clears `selector`, removes `FLAG_GRANT_*_URI_PERMISSION`, and pins `resolveActivity` before launching Android's package installer prompt.
6. **Verified Self-Updates (`AppUpdater`)**:
   - Rejects non-HTTPS or non-GitHub (`github.com` / `*.githubusercontent.com`) asset URLs across all redirect hops (`URI.resolve` relative redirect handling), discovers and streams `.apk.sha256` checksum verification when published alongside the release, verifies downloaded byte length + ZIP header (`PK\x03\x04`), and compares APK signing certificates via `GET_SIGNING_CERTIFICATES` before installing.
7. **Pure-FOSS / Zero Telemetry**:
   - Zero `com.google.android.gms`, `com.google.firebase`, or `com.android.billingclient` dependencies (checked in CI), local CameraX + ZXing QR scanning (`QrScannerDialog`), and `dependenciesInfo { includeInApk = false; includeInBundle = false }` so APKs omit Play Store dependency metadata blocks.
