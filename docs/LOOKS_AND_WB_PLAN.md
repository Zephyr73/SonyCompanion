# Creative Looks & White Balance Plan

> **Status: Implemented** (preserved as historical design notes; see [`docs/PROTOCOLS_AND_HARDWARE.md`](PROTOCOLS_AND_HARDWARE.md) for the authoritative current specification).
> **Scope:** [LooksScreen.kt](file:///d:/Programming/Kotlin/SonyCompanion/app/src/main/kotlin/com/sonycompanion/app/LooksScreen.kt), [CreativeLookPreset.kt](file:///d:/Programming/Kotlin/SonyCompanion/core/model/src/main/kotlin/com/sonycompanion/core/model/CreativeLookPreset.kt), [SonyCreativeLookApplier.kt](file:///d:/Programming/Kotlin/SonyCompanion/core/ptp/src/main/kotlin/com/sonycompanion/core/ptp/SonyCreativeLookApplier.kt), and `:core:database` (`Entities.kt`, `SonyCompanionDatabase.kt`).

---

## 1. Root Causes Identified

1. **No Delete Confirmation (`LooksScreen.kt`)**:
   - `LookPresetRow` passes `onDelete = { onDelete(preset) }` directly, deleting presets immediately on tap with no confirmation modal.
2. **White Balance Not Applied / Not Resetting to AWB (`SonyCreativeLookApplier.kt`)**:
   - **Reset skips WB:** `resetActiveLookToDefaults()` creates a neutral `CreativeLookPreset` with `includeWhiteBalance = false`, so Reset never sets WB back to `AWB` or clears A-B/G-M WB shift.
   - **Stale/hardcoded WB mode & timing:** `applyPreset()` checks hardcoded `0x8012L || 0x8007L` for `0x5005` (`DPC_WHITE_BALANCE`), writes `ColorTemp` (`0xD20F`) and `AB/GM` (`0xD21C`, `0xD210`) without re-fetching `0x9209` after switching WB mode (when `0xD20F` may still be disabled/`isEnabled=0` right after switching out of AWB), and assumes `-7..+7` raw values without checking the camera's actual `minValue..maxValue` / `dataType` / offset encoding on `0xD21C` and `0xD210`.
   - **Limited WB model & incomplete starter WB:** Presets only have `includeWhiteBalance: Boolean` (Kelvin-only; no explicit `AWB` / `Daylight` / `Shade` / `Cloudy` / `Incandescent` modes), and 4 of 6 starter presets (`Classic Neg`, `Velvia`, `Acros`, `Eterna`) have `includeWhiteBalance = false` so applying them inherits whatever WB was left on the camera.

---

## 2. Planned Changes

### A. Delete Confirmation Warning (`LooksScreen.kt`)
- Add `pendingDeletePreset: CreativeLookPreset?` state in `CreativeLooksScreen`.
- Tapping **Delete** on any preset row opens an `AlphaModal` confirmation dialog (`"Delete Preset?"`) showing the preset name and base look, with **Cancel** and destructive **Delete** buttons.

### B. Verify Live A6700 White Balance Properties (`0x9209`)
- Extend `SonyCreativeLookApplier.probe()` to print full details (`dataType`, `isEnabled`, `getSet`, `currentValue`, `minValue..maxValue`, `enumValues`) for:
  - `0x5005` (`DPC_WHITE_BALANCE`)
  - `0xD20F` (`DPC_SONY_COLOR_TEMP`)
  - `0xD21C` (`DPC_SONY_WB_AB`)
  - `0xD210` (`DPC_SONY_WB_GM`)
- Cross-check against `CrSDK_v2.02.00_20260610a_Win64/RemoteCli.zip` (`CrDeviceProperty.h` → `CrWhiteBalanceSetting`, `CrWhiteBalance` filter encoding) and run **Probe Wi-Fi 0x9209** on the A6700 so every enum code, step scale, and neutral offset is 100% verified.

### C. Complete White Balance Model & Accurate Preset Defaults (`:core:model` + `:core:database`)
- Add `WhiteBalanceMode` enum to `CreativeLookPreset`:
  - `KEEP_CAMERA` (leave camera WB untouched)
  - `AWB` (`0x0002` / Auto White Balance)
  - `DAYLIGHT`, `SHADE`, `CLOUDY`, `INCANDESCENT`, `FLUORESCENT`
  - `KELVIN` (Color Temp `2500K–9900K`)
  *(Retain `includeWhiteBalance` compatibility for existing JSON backups via Room DB migration v1 → v2 and `PresetBackupCodec`.)*
- Update **all** starter presets in `StarterPresets.defaults()` with accurate WB mode/Kelvin + A-B / G-M shifts (e.g. `Fuji Classic Chrome`, `Fuji Classic Neg`, `Fuji Velvia`, `Fuji Eterna`, `Kodak Portra 400`, and `AWB 0/0` for `Fuji Acros`).

### D. Reliable WB Read, Write & Reset-to-AWB (`SonyCreativeLookApplier.kt`)
- **Write sequence in `applyPreset()`**:
  1. Write `0x5005` (`WhiteBalance`) first using the verified enum code for `preset.wbMode`.
  2. Wait (~80 ms) and **re-fetch `0x9209`** (`fetchAllExtProps()`) so `0xD20F` (Color Temp) and `0xD21C`/`0xD210` (A-B / G-M shifts) update their `isEnabled` state and current values.
  3. If `wbMode == KELVIN`, write `0xD20F` (`ColorTemp`).
  4. Write `0xD21C` (`WB A-B`) and `0xD210` (`WB G-M`) using the verified camera encoding (`min..max` / sign / step mapping) whenever `wbMode != KEEP_CAMERA` (including AWB shifts if supported, or `0,0`).
  5. Report any rejected (`!= 0x2001`) WB property clearly in `ApplyPresetResult.failedDetails`.
- **Reset (`resetActiveLookToDefaults()`)**:
  - Resets Creative Look to `ST` (`Sharpness=3`, `SharpnessRange=3`, all others `0`), **sets `0x5005` to `AWB`**, and **resets A-B (`0xD21C`) and G-M (`0xD210`) to `0` (neutral)**.
- **Import from Camera (`readCurrentLook()`)**:
  - Reads and maps the camera's active `0x5005` mode (`AWB`, `DAYLIGHT`, `KELVIN`, etc.), Kelvin temperature, and A-B / G-M shifts into the imported preset.

### E. Looks Editor UI (`LooksScreen.kt` + `SonyLookColorPreview.kt`)
- Replace the Kelvin-only toggle in `CreativeLookEditorDialog` with a **White Balance Mode** selector (`Keep`, `AWB`, `Daylight`, `Shade`, `Cloudy`, `Kelvin`, etc.) + Kelvin slider when `KELVIN` is selected + A-B & G-M shift sliders whenever `wbMode != KEEP_CAMERA`.
- Keep the live dual-row palette preview updated with WB warmth/tint.

---

## 3. Verification Checklist
1. Tap **Delete** on a preset → confirmation modal appears; Cancel preserves it, Delete removes it.
2. Probe `0x9209` on A6700 → verify `0x5005`, `0xD20F`, `0xD21C`, `0xD210` enums/ranges.
3. Apply a preset with Kelvin + A-B/G-M shift → verify A6700 camera display shows exact WB mode, Kelvin, and A-B/G-M values.
4. Tap **Reset** → verify A6700 returns to `ST (0)` **and** `AWB` with `A-B = 0`, `G-M = 0`.
5. Tap **Import from Camera** → verify imported preset captures the camera's live WB mode, Kelvin, and shifts accurately.
