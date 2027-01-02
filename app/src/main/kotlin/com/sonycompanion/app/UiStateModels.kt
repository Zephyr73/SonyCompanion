package com.sonycompanion.app

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import com.sonycompanion.core.ble.DiscoveredSonyBleDevice
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.MediaExifMetadata
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileCameraReadiness
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.SonyPropOption
import com.sonycompanion.core.ptp.SonyRemoteStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

enum class TransferMethod {
    USB,
    WIFI,
}

enum class MediaGroupBy(val label: String) {
    DAY("Day"),
    MONTH("Month"),
    YEAR("Year"),
}

enum class ImportFormatPreference(val label: String) {
    JPEG_ONLY("JPEG only"),
    RAW_ONLY("RAW only"),
    JPEG_AND_RAW("JPEG + RAW"),
}

data class TransferSettings(
    val importFormat: ImportFormatPreference = ImportFormatPreference.JPEG_AND_RAW,
    val includeVideos: Boolean = true,
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val wifiHostIp: String = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
    val useAccessAuthenSsh: Boolean = true,
    val sshUsername: String = "",
    val sshPassword: String = "",
)

@Immutable
data class MediaSectionUi(
    val title: String,
    val items: List<CameraMediaItem>,
    val handles: List<Int>,
)

data class SectionScrollAnchor(
    val startIndex: Int,
    val monthYearLabel: String,
)

data class LiveViewFrameBitmap(
    val bitmap: Bitmap? = null,
    val sequenceNumber: Long = 0L,
)

@Immutable
data class TransferUiState(
    val activeMethod: TransferMethod? = null,
    val isScanning: Boolean = false,
    val isDownloading: Boolean = false,
    val items: List<CameraMediaItem> = emptyList(),
    val filteredItems: List<CameraMediaItem> = emptyList(),
    val sections: List<MediaSectionUi> = emptyList(),
    val scrollAnchors: List<SectionScrollAnchor> = emptyList(),
    val totalGridItems: Int = 0,
    val selectedHandles: ImmutableSet<Int> = persistentSetOf(),
    val importedFilenames: ImmutableSet<String> = persistentSetOf(),
    val groupBy: MediaGroupBy = MediaGroupBy.DAY,
    val sortDescending: Boolean = true,
    val settings: TransferSettings = TransferSettings(),
    val statusText: String = "Tap Scan SD Card to choose USB or Wi-Fi transfer.",
    val downloadProgressText: String = "",
    val viewerHandle: Int? = null,
    val viewerPreviewVersions: ImmutableMap<Int, Int> = persistentMapOf(),
    val viewerMetadata: ImmutableMap<Int, MediaExifMetadata> = persistentMapOf(),
    val isViewerLoading: Boolean = false,
    val viewerError: String? = null,
)

enum class LooksSection(val label: String) {
    CREATIVE_LOOKS("Creative Looks"),
    PICTURE_PROFILES("Picture Profiles"),
}

enum class LookApplyTarget(val label: String) {
    WIFI("Wi-Fi / Hotspot"),
    USB("USB-C (PC Remote)"),
}

data class CreativeLooksUiState(
    val activeSection: LooksSection = LooksSection.CREATIVE_LOOKS,
    val isBusy: Boolean = false,
    val applyTarget: LookApplyTarget = LookApplyTarget.WIFI,
    val lastAppliedPresetId: String? = null,
    val baselineCameraLook: CreativeLookPreset? = null,
    val lastAppliedProfileId: String? = null,
    val baselineCameraProfile: PictureProfilePreset? = null,
    val activeBlocker: PictureProfileBlocker? = null,
    val cameraReadiness: PictureProfileCameraReadiness? = null,
    val pendingBlockedLook: CreativeLookPreset? = null,
    val pendingBlockedProfile: PictureProfilePreset? = null,
    val statusText: String = "",
    val statusIsError: Boolean = false,
    val statusSequence: Long = 0L,
    val probeText: String = "",
)

data class ConnectionUiState(
    val savedCameraAddress: String? = null,
    val savedCameraName: String? = null,
    val autoConnectEnabled: Boolean = true,
    val gpsSyncEnabled: Boolean = true,
    val isWakingWifi: Boolean = false,
    val activeWifiSsid: String? = null,
    val activeWifiTransportLabel: String? = null,
    val wifiStatusText: String = "",
    val isUsbCameraConnected: Boolean = false,
    val usbCameraName: String? = null,
)

enum class DiagnosticsCategory(val label: String) {
    BLE("BLE"),
    USB("USB"),
    WIFI_PTP("Wi-Fi / PTP"),
    ALL("All"),
}

data class DiagnosticsUiState(
    val isScanningBle: Boolean = false,
    val bleDevices: ImmutableList<DiscoveredSonyBleDevice> = persistentListOf(),
    val bleLog: String = "",
    val usbLog: String = "",
    val ptpLog: String = "",
    val thumbnailCacheBytes: Long = 0L,
    val activeProbeLabel: String? = null,
    val sshKnownHosts: ImmutableList<String> = persistentListOf(),
    val debugDumpFiles: ImmutableList<String> = persistentListOf(),
    val statusBanner: String? = null,
)

data class AppUpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadPercent: Int? = null,
    val availableRelease: ReleaseInfo? = null,
    val downloadedApkPath: String? = null,
    val needsInstallPermission: Boolean = false,
    val signatureMismatchHint: String? = null,
    val statusText: String = "",
)

data class RemotePropHudItem(
    val propCode: Int,
    val label: String,
    val displayValue: String,
    val isEditable: Boolean,
    val dataType: Int,
    val currentValue: Long,
    val options: ImmutableList<SonyPropOption>,
)

data class LiveViewUiState(
    val status: SonyRemoteStatus = SonyRemoteStatus.DISCONNECTED,
    val isBusy: Boolean = false,
    val isActionBusy: Boolean = false,
    val isStreaming: Boolean = false,
    val cameraModel: String = "",
    val transportLabel: String = "",
    val sdioVersionLabel: String = "",
    val fps: Float = 0f,
    val latencyMs: Long = 0L,
    val propCount: Int = 0,
    val showGrid: Boolean = true,
    val statusText: String = "Connect via Wi-Fi or USB-C (PC Remote) to start Live View.",
    val errorText: String? = null,
    val isVideoMode: Boolean = false,
    val canSwitchMode: Boolean = false,
    val modeLabel: String = "",
    val isRecording: Boolean = false,
    val batteryPercent: Int? = null,
    val aperture: RemotePropHudItem? = null,
    val shutterSpeed: RemotePropHudItem? = null,
    val iso: RemotePropHudItem? = null,
    val exposureComp: RemotePropHudItem? = null,
    val focusMode: RemotePropHudItem? = null,
    val focusArea: RemotePropHudItem? = null,
    val whiteBalance: RemotePropHudItem? = null,
    val touchFocusPoint: Pair<Float, Float>? = null,
    val touchFocusLocked: Boolean? = null,
    val isHalfPressActive: Boolean = false,
    val halfPressFocusLocked: Boolean? = null,
    val activePickerPropCode: Int? = null,
)
