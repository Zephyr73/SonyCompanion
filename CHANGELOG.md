# Changelog

All notable changes to **SonyCompanion** are documented in this file.

## [0.2.108] - 2027-01-02

### Added
- **HEIF/HIF photo previews:** Decode 10-bit `.HIF` previews directly on 64-bit (`arm64`) phones, fall back to the paired `.ARW` preview when needed, show real HEIF EXIF details and dimensions over Wi-Fi, and display accurate file-format badges (`HIF`, `JPG`, `ARW`, `MP4`, `MOV`).
- **Live View AF half-press & focus-aware shutter:** Use the **AF** button as a half-press toggle with lock feedback, and wait for autofocus lock before firing the shutter instead of using a fixed delay.
- **USB-C Link card & Wi-Fi transport indicator:** Show a **USB-C Remote** status card on Connect when a camera is plugged in, and display whether Wi-Fi is using an SSH tunnel or direct PTP/IP.
- **Cancel Diagnostics probes:** Added a **Cancel** button to stop slow diagnostics probes early.
- **Support on Ko-fi:** Added an optional **Support on Ko-fi** link in Settings.

### Changed
- **Release notes popup:** Replaced the inline release notes wall in **Settings → Updates** with a **Show Changelog** popup.
- **Camera status & UI polish:** Manual **Check Camera Status** now confirms when the camera is ready; improved landscape Live View spacing so shutter/AF controls do not clip; polished OLED backgrounds, pluralization, and Setup Guide wording; disabled monospace ligatures in log viewers.
- **Shared Wi-Fi & manual IP handling:** Keep the **Shared Wi-Fi** mode selected for manual LAN IPs, show `Shared Wi-Fi (<ip>)` on Connect, and show **Connect Wi-Fi** only when relevant.

### Fixed
- **SSH Access Authentication:** Fixed `keyboard-interactive` login and port forwarding on cameras with Access Authentication enabled.
- **Bluetooth pairing & Wi-Fi wake:** Fixed first-time pairing stalling before GPS/camera setup, fixed **Wake via Bluetooth** failing right after launch while services are still loading, cleaned up state and notifications when pairing is cancelled or times out, and preserved saved Wi-Fi passwords when a partial wake fails to read the password.
- **GPS geotagging & notifications:** Start GPS updates automatically after granting Location permission in Android Settings while connected, stop sending stale coordinates when Phone Location Services are turned off, throttle notification updates to prevent Android rate-limiting, and clear the GPS notification cleanly on disconnect or camera power-off.
- **Live View stability & HUD updates:** Stay connected during long exposures, Long Exposure NR, and Bulb shooting; keep live aperture, EV, and auto-mode readouts updating (including after 15 seconds of idle Wi-Fi Live View); and clear stuck loading states when switching tabs.
- **Transfer & USB reliability:** Retry failed thumbnails up to 3 times instead of spinning forever, reset stuck scanning/importing states when a session closes, close USB/Wi-Fi sessions cleanly without blocking the UI or causing busy-camera errors, and exit Contents Transfer Mode after running the USB SD probe.
- **Wi-Fi discovery & disconnect:** Stop auto-discovery from locking onto unrelated LAN devices, preserve static Shared LAN IPs across Bluetooth reconnects, and abort stalled Wi-Fi disconnects promptly.
- **UI & startup polish:** Require SSH username and password when Access Authentication is enabled, clear stale Wi-Fi status text after disconnect, and moved startup disk checks off the main thread.

### Security
- **SSH host-key pinning:** Reject changed SSH host keys on previously paired cameras instead of silently accepting them.
- **Diagnostics privacy redaction:** Redact comma-decimal GPS coordinates, hex-encoded camera Wi-Fi SSIDs, and SSH usernames in diagnostics exports, and apply the redaction setting to inline **Copy** buttons.
- **Malformed camera-data protection:** Guarded against malformed PTP and HEIF container sizes that could crash the app with out-of-memory or invalid-size errors.

