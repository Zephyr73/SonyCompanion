# Changelog

All notable changes to **SonyCompanion** are documented in this file.

## [Unreleased]

### Added
- **ILCE-6700 BODYDATA v2.00 Reverse-Engineering Notes**: Added offline static analysis docs under `docs/A6700-FIRMWARE/` (`BODYDATA_ILCE6700_v2.00_RE.md`, `BODYDATA_DECRYPTED_PAYLOAD.md`, `FIRMWARE_MAP.md`, `NFLASHA15_TREE.txt`, `NFLASHA15_ELF_INVENTORY.md`, `NFLASHA7_ROOTFS_INVENTORY.md`, `INITRD_INVENTORY.md`, `SQUASHFS_UPDATER_INVENTORY.md`, `DTB_CXD90057_MAP.md`, `CREATIVE_LOOK_PICTURE_PROFILE_REMOTE_MAP.md`) covering UFU/FDAT/UDTRFIRM structure, verified CRC/checksums, full firmware tar/partition/checksum manifest, mount/partinf maps, DTB/kernel/initrd/WBI2/FAT/ext identities and full rootfs/initrd trees, complete `/usr` (nflasha15) file tree + ELF inventory, SSH/PTP/iCrypt surface symbols, DZ blob inventory, failed FDAT RSA-2048 signature verification attempts, and targeted static Creative Look/Picture Profile/White Balance remote-control handler/symbol evidence (no numeric opcode/property-code payload map). No decrypted firmware, extracted binaries, or proprietary keys are included.
- **Real-SQLite Migration, Scheduler & Compose UI Tests + JaCoCo Coverage**: Added `SonyCompanionDatabaseMigrationTest` (`MigrationTestHelper` v2 → v4 + synthetic v1 → v2 under Robolectric), `MediaSessionActorSchedulerTest` (dual-slot RemoteTransfer + Priority 1 viewer/download preemption), `ComposeUiSmokeTest` (`createComposeRule()` section switching, dialog prompts, and permission flow), and opt-in `-Pcoverage=true` JaCoCo unit-test coverage reports across all modules.
- **FOSS Metadata & Legal Notices**: Added F-Droid/Fastlane store metadata (`fastlane/metadata/android/en-US/{title.txt,short_description.txt,full_description.txt}`), `THIRD_PARTY_NOTICES.md`, and a CI FOSS compliance gate in `.github/workflows/android-apk.yml` that verifies `:app:dependencies --configuration releaseRuntimeClasspath` contains zero `com.google.android.gms`, `com.google.firebase`, or `com.android.billingclient` artifacts, `includeInApk = false`, and empty `StarterPresets.defaults()`.
- **Injected `AppDispatchers` & Expanded Unit Tests**: Added `AppDispatchers` (`:core:model`) with lazy `Dispatchers.Main.immediate` resolution across core, DI, service, and controller layers (re-enabling `InjectDispatcher` in `config/detekt/detekt.yml`), plus JVM tests in `PtpIpDiscoveryTest`, `CameraConnectionControllerTest`, `TransferControllerTest`, `SonyBleProtocolTest` (`BleCredentialParser`), `SonyRemotePropCodecTest` (`0xD21F`), and `PresetBackupCodecTest` (`MIGRATION_1_2`/`2_3`/`3_4` + empty `StarterPresets`).
- **Pure-FOSS CameraX + ZXing QR Scanner**: Replaced proprietary GMS `play-services-code-scanner` with an in-app CameraX + `zxing-core` QR scanner (`QrScannerDialog`, with pinch/orientation-safe 16:9 luma analysis, dark/inverted matrix fallback, torch toggle, and unified 3-state permission prompt).
- **Release Checksum Verification**: Added `.apk.sha256` release asset discovery and streaming SHA-256 verification inside `AppUpdater.downloadApk` alongside `URI.resolve` relative redirect handling, plus SHA-256 artifact generation for CI debug fallback APKs.
- **Expanded Parser & QR Unit Tests**: Added `QrScannerDecoderTest` plus OOM-guard and dual-slot handle collision tests in `SonyRemoteTransferParserTest`, `PtpParsersTest`, and `AppUpdaterTest`.

