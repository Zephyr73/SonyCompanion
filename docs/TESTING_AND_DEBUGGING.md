# Testing, Debugging & Diagnostics Guide

This guide explains how to run local unit tests, Android Lint, leak/StrictMode checks, Compose stability metrics, and hardware protocol diagnostics in **SonyCompanion**.

---

## 1. Local Verification Commands

```bash
# Pure-JVM + Android unit tests across all modules (including Robolectric SQLite migrations & Compose UI tests)
./gradlew :core:model:test testDebugUnitTest --no-daemon

# Generate JaCoCo HTML/XML unit-test coverage reports across all modules
./gradlew :core:model:test :core:model:jacocoTestReport createDebugUnitTestCoverageReport -Pcoverage=true --no-daemon

# Detekt (type-resolved) + Compose static analysis & Android Lint across all modules (zero errors required)
./gradlew :core:model:detektMain :core:ble:detektDebug :core:ptp:detektDebug :core:database:detektDebug :app:detektDebug :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon

# Build Debug APK (installs side-by-side as com.sonycompanion.app.debug)
./gradlew :app:assembleDebug --no-daemon

# Build R8-minified Release APK (requires keystore.properties or SIGNING_* env vars)
./gradlew :app:assembleRelease --no-daemon
```

---

## 2. Testing Without Physical Sony Hardware

- **`:core:model`** is a pure JVM module (`kotlin("jvm")`) with zero Android dependencies, providing `AppDispatchers` so controllers, discovery, and protocol code can accept deterministic `StandardTestDispatcher`s.
- **`:core:database`**: Executes real SQLite schema migration tests (`SonyCompanionDatabaseMigrationTest` covering v1 → v2 and schema-validated v2 → v3 → v4 → v5 via `MigrationTestHelper` + Robolectric) alongside `PresetBackupCodecTest` (v1–v4 compatibility, BOM stripping, and trailing-bytes overwrite recovery).
- **`:core:ptp`**: Test parsers, discovery (`PtpIpDiscoveryTest` via loopback `ServerSocket` + custom `SocketFactory`), `MediaSessionActor` 3-tier scheduling (`MediaSessionActorSchedulerTest`), `MediaCatalogScannerTest`, `SonyCameraColorGuardTest`, codecs (`0xD21F`, exposure/Scene gating), Picture Profiles (`SonyPictureProfileApplierTest`: 25 sub-parameters, dependency ordering, HLG/Log/Scene blockers, readiness checks), and Creative Look sequencing (`SonyCreativeLookApplierTest`: PP↔CL mutual exclusion, HLG/Log blockers, WB `0xD210` sign inversion, `SonyLiveViewParserTest`, `SonyRemotePropCodecTest`, `SonyRemoteTransferParserTest`, `PtpParsersTest`, `MediaMetadataExtractorTest`) using byte fixtures and `SonyRemoteTransport` / `PtpEndpoint` fakes.
- **`:core:ble`**: Test `0x012D` manufacturer TLV decoding, `BleCredentialParser` (`CC06`/`CC07` credentials, BSSIDs, `CC09` Wi-Fi state parsing), and `89B`/`95B` GPS payload encoding (`SonyBleProtocolTest`, `SonyGpsPayloadEncoderTest`).
- **`:app`**: Test `ComposeUiSmokeTest` (Robolectric + `createComposeRule()` covering Creative Looks / Picture Profiles toggling, filter dropdown filtering & clearing, disconnected warning modal, `PictureProfileEditorDialog` HLG2 reconciliation, `PictureProfileBlockerModal` actions, `AdvancedDiagnosticsView` build telemetry + severity filtering + Wi-Fi probes, and permission flow), `TransferCatalogPipelineTest`, `CameraConnectionControllerTest`, `TransferControllerTest`, `LooksControllerTest`, `DiagnosticsRecorderTest` (including multi-channel filtering and PII redaction), `AppUpdaterTest`, `QrScannerDecoderTest`, `SonyLookColorSimulatorTest` (linear-light/OKLCH pipeline, WB, and Sony PP OETFs), and `SonyQrParserTest` directly on the JVM. `AppContainer`, `AppDispatchers`, and `CameraPreferencesStore` provide clean seams for ViewModel/controller unit tests.

---

## 3. Memory Leak & Main-Thread Checks (Debug Builds)