### Known issues
- After sitting idle, viewer photos may appear blurry until you scan the card again.
- After switching tabs, some thumbnails may keep loading until you scan again.
- Software HEIF preview decoding is 64-bit (`arm64`) only.

## [0.1.58] - 2026-12-22

### Added
- **Picture Profile Color Palette, Live Tone Curve & Upgraded Color Science (`SonyColorMath`, `SonyLookColorPreview`)**:
  - Replaced HSV approximations with a physically grounded **linear-light + OKLCH** color engine: exact sRGB↔Linear transfers, Björn Ottosson OKLab/OKLCH matrices, multiplicative Planckian Kelvin & A-B/G-M white balance (keeping pure blacks neutral), luminance-preserving tone curves, Sony PP OETFs (including official `S-Log3`, `S-Log2`, `HLG1–3`, `Cine1–4`, `S-Cinetone`, `ITU709`, `Movie`, `Still`), `Knee`, `Black Gamma` (HLG-locked), `Black Level`, all 11 `Color Modes`, `Color Phase`, and 6-channel cosine-weighted `Color Depth` (R/G/B/C/M/Y density).
  - Upgraded both Creative Looks and Picture Profiles to a 10-swatch ColorChecker-inspired comparison strip (`Blk`, `Shdw`, `Skin`, `Red`, `Gold`, `Leaf`, `Teal`, `Sky`, `Mag`, `HL`) plus a live mini tone-curve graph in the studio editor headers.
  - Added `PictureProfilePaletteComparisonStrip` to Picture Profile cards and `PictureProfileEditorDialog` (auto-hidden on `Off` and external `PPLUT1–4` slots).
- **Exact Picture Profile Blocker Detection & Pre-Flight Readiness Checks**:
  - Identified live ILCE-6700 blocker codes: **HLG Still Image** (`0xD15D`, `1=Off`, `2=On`, writable), **Log Shooting Setting** (`0xD03C` / `0xD196` active while `0xD23F` locked), and **Scene Selection** (`0x500E` `0x8010..0x801F` / `0x0007`), and switched shooting-mode checks to prefer `0x500E` over `0xD201` (which reports DRO on α6700).
  - Added `PictureProfileCameraReadiness` + live **Camera Readiness Bar** on the Picture Profiles tab (auto-checks when connected), slot dimming & live pre-flight warning box inside `PictureProfileEditorDialog`, and actionable **PictureProfileBlockerModal** fixes (*Turn Off HLG & Apply*, *Switch Slot & Apply* for unsupported slots like `PP7–9`, and *Retry Apply*).
- **Full Picture Profile Customization (`0xD0E0`–`0xD0F8`) & `PPLUT1–4` (`0x41`–`0x44`) + User LUT (`0xD0CC`)**:
  - Mapped all 25 Picture Profile sub-parameters from live ILCE-6700 `0x9209` differential dumps: Black Level, Gamma (Movie/Still/S-Cinetone/Cine1–4/ITU709/S-Log3/HLG/HLG1–3), Black Gamma Range/Level, Knee Mode/Auto Max/Sensitivity/Manual Point/Slope, Color Mode (standard `0x01..0x09` and HLG-only `BT.2020`/`709`), Saturation, Color Phase, 6-channel Color Depth (R/G/B/C/M/Y), Detail Level/Adjust Mode/V-H Balance/B-W Balance/Limit/Crispening/Hi-Light Detail, plus Copy PP (`0xD0F9`) and active status flags (`0xD107`/`0xD108`).
  - Added confirmed `PPLUT1–4` wire codes (`0x41`–`0x44`) and User LUT slot selector (`0xD0CC`, `User 1..16`) for Movie/S&Q mode.
  - Added Room DB schema v5 (`MIGRATION_4_5` adding `customizeParameters`, `parametersJson`, `userLutIndex`) and v4 JSON backup schema while maintaining full backward compatibility with v1–v3 backups.
  - Updated `SonyPictureProfileApplier` with dependency-ordered writes (`0xD23F` → Gamma → mode selectors → sliders → WB), graceful skipping of camera-locked fields (e.g., HLG Black Gamma Level `en=2`), and full 25-parameter live import and undo snapshots.
  - Expanded `PictureProfileEditorDialog` (split into `app/.../looks/PictureProfileEditorDialog.kt`) with a *Customize Parameters* toggle, *Slot Defaults* action, User LUT picker, and 5 collapsible sections reusing `AlphaSlider` (now supporting `enabled` dimming), `AlphaSegmentedToggle`, and `SonyToggleSwitch`.
