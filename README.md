# SonyCompanion

An open-source Android companion app for Sony Alpha cameras (built and tested around the **ILCE-6700 / α6700**). It handles Bluetooth GPS geotagging, BLE-to-Wi-Fi wake, SD card media transfers over Wi-Fi or USB OTG, and Sony Creative Look preset management without requiring a Sony cloud account.

## Screenshots

| Camera | Transfer | Looks | Settings |
| :---: | :---: | :---: | :---: |
| ![Camera](docs/screenshots/camera.jpg) | ![Transfer](docs/screenshots/transfer.png) | ![Looks](docs/screenshots/looks.png) | ![Settings](docs/screenshots/settings.png) |

## Features

- **Bluetooth Link & Live GPS Sync**: Pair and bond over BLE, wake the camera's built-in Wi-Fi hotspot (`0xCC06`/`0xCC07`), and stream phone GPS coordinates via a foreground service.
- **Media Transfer (Wi-Fi & USB OTG)**: Browse the camera SD card over PTP/IP (`192.168.122.1:15740`, optional SSH Access Authen. on port `22`) or USB-C OTG, filter by JPEG / RAW / Video, and save directly into `Pictures/SonyCompanion` or `Movies/SonyCompanion`.
- **Creative Looks**: Store, edit, favorite, and import/export JSON presets for Sony Creative Look bases (`FL`, `IN`, `SH`, `VV`, `VV2`, `PT`, `NT`, `ST`, `BW`, `SE`) and apply them to the camera over Wi-Fi or USB.
- **QR & Auto-Discovery**: Scan Sony Wi-Fi QR codes or auto-discover the camera on the local network.

## Downloads

Pre-built APKs are published automatically to [GitHub Releases](../../releases) on every commit to `main` using `MAJOR.MINOR.<commit-count>` versioning.

Requires **Android 10 (API 29)** or newer.

## Camera Setup Notes (α6700)

1. **Bluetooth / GPS**: Enable Bluetooth on the camera under *Network → Bluetooth → Bluetooth Function* and pair from the **Camera** tab (*Network → Bluetooth → Pairing*).
2. **Wi-Fi Transfer**: Enable *PC Remote Function* on the camera, or use **Wake & Join Wi-Fi** once bonded over BLE. Keep **Access Authen. = On** under *Network → Network Options → Access Authen. Settings* and enter the username/password in transfer settings (especially on shared Wi-Fi networks, since raw PTP/IP is unauthenticated when Access Authen. is off).
3. **USB OTG**: Set the camera's *USB Connection Mode* to **PC Remote** or **MTP** and connect via USB-C.

## Building from Source

- **JDK**: Java 21
- **Android SDK**: `compileSdk = 36`, `minSdk = 29`

```bash
./gradlew :app:assembleDebug
```

The APK is output to `app/build/outputs/apk/debug/app-debug.apk`. See [`AGENTS.md`](AGENTS.md) for module layout and development conventions.

## Forking & License

This project is licensed under the [Apache License 2.0](LICENSE). You are free to clone, modify, and maintain personal forks for your own camera workflow.

*Note: AI coding assistants were used to help write and iterate on this codebase.*