- **LeakCanary (`leakcanary-android`)**: Automatically attached in `debugImplementation` (`app/build.gradle.kts`). Navigate across all 5 tabs (`Connect`, `Live`, `Transfer`, `Looks`, `Settings`), rotate portrait ↔ landscape on `Live`, and verify zero retained `Activity`/`ViewModel` leaks.
- **StrictMode**: `SonyCompanionApp.onCreate()` enables `StrictMode.ThreadPolicy` network-on-main-thread detection and disk-read/write detection in `BuildConfig.DEBUG`.
- **Compose Compiler Stability Metrics**:
  ```bash
  ./gradlew :app:compileReleaseKotlin -PenableComposeCompilerReports=true --no-daemon
  ```
  Outputs stability & skippability reports to `app/build/compose-compiler/` (`app_release-module.json`, `app_release-classes.txt`, `app_release-composables.txt`). Verify `"StrongSkipping": true`, `"unknownStableArguments": 0`, and `memoizedLambdas == totalLambdas`.

---

## 4. Using Advanced Diagnostics (In-App)

Open **Settings → Advanced Diagnostics**:
- **Channel Tabs (`BLE`, `USB`, `Wi-Fi / PTP`, `All`)**:
  - **All** opens a unified developer overview showing app build/version/package, Android OS/API/device model, live session states (`Media`, `LiveView`, `Wi-Fi`), SSH pinned host count, thumbnail disk cache usage (`MB / 64.0 MB`), ring-buffer utilization (`N / 500`), and `filesDir` debug dump inventory (in `DEBUG` builds), plus quick maintenance actions (`Refresh Stats`, `Reset Sessions`, `Clear SSH Keys`, `Clear Thumb Cache`).
  - **BLE**: Live MTU, last ATT/GATT status, `CC09` state, saved target MAC, in-place **Scan BLE** / **Stop Scan**, **Inspect Bonded**, **Run BLE Wake Probe**, and raw `0x012D` advertisement cards.
  - **USB**: **Inspect USB**, **Query USB PTP**, **USB Readiness** (readiness + Creative Look map), **Dump USB 0x9209**, and **Probe USB SD**.
  - **Wi-Fi / PTP**: Active Wi-Fi/host/SSH auth/pinned host summary, **Test Wi-Fi Host**, **Wi-Fi Readiness**, **Dump Wi-Fi 0x9209**, **Probe Wi-Fi SD**, **Clear SSH Keys**, **Clear Thumb Cache**, and **Reset Sessions**.
  - Chronological `DiagnosticsRecorder` event streams (`500`-entry ring buffer) support **severity filters** (`All` / `Warn+` / `Errors` / `Proto`), **live tag/message search**, and single-stream copy, while async probes display an inline running indicator and disable conflicting probes.
- **Privacy-Safe Export / Copy**:
  - **Copy** and **Export** support **Redact sensitive data** (enabled by default), which masks Bluetooth MAC addresses, GPS coordinates, `DIRECT-*` SSIDs, and LAN IP host octets while keeping `192.168.122.1` and `127.0.0.1` readable.
  - Every report includes the Build/Device/Session header; **Wi-Fi / PTP** reports include `PTP_IP`, `MEDIA`, and `LIVE` events while single-channel exports never leak unrelated BLE/GPS fields.
- **Clear Thumb Cache**: Evicts both `MediaBitmapStore` RAM caches and `cacheDir/media_thumbs`.

---

## 5. Live Hardware Research & Wireless ADB Debugging Tips

- **Safe PNG screenshots on Windows / PowerShell:** Always write screenshots to device storage first and pull them — never pipe `adb exec-out screencap -p > screen.png` through PowerShell 5.1 redirection, which corrupts binary PNGs as UTF-16:
  ```powershell
  adb -s <ip>:<port> shell screencap -p /data/local/tmp/screen.png
  adb -s <ip>:<port> pull /data/local/tmp/screen.png .\screen.png
  ```
- **UI hierarchy inspection:** Pair screenshots with `adb -s <ip>:<port> shell uiautomator dump /data/local/tmp/ui.xml` + `adb pull` to grab exact bounds and verify text truncation or tap targets during automated checks.
- **Debug vs Release side-by-side package IDs:** Debug builds install as `com.sonycompanion.app.debug` while Release builds install as `com.sonycompanion.app`. When validating fixes over ADB, explicitly launch `com.sonycompanion.app.debug/com.sonycompanion.app.MainActivity` so you don't accidentally test an older release install.
- **Mapping undocumented Sony properties on a new body:**
  1. Connect the camera via USB-C in **`PC Remote` / `Remote Shoot`** mode (not `Live Streaming` or `MSC`, which lack bulk IN/OUT endpoints).
  2. Export a baseline `Dump USB 0x9209` report from **Settings → Advanced Diagnostics**.
  3. Change one camera setting at a time, export another dump, and diff property codes, types, `getSet`, `isEnabled` (`0`/`1`/`2`), and `enumValues`.