### Changed
- **Edge-to-Edge, Adaptive UI & Predictive Back**: Disabled Android 10+ navigation bar scrim (`isNavigationBarContrastEnforced = false`), enabled `decorFitsSystemWindows = false` in full-screen dialogs (`MediaViewerOverlay`, `QrScannerDialog`), switched `LooksScreen` grid column adaptation to `LocalWindowInfo.current.containerSize`, converted editable drafts/filters/modal flags to `rememberSaveable`, and migrated `SettingsScreen` / `TransferScreen` back handling to `PredictiveBackHandler`.
- **Strong Skipping Lazy Grid Optimization**: Switched large catalog collections (`TransferUiState.items`/`filteredItems`/`sections`/`scrollAnchors`, `MediaSectionUi.items`/`handles`) to `List<T>` for `O(1)` referential equality under Compose Strong Skipping Mode, added explicit `contentType` + deferred `selectedProvider` lambdas across `LazyVerticalGrid`/`LazyColumn`/`HorizontalPager`, and replaced `PresetFilterBar`'s inner `LazyRow` with `horizontalScroll`.
- **Unified Permissions & Code Decomposition**: Consolidated permission checks, pre-launch rationale modals, and app-settings redirects into `rememberPermissionFlow` (`PermissionRequester.kt`), extracted `SafTextIo.kt`, `BleCredentialParser.kt`, `AlphaComponents.kt`, `navigation/RootNavigationChrome.kt`, `navigation/TabRoutes.kt`, and `camera/ConnectionCards.kt`.
- **Connection Coordinator & Root Navigation Split**: Extracted `CameraConnectionController` (BLE, Wi-Fi Direct/Shared LAN, SSH Port 22 TOFU, USB OTG orchestration + main-thread-free connection preferences loading) from `MainViewModel`, and extracted `SonyCompanionRoot` into `app/.../navigation/SonyCompanionRoot.kt` using `LocalWindowInfo.current.containerSize` and shared JSON state saving.
- **Dual-Slot Media & Transport Deduplication**: Enabled dual-slot SD scanning (`slots = listOf(1, 2)`) across `PtpIpSession`, `UsbPtpSession`, and `MediaSessionActor` (treating unsupported slot 2 responses as single-slot), consolidated duplicate USB/Wi-Fi Look/Profile wrappers behind shared `withRemoteTransport` helpers, and extracted `MediaComparators` and `CreativeLookPreset.formatSigned`.
- **Live View & UI Thread Hygiene**: Isolated 30fps `liveViewFrame` bitmap collection into a dedicated `ViewfinderBitmapLayer` leaf composable so HUD controls and exposure readouts stop recomposing on frame updates; moved `SettingsScreen` JSON SAF export and `LooksController.seedStarterPresetsIfNeeded()` off the main thread; added disk I/O checks to debug `StrictMode`; enabled type-resolved Detekt (`detektMain` / `detektDebug`) in CI.

### Fixed
- **Receiver Hardening, Detekt Strictness & Modal Bounds Fix**: Split package-targeted `ACTION_USB_PERMISSION` (`RECEIVER_NOT_EXPORTED`) from system USB attach/detach broadcasts (`RECEIVER_EXPORTED`) in `CameraConnectionController`, switched `SonyBleConnector.bondReceiver` to `ContextCompat.registerReceiver`, switched `UpdateInstallReceiver` and USB extras to `IntentCompat.getParcelableExtra` while pinning `resolveActivity` and clearing `selector`/grant flags before relaunching, gated `Log.d` in `SonyBleConnector.appendWakeLog` and `SonyProbe` debug dumps (`BuildConfig.DEBUG`), replaced `Thread.sleep` inside `SonyRemoteSession.runActorLoop` with non-blocking `withTimeoutOrNull { wakeup.receive() }`, enabled `EmptyCatchBlock`/`SwallowedException`/`SleepInsteadOfDelay`/`ModifierMissing` (`LargeClass: 950`) in `detekt.yml`, guarded `AlphaModal` against zero initial `containerSize.height`, and switched `DiagnosticsController` Wi-Fi SD probe config resolution to `runCatchingCancellable`.
- **Protocol, Discovery & Monotonic Clock Hardening**: Bounded array/enum element counts in `SonyExtPropParser` and `SonyRemoteTransferParser` against corrupt payloads, fixed 32-bit multiplication/size overflows for `>2 GiB` USB transfers in `UsbPtpSession`, resolved slot/file ID bit collisions in `SonyRemoteTransferParser`, prevented `PtpIpDiscovery` from returning unverified SSDP IPs and prioritized camera AP/Hotspot interfaces, handled mid-stream PTP/IP events and KeepAlive probes, switched BLE/Remote/Actor deadlines to monotonic clocks, and wrapped suspend `runCatching` blocks with `runCatchingCancellable`.
- **Recording State, Media Viewer & Android 14+ Foreground Safety**: Fixed `0xD21F` optimistic recording toggle double-flips in `LiveViewController`, reloaded evicted RAW/JPEG previews in `MediaViewerOverlay` with retry banner feedback, guarded `LocationSyncService` `foregroundServiceType` against revoked `BLUETOOTH_CONNECT`, resolved relative redirects and cleaned cached APKs safely in `AppUpdater`, and added IME padding to `AlphaModal`.

