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
- **`:core:database`**: Executes real SQLite schema migration tests (`SonyCompanionDatabaseMigrationTest` covering v1 → v2 and schema-validated v2 → v3 → v4 via `MigrationTestHelper` + Robolectric) alongside `PresetBackupCodecTest`.
- **`:core:ptp`**: Test parsers, discovery (`PtpIpDiscoveryTest` via loopback `ServerSocket` + custom `SocketFactory`), `MediaSessionActor` 3-tier scheduling (`MediaSessionActorSchedulerTest`), codecs (`0xD21F`, exposure gating), Picture Profiles (`SonyPictureProfileApplierTest`), and Creative Look sequencing (`SonyCreativeLookApplierTest`, `SonyLiveViewParserTest`, `SonyRemotePropCodecTest`, `SonyRemoteTransferParserTest`, `PtpParsersTest`, `MediaMetadataExtractorTest`) using byte fixtures and `SonyRemoteTransport` / `PtpEndpoint` fakes.
- **`:core:ble`**: Test `0x012D` manufacturer TLV decoding, `BleCredentialParser` (`CC06`/`CC07` credentials, BSSIDs, `CC09` Wi-Fi state parsing), and `89B`/`95B` GPS payload encoding (`SonyBleProtocolTest`, `SonyGpsPayloadEncoderTest`).
- **`:app`**: Test `ComposeUiSmokeTest` (Robolectric + `createComposeRule()` covering Creative Looks / Picture Profiles toggling, disconnected warning modal, and permission flow), `TransferCatalogPipelineTest`, `CameraConnectionControllerTest`, `TransferControllerTest`, `LooksControllerTest`, `DiagnosticsRecorderTest`, `AppUpdaterTest`, `QrScannerDecoderTest`, `SonyLookColorSimulatorTest`, and `SonyQrParserTest` directly on the JVM. `AppContainer`, `AppDispatchers`, and `CameraPreferencesStore` provide clean seams for ViewModel/controller unit tests.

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
  - Live telemetry cards show negotiated BLE MTU, last ATT/GATT status, `CC09` state, attached USB device, active Wi-Fi SSID, and thumbnail disk cache usage (`MB / 64.0 MB`).
  - Chronological `DiagnosticsRecorder` event stream (`500`-entry ring buffer) captures real BLE GATT, USB ZLP, SSH Port 22 TOFU, PTP/IP discovery, `MediaSessionActor`, and `SonyRemoteSession` events.
- **Privacy-Safe Export / Copy**:
  - **Copy** and **Export** support **Redact sensitive data** (enabled by default), which masks Bluetooth MAC addresses, GPS coordinates, `DIRECT-*` SSIDs, and LAN IP host octets while keeping `192.168.122.1` and `127.0.0.1` readable.
  - Exporting a single channel (`USB` or `Wi-Fi / PTP`) never leaks unrelated BLE/GPS fields.
- **Clear Thumb Cache**: Evicts both `MediaBitmapStore` RAM caches and `cacheDir/media_thumbs`.
