# Media Import Rework Plan (Sony ILCE-6700 / α6700)

> **Status: Implemented** (`MediaSessionActor`, `SonyRemoteTransferParser`, `MediaThumbnailCache`, `MediaMetadataExtractor`, and `UsbPtpSession` `RemoteTransfer` are live; preserved as historical discovery notes—see [`docs/PROTOCOLS_AND_HARDWARE.md`](PROTOCOLS_AND_HARDWARE.md) and [`docs/ARCHITECTURE.md`](ARCHITECTURE.md) for current architecture).
> **UI Constraint:** Keep the current `TransferScreen.kt` layout (edge-to-edge squared thumbnails, `Day` / `Month` / `Year` grouping, `MediaViewerOverlay` + EXIF metadata panel, `Pictures/Imports` destination). Rework only the **protocol & media transport engine**.

---

## 1. What We Discovered So Far (Hardware Findings)

1. **`0x9212` (`SDIO_SetContentsTransferMode`) locks the camera body**:
   - Calling `0x9212` puts the A6700 into legacy `ContentsTransferMode`, showing *"Importing in camera images from devices connected remotely"* on the camera LCD and blocking shooting.
   - Sony's official **Creators' App** lets you browse the gallery, view thumbnails/previews, and import **while continuing to shoot** on the camera.
   - Per Sony's **CrSDK v2.02.00 API Reference** (`CrSDK_API_Reference_v2.02.00.zip` → `html/other/compatibility.html`), the **ILCE-6700** explicitly supports **`CrSdkControlMode_RemoteTransfer`** over both USB and Wi-Fi/Ethernet, which runs concurrently with shooting without locking the camera.
2. **Why thumbnails & image opening failed**:
   - `OP_GET_THUMB` (`0x100A`) + `OP_GET_OBJECT` (`0x1009`) either fail or behave differently under Sony's vendor transfer modes, and Pass 2 tried to sequentially fetch thumbnails for the entire SD card upfront on a single blocking socket.
   - Opening an image while Pass 2 was still running collided on the camera's single PTP/IP session limit, triggering `PKT_INIT_COMMAND failed (type=5)` (`Init_Fail`).
3. **Why wired USB failed when in `PC Remote` mode**:
   - `UsbMtpClient` (`android.mtp.MtpDevice`) only works in `Image Transfer (MTP)` mode, fails when the camera is in `PC Remote` (needed for Creative Looks), and copies full files into `cacheDir` before saving to `MediaStore`.

---

## 2. Step 1: Observe How Sony Creators' App Works on Device (`adb` port `39831`)

Before writing the new transport, inspect the live A6700 + Creators' App behavior from `d:\Programming\Kotlin\SonyCompanion` using the connected phone (`100.68.1.201:39831`):

1. **Build & install current diagnostics build**:
   ```powershell
   cd d:\Programming\Kotlin\SonyCompanion
   .\gradlew.bat :app:assembleDebug
   $adb = 'F:\Android App Development\Android SDK\platform-tools\adb.exe'
   & $adb connect 100.68.1.201:39831
   & $adb -s 100.68.1.201:39831 install -r 'd:\Programming\Kotlin\SonyCompanion\app\build\outputs\apk\debug\app-debug.apk'
   ```
2. **Run SonyCompanion's built-in probes** (**Settings → Advanced & Diagnostics**):
   - Tap **Probe Wi-Fi SD** → captures `GetDeviceInfo` (`0x1001`) `OperationsSupported` (`0x9xxx` opcodes), `GetStorageIDs` (`0x1004`), and `0x9212` responses.
   - Tap **Probe USB SD** (in both `Image Transfer (MTP)` and `PC Remote` modes) → captures exact wired opcodes.
