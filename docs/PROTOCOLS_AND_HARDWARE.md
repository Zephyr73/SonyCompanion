# Sony Protocols & Hardware Playbook

This document captures **everything learned from live hardware testing (Sony ILCE-6700 / α6700) and Sony CrSDK v2.02.00 reference study**—specifically **what we tried, what failed, and what works** across BLE, Wi-Fi/SSH, PTP/IP, USB OTG, Media Transfer, and Creative Looks.

---

## 1. Bluetooth LE (`:core:ble`, `LocationSyncService`)

### Advertising Discovery (`SonyBleScanner`)
- Filters BLE scans by Sony Bluetooth SIG Company ID **`0x012D`** (`SONY_COMPANY_ID`).
- After the 6-byte Sony manufacturer header (`03 00 <proto> 00 <model2bytes>`), Sony cameras broadcast TLV tags in **two observed formats**:
  - `[tag, 0x00, value]` (3-byte fixed zero-marker form)
  - `[tag, len, bytes...]` (standard length-prefixed form)
- Key tags parsed by `parseSonyManufacturerData`:
  - **`0x21` (Power / Wi-Fi)**: bit `0x40` = camera on, bit `0x20` = Wi-Fi handover supported, bit `0x10` = Wi-Fi active.
  - **`0x22` (Pairing / Features)**: bit `0x40` = camera is actively on the *Menu → Network → Bluetooth → Pairing* screen.
- Bonded device matching in `CameraConnectionController.resolveSavedOrBondedCamera()` is camera-agnostic (`ILCE-`, `ILME-`, `ZV-`, `DSC-`, `NEX-`, `SLT-`, `SONY`).

### What We Tried & Fixed in BLE Lifecycle
1. **Post-pairing stall (fixed in `5a5c4cc`)**:
   - *Symptom:* Bonding succeeded on the phone/camera, yet `onServicesDiscovered` ran before bonding settled or `ACTION_BOND_STATE_CHANGED` didn't re-trigger GATT discovery, stalling location init.
   - *Fix:* Dual bond detection (`bondReceiver` listening for `ACTION_BOND_STATE_CHANGED` with `RECEIVER_EXPORTED` on API 33+, plus polling `startBondWatch` verifying `device.bondState` directly) calling `@Synchronized onBondConfirmed()` which kicks `gatt.discoverServices()` once bonded. Also added a `1,500 ms` fallback if `requestMtu(185)` callback doesn't fire on some phones.
2. **Endless hunting when camera is off (fixed in `7d0a88c`)**:
   - *Symptom:* Android's `connectGatt(..., autoConnect = true)` or unbounded retries kept hunting indefinitely in the background and kept `LocationSyncService` notification stuck on *"Connecting…"*.
   - *Fix:* `startBoundedReconnect(maxAttempts = 3, attemptTimeoutMs = 5_000L)` with `autoConnect = false`. If all 3 attempts time out, state resets to `"Camera offline"` (`connectedAddress = null`), which triggers `LocationSyncService` to stop itself cleanly. On `STATE_DISCONNECTED`, we also immediately call `gatt.close()` to avoid Android's 32-slot GATT client exhaustion (`status=133`).
3. **Android 14+ Foreground Service SecurityException (`targetSdk = 36`)**:
   - *Rule:* `LocationSyncService` declares `foregroundServiceType="connectedDevice|location"`. Calling `startForeground()` on auto-connect when location permission isn't granted crashes on API 34+ unless `ServiceCompat.startForeground` passes ONLY `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` when location permission isn't granted.
4. **GPS write backlog**:
   - Multiple location providers (`FUSED`, `GPS`, `NETWORK`) plus the 5-second periodic timer can fire concurrently. `SonyBleConnector.sendLocationUpdate` guards writes with `isGpsWriteInFlight` (`AtomicBoolean`) so slow BLE links never queue stale GPS packets.

### GATT Services & Characteristics (`SonyBleConstants`)

