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
- **Live-verified ILCE-6700 behavior (Wi-Fi Direct vs. Shared Wi-Fi):**
  - On BLE-woken **Wi-Fi Direct (`192.168.122.1`)**, the α6700 leaves **direct PTP/IP port `15740` open and port `22` closed** even when *Access Authen.* is enabled on the camera (the AP is isolated behind its own WPA2 passphrase).
  - On **Shared Wi-Fi / LAN / Hotspot PC Remote**, modern Sony bodies enable **Access Authen. = On** by default, closing direct port `15740` and requiring an SSH tunnel on port **`22`**.
- `PtpIpSession.openPtpIp` checks both ports, connects via JSch using TOFU host-key pinning (`filesDir/ssh_known_hosts`) whenever port `22` is open and credentials are configured, opens local port forwarding `session.setPortForwardingL("127.0.0.1", 0, "localhost", 15740)` (matching α6700 `sshd_config`'s literal `PermitOpen localhost:15740 localhost:60152`), and reports the **actual** transport used via `PtpIpSession.lastTransportMode` (`SSH_TUNNEL` vs `DIRECT_PTPIP`).
- **Live-verified ILCE-6700 SSH auth quirk:** The α6700 presents an `ecdsa-sha2-nistp256` host key and requires `keyboard-interactive` authentication (not `password`), so JSch's `session.userInfo` must implement `UIKeyboardInteractive` alongside `UserInfo` (TOFU `promptYesNo`).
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
    2. `0x923B` (`OP_SONY_GET_CAPTURED_DATE_LIST`, dual-slot scanning across `slots = listOf(1, 2)` with graceful fallback when slot 2 is absent/unsupported): returns int32 count + int64 UTC ms timestamps.
    3. `MediaSessionActor` groups dates into **newest-first 8-date windows** so today's photos load first!
    4. `0x923C` (`OP_SONY_GET_CONTENTS_INFO_LIST`, params `[afterLo, afterHi, 100, slot, 0]`): parsed by `SonyRemoteTransferParser` (`0x90`-byte header, per-content metadata, `shotMarkCount`, per-file path, format, `sizeBytes`, 32-byte UMID, optional image/video/audio structs; skips `0xBA82` XML sidecars).
    5. `0x923E` (`OP_SONY_GET_CONTENTS_COMPRESSED_DATA`, params `[contentId, (slot shl 24) or fileId, type]`): `type=1` for grid thumbnail, `type=2` for `1616×1080` instant viewer screennail.
    6. `0x923D` (`OP_SONY_GET_CONTENTS_DATA`, params `[contentId, fileParam, offLo, offHi, sizeOrEndBit]`): streams in **4 MB chunks** (`REMOTE_CHUNK_BYTES`), setting `sizeParam = want or (1 shl 31)` on the **final chunk of the requested range** (`offset + want >= end`, not just full-file EOF — omitting bit 31 on partial reads kills the camera's PTP/IP session on subsequent requests). Used for full-res JPEG viewer upgrades, 512 KB / 4 MB RAW header reads, and full file imports straight into `MediaStore`.
  - **Legacy PTP/MTP Path (USB `Image Transfer (MTP)` or older bodies):**
    1. `0x1004` (`GetStorageIDs`) -> `0x1007` (`GetObjectHandles` flat `0x00000000` with `0xFFFFFFFF` recursive folder fallback).
    2. `0x1008` (`GetObjectInfo`), `0x100A` (`GetThumb`), `0x101B` (`GetPartialObject` 512 KB header for EXIF), `0x1009` (`GetObject` streaming directly to `MediaStore`).
    3. **USB ZLP quirk (`UsbPtpSession.streamCommandData`):** If a PTP data container ends on an exact multiple of USB bulk packet size (`512`/`1024` bytes), a 0-byte ZLP may arrive before the trailing Response container; we retry `bulkTransfer` once if `respLen == 0`.
    4. **USB reopen handoff cooldown (`UsbPtpSession`):** `UsbPtpSession` enforces a `220 ms` post-close cooldown (`lastCloseNanos` / `awaitReopenCooldown()`) and a single `180 ms` `OpenSession` retry to recover from transient `USB bulk OUT failed (-1/16)` stalls during rapid `Transfer → Looks → Live` session handoffs.
- **EXIF Extraction (`MediaMetadataExtractor`)**:
  - Uses `ExifInterface` first, then falls back to custom TIFF/IFD0/ExifIFD parser (`extractTiffFallback`) when truncated 512 KB ARW headers contain `StripOffsets` pointing past 512 KB (which causes `ExifInterface` to abort).
- **Undecodable 10-bit HEIF (`.HIF`) Preview Decoding & Fallback (`HeifContainer`, `HeifDe265Decoder`, `MediaViewerFetcher`, `MediaBitmapStore`)**:
  - `HeifContainer.parse` reads `chroma_format_idc` from `hvcC` on the primary item or its `iref`/`dimg` tiles (ignoring 4:2:0 `thmb` items). `HeifContainer.parsePreviewLocation` locates the largest embedded `hvc1` `thmb` item (`max(w, h) >= 640`, `<= 2048`, `<= 2.5M` pixels) or a standalone `hvc1` primary within those bounds (never `grid`).
  - On some phones (e.g., Galaxy S25 Ultra / `SM-S938U1`), both Qualcomm (`c2.qti.hevc.decoder`) and software Android (`c2.android.hevc.decoder`) HEVC decoders reject Sony's 10-bit **4:2:2** *and* **4:2:0** tiled `.HIF` (`color-format = 54` / `YUVP010`, `3136×2112`). Additionally, Sony encodes `item 6` (`ispe = 1616×1080`) at `1664×1088` without an SPS conformance crop window, which `libheif v1.23.7` rejects (`code=2 subcode=129`).
  - Viewer previews therefore use `HeifDe265Decoder` (pinned `libde265 v1.1.3`, `arm64-v8a` only, **no `libheif`**) with exact fallback order: **1. Android decoder → 2. `libde265` (cropped to `ispe`, `nclx` color matrix/range, `irot` applied) → 3. paired `.ARW` embedded JPEG (same folder, base name, and capture time) → 4. thumbnail**. Full `.HIF` files are never downloaded when the preview decodes (only 512 KB header + `0x923E(2)` or targeted partial read of `item 6`, preserving `.HIF` EXIF and dimensions). App ABIs remain unrestricted; missing `libheif_de265.so` safely returns `null`.
- **Zero-Temp MediaStore Streaming (`MediaStoreSaver`)**:
  - Saves photos (`JPEG`, `HEIF`, `ARW`) to `Pictures/Imports` (with `Files` and `Downloads/Imports` fallbacks for `ARW` if an OEM restricts `Images`) and videos (`MP4`/`MOV`) to `Movies/Imports` using `IS_PENDING = 1` -> stream -> `IS_PENDING = 0`.

---

## 4. Creative Looks & White Balance (`SonyCreativeLookApplier`, `SonyExtPropParser`)

### Extended Property Stream (`0x9209` / `SonyExtPropParser`)
- `SDIO_GetAllExtDevicePropInfo` (`0x9209`) returns an 8-byte header followed by packed variable-length property descriptors.
- **Sony Mode 3 Secondary Enum List Quirk:** For `formFlag == 2` (enum), newer Sony cameras (like the α6700) append a *second* enum list containing currently enabled options right after the primary list. `SonyExtPropParser` peeks the next `uint16`: if `< 0x0200` (since valid property codes are `0x5xxx` or `0xDxxx`), it reads the secondary list and prefers it!
- `SonyCreativeLookApplier.resolveMap()` resolves known Sony codes (`0xD0FA`..`0xD102`, `0x5005`, `0xD20F`, `0xD21C`, `0xD210`) with a structural fallback (`findSliderBlock`) matching the contiguous 8-property Creative Look slider signature (`-9..9`, `-9..9`, `-9..9`, `0..9`, `-9..9`, `0..9`, `1..5`, `0..9`). `CustomLook` explicitly prefers `0xD0C8` and excludes `0xD0E0..0xD0F9` from fallback matching so `0xD0E9` (PP Color Mode) is never misidentified when Creative Look is disabled (`en=0`).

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
     - **Fine-step resolution:** `wbShiftAmberBlue` uses `0.5` steps (`B7..A7`); `wbShiftGreenMagenta` uses `0.25` steps (`G7..M7`).
     - **`0xD210` Green–Magenta sign inversion (live-verified on ILCE-6700):** Sony cameras encode **negative = Magenta (`M`)** and **positive = Green (`G`)**, while SonyCompanion's domain model uses **`+ = Magenta (M)`** and **`- = Green (G)`**. `SonyWhiteBalanceApplier` negates `wbShiftGreenMagenta` on both encode and decode (`applyWhiteBalance` and `captureSnapshot`), shared across Creative Looks and Picture Profiles.
6. **Creative Look ↔ Picture Profile Mutual Exclusion (`SonyCameraColorGuard`):**
   - `SonyCreativeLookApplier` and `SonyPictureProfileApplier` both delegate blocker detection and unlock writes to `SonyCameraColorGuard` (keeping the two appliers acyclic).
   - When **Picture Profile** (`0xD23F != 0x00`), **HLG Still Image** (`0xD15D == 2`), or **Log Shooting** (`0xD03C` / `0xD196` active) is enabled, the camera locks `0xD0FA–0xD102` (`en=0`).
   - `readCurrentLook()` explicitly refuses to import while locked (instead of saving a placeholder `ST` look).
   - **1-tap recovery:** `disablePictureProfileAndApply()` writes `0xD23F = 0x00` → settle-polls up to `6 × 100 ms` via `0x9209` → applies the Creative Look; `disableHlgStillAndApply()` writes `0xD15D = 1` → settle-polls up to `6 × 100 ms` via `0x9209` → applies the Creative Look.
7. **Reset (`resetActiveLookToDefaults`)**: Sets `ST`, `Contrast..Fade..Saturation=0`, `Sharpness=3`, `SharpnessRange=3`, `Clarity=0`, `WB=AWB`, `A-B=0`, `G-M=0`.

---

## 5. Picture Profiles (`SonyPictureProfileApplier`, `0xD23F`, `0xD0CC`, `0xD0E0`–`0xD0F9`)

### Verified Live Protocol Map (ILCE-6700 `0x9209` Differential Dumps)
- **Slot selector (`0xD23F`, `DTC_UINT8`):**
  - `0x00` = `Off`, `0x01..0x06` = `PP1..PP6`, `0x07..0x09` = `PP7..PP9` (omitted on α6700 because S-Log3 moved to `Log Shooting Setting`), `0x0A` = `PP10` (HLG2), `0x0B` = `PP11` (S-Cinetone).
  - **`0x41..0x44` = `PPLUT1..PPLUT4`** (exposed only in Movie / S&Q mode).
- **Movie / S&Q & shooting-mode detection quirk (`0x500E` vs `0xD201`):**
  - On **ILCE-6700**, **`0xD201` is NOT Exposure Mode** — it reports **D-Range Optimizer (DRO)** (`enum=[0x1, 0x1F, 0x11..0x15]`). Older Sony bodies used `0xD201` for Exposure Mode. Always prefer **`0x500E`** (`ExposureProgram`) for shooting-mode detection and only fall back to `0xD201` when `0x500E` is absent.
  - Live-confirmed ILCE-6700 `0x500E` values:
    - `0x00020003` — Still (`A`/`M` manual exposure modes)
    - `0x00048000` — Auto / Intelligent Auto
    - `0x00058011–0x00058017` (low 16 bits `0x8010..0x801F` or `0x0007`) — Scene Selection (`SCN`)
    - `0x00078051` — Movie (`P`/`A`/`S`/`M`)
    - `0x00078054` — Movie Auto
    - `0x00098059` — S&Q Auto
  - Live-confirmed `0xD21F` (`DPC_SONY_RECORDING_STATE`) values: **`1` = idle, `2` = recording** on α6700 (legacy bodies report `0` = idle, `1` = recording).
- **HLG Still Image (`0xD15D`) prerequisite (live-verified on ILCE-6700):**
  - On-camera, **HLG Still Image** requires **HEIF (4:2:0 or 4:2:2)** with **no RAW** enabled (`RAW & JPEG` / `RAW & HEIF` block HLG).
  - When enabled (`0xD15D = 2`), it locks both `0xD23F` (Picture Profile) and `0xD0FA` (Creative Look). It is remotely writable (`gs=1`), so both appliers offer 1-tap `disableHlgStillAndApply()` (`0xD15D = 1`).
- **α6700 Factory Picture Profile Slot Defaults:**

| Slot | Wire Code (`0xD23F`) | Default Gamma | Default Color Mode | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `Off` | `0x00` | — | — | Standard processing; Creative Look enabled |
| `PP1` | `0x01` | `Movie` | `Movie` | Editable (`0xD0E0–0xD0F8` `en=1`) |
| `PP2` | `0x02` | `Still` | `Still` | Editable |
| `PP3` | `0x03` | `ITU709` | `Pro` | Editable |
| `PP4` | `0x04` | `ITU709` | `ITU709 Matrix` | Editable |
| `PP5` | `0x05` | `Cine1` | `Cinema` | Editable |
| `PP6` | `0x06` | `Cine2` | `Cinema` | Editable |
| `PP7–PP9` | `0x07–0x09` | `S-Log2` / `S-Log3` | `S-Gamut3(.Cine)` | **Omitted on α6700** (use `Log Shooting Setting`) |
| `PP10` | `0x0A` | `HLG2` | `BT.2020` | HDR; Black Gamma locked (`en=2`), Color Mode HLG-only |
| `PP11` | `0x0B` | `S-Cinetone` | `S-Cinetone` | Detail Level `-5` default |
| `PPLUT1–4` | `0x41–0x44` | External LUT | External LUT | Movie / S&Q only; `0xD0CC` (`en=1`) picks User LUT `1–16` |
- **User LUT selector (`0xD0CC`, `DTC_UINT16`):** `0x01..0x10` (`User1..User16`), enabled (`en=1`) only when `0xD23F` is `PPLUT1..PPLUT4`.
- **Active status flags (read-only):** `0xD107` (`1` when PP active, `0` when Off) and `0xD108` (`1` when Creative Look active, `0` when PP active). When PP != `Off`, `0xD0FA–0xD102` (Creative Look + sliders) switch to `en=0`.
- **Copy PP (`0xD0F9`, `DTC_UINT8`):** Enum lists every other `PP1–PP11` slot (excludes active slot and `PPLUT1–4`).
- **25 Editable Sub-Parameters (`0xD0E0`–`0xD0F8`, `en=0` when `Off` or `PPLUT1–4`, `en=1` when `PP1–11`):**
  - `0xD0E0` (`INT8`, `-15..15`): Black Level
  - `0xD0E1` (`UINT16`): Gamma — `0x0001` Movie, `0x0002` Still, `0x0003` S-Cinetone, `0x0101–0x0104` Cine1–Cine4, `0x0201` ITU709, `0x0303` S-Log3, `0x0401–0x0404` HLG/HLG1/HLG2/HLG3 *(legacy: `0x0202` ITU709(800%), `0x0302` S-Log2)*
  - `0xD0E2` (`UINT8`): Black Gamma Range — `0x01` Wide, `0x02` Middle, `0x03` Narrow
  - `0xD0E3` (`INT8`, `-7..7`): Black Gamma Level *(locked `en=2` at `0` in HLG)*
  - `0xD0E4` (`UINT8`): Knee Mode — `0x01` Auto, `0x02` Manual
  - `0xD0E5` (`UINT16`): Knee Auto Max Point — `9000, 9250, 9500, 9750, 10000` (`90%..100% × 100`)
  - `0xD0E6` (`UINT8`): Knee Auto Sensitivity — `0x03` High, `0x02` Mid, `0x01` Low
  - `0xD0E7` (`UINT16`): Knee Manual Point — `7500..10500` step `250` (`75%..105% × 100`)
  - `0xD0E8` (`INT8`, `-5..5`): Knee Manual Slope (`+5` disables Knee)
  - `0xD0E9` (`UINT16`): Color Mode — non-HLG: `0x01` Movie, `0x02` Still, `0x03` S-Cinetone, `0x04` Cinema, `0x05` Pro, `0x06` ITU709 Matrix, `0x07` B&W, `0x08` S-Gamut3.Cine, `0x09` S-Gamut3; **HLG restricts enum to `[0x0A, 0x0B]` (`BT.2020`, `709`)**
  - `0xD0EA` (`INT8`, `-32..32`): Saturation; `0xD0EB` (`INT8`, `-7..7`): Color Phase
  - `0xD0EC–0xD0F1` (`INT8`, `-7..7`): Color Depth R, G, B, C, M, Y
  - `0xD0F2` (`INT8`, `-7..7`): Detail Level; `0xD0F3` (`UINT8`): Detail Adjust Mode (`0x01` Auto, `0x02` Manual)
  - `0xD0F4` (`INT8`, `-2..2`): Detail V/H Balance; `0xD0F5` (`UINT8`): Detail B/W Balance (`0x01..0x05` = Type 1..5)
  - `0xD0F6` (`INT8`, `0..7`): Detail Limit; `0xD0F7` (`INT8`, `0..7`): Detail Crispening; `0xD0F8` (`INT8`, `0..4`): Detail Hi-Light Detail
- **Dependency-ordered write sequence:** `0xD23F` slot → settle-poll up to `6 × 100 ms` via `0x9209` waiting for `0xD23F == targetCode` (and `0xD0E1` Gamma `en=1` for custom `PP1–11`, since ILCE-6700 can take > 80 ms to transition out of Creative Look and unlock `0xD0E0–0xD0F8`) → (if PPLUT, write `0xD0CC`) OR (if customized `PP1–11`: `0xD0E1` Gamma → `80 ms` + re-fetch → mode selectors `0xD0E9`/`0xD0E4`/`0xD0F3`/`0xD0E2` → `60 ms` + re-fetch → remaining enabled `0xD0E0..0xD0F8` params with `20 ms` pacing) → `SonyWhiteBalanceApplier` (`0x5005` → `80 ms` → re-fetch → `0xD20F` → `0xD21C`/`0xD210`). Locked properties (e.g., `0xD0E3` in HLG) are skipped with an info note rather than failing.
- **Shared WB helper:** `SonyWhiteBalanceApplier` enforces the exact WB sequencing for both Creative Looks and Picture Profiles.

### Complete Researched Picture Profile Availability Matrix

| Blocker / Condition | Detection | User-Facing Guidance |
| :--- | :--- | :--- |
| **Movie Recording Active** | `0xD21F` (`1` idle / `2` rec on α6700; `0` idle / `1` rec legacy) | Stop movie recording before changing Picture Profile. |
| **Auto Modes** (`Auto`, `Auto+`, `Movie Auto`, `S&Q Auto`) | `0x500E` (preferred; `0xD201` fallback) in `{0x8000, 0x8001, 0x8054, 0x8059}` | Switch dial to `P`, `A`, `S`, `M`, `Movie (P/A/S/M)`, or `S&Q (P/A/S/M)`. |
| **Scene Selection (`SCN`)** | `0x500E` low 16 bits in `0x8010..0x801F` or `0x0007` | Switch mode dial out of SCN to `P`, `A`, `S`, `M`, `Movie`, or `S&Q`. |
| **HLG Still Image On** | `0xD15D` (`UINT8`, `gs=1`): `en=1` & `cur=2` (Off=`1`, On=`2`) | **Writable!** Offer 1-tap `Turn Off HLG & Apply` (`0xD15D = 1`), or *Shooting → Image Quality/Rec → HLG Still Image → Off*. |
| **Log Shooting Setting On** | `0xD03C` (`Select LUT`) `en=1` or `0xD196` `en=1` while `0xD23F` `en=0` | *Shooting → Image Quality/Rec → Log Shooting Setting → Log Shooting → Off*. |
| **`PPLUT1–4` in Still Mode** | `slot.requiresMovieOrSnq && !isMovieMode(0x500E/0xD201)` | Switch to Movie or S&Q mode and ensure a User LUT is registered. |
| **`0xD23F` Missing** | Absent from `0x9209` | Confirm PC Remote is On, exit Playback/menus, verify body supports remote PP. |
| **`0xD23F` Locked / Read-Only** | `getSet == 0` or `isEnabled in {0, 2}` (when neither `0xD15D` nor Log Shooting is active) | Exit Playback, USB Streaming, or open menus; wait for card write flush. |
| **Target Slot Absent** | Missing from `0xD23F.enumValues` | Report active enum list + offer 1-tap `Switch Slot & Apply` (note `PP7–9` omitted on α6700; `PPLUT1–4` require Movie/S&Q). |
| **Write Rejected** | `0x9205` returns non-`0x2001` | Maps ISO 15740 response (`0x2019` Device Busy, `0x200F` Access Denied, `0x201C` Invalid Value, `0x201D` Invalid Parameter, `0x200A`/`0x2005` Unsupported). |
| **Silent Ignore** | Post-write `6 × 100 ms` settle-poll mismatch | Warns that camera returned `0x2001` but stayed on the previous slot. |

> **Note on α6700 `0xD201` vs `0x500E`:** On ILCE-6700, `0xD201` (`enum=[0x1, 0x1F, 0x11..0x15]`) reflects D-Range Optimizer (DRO) rather than the exposure mode dial. Always prefer `0x500E` (`ExposureProgram`) for shooting-mode detection.

### Non-Blocking Side Effects & Future Sub-Parameter Rules
- When `Picture Profile != Off`: **Creative Look** is fixed to `[-]` and **D-Range Optimizer / Auto HDR** are fixed to `Off`.
- When `PPLUT1–4` is active: HDMI output may cap at `1080p` unless *Rec. Media dur HDMI Output = Off (HDMI Only)*.
- When `Gamma` = `HLG / HLG1 / HLG2 / HLG3`: `Black Gamma` is fixed at `0`, `Color Mode` is restricted to `BT.2020 / 709`, and `Knee Auto` is disabled.
- When `Gamma` ∈ `{Still, Cine1, Cine2, ITU709(800%), S-Log2, S-Log3, HLG*}`: `Knee Mode = Auto` disables Knee (must use `Manual` to adjust Point/Slope). Setting `Knee Slope = +5` disables Knee.
- When `Gamma` = `S-Log2 / S-Log3`: minimum base ISO floor rises (e.g., ISO 800 on many bodies).

---

## 6. PC Remote Live View & Camera Control (`SonyRemoteSession`, `SonyLiveViewParser`, `SonyRemotePropCodec`)

### Single-Threaded Session & Handshake
- `SonyRemoteSession` runs on a dedicated single-threaded actor (`SonyRemoteActor`), acquiring the camera's exclusive PTP slot via `host.prepareExclusivePtpSession()`.
- Negotiates Sony's PC Remote SDIO handshake via `0x9201` (`SDIO_Connect(1/2/3)`) and `0x9202` (`SDIO_GetExtDeviceInfo` with `SDIO_PROTOCOL_V3 = 0x012C` or legacy `SDIO_PROTOCOL_V2 = 0x00C8`).

### Live View Frame Streaming (`0xFFFFC002`)
- Polls `GetObject(0xFFFFC002)` (`PtpConstants.LIVE_VIEW_OBJECT_HANDLE`) on the actor thread.
- `SonyLiveViewParser.extractJpegSlice(payload)` extracts a zero-copy `JpegSlice` (`buffer`, `offset`, `length`, `headerSize`) without copying ~100 KB per frame at 30fps, handling:
  1. Raw JPEG directly at offset `0`.
  2. Standard Sony Live View header (`uint32 LE jpegOffset`, `uint32 LE jpegSize`).
  3. Fallback scan for JPEG SOI (`FF D8 FF`) and trailing EOI (`FF D9`).
- `LiveViewController` decodes frames into a triple-buffered `inBitmap` pool and publishes them on `liveViewFrame: StateFlow<LiveViewFrameBitmap>`, collected exclusively by `ViewfinderBitmapLayer` so exposure HUD widgets don't recompose on every frame.
- **Long exposures, Long Exposure NR & Bulb (live-verified on ILCE-6700):**
  - While the shutter is open or Long Exposure NR is subtracting a dark frame, the α6700 immediately replies to `GetObject(0xFFFFC002)` with **`0x200F` (`RESP_ACCESS_DENIED`)** rather than blocking until `soTimeout`, while **`0x9209` (`SDIO_GetAllExtDevicePropInfo`) stays responsive in ~230–280 ms** throughout both exposure and LENR.
  - **`0xD221` (`LiveViewStatus`) stays `cur=1`** during both exposure and LENR on α6700 (so `0xD221 == 0` cannot be used to detect an active exposure). Writable exposure props (`0x5007`, `0xD20D`, `0xD21E`, `0x5005`, `0xD0FA`, `0xD15B`) flip `en=1 → en=2` (`DisplayOnly`), `0xD1DA` flips `cur=1 → cur=2`, **`0xD15B`** is **Long Exposure NR** (`1 = Off`, `2 = On`), **`0xD2A8`** counts down remaining LENR seconds (`en=1`), and **`0xD20D`** encodes **`0x0 = BULB`** with multi-second speeds as `(sec * 10 << 16) | 10` (`4" = 0x28000A`, `10" = 0x64000A`, `30" = 0x12C000A`).
  - `SonyRemoteSession` treats `0x200F` (`RESP_ACCESS_DENIED`), `0x2019` (`RESP_DEVICE_BUSY`), and empty/non-JPEG `0x2001` as transient Live View unavailability (backing off `50 ms → 250 ms` without tearing down the session), while failing fast on transport drops (`EOFException`, `SocketTimeoutException`, USB bulk `IOException`, and `ACTION_USB_DEVICE_DETACHED`) and keeping `MAX_CONSECUTIVE_ERRORS = 15` for non-transient PTP errors (`0x2003`, `0x2005`).

### Event-Driven Property Sync
- Asynchronous PTP/IP `PKT_EVENT` notifications (`0xC203` `EVENT_SONY_PROPERTY_CHANGED`, `0x4006` `EVENT_PTP_DEVICE_PROP_CHANGED`, `0xC202` `EVENT_SONY_CAPTURE_COMPLETE`, `0xC201` `EVENT_SONY_OBJECT_ADDED`) in `PtpIpSession` and USB Interrupt IN events in `UsbPtpSession` wake `SonyRemoteActor` for immediate `0x9209` refreshes and fast Live View resumption after long exposures, while streaming periodic sync runs every `1.0s` (idle polling `3.5s`) so auto-metered exposure values update promptly even without `0xC203`.

### Key HUD Property & Control Codes (`PtpConstants`)
- **Exposure & Status:** Aperture (`0x5007` standard PTP preferred across all modes — live-verified on α6700 where `0x5007` holds real F-number in `M`/`P`/`Auto` while `0xD20C` is a read-only `cur=1` status property; legacy `0xD20C` fallback only when `0x5007` is absent and value is realistic `>= 70`), Shutter Speed (`0xD20D`, `0x0 = BULB`), Exposure Comp (`0x5010` `INT16` millistops preferred — on α6700 `0xD20E` is an unrelated `UINT8` property; legacy `0xD20E` fallback only when `0x5010` is absent and `DTC_INT16`), ISO (`0xD21E`), Drive Mode (`0x5013` / `0xD21D`), Battery Level (`0xD218`), Recording State (`0xD21F`), Live View Status (`0xD221`), Long Exposure NR (`0xD15B`), LENR Countdown (`0xD2A8`).
- **Focus & Touch AF:** Focus Mode (`0x500A` on α6700: `0x0001` MF, `0x0002` AF-S, `0x8004` AF-C, `0x8005` AF-A, `0x8006` DMF; `0xD21B` legacy), Focus Area (`0xD226`), Focus Indication (`0xD213`: `1` Unlocked, `2` Focused AF-S, `3` NotFocused AF-S, `5` Focused AF-C, `6` Focused AF-C Tracking, `7` NotFocused AF-C), Touch AF (`0xD2DC`; legacy `0xD2CE`).
- **Controls (`SDIO_ControlDeviceB` / `0x9207`):** S1 Half-Press Shutter (`0xD2C1`), S2 Shutter (`0xD2C2`), Movie Record Toggle (`0xD2C8`).
  - **AF-aware shutter & separate S1/S2 (live-verified on ILCE-6700):** In AF-S/Focus Priority, a blind `160 ms` S1→S2 pulse silently fails to take a photo (returning `RESP_OK` while `0xD249` stays unchanged) because AF-S re-acquisition takes >160 ms. `SonyRemoteSession.triggerShutter` skips AF waiting in MF (`0x500A`/`0xD21B == 0x0001`), polls `0xD213` up to `2.5 s` in AF modes (breaking immediately on `{2, 5, 6}` or early on `{3, 7}`, with a `250 ms` fallback if `0xD213` is absent), checks capture evidence (`0xC201`/`0xC202`, `0xD249`, `0xD215`, `0xD1DA`) when AF does not lock (supporting Release Priority without false warnings), and surfaces a non-fatal warning otherwise. Tapping **AF** toggles `S1` half-press lock (`toggleHalfPressFocus`), allowing separate half-press then direct `S2` full-press on **SHUTTER**, with guaranteed `S1 UP` cleanup on disconnect, stop Live View, movie record, and touch AF.

---

## 7. Hardware Research Methodology & Common Pitfalls

### Live `0x9209` Differential Probing Beats Static Firmware RE
Encrypted Sony firmware packages (`BODYDATA.DAT`) conceal property tables and dynamic enable/disable rules. In practice, **live differential probing over USB `PC Remote`** is vastly faster, safer, and more accurate:
1. Connect the camera over USB-C in **`PC Remote` / `Remote Shoot`** mode (or Wi-Fi PTP/IP).
2. Capture a baseline full `0x9209` dump (`Settings → Advanced Diagnostics → Dump USB 0x9209` or `Dump Wi-Fi 0x9209`) or run **`USB Readiness`** / **`Wi-Fi Readiness`** (prints both `PictureProfileCameraReadiness` and Creative Look map). In `DEBUG` builds, probes also persist `filesDir/last_*.txt` dumps listed right in the `All` diagnostics tab.
3. Toggle **one** setting on the camera body (e.g., `PP1` → `PP2`, `HLG Still = On`, `Log Shooting = Flexible ISO`).
4. Dump `0x9209` again and diff property codes, data types, `getSet`, `isEnabled` (`0`/`1`/`2`), `currentValue`, and `enumValues`.

This workflow mapped all 25 Picture Profile sub-parameters (`0xD0E0–0xD0F8`), `PPLUT1–4` (`0x41–0x44`), `0xD0CC`, `0xD15D` (HLG Still), `0xD03C`/`0xD196` (Log Shooting), and the `0x500E`/`0xD201` distinction directly from real hardware.

### USB Bulk Endpoint Pitfall
- **Symptom:** *"Missing USB Bulk IN/OUT endpoints"* when applying a Creative Look or Picture Profile over USB.
- **Cause:** The camera's USB connection mode is set to `Live Streaming`, `MSC` (Mass Storage), or `MTP` instead of `PC Remote`.
- **Fix:** Switch the camera body to **`PC Remote` / `Remote Shoot`** mode (and turn off competing USB streaming modes).

### Android 10+ SAF Overwrite Truncation Trap
- **Symptom:** Re-exporting a shorter `.json` backup (or `.txt` log) over an existing file via Storage Access Framework leaves stale tail bytes after the closing `}`, breaking `kotlinx.serialization` with `Expected EOF after parsing`.
- **Cause:** On Android 10+ (API 29+), `ContentResolver.openOutputStream(uri)` defaults to `"w"` **without** truncating existing content.
- **Fix:** Always open SAF write streams with `"wt"` (write + truncate), falling back to default mode only if a provider throws `IllegalArgumentException` or `UnsupportedOperationException` (implemented in `SafTextIo.writeUtf8`). `PresetBackupCodec.decode` additionally strips UTF-8 BOMs and recovers the first balanced top-level JSON object for previously corrupted files.