- **Real-SQLite Migration, Scheduler & Compose UI Tests + JaCoCo Coverage**: Added `SonyCompanionDatabaseMigrationTest` (`MigrationTestHelper` v2 → v4 + synthetic v1 → v2 under Robolectric), `MediaSessionActorSchedulerTest` (dual-slot RemoteTransfer + Priority 1 viewer/download preemption), `ComposeUiSmokeTest` (`createComposeRule()` section switching, dialog prompts, and permission flow), and opt-in `-Pcoverage=true` JaCoCo unit-test coverage reports across all modules.
- **FOSS Metadata & Legal Notices**: Added F-Droid/Fastlane store metadata (`fastlane/metadata/android/en-US/{title.txt,short_description.txt,full_description.txt}`), `THIRD_PARTY_NOTICES.md`, and a CI FOSS compliance gate in `.github/workflows/android-apk.yml` that verifies `:app:dependencies --configuration releaseRuntimeClasspath` contains zero `com.google.android.gms`, `com.google.firebase`, or `com.android.billingclient` artifacts, `includeInApk = false`, and empty `StarterPresets.defaults()`.
- **Injected `AppDispatchers` & Expanded Unit Tests**: Added `AppDispatchers` (`:core:model`) with lazy `Dispatchers.Main.immediate` resolution across core, DI, service, and controller layers (re-enabling `InjectDispatcher` in `config/detekt/detekt.yml`), plus JVM tests in `PtpIpDiscoveryTest`, `CameraConnectionControllerTest`, `TransferControllerTest`, `SonyBleProtocolTest` (`BleCredentialParser`), `SonyRemotePropCodecTest` (`0xD21F`), and `PresetBackupCodecTest` (`MIGRATION_1_2`/`2_3`/`3_4` + empty `StarterPresets`).
- **Pure-FOSS CameraX + ZXing QR Scanner**: Replaced proprietary GMS `play-services-code-scanner` with an in-app CameraX + `zxing-core` QR scanner (`QrScannerDialog`, with pinch/orientation-safe 16:9 luma analysis, dark/inverted matrix fallback, torch toggle, and unified 3-state permission prompt).
- **Release Checksum Verification**: Added `.apk.sha256` release asset discovery and streaming SHA-256 verification inside `AppUpdater.downloadApk` alongside `URI.resolve` relative redirect handling, plus SHA-256 artifact generation for CI debug fallback APKs.
- **Expanded Parser & QR Unit Tests**: Added `QrScannerDecoderTest` plus OOM-guard and dual-slot handle collision tests in `SonyRemoteTransferParserTest`, `PtpParsersTest`, and `AppUpdaterTest`.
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
- **Sony Alpha Industrial UI/UX & Color Hierarchy Redesign (All 5 Tabs)**:
  - **Foundation primitives & chrome (`AlphaComponents`, `SonyCompanionTheme`, `RootNavigationChrome`)**: Added `AlertRedSoft` and `TextSecondary` tokens, borderless `AlphaStatusIndicator`, destructive `AlphaButton` variant, center-origin bipolar `AlphaSlider`, focus-highlighted sentence-case `AlphaInputField` with distinct placeholders, `Inter` modal headers, pure OLED `#000000` bottom nav/rail with `2.dp` orange indicator bar, and unified `16.dp` horizontal keyline across all tabs.
  - **Connect tab**: Consolidated Camera/Bluetooth identity header, dropped filler subtitles and redundant status badges, and ensured a single primary CTA at a time (`Connect` vs. `Wake via Bluetooth`).
  - **Looks & Picture Profiles**: Restyled the floating `+ New Look` / `+ New Profile` button with a sharp OLED contrast border; de-boxed 3-column spec rows with vertical hairlines; moved `Duplicate`/`Delete` into a card `⋮` menu; toned `Apply` to a secondary button so Alpha Orange highlights only the applied card's left rail; replaced unicode stars with vector icons; renamed editor modals to `New`/`Edit Look` & `Profile` with single-row scrollable White Balance tabs.
  - **Live View EVF**: Merged the redundant portrait header into a single compact EVF bar (moving `Disconnect` safely beside `?` and grid toggle), removed the outer viewfinder border for edge-to-edge `#000000`, added a unified hairline-divided telemetry strip, and redesigned the sharp `0.dp` double-frame Sony shutter/REC key.
  - **Settings & Transfer polish**: Consolidated Settings into 3 logical groups (`Camera`, `Library & Backup`, `App & Tools`), cleaned up selection bar copy and `WifiTransferPromptDialog` segmented mode toggle, and fixed singular/plural grammar app-wide.