#### Service `8000DD00-DD00-FFFF-FFFF-FFFFFFFFFFFF` (GPS Location Linkage)
- `0xDD21` (`LOCATION_CONFIG`): read 5+ bytes; `(bytes[4] & 0x02) != 0` sets `requireTimezoneAndDst` (`95`-byte vs `89`-byte payload).
- `0xDD30` (`LOCATION_LOCK`): write `0x01`.
- `0xDD31` (`LOCATION_ENABLE`): write `0x01` -> marks `isLocationReady = true`.
- `0xDD11` (`LOCATION_WRITE`): big-endian payload built by `SonyGpsPayloadEncoder`:
  - `[0..1]`: length excluding these 2 bytes (`93` with TZ/DST, `87` without)
  - `[2..4]`: fixed header `08 02 FC`
  - `[5]`: TZ/DST flag (`0x03` or `0x00`)
  - `[6..10]`: fixed `00 00 10 10 10`
  - `[11..14]`: `round(lat * 1e7)` (int32 BE)
  - `[15..18]`: `round(lon * 1e7)` (int32 BE)
  - `[19..25]`: UTC year (int16), month, day, hour, minute, second
  - `[26..90]`: 65 zero bytes
  - `[91..94]` (if TZ/DST): `rawOffsetMinutes` (int16), `dstMinutes` (int16)
  - *Note:* Always pass wall-clock UTC (`System.currentTimeMillis()`) so the camera receives current sync timestamps.

#### Service `8000CC00-CC00-FFFF-FFFF-FFFFFFFFFFFF` (Wi-Fi Handover & Camera Info)
- `0xCC03` (`CAMERA_CONTROL_PUSH_NOTIFY`) & `0xCC09` (`CAMERA_STATUS`): enable CCCD notifications (`0x2902`).
- `0xCC0A` (`FIRMWARE_VERSION`) & `0xCC0B` (`MODEL_NAME`) & `0xCC06` (`WIFI_SSID`) & `0xCC07` (`WIFI_PASSWORD`):
  - **Quirk:** Sony returns a 3-byte binary prefix `[01, 00, len, ...]` or `[len, 00, 00, ...]` before UTF-8 ASCII + null padding. `parseSonyCredentialString` strips the 3-byte prefix whenever `bytes[0] < 0x20 || bytes[1] < 0x20`.
- `0xCC08` (`WIFI_ON`): write `[0x01]` to wake camera Wi-Fi AP; write `[0x00]` to turn camera Wi-Fi off.
  - **ATT `0x9D` quirk:** If the camera body has never had Smartphone/PC Remote connection pre-approved on-camera once, writing `0xCC08` or reading `0xCC06`/`0xCC07` returns `ATT 0x9D`. Surface a clear prompt telling the user to open *Cnct./PC Remote* once on the camera.
- `0xCC09` (`CAMERA_STATUS`): TLV tuples (optionally preceded by a 1-byte length header). Tag **`0x0001`** = Wi-Fi module state: `0` = Terminated, `1` = Launching, `2` = Launched, `3` = Terminating.
- `0xCC0C` (`WIFI_BSSID`): 6-byte raw MAC or ASCII MAC string.

---

## 2. Wi-Fi, QR Parsing & SSH Access Authentication (`PtpIpSession`)

### Three Wi-Fi Connection Modes
1. **Wake via Bluetooth (`wakeAndJoinWifiViaBluetooth`)**:
   - Wakes camera AP (`0xCC08 -> [01]`), reads `CC06`/`CC07`, binds Android to that non-internet AP via `WifiNetworkSpecifier` (with `NET_CAPABILITY_INTERNET` removed), and stores `Network.socketFactory`.
   - **Critical Android networking note:** If you don't pass `network.socketFactory` to `Socket` and `JSch.setSocketFactory`, Android routes `192.168.122.1` over cellular mobile data instead of the camera's no-internet Wi-Fi!
2. **QR Code (`SonyQrParser`)**:
   - Parses Sony's custom `W01:S:<id>;P:<pw>;C:<model>;M:<mac>;` (prepending `DIRECT-` and `:<model>` when missing) AND standard `WIFI:S:<ssid>;T:WPA;P:<pw>;;` (respecting `\;` / `\:` backslash escapes).
3. **Shared Wi-Fi / Phone Hotspot (`"auto"` host IP)**:
   - Camera connects to phone hotspot or home router. `discoverCameraHost` probes:
     1. Direct AP `192.168.122.1` (ports `15740`, `22`)
     2. SSDP M-SEARCH (`urn:schemas-sony-com:service:ScalarWebAPI:1`, `upnp:rootdevice`)
     3. Parallel `/24` sweep of active local IPv4 subnets (skipping VPN/cellular interfaces `tun*`, `tap*`, `wg*`, `tailscale*`, `rmnet*`, `ccmni*`; verifying port `15740`, `64321`, or non-OpenSSH/dropbear SSH banner on port `22`).
   - **Important invariant:** Passive BLE `CC06`/`CC07` emissions must NEVER overwrite `wifiHostIp = "auto"` when the user chose Shared Wi-Fi!

