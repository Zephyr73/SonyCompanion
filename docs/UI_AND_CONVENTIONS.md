# UI Design System & Development Conventions

---

## 1. Visual Language (`SonyCompanionTheme.kt`)

SonyCompanion follows a utilitarian Sony Alpha camera menu aesthetic:

- **Palette (`SonyAlphaPalette`)**:
  - `ObsidianBg = #000000` (OLED true black)
  - `PanelDark = #0E0E0E`, `PanelElevated = #191919`, `PanelHighest = #262626`
  - `HairlineBorder = #2B2B2B`, `SubtleDivider = #1D1D1D`
  - `AlphaOrange = #EB5A1E`, `AlphaOrangeSoft = #331407`
  - `ReadyGreen = #34C759`, `BusyAmber = #F59E0B`, `AlertRed = #EF4444`, `AlertRedSoft = #2B0C0C`
  - `TextPrimary = #F2F2F2`, `TextSecondary = #B8B8B8`, `TextMuted = #8C8C8C`
- **Typography**: Bundled **Inter** (`InterFontFamily`, variable weight) for UI headers, tabs, labels, and body copy; **JetBrains Mono** (`JetBrainsMonoFamily` / `SonyTelemetryStyle` with `fontFeatureSettings = "tnum"` tabular numerals) strictly for technical telemetry, exposure readouts, hex opcodes, and diagnostic logs.
- **Brand Mark & Iconography**: `ic_sony_alpha` renders the geometric Sony `α` emblem optically aligned against `Inter` titles (`PlatformTextStyle(includeFontPadding = false)`). Custom 24dp camera-native vectors live in `app/.../ui/SonyIcons.kt` (`CameraLink`, `EvfViewfinder`, `SdTransfer`, `CreativePrism`, `HardwareDial`, `DiagnosticsPulse`).
- **Geometry (`SonyFlatShapes`)**: All shapes use `RoundedCornerShape(0.dp)`. Keep corners crisp and rectangular.
- **Shared Components**: Always prefer `AlphaDivider`, `AlphaSectionLabel`, `AlphaStatusBadge`, `AlphaStatusIndicator`, `AlphaButton` (supports `destructive = true`), `AlphaIconButton`, `AlphaTextLink`, `AlphaTabUnderline`, `AlphaSegmentedToggle`, `SonyToggleSwitch` (hardware detent switch), `AlphaSlider`, `AlphaInputField`, `AlphaProgressBar`, `AlphaModal`, `CameraConnectionRequiredModal` (`ui/ConnectionModals.kt`), `rememberPermissionFlow` (`ui/PermissionRequester.kt`), `LooksTopToolbar` (`looks/LooksToolbar.kt`), `ReleaseChangelogDialog` (`settings/ReleaseChangelogDialog.kt`), and `DiagnosticsComponents` (`settings/DiagnosticsComponents.kt`).
- **System Bars & Refresh Rate**: `MainActivity` passes `SystemBarStyle.dark(TRANSPARENT)` to `enableEdgeToEdge(...)` so status and navigation bar icons stay bright even when the phone's system theme is Light mode, enables Android 15+ Adaptive Refresh Rate (`setFrameRatePowerSavingsBalanced(true)`) with a soft `preferredRefreshRate` peak-Hz fallback on non-ARR displays, and delegates UI to `SonyCompanionRoot`. Full-screen overlays (`MediaViewerOverlay`, `QrScannerDialog`) apply `statusBarsPadding()` and `navigationBarsPadding()` with `decorFitsSystemWindows = false`.

---

## 2. Compose & State Rules

- **No protocol or socket logic in Composables.** All BLE, USB, PTP/IP, SSH, Room, and update calls live in `MainViewModel` or `:core:*`.
- **Collect with lifecycle:** Always observe `MainViewModel` `StateFlow`s with `collectAsStateWithLifecycle()`.
- **Dialog state keys:** Key `remember(...)` inside editor/settings dialogs on `initial` / `initial.id` so reusing a dialog across items never retains stale field state.
- **Accidental-touch protection:** Destructive actions (`Delete Preset`, `Forget Saved Camera`, `Reset Camera to ST`) require confirmation via `AlphaModal`; complex editor dialogs (`CreativeLookEditorDialog`, `PictureProfileEditorDialog`, `WifiTransferPromptDialog`) set `dismissOnClickOutside = false`.
- **Connection centralization:** All Wi-Fi joining/waking/QR/Shared-LAN controls live on the **Connect** tab (`CameraScreen.kt`). `Looks` and `Transfer` warn via `AlphaModal` with a **Go to Connect** button rather than duplicating Wi-Fi credential UI.

---

## 3. Consumer-Grade Looks UX & Blocker Presentation