- **Picture Profiles Support (`0xD23F`) & Looks Toggle**:
  - Added a **CREATIVE LOOKS / PICTURE PROFILES** toggle on the **Looks** screen, reusing shared card shells, spec cells, filter bars, empty states, confirmation/connection modals, and the White Balance editor section.
  - Added `PictureProfileSlot` (`Off`, `PP1`–`PP11`, `PPLUT1`–`PPLUT4`), `PictureProfilePreset`, Room DB schema v4 (`MIGRATION_3_4` adding `picture_profile_presets`), and v3 JSON backup support (preserving v1/v2 backup import compatibility).
  - Added `SonyPictureProfileApplier` with camera-side availability checks (`evaluateAvailability`) that explain exact blockers before/after writing: active movie recording (`0xD21F`), Auto/Auto+/Movie Auto/S&Q Auto modes (`0xD201`/`0x500E`), `PPLUT1–4` in still mode, missing or locked/disabled `0xD23F` (with guidance on Log Shooting Setting, HLG Still Image, Scene/USB Streaming/Playback, and card writes), omitted/unadvertised slots (e.g., `PP7–9` on α6700), ISO 15740 write rejection codes, and silent-ignore verification.
  - Expanded USB/Wi-Fi `0x9209` diagnostics (`Dump USB 0x9209` / `Dump Wi-Fi 0x9209`) to print full property metadata (including array values) and Picture Profile readiness.
  - Added `SonyPictureProfileApplierTest` and v3 round-trip coverage in `PresetBackupCodecTest`.
- **Gallery Viewer Pinch-to-Zoom & EXIF Auto-Rotation**: Added multi-touch pinch-to-zoom (`1x–5x`), pan, and double-tap zoom (`1x ↔ 2.5x`) in `MediaViewerOverlay`, plus EXIF orientation correction in `MediaBitmapStore` so portrait thumbnails and previews display upright.
- **Event-Driven PTP/IP & USB Property Sync**: Parsed asynchronous `PKT_EVENT` (`0xC203` / `0x4006`) notifications in `PtpIpSession` and USB Interrupt IN events in `UsbPtpSession` to trigger immediate `0x9209` refreshes in `SonyRemoteSession` while reducing blind polling intervals (`1.5s → 3.5s`).
- **Static Analysis & Expanded Test Suite**: Added `.editorconfig`, `Detekt` (`1.23.8`) + `compose-rules` (`0.6.10`) (`config/detekt/detekt.yml`) in Gradle & CI, `StrictMode.VmPolicy` leak detection in debug builds, SHA-256 checksum artifact publishing in CI, and new unit tests (`SonyLookColorSimulatorTest`, `PtpIpSessionTest` loopback + `0xC203`, `SonyRemoteSessionTest`, `MediaThumbnailCacheTest`).

### Changed
- **Shared White Balance Applier & Controller Refactor**:
  - Extracted `SonyWhiteBalanceApplier` from `SonyCreativeLookApplier` so both Creative Looks and Picture Profiles enforce Sony's `0x5005` → 80 ms → re-fetch `0x9209` → `0xD20F` / `0xD21C` / `0xD210` sequence from a single implementation.
  - Consolidated USB/Wi-Fi execution inside `LooksController` behind a shared `executeCameraOp` helper.
  - Preserved array elements inside `SonyExtPropParser` (`arrayValues`) for full diagnostic visibility.