### Access Authentication (SSH Port `22`)
- Modern Sony bodies enable **Access Authen. = On** by default, closing direct port `15740` and requiring an SSH tunnel on port **`22`**.
- `PtpIpSession.openPtpIp` connects via JSch using TOFU host-key pinning (`filesDir/ssh_known_hosts`) and opens local port forwarding `session.setPortForwardingL(0, "127.0.0.1", 15740)`, then sends PTP/IP `InitCommand` + `InitEvent` over that forwarded localhost port.
- **Disconnecting (`disconnectWifiDirect`)**: sends `SDIO_ControlDeviceB` (`0x9207`) with `0xD308` (`CTRL_SONY_WIFI_DIRECT_MODE_OFF`) and `0xD2E8` (`CTRL_SONY_WIFI_POWER_OFF`) + payload `[0x01, 0x00]`, plus BLE `CC08=[00]`, then releases the `NetworkCallback`.

---

## 3. Media Transfer Engine (`:core:ptp`)

### What Failed (Historical Lessons)
1. **`0x9212` (`SDIO_SetContentsTransferMode`) locks the camera:** Sending `0x9212` switches the camera into legacy *ContentsTransferMode* (*"Importing in camera images from devices connected remotely"* on the LCD), blocking shutter release and causing `0x100A` thumbnail failures or blocking single-socket stalls.
2. **Upfront full-card thumbnail pass + per-action sockets:** Opening `open -> command -> close` per viewer tap collided with background thumbnail loops on the camera's 1-session PTP/IP limit, causing `PKT_INIT_COMMAND failed (type=5)`.
3. **`android.mtp.MtpDevice` (`UsbMtpClient`):** Failed completely when USB Mode was `PC Remote` and required writing full files into `cacheDir` temp files before `MediaStore`. (Removed in favor of `UsbPtpSession`.)

### What Works (`MediaSessionActor` + `RemoteTransfer` + USB Bulk)
- **`openMediaEndpoint`** inspects `GetDeviceInfo` (`0x1001`) via `PtpDeviceInfo.supportsRemoteTransfer`:
  - **RemoteTransfer Path (`0x923B`–`0x923E` — preferred on α6700 in both Wi-Fi and USB `PC Remote` modes):**
    1. Performs `SDIO_Connect(1)`, `SDIO_Connect(2)`, `SDIO_GetExtDeviceInfo(0x012C)`, `SDIO_Connect(3)` **without** sending `0x9212`. Camera stays 100% ready to shoot!
    2. `0x923B` (`OP_SONY_GET_CAPTURED_DATE_LIST`, param `slot=1`): returns int32 count + int64 UTC ms timestamps.
    3. `MediaSessionActor` groups dates into **newest-first 8-date windows** so today's photos load first!
    4. `0x923C` (`OP_SONY_GET_CONTENTS_INFO_LIST`, params `[afterLo, afterHi, 100, slot, 0]`): parsed by `SonyRemoteTransferParser` (`0x90`-byte header, per-content metadata, `shotMarkCount`, per-file path, format, `sizeBytes`, 32-byte UMID, optional image/video/audio structs; skips `0xBA82` XML sidecars).
    5. `0x923E` (`OP_SONY_GET_CONTENTS_COMPRESSED_DATA`, params `[contentId, (slot shl 24) or fileId, type]`): `type=1` for grid thumbnail, `type=2` for `1616×1080` instant viewer screennail.
    6. `0x923D` (`OP_SONY_GET_CONTENTS_DATA`, params `[contentId, fileParam, offLo, offHi, sizeOrEndBit]`): streams in **4 MB chunks** (`REMOTE_CHUNK_BYTES`), setting `sizeParam = want or (1 shl 31)` on the final chunk! Used for full-res JPEG viewer upgrades, 512 KB RAW header EXIF slices, and full file imports straight into `MediaStore`.
  - **Legacy PTP/MTP Path (USB `Image Transfer (MTP)` or older bodies):**
    1. `0x1004` (`GetStorageIDs`) -> `0x1007` (`GetObjectHandles` flat `0x00000000` with `0xFFFFFFFF` recursive folder fallback).
    2. `0x1008` (`GetObjectInfo`), `0x100A` (`GetThumb`), `0x101B` (`GetPartialObject` 512 KB header for EXIF), `0x1009` (`GetObject` streaming directly to `MediaStore`).
    3. **USB ZLP quirk (`UsbPtpSession.streamCommandData`):** If a PTP data container ends on an exact multiple of USB bulk packet size (`512`/`1024` bytes), a 0-byte ZLP may arrive before the trailing Response container; we retry `bulkTransfer` once if `respLen == 0`.