- **Streamlined Transfer Tab Header (`TransferTopToolbar`, `TransferScreen`)**:
  - Replaced the 4-row stacked toolbar and verbose `"Found N file(s)..."` summary with a compact 2-row header: a single-line status + format chip (`Wi-Fi · 3,701  JPEG + RAW`) paired with `Select`, refresh (`Scan SD`), and settings icons, showing activity/error lines only when active.
  - Hidden the `Day | Month | Year` grouping bar until media is loaded or scanning, and toned `Newest`/`Oldest` down to a quiet neutral label.
- **Streamlined Image Viewer (`MediaViewerOverlay`)**:
  - Replaced the permanently docked bullet-text metadata box with an immersive full-screen OLED viewer: tap toggles chrome, zoom automatically hides overlays, and soft top/bottom scrim gradients replace hard 4-sided boxes.
  - Added a minimal EVF exposure readout strip and thumb-friendly `Info` / `Import` bottom bar, plus an on-demand slide-up EXIF details sheet featuring a 4-column exposure bar, clean key–value specs, megapixel readouts, and human-readable EXIF/PTP timestamps.
- **Updated In-App Help & Camera Guide (`CameraSetupGuideDialog`, `RootNavigationChrome`, `SettingsScreen`)**:
  - Exposed the `?` App Guide button in the top bar across all 5 tabs and added an **App & Camera Guide** row in **Settings**.
  - Rewrote all 7 guide sections to match current UI controls (`Connect`, `Live`, `Transfer`, `LOOKS | PROFILES`, `Filter:` dropdown, `⋮` menu, `Turn Off PP & Apply` / `Turn Off HLG & Apply`, `Advanced Diagnostics`, `Clear SSH Keys`, `Reset Sessions`) and Sony Alpha camera menu paths.
- **Looks Tab Visual Redesign & Alignment (`LooksToolbar`, `LooksScreen`, `LooksPresetCards`)**:
  - Replaced the crowded horizontal chip row and misaligned inline action links with a spacious two-row toolbar: Row 1 pairs `LOOKS | PROFILES` and `WI-FI | USB` with a live square connection indicator dot; Row 2 aligns a rectangular Sony Alpha **Filter Dropdown** (`Filter: All (N)`, `★ Favorites`, and per-base/per-group counts with a quick-clear `×` button) on the exact same `34.dp` vertical centerline as `Import`, conditional `Undo`, and a `⋮` overflow menu (*Check Camera Status*, *Reset Camera to ST* / *Turn Picture Profile Off*).
  - Balanced preset card padding (`16.dp` horizontal, `14.dp` vertical) to line up optically with the toolbar.