- **Protocol & BLE Modularization**: Extracted shared `SonySdioProtocol` & `PreSizedByteArrayOutputStream` helpers (`:core:ptp`), extracted `PtpIpDiscovery` from `PtpIpSession`, and separated `BleGattQueue` from `SonyBleConnector` (`:core:ble`) to eliminate duplicated handshake/transport code and reduce 30fps Live View frame buffer reallocations.
- **Compose Stability & Zero-ByteArray Transfer State**: Removed raw `ByteArray` previews from `TransferUiState` (moving decoded `ImageBitmap` caching into `MediaBitmapStore`) and unused `thumbnailBytes` from `CameraMediaItem`, adopted `kotlinx.collections.immutable` (`ImmutableList`/`ImmutableSet`/`ImmutableMap`) across UI state models, decomposed `TransferScreen` into `app/.../transfer/` and `SettingsScreen` into `app/.../settings/`, and removed unused `navigation-compose` and `CameraModels.kt`.
- **Security & Lint Hygiene**: Added explicit `KeyPermanentlyInvalidatedException` recovery in `SecretPrefsCipher`, added `data_extraction_rules.xml` / `backup_rules.xml`, enforced trusted GitHub host checks across redirect hops in `AppUpdater`, and resolved all Android Lint code warnings and Compose hints across all modules.

### Fixed
- **LocationSyncService Battery & Restart Safety**: Switched `onStartCommand` to `START_NOT_STICKY` and consolidated API 31+ GPS updates onto `FUSED_PROVIDER` with a `5m` displacement filter and `15s` keepalive.
- **LiveViewController Optimistic Rollback & Pool Cleanup**: Fixed `setPropValue` rejection/error rollback so it restores only the rejected property instead of overwriting concurrent telemetry/state updates, and cleared the 3-slot `bitmapPool` when Live View stops.
- **BLE Double-Discovery & Thumbnail Cache Churn**: Guarded `SonyBleConnector` service discovery and cancelled stale `serviceInitJob` coroutines on rediscovery/disconnect, and tracked `MediaThumbnailCache` disk size in memory to avoid `O(N log N)` directory scans on every thumbnail write.

## [0.1.31] - 2026-12-21

### Fixed
- **White Balance Green–Magenta (`0xD210`) Sign Inversion**:
  - Negated `wbShiftGreenMagenta` when encoding and decoding Sony PTP `0xD210` across `SonyWhiteBalanceApplier` (`applyWhiteBalance` and `captureSnapshot`, shared by Creative Looks and Picture Profiles), since Sony cameras use negative values for Magenta and positive values for Green while the app model uses `+ = M` and `- = G`.

## [0.1.29] - 2026-12-20

### Fixed
- **Creative Look Preset Preservation Across App Updates**:
  - Stopped `LooksController.seedStarterPresetsIfNeeded()` from deleting existing `isStarter` or legacy starter presets on launch/update when `StarterPresets.defaults()` is empty, and switched non-empty starter seeding to insert only missing preset IDs (`OnConflictStrategy.IGNORE`) instead of overwriting existing user-modified presets.
  - Marked user-edited presets with `isStarter = false` in `LooksController.savePreset()`.
  - Added a one-tap **Export Looks** action directly inside the Settings signing-mismatch card so one-time signature transitions don't require hunting for backup export.

### Changed
- **Fine-Grained White Balance Shift Increments (`0.5` A–B / `0.25` G–M)**:
  - Updated `CreativeLookPreset`, Room database schema v3 (`MIGRATION_2_3` preserving existing presets), `SonyCreativeLookApplier`, `SonyLookColorPreview`, and `CreativeLookEditorDialog` to store and apply `wbShiftAmberBlue` in `0.5` steps (`B7` to `A7`) and `wbShiftGreenMagenta` in `0.25` steps (`G7` to `M7`), with `-` / `+` fine-step nudge buttons on both WB sliders.

## [0.1.28] - 2026-12-18

