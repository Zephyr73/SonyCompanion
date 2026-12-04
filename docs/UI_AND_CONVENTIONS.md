# UI Design System & Development Conventions

---

## 1. Visual Language (`SonyCompanionTheme.kt`)

SonyCompanion follows a utilitarian Sony Alpha camera menu aesthetic:

- **Palette (`SonyAlphaPalette`)**:
  - `ObsidianBg = #000000` (OLED true black)
  - `PanelDark = #0E0E0E`, `PanelElevated = #191919`, `PanelHighest = #262626`
  - `HairlineBorder = #2B2B2B`, `SubtleDivider = #1D1D1D`
  - `AlphaOrange = #EB5A1E`, `AlphaOrangeSoft = #331407`
  - `ReadyGreen = #34C759`, `BusyAmber = #F59E0B`, `AlertRed = #EF4444`
  - `TextPrimary = #F2F2F2`, `TextMuted = #8C8C8C`
- **Typography**: Bundled **Inter** (`InterFontFamily`, variable weight) for UI headers, tabs, labels, and body copy; **JetBrains Mono** (`JetBrainsMonoFamily` / `SonyTelemetryStyle` with `fontFeatureSettings = "tnum"` tabular numerals) strictly for technical telemetry, exposure readouts, hex opcodes, and diagnostic logs.
- **Brand Mark & Iconography**: `ic_sony_alpha` renders the geometric Sony `α` emblem optically aligned against `Inter` titles (`PlatformTextStyle(includeFontPadding = false)`). Custom 24dp camera-native vectors live in `app/.../ui/SonyIcons.kt` (`CameraLink`, `EvfViewfinder`, `SdTransfer`, `CreativePrism`, `HardwareDial`, `DiagnosticsPulse`).
- **Geometry (`SonyFlatShapes`)**: All shapes use `RoundedCornerShape(0.dp)`. Keep corners crisp and rectangular.
- **Shared Components**: Always prefer `AlphaDivider`, `AlphaSectionLabel`, `AlphaStatusBadge`, `AlphaButton`, `AlphaIconButton`, `AlphaTextLink`, `AlphaTabUnderline`, `AlphaSegmentedToggle`, `SonyToggleSwitch` (hardware detent switch), `AlphaSlider`, `AlphaInputField`, `AlphaProgressBar`, and `AlphaModal`.
- **System Bars**: `MainActivity` passes `SystemBarStyle.dark(TRANSPARENT)` to `enableEdgeToEdge(...)` so status and navigation bar icons stay bright even when the phone's system theme is Light mode. Full-screen overlays (`MediaViewerOverlay`) must apply `statusBarsPadding()` and `navigationBarsPadding()`.

---

## 2. Compose & State Rules

- **No protocol or socket logic in Composables.** All BLE, USB, PTP/IP, SSH, Room, and update calls live in `MainViewModel` or `:core:*`.
- **Collect with lifecycle:** Always observe `MainViewModel` `StateFlow`s with `collectAsStateWithLifecycle()`.
- **Dialog state keys:** Key `remember(...)` inside editor/settings dialogs on `initial` / `initial.id` so reusing a dialog across items never retains stale field state.
- **Accidental-touch protection:** Destructive actions (`Delete Preset`, `Forget Saved Camera`, `Reset Camera to ST`) require confirmation via `AlphaModal`; complex editor dialogs (`CreativeLookEditorDialog`, `WifiTransferPromptDialog`) set `dismissOnClickOutside = false`.
- **Connection centralization:** All Wi-Fi joining/waking/QR/Shared-LAN controls live on the **Camera** tab (`CameraScreen.kt`). `Looks` and `Transfer` warn via `AlphaModal` with a **Go to Camera** button rather than duplicating Wi-Fi credential UI.

---

## 3. Permissions & Diagnostics

- **Runtime permissions:** Request `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `ACCESS_FINE_LOCATION`, and `POST_NOTIFICATIONS` from Compose `rememberLauncherForActivityResult` launchers before scanning or starting `LocationSyncService`. Treat `POST_NOTIFICATIONS` as optional for BLE scanning/connecting so denying notifications doesn't break camera pairing.
- **Diagnostics:** `Advanced Diagnostics` (inside Settings) separates logs into `BLE`, `USB`, `Wi-Fi / PTP`, and `All` tabs, capped cleanly in memory, with `Clear` and `Export` (SAF `CreateDocument`) actions.

---

## 4. Testing & Release Checklist

Before merging or tagging any change:
1. `./gradlew testDebugUnitTest --no-daemon` passes cleanly across `:app`, `:core:database`, `:core:ble`, `:core:ptp`.
2. `./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon` reports zero errors.
3. `./gradlew :app:assembleDebug` (and `:app:assembleRelease` when keystore is configured) compiles cleanly.
4. Update `CHANGELOG.md` under **Added** / **Changed** / **Fixed** with plain-language descriptions.
5. Verify GitHub Release notes match `CHANGELOG.md` (never publish empty release notes).