- **Developer-Grade Advanced Diagnostics (`AdvancedDiagnosticsView`, `DiagnosticsComponents`, `DiagnosticsController`, `DiagnosticsRecorder`)**:
  - Added a unified **Build, Device & Runtime** overview on the `All` tab (app version/build type/package, device model/Android API, active `Media`/`Live`/`Wi-Fi` sessions, SSH pinned host count, thumbnail cache, ring-buffer usage, and debug `filesDir` dump inventory).
  - Added live **severity filters** (`All` / `Warn+` / `Errors` / `Proto`), **tag/message search**, single-stream copy, truncated overflow-safe telemetry rows, inline async probe busy indicators, and expandable probe output panels.
  - Added new developer probes and actions: **Scan BLE / Stop Scan** (permission-gated), **Inspect Bonded**, **Test Wi-Fi Host**, **Wi-Fi Readiness** & **USB Readiness** (readiness + Creative Look map), **Clear SSH Keys** (clears TOFU `ssh_known_hosts` without forgetting BLE pairing), and **Reset Sessions**.
  - Fixed `Wi-Fi / PTP` diagnostic report exports dropping `MEDIA` and `LIVE` events, and replaced bare `runCatching` in SAF log export with `runCatchingCancellable`.
- **Lightweight Scroll Performance Optimizations**:
  - Precomputed reference linear-RGB swatches and hoisted White Balance gain calculations (`SonyColorMath.computeWhiteBalanceGains` / `applyWhiteBalanceGains`) with bounded 128-entry LRU caches (`SonyLookColorSimulator.simulateLookPalette` / `simulateProfilePalette`) keyed on visual parameters so scrolling cards back into view takes 0ms, and switched `ToneCurveMiniGraph` to `Path.rewind()`.
  - Flattened `LooksScreen` lazy grid items (removing redundant wrapper `Column` + `AlphaDivider` nodes in favor of `1.dp` grid spacing over `SubtleDivider`) and added explicit `rememberLazyGridState()`.
  - Deferred `TransferScreen` scroll-state tracking into `snapshotFlow { gridState.isScrollInProgress }` and replaced `TransferFastScrollbar`'s `BoxWithConstraints` subcomposition with `Modifier.onSizeChanged` + Layout-phase `Modifier.offset { ... }`.
- **Codebase Hardening, Decomposition & Compose Stability**:
  - Added shared `SonyJson` (`:core:model`) and unified `CameraConnectionRequiredModal` (`app/ui/ConnectionModals.kt`), removing dead `PresetFilterBar`, `AppPermissions.hasCameraPermission`, unused `darkTheme` parameter, `PictureProfileSlot.candidateCodes`, `PPLUT_CODE_UNVERIFIED`, unused WB/BLE forwarding shims, and single-entry warning enums.
  - Broke the `SonyPictureProfileApplier` ↔ `SonyCreativeLookApplier` circular dependency by extracting `SonyCameraColorGuard` (also removing raw PTP opcodes and `Thread.sleep` from `LooksController`) and `SonyPropDumpFormatter`; deduplicated `PtpIpSession`/`UsbPtpSession` via `createEndpoint` and shared `SonySdioProtocol` helpers.
  - Decomposed `MediaSessionActor` (→ `MediaCatalogScanner`, `MediaViewerFetcher`, `MediaDownloadRunner`), `SonyBleConnector` (→ `SonyBleWifiWakeController`, `SonyBleLocationChannel`), and `PictureProfileEditorDialog` (→ `PictureProfileParamSections`); added `CameraSessionHost.withUsbDevice` and unified `LooksController.executeBlockerAwareOp` / `TransferController.launchMediaScan`.
  - Restored full Compose stability across UI state models (`@Immutable` on `TransferUiState`/`MediaSectionUi`, `app/compose_compiler_config.conf` covering `IntRange`, `PictureProfileParameters`/enums, blocker/readiness models, and `SonyRemoteStatus`; `unknownStableArguments: 0`), switched `MediaThumbTile` to primitive `selected: Boolean`, scoped `RootOverlayDialogs` readiness collection to `editingProfile`, made `DiagnosticsController.diagnosticEntries` lazy (`WhileSubscribed(5_000L)` collected only inside `AdvancedDiagnosticsView`), precomputed `SonyLookColorSimulator.referenceColors`, and reused `Path` in `ToneCurveMiniGraph`.
  - Tightened Detekt `LargeClass.threshold` from `950` to `700` and added `SonyCameraColorGuardTest`, `MediaCatalogScannerTest`, and Compose UI smoke tests for `PictureProfileEditorDialog` (HLG2 → BT.2020 & Black Gamma lock) and `PictureProfileBlockerModal`.
