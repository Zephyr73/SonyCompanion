# Third-Party Open Source Notices

**SonyCompanion** is licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
It incorporates the following open-source libraries, all free of proprietary Play Services or telemetry SDKs:

## Runtime Libraries
- **Kotlin Standard Library, Kotlinx Coroutines, Kotlinx Serialization, Kotlinx Collections Immutable** — Apache License 2.0 (JetBrains / Kotlin contributors)
- **AndroidX (`core-ktx`, `activity-compose`, `lifecycle-*`, `compose-bom` / UI / Material 3 / Material Icons, `room-*`, `camera-camera2`, `camera-lifecycle`, `camera-view`, `exifinterface`, `profileinstaller`)** — Apache License 2.0 (Google LLC / The Android Open Source Project)
- **ZXing Core (`com.google.zxing:core`)** — Apache License 2.0 (ZXing authors)
- **JSch (`com.github.mwiede:jsch`)** — BSD-style / Revised BSD License (mwiede / JCraft)
- **libde265 (`v1.1.3`)** — GNU Lesser General Public License v3.0 or later (`LGPL-3.0-or-later`, Struktur AG; compatible with GPL-3.0). Built from pinned source tarball as a decoder-only static library linked into `libheif_de265.so` (`arm64-v8a` only) strictly for embedded `1616×1080` HEIF/HIF viewer preview decoding. Source: https://github.com/strukturag/libde265/releases/tag/v1.1.3 (SHA-256: `189baa08fd6d2dd34db099de411bd6b2e6bd5eb88e81236a3d0fa3826b9715c4`).

## Development, Quality & Test Tooling
- **Detekt** & **nlopez Compose Rules for Detekt** — Apache License 2.0 / MIT
- **JUnit 4** — Eclipse Public License 1.0
- **Turbine** — Apache License 2.0 (Cash App)
- **Robolectric** — MIT License (Robolectric contributors)
- **AndroidX Test (`test:core-ktx`), Room Testing (`room-testing`), Compose UI Test (`ui-test-junit4`, `ui-test-manifest`)** — Apache License 2.0 (Google LLC / AOSP)
- **LeakCanary** (debug builds only) — Apache License 2.0 (Square, Inc.)

## Bundled Fonts
- **Inter** — SIL Open Font License 1.1 (Rasmus Andersson)
- **JetBrains Mono** — SIL Open Font License 1.1 (JetBrains s.r.o.)