### Changed
- **Variable Refresh Rate & Scroll Smoothness**:
  - Added `configureAdaptiveRefreshRate()` in `MainActivity` to keep Android 15+ Adaptive Refresh Rate (ARR) enabled (`setFrameRatePowerSavingsBalanced(true)`) and provide a soft `preferredRefreshRate` hint for non-ARR high-refresh displays at the active resolution (without locking `preferredDisplayModeId` or hurting LTPO idle power savings).
  - Scoped `collectAsStateWithLifecycle()` down into per-tab routes (`CameraTabRoute`, `LiveTabRoute`, `TransferTabRoute`, `LooksTabRoute`, `SettingsTabRoute`) so emissions on one tab no longer recompose the root shell or unrelated tabs.
  - Replaced `IntrinsicSize.Min` double-measure in `LookPresetRow` with `Modifier.drawBehind` for the left accent stripe and replaced 16 child `Box` composables in `LookPaletteComparisonStrip` with two lightweight `Canvas` swatch bars.
  - Extracted `TransferFastScrollbar` in `TransferScreen` and moved scroll-position reads behind `derivedStateOf` so scrolling no longer recomposes the grid container.

## [0.1.27] - 2026-12-18

### Added
- **Modern Android Architecture & Build Pipeline**: Added `build-logic/` Gradle convention plugins, converted `:core:model` to a pure-JVM library (`org.jetbrains.kotlin.jvm`), enabled Room schema export (`core/database/schemas/2.json`), added `AppContainer` + `CameraPreferencesStore` DI, added `app/compose_compiler_config.conf` + `baseline-prof.txt` (`profileinstaller`), added `LeakCanary` + `StrictMode` in debug builds, and added Android Lint to GitHub Actions CI.
- **High-Signal Advanced Diagnostics**: Added `DiagnosticsRecorder` chronological ring buffer wired directly into `:core:ble` and `:core:ptp` (BLE GATT/MTU, USB ZLP, SSH Port 22 TOFU, PTP/IP discovery, `MediaSessionActor`, and `SonyRemoteSession`), live subsystem telemetry cards, clipboard **Copy**, **Clear Thumb Cache** (`MB / 64.0 MB`), and default **Redact sensitive data** masking for MACs, GPS coordinates, Direct SSIDs, and LAN host IPs.
- **New Unit Tests**: Added `DiagnosticsRecorderTest`, `TransferCatalogPipelineTest`, and `MediaSessionActorLifecycleTest`.

