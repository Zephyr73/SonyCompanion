# Build, Release Signing & In-App Software Updates

---

## 1. Toolchain & Versioning

- **JDK**: **Java 21** (Gradle 8.11.1 & AGP 8.10.1 are incompatible with Java 25+).
- **Build System**: `build-logic/` composite build (`sonycompanion.android.application`, `sonycompanion.android.library`, `sonycompanion.android.compose`, `sonycompanion.jvm.library`, `sonycompanion.android.room`) with Gradle configuration cache (`org.gradle.configuration-cache=true`), R8 shrinking/optimization (`isMinifyEnabled = true`, `isShrinkResources = true` in `release`), and `app/src/main/baseline-prof.txt` (`androidx.profileinstaller`).
- **Android SDK**: `minSdk = 29` (Android 10), `compileSdk = 36`, `targetSdk = 36`.
- **Versioning (`gradle.properties` + `app/build.gradle.kts`)**:
  - `VERSION_MAJOR` and `VERSION_MINOR` live in `gradle.properties`.
  - `VERSION_PATCH` defaults to `git rev-list --count HEAD` (or `-PVERSION_PATCH=<n>` if explicitly > 0).
  - `versionName = "$major.$minor.$patch"`
  - `versionCode = major * 1_000_000 + minor * 10_000 + patch`
- **Debug vs Release Side-by-Side Installs**:
  - Debug builds set `applicationIdSuffix = ".debug"` and `versionNameSuffix = "-debug"` (`com.sonycompanion.app.debug`), allowing side-by-side testing next to production release installs (`com.sonycompanion.app`).
- **Fork-friendly GitHub Repo Binding**:
  - `BuildConfig.GITHUB_OWNER_REPO` defaults to `"Zephyr73/SonyCompanion"` and can be overridden via `-PGITHUB_REPO=owner/repo`.
  - `.github/workflows/android-apk.yml` passes `-PGITHUB_REPO=${{ github.repository }}` automatically, so forks get in-app updates from their own GitHub Releases without editing Kotlin source.

### CI Quality & FOSS Compliance Gates (`.github/workflows/android-apk.yml`)
Every push to `main` and pull request runs:
1. **Unit & Compose UI Tests**: `:core:model:test testDebugUnitTest --no-daemon`
2. **Type-Resolved Detekt + Android Lint**: `:core:model:detektMain :core:ble:detektDebug :core:ptp:detektDebug :core:database:detektDebug :app:detektDebug` and `:app:lintDebug :core:ble:lintDebug :core:ptp:lintDebug :core:database:lintDebug`
3. **FOSS & Empty-Presets Check**: Fails if `releaseRuntimeClasspath` contains `com.google.android.gms`, `com.google.firebase`, or `com.android.billingclient`, verifies `includeInApk = false`, and verifies `StarterPresets.defaults()` returns `emptyList()`.
4. **Checksummed Artifacts**: Publishes `.apk.sha256` alongside every release APK (and debug fallback APK).

---

## 2. Why In-App APK Updates Previously Failed ("App not installed")

Android refuses to update an installed package (`com.sonycompanion.app`) in-place if the new APK's **signing certificate** differs from the currently installed APK (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), which Android's legacy `ACTION_VIEW` installer UI reports only as a generic *"App not installed"* message. Uninstalling first clears the stored signature, which is why uninstall + install succeeded.

Previously, `.github/workflows/android-apk.yml` built `:app:assembleDebug` on ephemeral `ubuntu-latest` VMs without any persisted keystore—meaning every CI run generated a brand-new random debug certificate, and local builds used the developer's local `~/.android/debug.keystore`.

### How It Is Solved Now
1. **Persistent Release Signing (`app/build.gradle.kts` + CI)**:
   - `signingConfigs.release` reads credentials either from a local gitignored `keystore.properties` file or CI environment variables (`SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`).
   - `.github/workflows/android-apk.yml` builds `:app:assembleRelease` when signing secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) are set on the repository, and gracefully falls back to `:app:assembleDebug` (with a clear CI warning) on forks that haven't added secrets yet.
2. **Pre-Flight Verification & `PackageInstaller` (`AppUpdater.kt` + `UpdateInstallReceiver.kt`)**:
   - Validates HTTPS GitHub asset URLs (`github.com` / `*.githubusercontent.com`) across redirect hops using `URI.resolve` for relative redirects.
   - Discovers matching `.apk.sha256` release assets and performs streaming SHA-256 checksum verification when present.
   - Downloads to `.apk.part`, verifies non-empty byte count against GitHub asset `size`, and verifies ZIP archive magic (`PK\x03\x04`).
   - Uses `PackageManager.getPackageArchiveInfo(..., GET_SIGNING_CERTIFICATES)` **before** launching the installer to detect `SignatureMismatch`, `VersionDowngrade`, or `InvalidPackage`.
   - If `SignatureMismatch` occurs (e.g., upgrading once from an old ephemeral debug APK to the new signed release APK), the UI clearly explains why and provides **Save APK to Downloads** + **Uninstall Current** actions.
   - Checks `canRequestPackageInstalls()` (auto-resuming installation on `ON_RESUME` after the user toggles *"Allow from this source"*).
   - Installs via Android's `PackageInstaller.Session` with an explicit non-exported `UpdateInstallReceiver` (`PendingIntent.FLAG_MUTABLE`), reporting exact system install outcomes.

---

## 3. Setting Up Persistent Release Signing (One-Time Setup)

### Step A: Generate a Release Keystore Locally (Windows PowerShell or macOS/Linux)
*(Keep `keystore.jks` and `keystore.properties` strictly out of git—both are already in `.gitignore`.)*

```powershell
keytool -genkeypair -v `
  -keystore release.keystore.jks `
  -alias sonycompanion `
  -keyalg RSA -keysize 2048 -validity 10000
```

Create `keystore.properties` in the repo root (optional, for local `./gradlew :app:assembleRelease` builds):
```properties
storeFile=release.keystore.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=sonycompanion
keyPassword=YOUR_KEY_PASSWORD
```

### Step B: Encode & Add GitHub Repository Secrets
Base64-encode the keystore:
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.keystore.jks")) | Set-Clipboard
```
*(macOS/Linux: `base64 -w0 release.keystore.jks` or `base64 -i release.keystore.jks | pbcopy`)*

In GitHub → **Settings → Secrets and variables → Actions**, add:
- `ANDROID_KEYSTORE_BASE64`: the base64 string
- `ANDROID_KEYSTORE_PASSWORD`: your keystore password
- `ANDROID_KEY_ALIAS`: e.g. `sonycompanion`
- `ANDROID_KEY_PASSWORD`: your key password

Once configured, every release built on `main` uses the exact same certificate and updates in-place automatically. *(Note: any device still running an older ephemeral-signed `app-debug.apk` needs one clean uninstall before switching onto the persistent release certificate.)*

---

## 4. Forker Quick-Start

1. **Fork** the repository on GitHub (CI automatically binds `BuildConfig.GITHUB_OWNER_REPO` to `${{ github.repository }}`).
2. **Optional — persistent signing for in-place updates**: Add the 4 `ANDROID_KEYSTORE_*` secrets above to your fork's *Settings → Secrets and variables → Actions* (without them, CI gracefully falls back to a debug APK with a warning).
3. **Build locally**:
   ```bash
   ./gradlew :app:assembleDebug -PGITHUB_REPO=<your-user>/SonyCompanion
   ```
4. **Add personal Creative Look recipes without committing them**: Keep recipes in a gitignored `local-creative-looks.md` (see `AGENTS.md` invariant #8) or import them via **Settings → Import JSON**.