- **Spacious Looks Tab, Consumer-Friendly Notices & Creative Look ↔ Picture Profile Switching**:
  - Merged `LOOKS | PROFILES` and `WI-FI | USB` onto a single compact top row (new `compact` mode on `AlphaSegmentedToggle`), combined filter tabs and `Import / Undo / Reset` onto a single slim row, tightened preset card padding, and dropped redundant technical tags from cards and editor labels.
  - Made status notices auto-dismiss (`2.8s` for confirmations, `5.0s` for errors) and silenced redundant readiness banners when the camera is ready.
  - Extended `SonyCreativeLookApplier` with unified camera blocker checks (mutual exclusion with Picture Profile `0xD23F`, HLG Still `0xD15D`, Log Shooting `0xD03C/0xD196`, recording, Auto, and Scene modes), plain-language consumer copy (with raw hex details tucked under an expandable *Technical details* toggle), compact inline blocker strips shown only when blocked, and 1-tap **`Turn Off PP & Apply`** / **`Turn Off HLG & Apply`** actions.
  - Blocked `readCurrentLook()` cleanly when Creative Look is disabled by Picture Profile, HLG Still, or Log Shooting instead of importing a placeholder `ST` look.
- **Edge-to-Edge, Adaptive UI & Predictive Back**: Disabled Android 10+ navigation bar scrim (`isNavigationBarContrastEnforced = false`), enabled `decorFitsSystemWindows = false` in full-screen dialogs (`MediaViewerOverlay`, `QrScannerDialog`), switched `LooksScreen` grid column adaptation to `LocalWindowInfo.current.containerSize`, converted editable drafts/filters/modal flags to `rememberSaveable`, and migrated `SettingsScreen` / `TransferScreen` back handling to `PredictiveBackHandler`.
- **Strong Skipping Lazy Grid Optimization**: Switched large catalog collections (`TransferUiState.items`/`filteredItems`/`sections`/`scrollAnchors`, `MediaSectionUi.items`/`handles`) to `List<T>` for `O(1)` referential equality under Compose Strong Skipping Mode, added explicit `contentType` + deferred `selectedProvider` lambdas across `LazyVerticalGrid`/`LazyColumn`/`HorizontalPager`, and replaced `PresetFilterBar`'s inner `LazyRow` with `horizontalScroll`.
- **Unified Permissions & Code Decomposition**: Consolidated permission checks, pre-launch rationale modals, and app-settings redirects into `rememberPermissionFlow` (`PermissionRequester.kt`), extracted `SafTextIo.kt`, `BleCredentialParser.kt`, `AlphaComponents.kt`, `navigation/RootNavigationChrome.kt`, `navigation/TabRoutes.kt`, and `camera/ConnectionCards.kt`.
- **Connection Coordinator & Root Navigation Split**: Extracted `CameraConnectionController` (BLE, Wi-Fi Direct/Shared LAN, SSH Port 22 TOFU, USB OTG orchestration + main-thread-free connection preferences loading) from `MainViewModel`, and extracted `SonyCompanionRoot` into `app/.../navigation/SonyCompanionRoot.kt` using `LocalWindowInfo.current.containerSize` and shared JSON state saving.
- **Dual-Slot Media & Transport Deduplication**: Enabled dual-slot SD scanning (`slots = listOf(1, 2)`) across `PtpIpSession`, `UsbPtpSession`, and `MediaSessionActor` (treating unsupported slot 2 responses as single-slot), consolidated duplicate USB/Wi-Fi Look/Profile wrappers behind shared `withRemoteTransport` helpers, and extracted `MediaComparators` and `CreativeLookPreset.formatSigned`.
- **Live View & UI Thread Hygiene**: Isolated 30fps `liveViewFrame` bitmap collection into a dedicated `ViewfinderBitmapLayer` leaf composable so HUD controls and exposure readouts stop recomposing on frame updates; moved `SettingsScreen` JSON SAF export and `LooksController.seedStarterPresetsIfNeeded()` off the main thread; added disk I/O checks to debug `StrictMode`; enabled type-resolved Detekt (`detektMain` / `detektDebug`) in CI.
- **Shared White Balance Applier & Controller Refactor**:
  - Extracted `SonyWhiteBalanceApplier` from `SonyCreativeLookApplier` so both Creative Looks and Picture Profiles enforce Sony's `0x5005` → 80 ms → re-fetch `0x9209` → `0xD20F` / `0xD21C` / `0xD210` sequence from a single implementation.
  - Consolidated USB/Wi-Fi execution inside `LooksController` behind a shared `executeCameraOp` helper.
  - Preserved array elements inside `SonyExtPropParser` (`arrayValues`) for full diagnostic visibility.
