# Security Policy

## Supported Versions

Security fixes are applied to the latest published release on `main`:

| Version | Supported |
| :--- | :---: |
| Latest release on `main` | Yes |
| Older releases | No |

---

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security vulnerabilities.

Instead, report vulnerabilities privately using GitHub Private Vulnerability Reporting:

- https://github.com/Zephyr73/SonyCompanion/security/advisories/new

Include as much detail as possible (affected version, reproduction steps, impact, and any suggested remediation). You can expect an acknowledgment once reviewed and coordination on a fix before public disclosure.

---

## Security Architecture Overview

**SonyCompanion** is designed to be local-first and zero-cloud:

- **No accounts, cloud backend, or telemetry:** All camera communication happens directly between the Android device and the camera over BLE, local Wi-Fi, or USB-C OTG.
- **Credential storage at rest:** Sensitive Wi-Fi and SSH Access Authentication credentials are encrypted using `AndroidKeyStore` (`AES/GCM/NoPadding`) via `SecretPrefsCipher`.
- **Android backups disabled:** `android:allowBackup="false"` prevents credentials and local keys from being uploaded to cloud backups.
- **SSH Access Authentication (port `22`):** Uses TOFU (Trust-On-First-Use) host-key pinning stored in app-private `filesDir/ssh_known_hosts`, with one-tap key clearing in *Settings → Advanced Diagnostics*.
- **In-app updates:** Restricted to HTTPS `github.com` and `*.githubusercontent.com` hosts across redirects, verified with `.apk.sha256` checksums (when published) and Android signing-certificate compatibility checks before installation via `PackageInstaller`.
- **Redacted diagnostics:** Diagnostic exports mask MAC addresses, GPS coordinates, Direct SSIDs, and LAN host IPs by default.