- **EXIF Extraction (`MediaMetadataExtractor`)**:
  - Uses `ExifInterface` first, then falls back to custom TIFF/IFD0/ExifIFD parser (`extractTiffFallback`) when truncated 512 KB ARW headers contain `StripOffsets` pointing past 512 KB (which causes `ExifInterface` to abort).
- **Zero-Temp MediaStore Streaming (`MediaStoreSaver`)**:
  - Saves photos (`JPEG`, `HEIF`, `ARW`) to `Pictures/Imports` (with `Files` and `Downloads/Imports` fallbacks for `ARW` if an OEM restricts `Images`) and videos (`MP4`/`MOV`) to `Movies/Imports` using `IS_PENDING = 1` -> stream -> `IS_PENDING = 0`.

---

## 4. Creative Looks & White Balance (`SonyCreativeLookApplier`, `SonyExtPropParser`)

### Extended Property Stream (`0x9209` / `SonyExtPropParser`)
- `SDIO_GetAllExtDevicePropInfo` (`0x9209`) returns an 8-byte header followed by packed variable-length property descriptors.
- **Sony Mode 3 Secondary Enum List Quirk:** For `formFlag == 2` (enum), newer Sony cameras (like the α6700) append a *second* enum list containing currently enabled options right after the primary list. `SonyExtPropParser` peeks the next `uint16`: if `< 0x0200` (since valid property codes are `0x5xxx` or `0xDxxx`), it reads the secondary list and prefers it!
- `SonyCreativeLookApplier.resolveMap()` resolves known Sony codes (`0xD0FA`..`0xD102`, `0x5005`, `0xD20F`, `0xD21C`, `0xD210`) with a structural fallback (`findSliderBlock`) matching the contiguous 8-property Creative Look slider signature (`-9..9`, `-9..9`, `-9..9`, `0..9`, `-9..9`, `0..9`, `1..5`, `0..9`).

### Property Write Sequence (`applyPreset`)
1. Snapshot current camera properties (`captureSnapshot`) so **Undo** can restore them.
2. Write Creative Look (`0xD0FA` = `baseLook.sdkCode` or `0x0101..0x0106` for Custom 1–6) -> sleep `80 ms`.
3. If targeting a Custom slot (`Custom 1..6`), write Custom base look -> sleep `60 ms`.
4. Re-fetch `0x9209`, then write all 8 sliders (`Contrast`, `Highlights`, `Shadows`, `Fade`, `Saturation`, `Sharpness`, `SharpnessRange`, `Clarity`) when `currentValue != target` (`25 ms` pacing).
5. **White Balance (if `wbMode != KEEP_CAMERA`)**:
   - Write `0x5005` (`WhiteBalance`) first (`AWB=0x0002`, `DAYLIGHT=0x0004`, `SHADE=0x8010`, `CLOUDY=0x8011`, `INCANDESCENT=0x0006`, `FLUORESCENT=0x8001/0x0005/...`, `KELVIN=0x8012/0x8007` matched against `enumValues`).
   - Sleep **`80 ms`** and **re-fetch `0x9209`** so `0xD20F` (`ColorTemp`) becomes `isEnabled = 1`.
   - If `KELVIN`, write `0xD20F` aligned to `min..max/step`.
   - Write `0xD21C` (`WB A-B`) and `0xD210` (`WB G-M`) normalized for both signed (`-7..+7`) and unsigned offset (`0..14`) camera ranges via `encodeFilterShift` / `decodeFilterShift`.
6. **Reset (`resetActiveLookToDefaults`)**: Sets `ST`, `Contrast..Fade..Saturation=0`, `Sharpness=3`, `SharpnessRange=3`, `Clarity=0`, `WB=AWB`, `A-B=0`, `G-M=0`.

---

## 5. Picture Profiles (`SonyPictureProfileApplier`, `0xD23F`)

