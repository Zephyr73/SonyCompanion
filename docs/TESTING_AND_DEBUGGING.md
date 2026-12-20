# Testing, Debugging & Diagnostics Guide

This guide explains how to run local unit tests, Android Lint, leak/StrictMode checks, Compose stability metrics, and hardware protocol diagnostics in **SonyCompanion**.

---

## 1. Local Verification Commands

```bash
# Pure-JVM + Android unit tests across all modules
./gradlew :core:model:test testDebugUnitTest --no-daemon

# Detekt + Compose static analysis & Android Lint across all modules (zero errors required)
./gradlew detekt :app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug --no-daemon

# Build Debug APK (installs side-by-side as com.sonycompanion.app.debug)
./gradlew :app:assembleDebug --no-daemon

# Build R8-minified Release APK (requires keystore.properties or SIGNING_* env vars)
./gradlew :app:assembleRelease --no-daemon
```

---

## 2. Testing Without Physical Sony Hardware

- **`:core:model`** is a pure JVM module (`kotlin("jvm")`) with zero Android dependencies.
- **`:core:ptp`**: Test parsers, codecs, and Creative Look sequencing (`SonyCreativeLookApplierTest`, `SonyLiveViewParserTest`, `SonyRemotePropCodecTest`, `SonyRemoteTransferParserTest`, `PtpParsersTest`, `MediaMetadataExtractorTest`) using byte fixtures and `SonyRemoteTransport` / `PtpEndpoint` fakes.
- **`:core:ble`**: Test `0x012D` manufacturer TLV decoding, `CC06`/`CC07` credential parsing, `CC09` Wi-Fi state parsing, and `89B`/`95B` GPS payload encoding (`SonyBleProtocolTest`, `SonyGpsPayloadEncoderTest`).
- **`:app`**: Test `TransferCatalogPipelineTest`, `DiagnosticsRecorderTest`, `AppUpdaterTest`, and `SonyQrParserTest` directly on the JVM. `AppContainer` + `CameraPreferencesStore` provide clean seams for ViewModel/controller unit tests.

---

## 3. Memory Leak & Main-Thread Checks (Debug Builds)

- **LeakCanary (`leakcanary-android`)**: Automatically attached in `debugImplementation` (`app/build.gradle.kts`). Navigate across all 5 tabs (`Connect`, `Live`, `Transfer`, `Looks`, `Settings`), rotate portrait ↔ landscape on `Live`, and verify zero retained `Activity`/`ViewModel` leaks.
- **StrictMode**: `SonyCompanionApp.onCreate()` enables `StrictMode.ThreadPolicy` network-on-main-thread detection in `BuildConfig.DEBUG`.
- **Compose Compiler Stability Metrics**:
  ```bash
  ./gradlew :app:assembleRelease -PenableComposeCompilerReports=true
  ```
  Outputs stability & skippability reports to `app/build/compose-compiler/`.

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
