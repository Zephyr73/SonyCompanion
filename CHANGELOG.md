# Changelog

All notable changes to **SonyCompanion** are documented in this file.

## [Unreleased]

## [0.3.7] - 2027-01-02

### Fixed
- Clear the GPS notification cleanly when disconnecting or turning off the camera.

## [0.3.6] - 2027-01-02

### Fixed
- Stop sending stale GPS coordinates to the camera when phone Location Services are turned off.

## [0.3.5] - 2027-01-02

### Fixed
- Start GPS geotagging automatically after granting Location permission in Android Settings while connected.

## [0.3.4] - 2027-01-02

### Fixed
- Keep saved camera Wi-Fi passwords when a partial Bluetooth wake cannot read the password.

## [0.3.3] - 2027-01-02

### Fixed
- Clean up Bluetooth state and avoid saving incomplete cameras when pairing is cancelled or times out.

## [0.3.2] - 2027-01-02

### Fixed
- Wait for Bluetooth services to finish loading before waking camera Wi-Fi after app launch.

## [0.3.1] - 2027-01-02

### Fixed
- Fix first-time Bluetooth pairing stalling before GPS and camera setup complete.

## [0.3.0] - 2027-01-02

### Added
- Decode standalone 10-bit HEIF (`.HIF`) photo previews directly on 64-bit (`arm64`) phones.

## [0.2.32] - 2027-01-02

### Fixed
- Fall back to the paired RAW embedded preview when a `.HIF` preview cannot be decoded.

## [0.2.31] - 2027-01-02

### Fixed
- Close media connections in the background during shutdown so the interface stays responsive.

## [0.2.30] - 2027-01-02

### Fixed
- Stop cancelled Live View commands from reporting spurious connection errors.

## [0.2.29] - 2027-01-02

### Fixed
- Exit camera Contents Transfer Mode cleanly after running the USB SD card diagnostics check.

## [0.2.28] - 2027-01-02

### Fixed
- Wait for media sessions to finish closing before switching tabs to prevent busy-camera errors.

## [0.2.27] - 2027-01-02

### Fixed
- Reset stuck Transfer scanning and downloading indicators when a camera session closes.

## [0.2.26] - 2027-01-02

### Fixed
- Keep Live View aperture, exposure compensation, and auto-mode readouts updating accurately across shooting modes.

## [0.2.25] - 2027-01-02

### Fixed
- Wait for autofocus lock before firing the shutter and use the AF button as a half-press toggle.

## [0.2.24] - 2027-01-02

### Fixed
- Keep Live View connected during long exposures, Long Exposure Noise Reduction, and Bulb shooting.

## [0.2.23] - 2027-01-01

### Security
- Honor the privacy redaction setting when copying logs directly from Diagnostics.

## [0.2.22] - 2027-01-01

### Security
- Omit and redact SSH Access Authentication usernames from diagnostics logs and exports.

## [0.2.21] - 2027-01-01

### Security
- Redact hex-encoded camera Wi-Fi network names in Bluetooth wake and diagnostics logs.

## [0.2.20] - 2027-01-01

### Security
- Redact GPS coordinates consistently in diagnostics exports across locales that use comma decimals.

## [0.2.19] - 2027-01-01

### Security
- Reject malformed HEIF container sizes to prevent crashes or memory exhaustion while reading previews.

## [0.2.18] - 2027-01-01

### Fixed
- Read HEIF photo dimensions and EXIF details directly from the file without double-rotating portrait images.

## [0.2.17] - 2026-12-30

### Fixed
- Retry failed Transfer thumbnails up to three times and show a clear failed state instead of spinning forever.

## [0.2.16] - 2026-12-30

### Fixed
- Abort stalled camera Wi-Fi disconnect requests after two seconds instead of hanging.

## [0.2.15] - 2026-12-30

### Fixed
- Show the **Connect Wi-Fi** button only when it applies to the active Wi-Fi mode.

## [0.2.14] - 2026-12-30

### Fixed
- Keep Shared Wi-Fi mode selected and **Connect Wi-Fi** available when using a manual LAN IP.

## [0.2.13] - 2026-12-30

### Fixed
- Preserve saved static Shared LAN IPs across Bluetooth reconnects.

## [0.2.12] - 2026-12-30

### Fixed
- Stop Wi-Fi auto-discovery from locking onto unrelated devices on your local network.

## [0.2.11] - 2026-12-30

### Fixed
- Close sockets and SSH tunnels cleanly when a camera Wi-Fi handshake fails.

## [0.2.10] - 2026-12-30

### Fixed
- Track the active Wi-Fi connection reliably when disconnecting or switching camera tools.

## [0.2.9] - 2026-12-30

### Fixed
- Keep Wi-Fi camera event connections open after initial handshake instead of timing out early.

## [0.2.8] - 2026-12-30

### Fixed
- Fix SSH tunnel port forwarding on cameras with Access Authentication enabled.

## [0.2.7] - 2026-12-30

