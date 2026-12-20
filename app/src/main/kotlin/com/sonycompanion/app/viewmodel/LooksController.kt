package com.sonycompanion.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.sonycompanion.app.CreativeLooksUiState
import com.sonycompanion.app.LookApplyTarget
import com.sonycompanion.app.LooksSection
import com.sonycompanion.app.di.CameraPreferencesStore
import com.sonycompanion.core.database.CreativeLookDao
import com.sonycompanion.core.database.CreativeLookPresetEntity
import com.sonycompanion.core.database.PictureProfileDao
import com.sonycompanion.core.database.PictureProfilePresetEntity
import com.sonycompanion.core.database.PresetBackupCodec
import com.sonycompanion.core.database.StarterPresets
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.ptp.WifiPtpConfig
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Seeds missing starter presets without ever deleting or overwriting user-saved presets.
 */
internal suspend fun syncStarterPresets(
    lookDao: CreativeLookDao,
    preferencesStore: CameraPreferencesStore,
    defaults: List<CreativeLookPreset>,
    currentVersion: Int,
) {
    if (defaults.isEmpty()) return
    val starterVersion = preferencesStore.getStarterPresetsVersion()
    if (starterVersion >= currentVersion) return
    val existingIds = lookDao.getAll().mapTo(HashSet()) { it.id }
    val missing = defaults
        .filter { it.id !in existingIds }
        .map { CreativeLookPresetEntity.fromModel(it) }
    if (missing.isNotEmpty()) {
        lookDao.insertMissing(missing)
    }
    preferencesStore.setStarterPresetsVersion(currentVersion)
}

/**
 * Owns both Creative Look and Picture Profile presets, JSON backup/restore, and camera apply/revert/import
 * operations through a single shared USB/Wi-Fi execution path.
 */
