# Contributing to SonyCompanion

Thank you for contributing to **SonyCompanion**! This project is an open-source, pure-FOSS, zero-cloud Android companion app for Sony cameras.

---

## 1. Branching Workflow

- **Always branch off `dev` and open pull requests against `dev`.**
- `main` is reserved for verified production releases built and published by GitHub Actions (`.github/workflows/android-apk.yml`).
- Keep commits focused and descriptive (e.g., `fix(ptp): ...`, `ui(looks): ...`, `docs: ...`).

---

## 2. Prerequisites

- **JDK**: Java **21**
- **Android SDK**: `compileSdk = 36`, `minSdk = 29`, `targetSdk = 36`
- **Gradle**: Use the included wrapper (`./gradlew` on macOS/Linux, `.\gradlew.bat` on Windows).

To build a side-by-side debug APK (`com.sonycompanion.app.debug`):

```bash
./gradlew :app:assembleDebug
```

Debug builds use `.debug` so they install safely alongside the signed release app (`com.sonycompanion.app`).

---

## 3. Verification Before Opening a PR

Run these checks locally before submitting your pull request:

```bash
# 1. All JVM, Robolectric, and Compose UI tests
./gradlew :core:model:test testDebugUnitTest --no-daemon

# 2. Detekt static analysis (including Compose rules & type-resolved checks)
./gradlew detekt --no-daemon
./gradlew :core:model:detektMain :core:ble:detektDebug :core:ptp:detektDebug :core:database:detektDebug :app:detektDebug --no-daemon

# 3. Android Lint
./gradlew :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon
```

If you modified `:core:ble` or `:core:ptp`, please include notes in your PR describing which camera model, firmware version, and connection mode (BLE / Wi-Fi Direct / Shared LAN / USB-C OTG) you tested against.

---

## 4. Non-Negotiable Project Rules

1. **Pure-FOSS only:** Do not add Google Play Services (`com.google.android.gms`), Firebase (`com.google.firebase`), Play Billing (`com.android.billingclient`), or telemetry/analytics SDKs. Keep `dependenciesInfo { includeInApk = false; includeInBundle = false }` intact (enforced by CI).
2. **Keep bundled starter presets empty:** `StarterPresets.defaults()` in `core/database/src/main/kotlin/com/sonycompanion/core/database/SonyCompanionDatabase.kt` must always return `emptyList()`. Never commit third-party Creative Look / film simulation recipes.
3. **Never commit proprietary or sensitive files:** Do not commit Sony SDK binaries/archives, local firmware reverse-engineering notes, signing keystores (`*.jks`, `keystore.properties`), `local.properties`, personal SSIDs/passwords, MAC addresses, or serial numbers.
4. **Respect Sony camera session constraints:**
   - Only **one** active PTP session may run against the camera at a time — always coordinate via `prepareExclusivePtpSession()`.
   - Do **not** re-introduce `0x9212` (`SDIO_SetContentsTransferMode`) for media browsing on `RemoteTransfer`-capable cameras.
   - Preserve `0x5005` White Balance sequencing before writing `0xD20F` / `0xD21C` / `0xD210`.
5. **Code & documentation hygiene:**
   - Inject `AppDispatchers` instead of hardcoding `Dispatchers.IO` / `Dispatchers.Default`.
   - Keep classes within the Detekt `LargeClass` threshold (700 lines).
   - Update [`CHANGELOG.md`](CHANGELOG.md) under `## [Unreleased]` (`Added` / `Changed` / `Fixed`) with clear, user-readable notes.
   - Keep affected docs under `docs/` in sync with behavior or protocol discoveries.

---

## 5. Key Developer References

- [`AGENTS.md`](AGENTS.md) — Module/file lookup table and hard-won engineering invariants
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Module boundaries, `MediaSessionActor`, Room DB v5, and security model
- [`docs/PROTOCOLS_AND_HARDWARE.md`](docs/PROTOCOLS_AND_HARDWARE.md) — Sony BLE / Wi-Fi / SSH / PTP / RemoteTransfer / Live View / Looks / Picture Profile reference
- [`docs/UI_AND_CONVENTIONS.md`](docs/UI_AND_CONVENTIONS.md) — Sony Alpha OLED theme, Compose stability rules, and UI conventions
- [`docs/TESTING_AND_DEBUGGING.md`](docs/TESTING_AND_DEBUGGING.md) — Test suite, JaCoCo coverage, LeakCanary/StrictMode, and Advanced Diagnostics
- [`docs/BUILD_RELEASE_AND_UPDATES.md`](docs/BUILD_RELEASE_AND_UPDATES.md) — Release signing, CI gates, fork quick-start, and in-app updater

---

## 6. Reporting Bugs or Requesting Features

Use the GitHub Issue templates under `.github/ISSUE_TEMPLATE/`. When sharing logs from **Settings → Advanced Diagnostics → Export**, keep **Redact sensitive data** enabled so MAC addresses, GPS coordinates, SSIDs, and LAN IPs stay masked.