### Confirmed vs. Unverified Protocol Surface
- **Confirmed selector property:** `0xD23F` (`DPC_SONY_PICTURE_PROFILE`, `DTC_UINT8` / `0x0002` in `libgphoto2` traces), adjacent to `0xD240` (`DPC_SONY_CREATIVE_STYLE`).
  - `0x00` = `Off`, `0x01..0x0B` = `PP1..PP11`.
  - **ILCE-6700 layout:** Default slots are `PP1–PP6` (Movie/Still/ITU709/ITU709 Matrix/Cine1/Cine2), `PP10` (HLG2), `PP11` (S-Cinetone), and `PPLUT1–PPLUT4` (User LUTs). `PP7–PP9` are omitted on α6700 because S-Log3 moved to `Log Shooting Setting`.
- **Unverified wire codes (NOT hardcoded blindly):**
  - `PPLUT1–PPLUT4` wire values (`candidateCodes` are only sent if explicitly advertised in `0xD23F.enumValues`).
  - Sub-parameter recipe properties (`BlackLevel`, `Gamma`, `BlackGammaRange/Level`, `KneeMode/Auto/Manual`, `ColorMode`, `Saturation`, `ColorPhase`, `ColorDepth R/G/B/C/M/Y`, `DetailLevel`, `DetailAdjust*`) and conflict flags (`LogShootingSetting`, `HLGStillImage`, `DRO`, `AutoHDR`, `PictureEffect`). Use **Settings → Advanced Diagnostics → Dump USB/Wi-Fi 0x9209** (`SonyPictureProfileApplier.formatFullPropDump`) to capture full differential dumps on-camera before wiring sub-parameter writes.
- **Shared WB helper:** `SonyWhiteBalanceApplier` enforces the exact `0x5005` → `80 ms` → re-fetch `0x9209` → `0xD20F` → `0xD21C` / `0xD210` sequence for both Creative Looks and Picture Profiles.

### Complete Researched Picture Profile Availability Matrix

| Blocker / Condition | Detection | User-Facing Guidance |
| :--- | :--- | :--- |
| **Movie Recording Active** | `0xD21F != 0` | Stop movie recording before changing Picture Profile. |
| **Auto Modes** (`Auto`, `Auto+`, `Movie Auto`, `S&Q Auto`) | `0xD201` / `0x500E` in `{0x8000, 0x8001, 0x8054, 0x8059}` | Switch dial to `P`, `A`, `S`, `M`, `Movie (P/A/S/M)`, or `S&Q (P/A/S/M)`. |
| **`PPLUT1–4` in Still Mode** | `slot.requiresMovieOrSnq && !isMovieMode(expMode)` | Switch to Movie or S&Q mode and ensure a User LUT is registered. |
| **`0xD23F` Missing** | Absent from `0x9209` | Confirm PC Remote is On, exit Playback/menus, verify body supports remote PP. |
| **`0xD23F` Locked / Read-Only** | `getSet == 0` or `isEnabled in {0, 2}` | Check **Log Shooting Setting = Off** (Flexible ISO / Cine EI / Cine EI Quick), **HLG Still Image = Off** (HEIF HDR), Scene/Panorama/USB Streaming/Playback, or card write flush. |
| **Target Slot Absent** | Missing from `0xD23F.enumValues` | Report active enum list (note `PP7–9` omitted on α6700; `PPLUT1–4` require Movie/S&Q + LUT). |
| **Write Rejected** | `0x9205` returns non-`0x2001` | Maps ISO 15740 response (`0x2019` Device Busy, `0x200F` Access Denied, `0x201C` Invalid Value, `0x201D` Invalid Parameter, `0x200A`/`0x2005` Unsupported). |
| **Silent Ignore** | Post-write `80 ms` re-fetch mismatch | Warns that camera returned `0x2001` but stayed on the previous slot. |

### Non-Blocking Side Effects & Future Sub-Parameter Rules
- When `Picture Profile != Off`: **Creative Look** is fixed to `[-]` and **D-Range Optimizer / Auto HDR** are fixed to `Off`.
- When `PPLUT1–4` is active: HDMI output may cap at `1080p` unless *Rec. Media dur HDMI Output = Off (HDMI Only)*.
- When `Gamma` = `HLG / HLG1 / HLG2 / HLG3`: `Black Gamma` is fixed at `0`, `Color Mode` is restricted to `BT.2020 / 709`, and `Knee Auto` is disabled.
- When `Gamma` ∈ `{Still, Cine1, Cine2, ITU709(800%), S-Log2, S-Log3, HLG*}`: `Knee Mode = Auto` disables Knee (must use `Manual` to adjust Point/Slope). Setting `Knee Slope = +5` disables Knee.
- When `Gamma` = `S-Log2 / S-Log3`: minimum base ISO floor rises (e.g., ISO 800 on many bodies).