### Changed
- **Creative Look Starter Presets**: Removed bundled starter recipes from `StarterPresets.defaults()` so public/production builds ship with an empty preset list (`emptyList()`), and updated `LooksController.seedStarterPresetsIfNeeded()` to clean up legacy `isStarter` presets while preserving user-created presets. Added attribution in `README.md` linking to Vereș Deni-Alex's Sony Film Simulations site.
- **Landscape Navigation & Rotation Persistence**: Switched `CreativeLooksScreen` to a 2-column grid in landscape, preserved active tab, dialogs, and `inAdvancedDiagnostics` across rotation via `rememberSaveable`, and avoided triggering `onAppBackgrounded()` during configuration changes in `MainActivity`.
- **Performance & Smoothness**:
  - Added off-main-thread `MediaBitmapStore` with sampled JPEG decoding and bounded RAM LRUs for Transfer thumbnails and full-screen viewer previews.
  - Offloaded Transfer filtering, sorting, `Day`/`Month`/`Year` date grouping, and `scrollAnchors` computation to `Dispatchers.Default` via `TransferCatalogPipeline`.
  - Isolated 30fps Live View frame updates into a separate `liveViewFrame` `StateFlow` with zero-copy JPEG slicing (`extractJpegSlice`), a 3-slot `inBitmap` pool, 500ms telemetry throttling, and memoized HUD items.
  - Enabled R8 minification & resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`) for release builds with audited ProGuard rules, and added early-exit cancellation to `/24` LAN subnet discovery.
- **Sony Alpha UI & Brand Craft**:
  - Replaced the `"α"` text glyph and concentric-lens launcher icon with the authentic calligraphic Sony Alpha (`α`) vector mark (`ic_sony_alpha`, `ic_launcher_foreground`, `ic_launcher_monochrome`) optically aligned against the wordmark.
  - Bundled **Inter** (UI) and **JetBrains Mono** (`tnum` tabular numerals for telemetry/logs), redesigned `SonyToggleSwitch` as a rectangular hardware detent switch, added `AlphaStatusBadge` status indicators, and replaced generic Material icons (`Palette`, `Link`, `PhotoLibrary`, `Videocam`, `BugReport`) with custom 24dp camera-native vectors in `SonyIcons`.

### Fixed
- **Leaks, Loops & Concurrency**:
  - Added `shutdown()` to `MediaSessionActor` and `SonyRemoteSession` to cleanly close daemon executors/sockets, and removed `runBlocking` from `MainViewModel.onCleared()`.
  - Fixed `LocationSyncService` duplicate `LocationListener` registrations, `collectLatest` churn, idle 5-second CPU wakeups when GPS sync is paused, and replaced the legacy notification icon with `ic_stat_sony_gps`.
  - Fixed `ConnectivityManager.NetworkCallback.onLost` off-thread state mutation and cancellation reference leaks, `SonyBleConnector` `@Volatile`/job-tracked GATT state and early bond-watch exit, `PtpIpSession` `sessionMutex` coverage, `UpdateController` collection of `AppUpdater.installOutcomes`, `LiveViewScreen` composition-time state mutation, and stale USB snapshot checks in `TransferScreen` / `LooksScreen`.
  - Fixed `LiveViewController` field initialization order (`optimisticVersion` before `init`) and retained the last non-empty `cachedHud` while connected so transient `0x9209` property dips never flicker the Live View HUD strip.
  - Fixed delayed Direct Wi-Fi disconnect when turning off the camera by releasing Wi-Fi immediately on `!isConnected` in `MainViewModel` and skipping BLE reconnect retries on `status=19` (`GATT_CONN_TERMINATE_PEER_USER`) in `SonyBleConnector`.
  - Added `MediaSessionActor.closeSessionAndWait()` and wired `prepareExclusivePtpSession()` / `closeMediaSessionAndWait()` across `LiveViewController`, `LooksController`, `TransferController`, and `DiagnosticsController` to eliminate Transfer ↔ Live/Looks/Diagnostics PTP/IP session races.
  - Eliminated the Transfer thumbnail `produceState` cancellation storm via per-handle `MediaBitmapStore.awaitAndLoadGridThumbnail()` events and eliminated the `TransferController` initial settings load race (`awaitLoadedSettings()`).

### Added (Previous)
- **Live View & Remote Shooting**: Added a new **Live** tab with real-time viewfinder streaming (`0xFFFFC002`) over both Wi-Fi PTP/IP and USB-C (PC Remote), complete with FPS/latency telemetry, SDIO v2/v3 capability negotiation, and a toggleable rule-of-thirds grid overlay.
- **Interactive Exposure & AF HUD**: Added live camera-driven controls for Aperture, Shutter Speed, ISO, Exposure Compensation, AF Mode, Focus Area, and White Balance populated dynamically from `0x9209` extended properties, with automatic periodic sync when physical camera dials are turned.
- **Touch AF, Photo/Video Mode & Shutter Controls**: Added tap-to-focus on the Live View viewfinder with a focus reticle, a Photo/Video mode toggle, and remote Shutter Release (`S1`/`S2`) and Movie Record Start/Stop controls.
- **Side-by-Side Debug & Release Installs**: Added `applicationIdSuffix = ".debug"` and `versionNameSuffix = "-debug"` to the `debug` build type so local ADB debug builds (`com.sonycompanion.app.debug`) install alongside the GitHub Release app (`com.sonycompanion.app`) without signing key conflicts.
- **Verified In-App Updater & Release Signing Pipeline**: Upgraded `AppUpdater` with `UpdateInstallReceiver` (`PackageInstaller.Session`), `canRequestPackageInstalls()` permission gating with automatic resume on return, downloaded APK byte-size + ZIP archive checks, and pre-flight certificate SHA-256 comparison (`inspectApkCompatibility`) with one-tap **Save APK to Downloads** and **Uninstall Current** guidance when transitioning from differently signed builds. Added `release` keystore signing config (via `keystore.properties` or CI secrets), `app/proguard-rules.pro`, and fork-configurable `BuildConfig.GITHUB_OWNER_REPO`.
- **CI Test & Signing Support**: Updated `.github/workflows/android-apk.yml` to run `testDebugUnitTest`, pass `-PGITHUB_REPO=${{ github.repository }}`, build persistently signed `:app:assembleRelease` APKs when signing secrets are configured (falling back cleanly to debug builds on forks without secrets), and source GitHub Release notes from `CHANGELOG.md` when present.
- **Comprehensive Unit Tests**: Added unit tests covering `AppUpdater`, `SonyQrParser`, `SonyGpsPayloadEncoder`, `SonyBleScanner` / `SonyBleConnector` binary parsers, `PtpObjectParser`, and `SonyExtPropParser`.
- **In-Depth AI Agent & Contributor Docs**: Rewrote `AGENTS.md` and `README.md` and added `docs/ARCHITECTURE.md`, `docs/PROTOCOLS_AND_HARDWARE.md`, `docs/BUILD_RELEASE_AND_UPDATES.md`, and `docs/UI_AND_CONVENTIONS.md` capturing full architecture, hardware findings, and what worked vs. failed.

### Changed
- **Decluttered Live View & Low-Latency UI**: Added optimistic 0ms property/HUD updates, a 2-bitmap `inBitmap` ping-pong pool to eliminate 30fps GC stutter, reduced `0x9209` background sync contention (`500ms` → `1500ms`), overlaid transient Live View notices to prevent AF layout jumps, fixed `DPC_SONY_RECORDING_STATE` (`0xD21F`) idle vs recording detection (`START REC` vs `STOP REC`), and removed unnecessary dial/protocol/stream-pause clutter.
- **Modularized `:app` Architecture & Docs Cleanup**: Split `MainViewModel` (`2,463` lines) into focused controllers under `app/.../viewmodel/` (`LiveViewController`, `TransferController`, `LooksController`, `DiagnosticsController`, `UpdateController`) coordinated via `CameraSessionHost` plus extracted `UiStateModels.kt`, split `LiveViewScreen` into `liveview/` (`LiveViewPortraitLayout`, `LiveViewLandscapeLayout`, `LiveViewComponents`), removed obsolete `docs/*_PLAN.md` files, and updated `SettingsScreen` Setup Guide, `AGENTS.md`, and `docs/ARCHITECTURE.md` for the **Connect** and **Live** tabs.
- **Single-Session Camera Coordination**: Coordinated `MediaSessionActor` across tabs so Creative Looks, diagnostics probes, and Wi-Fi disconnect yield any open PTP session cleanly (preventing `type=5` collisions) and lazily reattach on return to Transfer without clearing the loaded catalog.
- **UI & Edge-to-Edge Polish**: Enforced dark system bars (`SystemBarStyle.dark`) regardless of phone theme, added status/navigation bar insets and Retry/Video indicators in `MediaViewerOverlay`, added empty/filtered states on Transfer and Looks tabs, added `Clear` for Diagnostics logs, animated Looks FAB transitions, and switched `MediaStoreSaver` calls off `runBlocking`.
- **Codebase Cleanup**: Removed unused legacy `UsbMtpClient` and dead blocking `listCameraMedia`/`downloadObjects`/`fetchViewerData` methods in `PtpIpSession` and `UsbPtpSession`, and shared PTP folder-traversal and `0x923D` streaming helpers.

### Fixed
- **Live View Landscape, Touch AF & Mode Gating**:
  - Optimized `LiveViewScreen` and `MainActivity` for horizontal/landscape orientation with a compact left navigation rail, full-height viewfinder canvas, side-docked vertical property picker drawer, right-hand thumb control rail, and automatic Live View start/stop when entering or leaving the **Live** tab or backgrounding the app.
  - Fixed dropped Touch AF taps caused by `pointerInput` restarting on every 30fps Live View frame, ignored taps on black letterbox bars, prioritized Sony `RemoteTouchOperation` (`0xD2E4`) over `ControlDeviceB` (`0x9207`) with `AFAreaPosition` (`0xD2DC`) fallback plus active `S1` half-press focus acquisition, added an explicit `AF` trigger button, and surfaced camera Touch AF rejections / MF lockouts clearly.
  - Fixed `0x500E` (`ExposureProgramMode`) priority over `0xD201` (`DRangeOptimize`) and `0x5007` (`DPC_F_NUMBER`) Aperture lookup alongside `0x9209` `CrPropertyEnableFlag` handling so Aperture edits cleanly in `A`/`M` modes while `DisplayOnly` (`2`) properties (e.g., Shutter Speed in Aperture Priority, Photo/Video mode locked by a physical Still/Movie dial) are not shown as editable controls.
  - Coordinated `SonyRemoteSession` disconnect before opening `Transfer`, `Looks`, or Diagnostics PTP sessions to prevent single-session camera lockouts, and tore down all Wi-Fi Direct / Live View / Transfer / BLE links immediately on camera power-off or transport loss so the camera shuts down cleanly instead of hanging on a black LCD.
- **Shared Wi-Fi ("auto") Overwrite Bug**: Prevented passive BLE `CC06`/`CC07` credential emissions from overwriting a user's explicit Shared Wi-Fi / Phone Hotspot (`"auto"`) IP setting every GPS update.
- **Android 14+ Foreground Service Startup**: Gated `LocationSyncService` `FOREGROUND_SERVICE_TYPE_LOCATION` behind runtime location permission checks to avoid `SecurityException` on auto-connect.
- **Viewer Fast-Swipe Cancellation Flash**: Stopped `MediaSessionActor.fetchViewerData` from catching `CancellationException` as a viewer error and aborted cancelled `ViewerTask` downloads early.
- **BLE & USB Edge Cases**: Fixed a `BufferOverflowException` in `SonyGpsPayloadEncoder` when cameras use the 89-byte payload without timezone/DST, closed disconnected `BluetoothGatt` handles to prevent GATT 133 client leaks, coalesced in-flight BLE GPS writes, added USB ZLP retry in `UsbPtpSession`, fixed `0K -> 2500K` clamping when importing an `AWB` look, and prevented optional `POST_NOTIFICATIONS` denial from blocking BLE scans.

## [0.1.15] - 2026-12-01

### Added
- **Camera-Agnostic Support**: Broadened Bluetooth bonded-device matching (`ILCE-`, `ILME-`, `ZV-`, `DSC-`, `NEX-`, `SLT-`, `SONY`) and removed hardcoded A6700/ILCE-6700 references across the UI, services, models, and protocol layers so the app works cleanly with any compatible Sony Alpha, ZV, Cinema Line, or Cyber-shot camera.
- **Filtered & Session-Persistent Diagnostics**: Reorganized Advanced Diagnostics into channel tabs (`BLE`, `USB`, `Wi-Fi / PTP`, `All`) with a collapsible `Discovered GATT Services` inspector, append-only timestamped session logs that persist until app restart, and export options for either the active channel or the full session log.
- **Missing-Step Warning Popups**: Added clear warning modals when attempting to apply/import Creative Looks or scan SD cards without an active Wi-Fi or USB-C connection (including from **Save & Apply** in the Look editor), with direct navigation back to the Camera tab.
- **Shared Wi-Fi Connect on Camera Tab**: Added a **Connect Shared Wi-Fi / Connect Wi-Fi** action on the Camera tab so all Wi-Fi connection methods (BLE wake, QR code, and Shared LAN/Hotspot) live in one place.
- **Accidental-Touch Safeguards**: Added confirmation before forgetting a saved camera, disabled outside-tap dismissal on the Look editor and Wi-Fi settings modals, added `BackHandler` support to exit multi-select mode in Transfer and return from Advanced Diagnostics, and added haptic feedback on slider steps and media long-press selection.

### Changed
- **Single Home Guide**: Consolidated duplicate `GUIDE` buttons from the global top bar, Camera tab, and Settings into a single Help icon button on the Home (`Camera`) screen, with step-by-step instructions and exact Sony camera menu paths.
- **Icon-First Controls**: Replaced verbose text buttons with intuitive icons (`AlphaIconButton`, icon-enhanced `AlphaButton` and `AlphaTextLink`) for Guide, Wi-Fi Settings, Transfer Settings, modal/status close, media viewer Info/Import, and Look card actions (Favorite, Duplicate, Delete).
- **Centralized Connections**: Removed duplicate Wi-Fi connection bars and Wi-Fi configuration buttons from the Looks and Transfer tabs.
- **Smoother UI Transitions**: Added `Crossfade` transitions between tabs and Settings/Diagnostics, `AnimatedVisibility` for progress and status banners, animated `SonyToggleSwitch` states, and `IntrinsicSize.Min` row height matching on Look cards.

### Fixed
- **Look Card Touch Targets**: Increased Favorite, Duplicate, and Delete icon touch targets to `38.dp` and fixed active indicator bar height on wrapped preset cards.
- **BLE Log Persistence**: Preserved BLE session and Wi-Fi wake logs across disconnects and reconnects instead of resetting them.
