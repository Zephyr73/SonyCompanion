Follow the project guidelines in [AGENTS.md](../AGENTS.md) and the deep references in [docs/](../docs/):

- `docs/ARCHITECTURE.md` — module layout, `MediaSessionActor`, Room DB v5, and security/FOSS design.
- `docs/PROTOCOLS_AND_HARDWARE.md` — BLE, Wi-Fi/SSH, `RemoteTransfer` (`0x923B`–`0x923E`), Live View (`0xFFFFC002`), Creative Look/WB, and Picture Profile (`0xD23F`, `0xD0E0`–`0xD0F8`, `PPLUT1–4`) protocol details.
- `docs/BUILD_RELEASE_AND_UPDATES.md` — release keystore signing, CI FOSS/quality gates, and `AppUpdater`.
- `docs/UI_AND_CONVENTIONS.md` — Sony Alpha OLED UI conventions and testing checklist.
- `docs/TESTING_AND_DEBUGGING.md` — JVM/Robolectric/Compose UI tests, Detekt, Lint, and Advanced Diagnostics.

Key invariants:
- Pure-FOSS build: never add `com.google.android.gms`, `com.google.firebase`, or `com.android.billingclient` dependencies.
- Keep `StarterPresets.defaults()` returning `emptyList()` in git and public/CI/release builds.
- Every GitHub release must include clear, human-readable release notes describing what was added, changed, or fixed (matching `CHANGELOG.md`—never leave a release with empty notes or an unexplained version bump).
