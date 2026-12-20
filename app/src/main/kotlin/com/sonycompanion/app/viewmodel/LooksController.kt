package com.sonycompanion.app.viewmodel

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.sonycompanion.app.CreativeLooksUiState
import com.sonycompanion.app.LookApplyTarget
import com.sonycompanion.core.database.CreativeLookDao
import com.sonycompanion.core.database.CreativeLookPresetEntity
import com.sonycompanion.core.database.PresetBackupCodec
import com.sonycompanion.core.database.StarterPresets
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.ptp.ApplyPresetResult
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
 * Owns Creative Look presets, starter seeding, JSON backup/restore, and camera look apply/revert/import.
 */
internal class LooksController(
    private val host: CameraSessionHost,
    private val lookDao: CreativeLookDao,
) {
    val presets: StateFlow<ImmutableList<CreativeLookPreset>> = lookDao.observeAll()
        .map { entities -> entities.map { it.toModel() }.toImmutableList() }
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    private val _state = MutableStateFlow(CreativeLooksUiState())
    val state: StateFlow<CreativeLooksUiState> = _state.asStateFlow()

    private var lookJob: Job? = null

    fun seedStarterPresetsIfNeeded() {
        host.scope.launch {
            val defaults = StarterPresets.defaults()
            val existing = lookDao.getAll()
            if (defaults.isEmpty()) {
                existing
                    .filter { it.isStarter || it.id in StarterPresets.legacyStarterIds }
                    .forEach { lookDao.deleteById(it.id) }
                return@launch
            }
            val hasLegacyStarters = existing.any { it.id in StarterPresets.legacyStarterIds }
            val starterVersion = host.preferencesStore.getStarterPresetsVersion()
            if (existing.isEmpty() || hasLegacyStarters || starterVersion < StarterPresets.CURRENT_VERSION) {
                StarterPresets.legacyStarterIds.forEach { lookDao.deleteById(it) }
                lookDao.upsertAll(defaults.map { CreativeLookPresetEntity.fromModel(it) })
                host.preferencesStore.setStarterPresetsVersion(StarterPresets.CURRENT_VERSION)
            }
        }
    }

    fun savePreset(preset: CreativeLookPreset) {
        host.scope.launch {
            lookDao.upsert(CreativeLookPresetEntity.fromModel(preset.copy(updatedAtEpochMs = System.currentTimeMillis())))
        }
    }

    fun toggleFavorite(preset: CreativeLookPreset) {
        savePreset(preset.copy(isFavorite = !preset.isFavorite))
    }

    fun deletePreset(id: String) {
        host.scope.launch {
            lookDao.deleteById(id)
        }
    }

    fun duplicatePreset(preset: CreativeLookPreset) {
        val copy = preset.copy(
            id = UUID.randomUUID().toString(),
            name = "${preset.name} (Copy)",
            isStarter = false,
            updatedAtEpochMs = System.currentTimeMillis(),
        )
        savePreset(copy)
    }

    fun setLookApplyTarget(target: LookApplyTarget) {
        _state.update { it.copy(applyTarget = target) }
    }

    fun clearLookStatus() {
        _state.update { it.copy(statusText = "") }
    }

    fun probeCreativeLookOnCamera() {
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
            if (!usbManager.hasPermission(sonyDev)) {
                _state.update { it.copy(statusText = "Waiting for USB permission…") }
                host.requestUsbPermission(usbManager, sonyDev) { probeCreativeLookOnCamera() }
                return
            }
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update { it.copy(isBusy = true, statusText = "Probing camera Creative Look properties over USB…") }
                val res = host.usbSession.probeCreativeLookProperties(sonyDev)
                _state.update {
                    it.copy(
                        isBusy = false,
                        probeText = res.getOrElse { err -> "USB probe failed: ${err.message}" },
                        statusText = if (res.isSuccess) "USB property probe complete." else "USB probe failed: ${res.exceptionOrNull()?.message}",
                    )
                }
            }
        } else {
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update { it.copy(isBusy = true, statusText = "Connecting over Wi-Fi to probe camera Creative Look properties…") }
                val config = runCatching { host.resolveWifiPtpConfig(host.awaitTransferSettings()) }.getOrElse { err ->
                    _state.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi connection failed") }
                    return@launch
                }
                val res = host.ptpIpSession.probeCreativeLookProperties(config)
                _state.update {
                    it.copy(
                        isBusy = false,
                        probeText = res.getOrElse { err -> "Wi-Fi probe (${config.host}) failed: ${err.message}" },
                        statusText = if (res.isSuccess) {
                            "Wi-Fi (${config.host}): Creative Look properties resolved."
                        } else {
                            "Wi-Fi probe (${config.host}) failed: ${res.exceptionOrNull()?.message}"
                        },
                    )
                }
            }
        }
    }

    fun applyCreativeLookPreset(preset: CreativeLookPreset) {
        val captureBaseline = _state.value.baselineCameraLook == null
        executeLookWrite(
            statusMessage = "Applying '${preset.name}'…",
            usbOp = { dev -> host.usbSession.applyCreativeLookPreset(dev, preset, captureBaseline) },
            wifiOp = { cfg -> host.ptpIpSession.applyCreativeLookPreset(cfg, preset, captureBaseline) },
            onSuccess = { hostLabel, applied ->
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = preset.id,
                        baselineCameraLook = current.baselineCameraLook ?: applied.previousCameraLook,
                        statusText = if (hostLabel != null) "$hostLabel: ${applied.summary}" else applied.summary,
                    )
                }
            },
        )
    }

    fun revertCameraLook() {
        val baseline = _state.value.baselineCameraLook ?: return
        executeLookWrite(
            statusMessage = "Reverting camera to '${baseline.name}'…",
            usbOp = { dev -> host.usbSession.applyCreativeLookPreset(dev, baseline, capturePrevious = false) },
            wifiOp = { cfg -> host.ptpIpSession.applyCreativeLookPreset(cfg, baseline, capturePrevious = false) },
            onSuccess = { hostLabel, applied ->
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = null,
                        baselineCameraLook = null,
                        statusText = (if (hostLabel != null) "$hostLabel: " else "") +
                            "Reverted to ${baseline.baseLook.code} (${applied.updatedCount} restored).",
                    )
                }
            },
        )
    }

    fun resetCreativeLookToDefaults() {
        executeLookWrite(
            statusMessage = "Resetting camera active look to Standard (ST / 0s)…",
            usbOp = { dev -> host.usbSession.resetCreativeLookToDefaults(dev) },
            wifiOp = { cfg -> host.ptpIpSession.resetCreativeLookToDefaults(cfg) },
            onSuccess = { hostLabel, applied ->
                _state.update { current ->
                    current.copy(
                        isBusy = false,
                        lastAppliedPresetId = null,
                        baselineCameraLook = null,
                        statusText = (if (hostLabel != null) "$hostLabel: " else "") +
                            "Reset camera look to default ST (${applied.updatedCount} updated).",
                    )
                }
            },
        )
    }

    fun importCreativeLookFromCamera(onLoaded: (CreativeLookPreset) -> Unit) {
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
            if (!usbManager.hasPermission(sonyDev)) {
                _state.update { it.copy(statusText = "Waiting for USB permission…") }
                host.requestUsbPermission(usbManager, sonyDev) { importCreativeLookFromCamera(onLoaded) }
                return
            }
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update { it.copy(isBusy = true, statusText = "Reading active Creative Look from camera over USB…") }
                host.usbSession.readCurrentCreativeLook(sonyDev)
                    .onSuccess { imported ->
                        _state.update {
                            it.copy(
                                isBusy = false,
                                statusText = "Loaded active camera look: ${imported.baseLook.code} (${imported.baseLook.label})",
                            )
                        }
                        onLoaded(imported)
                    }
                    .onFailure { err ->
                        _state.update { it.copy(isBusy = false, statusText = "USB import failed: ${err.message}") }
                    }
            }
        } else {
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update { it.copy(isBusy = true, statusText = "Reading active Creative Look from camera over Wi-Fi…") }
                val config = runCatching {
                    host.resolveWifiPtpConfig(host.awaitTransferSettings()) { step ->
                        _state.update { it.copy(statusText = step) }
                    }
                }.getOrElse { err ->
                    _state.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi connection failed") }
                    return@launch
                }
                host.ptpIpSession.readCurrentCreativeLook(config)
                    .onSuccess { imported ->
                        _state.update {
                            it.copy(
                                isBusy = false,
                                statusText = "Wi-Fi (${config.host}): Loaded active ${imported.baseLook.code} look.",
                            )
                        }
                        onLoaded(imported)
                    }
                    .onFailure { err ->
                        host.invalidateResolvedWifiHost()
                        _state.update { it.copy(isBusy = false, statusText = "Wi-Fi (${config.host}) import failed: ${err.message}") }
                    }
            }
        }
    }

    suspend fun exportBackupJson(): String {
        val current = lookDao.getAll().map { it.toModel() }
        val model = host.bleConnector.state.value.cameraModel
            ?: host.getConnectionSnapshot().savedCameraName
            ?: "Sony Camera"
        return PresetBackupCodec.encode(current, cameraModel = model)
    }

    fun importBackupJson(rawJson: String) {
        host.scope.launch {
            PresetBackupCodec.decode(rawJson)
                .onSuccess { bundle ->
                    lookDao.upsertAll(bundle.presets.map { CreativeLookPresetEntity.fromModel(it) })
                    host.showStatusBanner("Imported ${bundle.presets.size} Creative Look preset(s).")
                }
                .onFailure { err ->
                    host.showStatusBanner("Import failed: ${err.message}")
                }
        }
    }

    private fun executeLookWrite(
        statusMessage: String,
        usbOp: suspend (UsbDevice) -> Result<ApplyPresetResult>,
        wifiOp: suspend (WifiPtpConfig) -> Result<ApplyPresetResult>,
        onSuccess: (hostLabel: String?, result: ApplyPresetResult) -> Unit,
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
                    _state.update { it.copy(isBusy = true, statusText = statusMessage) }
                    usbOp(sonyDev)
                        .onSuccess { onSuccess("USB", it) }
                        .onFailure { err -> _state.update { it.copy(isBusy = false, statusText = "USB error: ${err.message}") } }
                }
                Unit
            }
            if (!usbManager.hasPermission(sonyDev)) {
                _state.update { it.copy(statusText = "Waiting for USB permission…") }
                host.requestUsbPermission(usbManager, sonyDev, runUsb)
                return
            }
            runUsb()
        } else {
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update { it.copy(isBusy = true, statusText = statusMessage) }
                val config = runCatching {
                    host.resolveWifiPtpConfig(host.awaitTransferSettings()) { step ->
                        _state.update { it.copy(statusText = step) }
                    }
                }.getOrElse { err ->
                    _state.update { it.copy(isBusy = false, statusText = err.message ?: "Wi-Fi discovery failed") }
                    return@launch
                }
                wifiOp(config)
                    .onSuccess { onSuccess("Wi-Fi (${config.host})", it) }
                    .onFailure { err ->
                        host.invalidateResolvedWifiHost()
                        _state.update { it.copy(isBusy = false, statusText = "Wi-Fi (${config.host}) failed: ${err.message}") }
                    }
            }
        }
    }
}