- **Spacious layout:** Merge `LOOKS | PROFILES` and `WI-FI | USB` (with a live target connection indicator dot) onto Row 1 (`AlphaSegmentedToggle(compact = true)`). Put a single-baseline **Filter Dropdown** (`Filter: All (N)` / `★ Favorites` / Base Look or Profile Group counts + quick-clear `×`) on the left of Row 2 and aligned `Import`, conditional `Undo`, and `⋮` overflow (`Check Camera Status`, `Reset Camera to ST` / `Turn Picture Profile Off`) actions on the right so every control shares one `34.dp` vertical centerline.
- **Plain-language copy:** Primary labels, preset cards, editor headers, and blocker titles use friendly camera language — never raw hex codes (`0xD23F`, `0xD15D`, `0x500E`) in everyday UI. Raw protocol details live behind an expandable *Technical details* section inside `LooksDialogs.kt`.
- **Zero-clutter inline notices:** Show inline blocker strips **only** when blocked (never display redundant "Camera Ready" banners), and auto-dismiss status messages (`2.8s` for confirmations, `5.0s` for errors).
- **Actionable 1-tap resolution modals:** When the camera rejects or blocks an action, offer direct fixes right in the modal (`Turn Off PP & Apply`, `Turn Off HLG & Apply`, `Switch Slot & Apply`, and `Retry`) instead of dead-end error text.

---

## 4. Color Preview & Tone Curve Engine (`SonyColorMath`, `SonyLookColorPreview`)

- **Linear-light + OKLCH simulation (`SonyColorMath.kt`):**
  - Exact sRGB↔Linear transfers and Björn Ottosson OKLab/OKLCH conversions.
  - Multiplicative Planckian Kelvin + A-B / G-M white balance in linear RGB so pure blacks stay neutral.
  - Luminance-preserving tone curves and official Sony Picture Profile OETFs (`S-Log3`, `S-Log2`, `HLG/HLG1–3`, `Cine1–4`, `S-Cinetone`, `ITU709`, `Movie`, `Still`), plus `Knee`, `Black Gamma` (HLG-locked), `Black Level`, all 11 `Color Modes`, `Color Phase`, and cosine-weighted 6-axis `Color Depth` (R/G/B/C/M/Y).
- **Shared 10-swatch comparison strip (`ColorPaletteComparisonStrip`):**
  - Displays `Blk`, `Shdw`, `Skin`, `Red`, `Gold`, `Leaf`, `Teal`, `Sky`, `Mag`, `HL` for both Creative Looks and Picture Profiles (auto-hidden for `Off` and external `PPLUT1–4` slots).
- **Studio header alignment invariant:**
  - Keep the label header row (`Blk..HL` + `Tone`) **separate** from the swatch/graph row so the `44.dp × 44.dp` 1:1 square `ToneCurveMiniGraph` (`20.dp + 4.dp + 20.dp = 44.dp`) aligns flush with the top of the `STD`/`REF` bar and bottom of the active bar.
  - Always apply `.clipToBounds()` and inner padding inside the `1.dp` hairline border so rounded curve strokes never bleed into the frame.

---

## 5. Permissions & Diagnostics

- **Runtime permissions:** Use `rememberPermissionFlow` (`ui/PermissionRequester.kt`) to handle `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `ACCESS_FINE_LOCATION`, `CAMERA`, and `POST_NOTIFICATIONS` with pre-launch rationale modals and settings redirects. Treat `POST_NOTIFICATIONS` as optional for BLE scanning/connecting so denying notifications doesn't break camera pairing.
- **Diagnostics:** `Advanced Diagnostics` (inside Settings, backed by `DiagnosticsActions` and `DiagnosticsComponents`) separates logs into `All`, `BLE`, `USB`, and `Wi-Fi / PTP` tabs with Build/Device/Runtime overview, severity filters, live search, SSH host-key management, in-place BLE scanning, USB/Wi-Fi readiness probes, `Clear`, and redacted SAF `Export`.

---

## 6. Testing & Release Checklist

Before merging or tagging any change:
1. `./gradlew :core:model:test testDebugUnitTest --no-daemon` passes cleanly across `:core:model`, `:app`, `:core:database`, `:core:ble`, `:core:ptp`.
2. `./gradlew detekt --no-daemon` (and CI type-resolved `./gradlew :core:model:detektMain :core:ble:detektDebug :core:ptp:detektDebug :core:database:detektDebug :app:detektDebug --no-daemon`) reports zero findings.
3. `./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon` reports zero errors.
4. `./gradlew :app:assembleDebug` (and `:app:assembleRelease` when keystore is configured) compiles cleanly.
5. Update `CHANGELOG.md` under **Added** / **Changed** / **Fixed** with plain-language descriptions.
6. Verify GitHub Release notes match `CHANGELOG.md` (never publish empty release notes).