- **Protocol & BLE Modularization**: Extracted shared `SonySdioProtocol` & `PreSizedByteArrayOutputStream` helpers (`:core:ptp`), extracted `PtpIpDiscovery` from `PtpIpSession`, and separated `BleGattQueue` from `SonyBleConnector` (`:core:ble`) to eliminate duplicated handshake/transport code and reduce 30fps Live View frame buffer reallocations.
- **Compose Stability & Zero-ByteArray Transfer State**: Removed raw `ByteArray` previews from `TransferUiState` (moving decoded `ImageBitmap` caching into `MediaBitmapStore`) and unused `thumbnailBytes` from `CameraMediaItem`, adopted `kotlinx.collections.immutable` (`ImmutableList`/`ImmutableSet`/`ImmutableMap`) across UI state models, decomposed `TransferScreen` into `app/.../transfer/` and `SettingsScreen` into `app/.../settings/`, and removed unused `navigation-compose` and `CameraModels.kt`.
- **Security & Lint Hygiene**: Added explicit `KeyPermanentlyInvalidatedException` recovery in `SecretPrefsCipher`, added `data_extraction_rules.xml` / `backup_rules.xml`, enforced trusted GitHub host checks across redirect hops in `AppUpdater`, and resolved all Android Lint code warnings and Compose hints across all modules.

### Fixed
- **R8 Release SSH Tunneling Fix (`app/proguard-rules.pro`)**: Restored `-keep class com.jcraft.jsch.** { *; }` so R8 release minification preserves `CipherNone` and all reflection-loaded JSch SSH cipher, KEX, and key-generation classes used by Sony Access Authentication (port `22`).
- **Picture Profile Slot-Switch Settle Race (`SonyPictureProfileApplier`, `SonyCameraColorGuard`)**:
  - Replaced the single `80 ms` post-write check with a bounded settle-poll loop (`6 × 100 ms`) waiting for `0xD23F` (and `0xD0E1` Gamma enablement for custom PP1–11 recipes), fixing false *"Camera Did Not Switch to PP4"* errors discovered live on ILCE-6700 when transitioning from Creative Look to Picture Profile.
  - Applied the same bounded settle-poll loop when turning off Picture Profile or HLG Still Image before applying a Look/Profile.
- **Rapid USB PTP Session Handoff (`UsbPtpSession`)**:
  - Added a `220 ms` reopen cooldown after closing a USB interface and a single retry on fresh `OpenSession` when Sony Alpha bodies transiently return `USB bulk OUT failed (-1/16)` during rapid `Transfer → Looks → Live` switches.
- **Creative Look Map Collision When PP Active (`SonyCreativeLookApplier`)**:
  - Prevented `resolveMap()` from matching `0xD0E9` (Picture Profile Color Mode) as `CustomLook` while Creative Look is disabled, and preferred `0xD0C8` explicitly.