3. **Inspect Sony Creators' App on the phone via ADB (while connected to A6700)**:
   - Check open sockets / ports / services used when Creators' App browses the A6700 gallery:
     - `adb shell ss -tnp` / `/proc/net/tcp` (checks whether Creators' App uses port `22` SSH + `15740` PTP/IP `RemoteTransfer`, or HTTP `80`/`8080`/`10000`/`64321` ScalarWebAPI/REST `avContent`).
     - `adb logcat` filtered on Sony Creators' App package (`com.sony.imaging.creatorsapp` or `jp.co.sony...`) to observe connection mode, thumbnail endpoints/opcodes, and `RemoteTransfer` flow without modifying anything.
   - Cross-check any discovered `0x9xxx` opcodes against **CrSDK v2.02.00** (`CrSDK_v2.02.00_20260610a_Win64/RemoteCli.zip` → `CameraDevice.cpp` lines 7840–8600 and `CrDeviceProperty.h`) which documents the exact A6700 `RemoteTransfer` data structures (`CrCaptureDate`, `CrContentsInfo`, `CrContentsFile`, `CrGetContentsCompressedDataType_Thumbnail` / `Screennail`).

---

## 3. Target Architecture for Reworked Media Import

### A. Single Long-Lived Session Actor (No Per-File Reconnects, No `type=5` Collisions)
Instead of `open → command → close` per action, introduce a dedicated `MediaSessionActor` / single-connection coordinator for the active transport (`Wi-Fi` or `USB`):
- All requests (**catalog scan**, **visible-cell thumbnail fetch**, **viewer screennail/full JPEG + EXIF fetch**, **batch download**) go through a **priority queue** on **one open session**:
  - **Priority 1 (Immediate):** Viewer preview / EXIF (`0x101B` partial read or screennail) & active download batch.
  - **Priority 2 (Visible Viewport):** Thumbnails only for items currently visible in the `LazyVerticalGrid` (+ small prefetch buffer), cached in an in-memory + disk LRU cache keyed by `objectHandle + filename + sizeBytes`.
  - **Priority 3 (Background):** Remaining catalog pages / thumbnails only when idle.

### B. Wireless Transport: Non-Blocking `RemoteTransfer` (or HTTP `avContent`)
Based on Step 1 probe results:
- **Do not** send `0x9212` (`SDIO_SetContentsTransferMode`) for browsing, so the A6700 never shows *"Importing in camera images..."* and remains ready to shoot.
- Enumerate dates first (`GetRemoteTransferCapturedDateList` equivalent / date-folder index), then fetch item metadata (`CrContentsInfo` / `CrContentsFile`: filename, timestamps, size, resolution, format, codec), then fetch compressed thumbnails/screennails on demand.
- Subscribe to list-change / object-added events on `evtSocket` (or HTTP notifications) so **newly shot photos appear automatically** in the gallery while shooting!

### C. Wired USB-C Transport (`UsbPtpSession`)
- Auto-detect USB mode via `GetDeviceInfo` (`0x1001`):
  - **`Image Transfer (MTP)`**: Direct `UsbDeviceConnection` bulk PTP/MTP with recursive `0xFFFFFFFF` DCIM/M4ROOT traversal and streaming `GetObject` (`0x1009`) straight into `MediaStore` (`Pictures/Imports` / `Movies/Imports`) with zero temp files. Keep `UsbMtpClient` only as a last-resort fallback.
  - **`PC Remote` (`0x9201` present)**: Use the exact same non-blocking `RemoteTransfer` commands over USB bulk endpoints so users don't have to switch USB modes away from `PC Remote`.

### D. UI & Storage (Keep Existing Layout)
- Keep [TransferScreen.kt](file:///d:/Programming/Kotlin/SonyCompanion/app/src/main/kotlin/com/sonycompanion/app/TransferScreen.kt) layout unchanged:
  - 4 / 5 / 6 column edge-to-edge squared grid (`1.dp` gaps)
  - `Day` (`Today` / `Yesterday` / date), `Month`, `Year` grouping
  - Tap → `MediaViewerOverlay` (`HorizontalPager` + EXIF metadata panel)
  - Long-press / `Select` → sticky bottom `Import (N) → Pictures/Imports` bar
- Keep [MediaStoreSaver.kt](file:///d:/Programming/Kotlin/SonyCompanion/core/ptp/src/main/kotlin/com/sonycompanion/core/ptp/MediaStoreSaver.kt) destination (`Pictures/Imports` for photos/RAW, `Movies/Imports` for videos) and duplicate-detection badges.

---

## 4. Handoff Prompt for New Conversation in `SonyCompanion`

Open `d:\Programming\Kotlin\SonyCompanion` in a new window/conversation and send:

> Read `docs/MEDIA_IMPORT_PLAN.md` and `AGENTS.md`. My phone is on ADB port `39831` (`100.68.1.201:39831`). Start Step 1: build and install the app, check what Sony Creators' App and our `Probe Wi-Fi SD` / `Probe USB SD` reveal on my A6700, and then rework the media import engine while keeping the existing `TransferScreen` grid/viewer layout.
