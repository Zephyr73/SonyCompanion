# Changelog

All notable changes to **SonyCompanion** are documented in this file.

## [Unreleased]

### Added
- **Live View & Remote Shooting**: Added a new **Live** tab with real-time viewfinder streaming (`0xFFFFC002`) over both Wi-Fi PTP/IP and USB-C (PC Remote), complete with FPS/latency telemetry, SDIO v2/v3 capability negotiation, and a toggleable rule-of-thirds grid overlay.
- **Interactive Exposure & AF HUD**: Added live camera-driven controls for Aperture, Shutter Speed, ISO, Exposure Compensation, AF Mode, Focus Area, and White Balance populated dynamically from `0x9209` extended properties, with automatic periodic sync when physical camera dials are turned.
- **Touch AF, Photo/Video Mode & Shutter Controls**: Added tap-to-focus on the Live View viewfinder with a focus reticle, a Photo/Video mode toggle, and remote Shutter Release (`S1`/`S2`) and Movie Record Start/Stop controls.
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
