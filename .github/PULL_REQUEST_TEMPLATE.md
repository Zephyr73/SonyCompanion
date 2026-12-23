## Summary

Briefly describe what this PR changes and why.

## Type of Change

- [ ] Bug fix
- [ ] Feature
- [ ] UI/UX polish
- [ ] Refactor / Performance
- [ ] Documentation / CI

## Hardware Testing (if applicable)

- **Camera model / firmware:**
- **Phone / Android version:**
- **Connection modes tested:** (BLE / Wi-Fi Direct / Shared LAN / USB-C OTG)

## Checklist

- [ ] Targets the **`dev`** branch (not `main`).
- [ ] `./gradlew :core:model:test testDebugUnitTest --no-daemon` passes.
- [ ] `./gradlew detekt --no-daemon` and type-resolved `:detektMain` / `:detektDebug` pass.
- [ ] `./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon` passes.
- [ ] No proprietary Google Play Services, Firebase, Play Billing, or telemetry dependencies added.
- [ ] `StarterPresets.defaults()` still returns `emptyList()`.
- [ ] No keystores, credentials, proprietary SDK files, or local firmware notes committed.
- [ ] `CHANGELOG.md` (`## [Unreleased]`) updated with plain-language notes.
- [ ] Relevant documentation under `docs/` updated (especially `docs/PROTOCOLS_AND_HARDWARE.md` for protocol findings).