- **EXIF Label & PP Spec Cell Polish (`MediaViewerOverlay`, `LooksPresetCards`)**:
  - Removed duplicate `"EV 0.0 EV"` prefix/suffix in the viewer EXIF bar and adjusted Picture Profile spec cell weights so `PP4 (ITU709 Matrix)` fits cleanly.
- **JSON Backup Overwrite Truncation & Recovery (`SafTextIo`, `PresetBackupCodec`, `SettingsScreen`)**:
  - Opened SAF export streams with `"wt"` (write + truncate) mode in `SafTextIo.writeUtf8` (with fallback for providers that reject `"wt"`) so overwriting an existing `.json` backup on Android 10+ no longer leaves stale trailing bytes behind.
  - Added BOM trimming and balanced leading-object extraction in `PresetBackupCodec.decode` so previously corrupted backups with trailing bytes after the closing `}` still import cleanly.
  - Expanded the JSON import file picker MIME filter to include `application/octet-stream` and tightened empty-backup and parse-error status banners in `LooksController`.
- **ILCE-6700 Movie-Mode Detection for `PPLUT1–4` (`0x500E` vs `0xD201`)**: `SonyPictureProfileApplier.evaluateAvailability` now inspects both `0x500E` (`ExposureProgram`) and `0xD201` (`ExposureMode`) because the α6700 keeps `0xD201 = 0x0001` (`M`) in Movie mode while updating `0x500E` (`0x00078051`). Also added `0x500E` to `formatFullPropDump` diagnostics.
- **Receiver Hardening, Detekt Strictness & Modal Bounds Fix**: Split package-targeted `ACTION_USB_PERMISSION` (`RECEIVER_NOT_EXPORTED`) from system USB attach/detach broadcasts (`RECEIVER_EXPORTED`) in `CameraConnectionController`, switched `SonyBleConnector.bondReceiver` to `ContextCompat.registerReceiver`, switched `UpdateInstallReceiver` and USB extras to `IntentCompat.getParcelableExtra` while pinning `resolveActivity` and clearing `selector`/grant flags before relaunching, gated `Log.d` in `SonyBleConnector.appendWakeLog` and `SonyProbe` debug dumps (`BuildConfig.DEBUG`), replaced `Thread.sleep` inside `SonyRemoteSession.runActorLoop` with non-blocking `withTimeoutOrNull { wakeup.receive() }`, enabled `EmptyCatchBlock`/`SwallowedException`/`SleepInsteadOfDelay`/`ModifierMissing` (`LargeClass: 950`) in `detekt.yml`, guarded `AlphaModal` against zero initial `containerSize.height`, and switched `DiagnosticsController` Wi-Fi SD probe config resolution to `runCatchingCancellable`.
- **Protocol, Discovery & Monotonic Clock Hardening**: Bounded array/enum element counts in `SonyExtPropParser` and `SonyRemoteTransferParser` against corrupt payloads, fixed 32-bit multiplication/size overflows for `>2 GiB` USB transfers in `UsbPtpSession`, resolved slot/file ID bit collisions in `SonyRemoteTransferParser`, prevented `PtpIpDiscovery` from returning unverified SSDP IPs and prioritized camera AP/Hotspot interfaces, handled mid-stream PTP/IP events and KeepAlive probes, switched BLE/Remote/Actor deadlines to monotonic clocks, and wrapped suspend `runCatching` blocks with `runCatchingCancellable`.
- **Recording State, Media Viewer & Android 14+ Foreground Safety**: Fixed `0xD21F` optimistic recording toggle double-flips in `LiveViewController`, reloaded evicted RAW/JPEG previews in `MediaViewerOverlay` with retry banner feedback, guarded `LocationSyncService` `foregroundServiceType` against revoked `BLUETOOTH_CONNECT`, resolved relative redirects and cleaned cached APKs safely in `AppUpdater`, and added IME padding to `AlphaModal`.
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