### Fixed
- Fix interactive password login for cameras with SSH Access Authentication enabled.

## [0.2.6] - 2026-12-30

### Security
- Reject malformed camera transfer responses with negative item counts.

## [0.2.5] - 2026-12-30

### Security
- Prevent integer overflows when parsing malformed camera capture date lists.

## [0.2.4] - 2026-12-30

### Security
- Reject changed SSH host keys on previously paired cameras instead of silently trusting them.

## [0.2.3] - 2026-12-22

### Fixed
- Polish layouts across all five tabs, add the USB-C Remote status card, and add a Cancel button for diagnostics probes.

## [0.2.2] - 2026-12-22

### Fixed
- Move startup disk checks off the main thread, show the active Wi-Fi transport, and throttle GPS notification updates.

## [0.2.1] - 2026-12-22

### Fixed
- Fix clipped landscape Live View shutter controls and stuck loading indicators after switching tabs.

## [0.2.0] - 2026-12-22

### Added
- Add a **Show Changelog** popup in Settings → Updates and an optional **Support on Ko-fi** link.

## [0.1.58] - 2026-12-22

### Added
- Full Picture Profiles support with all 25 customizable parameters, User LUT slots (`PPLUT1–4`), and JSON backup support.
- Physically grounded color preview strips and live tone-curve graphs for both Creative Looks and Picture Profiles.
- Pre-flight camera readiness checks with one-tap fixes when HLG Still, Picture Profile, or shooting mode blocks a look.
- Built-in pure-FOSS QR code scanner with torch toggle and dark-code support.
- Multi-touch pinch-to-zoom, double-tap zoom, and upright portrait orientation in the full-screen photo viewer.
- Streaming SHA-256 checksum verification for in-app release updates.

### Changed
- Redesigned all five tabs with an OLED-black Sony Alpha layout, compact Transfer and Looks toolbars, and an immersive photo viewer.
- Updated the in-app **App & Camera Guide** and exposed the `?` help button across all tabs.
- Expanded Advanced Diagnostics with severity filters, log search, SSH key clearing, and live readiness checks.
- Improved scrolling smoothness on Looks and Transfer grids and added dual-slot SD card scanning.

### Fixed
- Fix release-build SSH tunneling for cameras using Access Authentication.
- Fix false slot-switch errors when switching from Creative Look to Picture Profile and detect Movie mode accurately for User LUTs.
- Fix rapid USB-C tab switching, JSON backup overwrite truncation, and corrupted backup recovery.
- Fix recording toggle state flickers, background GPS battery usage, and preview reloads after memory eviction.

## [0.1.31] - 2026-12-21

### Fixed
- Fix inverted Green–Magenta white balance shifts when applying or importing Creative Looks and Picture Profiles.

## [0.1.29] - 2026-12-20

### Changed
- Support finer White Balance shift steps (`0.5` Amber–Blue and `0.25` Green–Magenta) with nudge buttons.

### Fixed
- Preserve user-edited Creative Look presets across app updates and add a quick **Export Looks** button on signing-mismatch notices.

## [0.1.28] - 2026-12-18

### Changed
- Keep Android 15+ Adaptive Refresh Rate enabled and improve scrolling smoothness on Looks and Transfer tabs.

## [0.1.27] - 2026-12-18

### Added
- Live View tab over Wi-Fi and USB-C with real-time viewfinder, interactive exposure/AF controls, touch autofocus, and remote shutter/recording.
- In-app updater with signature verification, permission prompts, and side-by-side debug/release installs.
- Advanced Diagnostics with live subsystem telemetry, copyable session logs, thumbnail cache controls, and privacy redaction.

### Changed
- Refined Sony Alpha branding with the calligraphic Alpha mark, custom camera icons, Inter and JetBrains Mono typography, and landscape layouts.
- Ship an empty default preset library in public builds while preserving user-created looks.
- Coordinate camera sessions cleanly across tabs and speed up Transfer thumbnail loading and date grouping.

### Fixed
- Fix landscape Live View layout, touch autofocus reliability, and display-only exposure control gating.
- Prevent Bluetooth reconnects from overwriting Shared Wi-Fi settings and tear down connections cleanly on camera power-off.
- Fix Android 14+ background location startup, viewer swipe error flashes, and Bluetooth/USB edge cases.

## [0.1.15] - 2026-12-01

### Added
- Broadened Bluetooth discovery to support Sony Alpha, ZV, Cinema Line, and Cyber-shot cameras.
- Added channel-filtered session diagnostics, missing-connection warning modals, and a unified Wi-Fi connect action on the Camera tab.
- Added forget-camera confirmations, back-button exit for multi-select, and haptic feedback on sliders and selection.

### Changed
- Consolidated duplicate guide buttons into one camera setup guide and streamlined toolbars with icon-first controls.
- Added smoother tab transitions and centralized Wi-Fi settings on the Camera tab.

### Fixed
- Enlarged Look card action touch targets and preserved Bluetooth logs across disconnects and reconnects.