internal class LooksController(
    private val host: CameraSessionHost,
    private val lookDao: CreativeLookDao,
    private val pictureProfileDao: PictureProfileDao,
) {
    val presets: StateFlow<ImmutableList<CreativeLookPreset>> = lookDao.observeAll()
        .map { entities -> entities.map { it.toModel() }.toImmutableList() }
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    val pictureProfiles: StateFlow<List<PictureProfilePreset>> = pictureProfileDao.observeAll()
        .map { entities -> entities.map { it.toModel() } }
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _state = MutableStateFlow(CreativeLooksUiState())
    val state: StateFlow<CreativeLooksUiState> = _state.asStateFlow()

    private var lookJob: Job? = null

    fun setActiveSection(section: LooksSection) {
        _state.update { it.copy(activeSection = section, statusText = "", profileBlocker = null) }
    }

    fun seedStarterPresetsIfNeeded() {
        host.scope.launch {
            syncStarterPresets(
                lookDao = lookDao,
                preferencesStore = host.preferencesStore,
                defaults = StarterPresets.defaults(),
                currentVersion = StarterPresets.CURRENT_VERSION,
            )
        }
    }

    // --- Creative Look Library ---

    fun savePreset(preset: CreativeLookPreset) {
        host.scope.launch {
            lookDao.upsert(
                CreativeLookPresetEntity.fromModel(
                    preset.copy(
                        isStarter = false,
                        updatedAtEpochMs = System.currentTimeMillis(),
                    ),
                ),
            )
        }
    }

    fun toggleFavorite(preset: CreativeLookPreset) {
        savePreset(preset.copy(isFavorite = !preset.isFavorite))
    }

    fun deletePreset(id: String) {
        host.scope.launch { lookDao.deleteById(id) }
    }

    fun duplicatePreset(preset: CreativeLookPreset) {
        savePreset(
            preset.copy(
                id = UUID.randomUUID().toString(),
                name = "${preset.name} (Copy)",
                isStarter = false,
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    // --- Picture Profile Library ---

    fun savePictureProfile(profile: PictureProfilePreset) {
        host.scope.launch {
            pictureProfileDao.upsert(
                PictureProfilePresetEntity.fromModel(
                    profile.copy(
                        isStarter = false,
                        updatedAtEpochMs = System.currentTimeMillis(),
                    ),
                ),
            )
        }
    }

    fun togglePictureProfileFavorite(profile: PictureProfilePreset) {
        savePictureProfile(profile.copy(isFavorite = !profile.isFavorite))
    }

    fun deletePictureProfile(id: String) {
        host.scope.launch { pictureProfileDao.deleteById(id) }
    }

    fun duplicatePictureProfile(profile: PictureProfilePreset) {
        savePictureProfile(
            profile.copy(
                id = UUID.randomUUID().toString(),
                name = "${profile.name} (Copy)",
                isStarter = false,
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    // --- Shared Target / Status ---

    fun setLookApplyTarget(target: LookApplyTarget) {
        _state.update { it.copy(applyTarget = target) }
    }

    fun clearLookStatus() {
        _state.update { it.copy(statusText = "") }
    }

    fun clearProfileBlocker() {
        _state.update { it.copy(profileBlocker = null) }
    }

    // --- Creative Look Camera Operations ---

    fun probeCreativeLookOnCamera() {
        executeCameraOp(
            usbStartMessage = "Probing camera Creative Look properties over USB…",
            wifiStartMessage = "Connecting over Wi-Fi to probe camera Creative Look properties…",
            usbOp = { dev -> host.usbSession.probeCreativeLookProperties(dev) },
            wifiOp = { cfg -> host.ptpIpSession.probeCreativeLookProperties(cfg) },
            onSuccess = { hostLabel, text ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        probeText = text,
                        statusText = if (hostLabel == "USB") "USB property probe complete." else "$hostLabel: Creative Look properties resolved.",
                    )
                }
            },
            onFailure = { label, err ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        probeText = "$label probe failed: ${err.message}",
                        statusText = "$label probe failed: ${err.message}",
                    )
                }
            },
        )
    }

    fun applyCreativeLookPreset(preset: CreativeLookPreset) {
        val captureBaseline = _state.value.baselineCameraLook == null
        executeCameraOp(
            usbStartMessage = "Applying '${preset.name}'…",
            wifiStartMessage = "Applying '${preset.name}'…",
            usbOp = { dev -> host.usbSession.applyCreativeLookPreset(dev, preset, captureBaseline) },
            wifiOp = { cfg -> host.ptpIpSession.applyCreativeLookPreset(cfg, preset, captureBaseline) },
            onSuccess = { hostLabel, applied ->
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = preset.id,
                        baselineCameraLook = current.baselineCameraLook ?: applied.previousCameraLook,
                        statusText = "$hostLabel: ${applied.summary}",
                    )
                }
            },
        )
    }

    fun revertCameraLook() {
        val baseline = _state.value.baselineCameraLook ?: return
        executeCameraOp(
            usbStartMessage = "Reverting camera to '${baseline.name}'…",
            wifiStartMessage = "Reverting camera to '${baseline.name}'…",
            usbOp = { dev -> host.usbSession.applyCreativeLookPreset(dev, baseline, capturePrevious = false) },
            wifiOp = { cfg -> host.ptpIpSession.applyCreativeLookPreset(cfg, baseline, capturePrevious = false) },
            onSuccess = { hostLabel, applied ->
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = null,
                        baselineCameraLook = null,
                        statusText = "$hostLabel: Reverted to ${baseline.baseLook.code} (${applied.updatedCount} restored).",
                    )
                }
            },
        )
    }

    fun resetCreativeLookToDefaults() {
        executeCameraOp(
            usbStartMessage = "Resetting camera active look to Standard (ST / 0s)…",
            wifiStartMessage = "Resetting camera active look to Standard (ST / 0s)…",
            usbOp = { dev -> host.usbSession.resetCreativeLookToDefaults(dev) },
            wifiOp = { cfg -> host.ptpIpSession.resetCreativeLookToDefaults(cfg) },
            onSuccess = { hostLabel, applied ->
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = null,
                        baselineCameraLook = null,
                        statusText = "$hostLabel: Reset camera look to default ST (${applied.updatedCount} updated).",
                    )
                }
            },
        )
    }

    fun importCreativeLookFromCamera(onLoaded: (CreativeLookPreset) -> Unit) {
        executeCameraOp(
            usbStartMessage = "Reading active Creative Look from camera over USB…",
            wifiStartMessage = "Reading active Creative Look from camera over Wi-Fi…",
            usbOp = { dev -> host.usbSession.readCurrentCreativeLook(dev) },
            wifiOp = { cfg -> host.ptpIpSession.readCurrentCreativeLook(cfg) },
            onSuccess = { hostLabel, imported ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        statusText = if (hostLabel == "USB") {
                            "Loaded active camera look: ${imported.baseLook.code} (${imported.baseLook.label})"
                        } else {
                            "$hostLabel: Loaded active ${imported.baseLook.code} look."
                        },
                    )
                }
                onLoaded(imported)
            },
        )
    }

    // --- Picture Profile Camera Operations ---

    fun applyPictureProfilePreset(profile: PictureProfilePreset) {
        val captureBaseline = _state.value.baselineCameraProfile == null
        executeCameraOp(
            usbStartMessage = "Applying '${profile.name}' (${profile.slot.code})…",
            wifiStartMessage = "Applying '${profile.name}' (${profile.slot.code})…",
            usbOp = { dev -> host.usbSession.applyPictureProfilePreset(dev, profile, captureBaseline) },
            wifiOp = { cfg -> host.ptpIpSession.applyPictureProfilePreset(cfg, profile, captureBaseline) },
            onSuccess = { hostLabel, applied ->
                val blocker = applied.blocker
                _state.update { current ->
                    if (blocker != null) {
                        current.copy(
                            isBusy = false,
                            profileBlocker = blocker,
                            statusText = "$hostLabel: ${blocker.toSummary()}",
                        )
                    } else {
                        val noteSuffix = if (applied.infoNotes.isNotEmpty()) " • ${applied.infoNotes.first()}" else ""
                        current.copy(
                            isBusy = false,
                            lastAppliedProfileId = profile.id,
                            baselineCameraProfile = current.baselineCameraProfile ?: applied.previousCameraProfile,
                            profileBlocker = null,
                            statusText = "$hostLabel: ${applied.summary}$noteSuffix",
                        )
                    }
                }
            },
        )
    }

    fun revertCameraProfile() {
        val baseline = _state.value.baselineCameraProfile ?: return
        executeCameraOp(
            usbStartMessage = "Reverting camera to '${baseline.slot.code}'…",
            wifiStartMessage = "Reverting camera to '${baseline.slot.code}'…",
            usbOp = { dev -> host.usbSession.applyPictureProfilePreset(dev, baseline, capturePrevious = false) },
            wifiOp = { cfg -> host.ptpIpSession.applyPictureProfilePreset(cfg, baseline, capturePrevious = false) },
            onSuccess = { hostLabel, applied ->
                val blocker = applied.blocker
                _state.update { current ->
                    if (blocker != null) {
                        current.copy(
                            isBusy = false,
                            profileBlocker = blocker,
                            statusText = "$hostLabel: ${blocker.toSummary()}",
                        )
                    } else {
                        current.copy(
                            isBusy = false,
                            lastAppliedProfileId = null,
                            baselineCameraProfile = null,
                            profileBlocker = null,
                            statusText = "$hostLabel: Reverted Picture Profile to ${baseline.slot.code} (${applied.updatedCount} restored).",
                        )
                    }
                }
            },
        )
    }

    fun resetPictureProfileToOff() {
        executeCameraOp(
            usbStartMessage = "Turning Picture Profile Off (Creative Look enabled)…",
            wifiStartMessage = "Turning Picture Profile Off (Creative Look enabled)…",
            usbOp = { dev -> host.usbSession.resetPictureProfileToOff(dev) },
            wifiOp = { cfg -> host.ptpIpSession.resetPictureProfileToOff(cfg) },
            onSuccess = { hostLabel, applied ->
                val blocker = applied.blocker
                _state.update { current ->
                    if (blocker != null) {
                        current.copy(
                            isBusy = false,
                            profileBlocker = blocker,
                            statusText = "$hostLabel: ${blocker.toSummary()}",
                        )
                    } else {
                        current.copy(
                            isBusy = false,
                            lastAppliedProfileId = null,
                            baselineCameraProfile = null,
                            profileBlocker = null,
                            statusText = "$hostLabel: Turned Picture Profile Off & WB to AWB (${applied.updatedCount} updated).",
                        )
                    }
                }
            },
        )
    }

    fun importPictureProfileFromCamera(onLoaded: (PictureProfilePreset) -> Unit) {
        executeCameraOp(
            usbStartMessage = "Reading active Picture Profile from camera over USB…",
            wifiStartMessage = "Reading active Picture Profile from camera over Wi-Fi…",
            usbOp = { dev -> host.usbSession.readCurrentPictureProfile(dev) },
            wifiOp = { cfg -> host.ptpIpSession.readCurrentPictureProfile(cfg) },
            onSuccess = { hostLabel, imported ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        profileBlocker = null,
                        statusText = "$hostLabel: Loaded active Picture Profile ${imported.slot.code} (${imported.slot.label}).",
                    )
                }
                onLoaded(imported)
            },
        )
    }

    // --- Backup Export / Import ---

    suspend fun exportBackupJson(): String {
        val currentLooks = lookDao.getAll().map { it.toModel() }
        val currentProfiles = pictureProfileDao.getAll().map { it.toModel() }
        val model = host.bleConnector.state.value.cameraModel
            ?: host.getConnectionSnapshot().savedCameraName
            ?: "Sony Camera"
        return PresetBackupCodec.encode(
            presets = currentLooks,
            pictureProfiles = currentProfiles,
            cameraModel = model,
        )
    }

    fun importBackupJson(rawJson: String) {
        host.scope.launch {
            PresetBackupCodec.decode(rawJson)
                .onSuccess { bundle ->
                    if (bundle.presets.isNotEmpty()) {
                        lookDao.upsertAll(bundle.presets.map { CreativeLookPresetEntity.fromModel(it) })
                    }
                    if (bundle.pictureProfiles.isNotEmpty()) {
                        pictureProfileDao.upsertAll(bundle.pictureProfiles.map { PictureProfilePresetEntity.fromModel(it) })
                    }
                    val parts = buildList {
                        add("${bundle.presets.size} Creative Look(s)")
                        if (bundle.pictureProfiles.isNotEmpty()) {
                            add("${bundle.pictureProfiles.size} Picture Profile(s)")
                        }
                    }
                    host.showStatusBanner("Imported ${parts.joinToString(" and ")}.")
                }
                .onFailure { err ->
                    host.showStatusBanner("Import failed: ${err.message}")
                }
        }
    }

    // --- Shared USB / Wi-Fi Camera Execution Helper ---

    private fun <T> executeCameraOp(
        usbStartMessage: String,
        wifiStartMessage: String,
        usbOp: suspend (UsbDevice) -> Result<T>,
        wifiOp: suspend (WifiPtpConfig) -> Result<T>,
        onSuccess: (hostLabel: String, result: T) -> Unit,
        onFailure: ((hostLabel: String, error: Throwable) -> Unit)? = null,
    ) {
        host.closeMediaSessionIfOpen()
        val target = _state.value.applyTarget
        if (target == LookApplyTarget.USB) {
            host.refreshUsbDeviceState()
            val sonyDev = host.usbProbe.findFirstSonyDevice()
            if (sonyDev == null) {
                _state.update { it.copy(statusText = "No Sony USB device found. Connect your camera via USB-C in PC Remote mode.") }
                return
            }
            val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
            val runUsb = {
                lookJob?.cancel()
                lookJob = host.scope.launch {
                    host.prepareExclusivePtpSession()
                    _state.update { it.copy(isBusy = true, profileBlocker = null, statusText = usbStartMessage) }
                    usbOp(sonyDev)
                        .onSuccess { onSuccess("USB", it) }
                        .onFailure { err ->
                            if (onFailure != null) {
                                onFailure("USB", err)
                            } else {
                                _state.update { it.copy(isBusy = false, statusText = "USB error: ${err.message}") }
                            }
                        }
                }
                Unit
            }
            if (!usbManager.hasPermission(sonyDev)) {
                _state.update { it.copy(statusText = "Waiting for USB permission…") }
                host.requestUsbPermission(
                    usbManager = usbManager,
                    device = sonyDev,
                    onGranted = runUsb,
                    onDenied = { _state.update { it.copy(statusText = "USB permission denied.") } },
                )
                return
            }
            runUsb()
        } else {
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update { it.copy(isBusy = true, profileBlocker = null, statusText = wifiStartMessage) }
                val config = runCatching {
                    host.resolveWifiPtpConfig(host.awaitTransferSettings()) { step ->
                        _state.update { it.copy(statusText = step) }
                    }
                }.getOrElse { err ->
                    _state.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi discovery failed") }
                    return@launch
                }
                val hostLabel = "Wi-Fi (${config.host})"
                wifiOp(config)
                    .onSuccess { onSuccess(hostLabel, it) }
                    .onFailure { err ->
                        host.invalidateResolvedWifiHost()
                        if (onFailure != null) {
                            onFailure(hostLabel, err)
                        } else {
                            _state.update { it.copy(isBusy = false, statusText = "$hostLabel failed: ${err.message}") }
                        }
                    }
            }
        }
    }
}
