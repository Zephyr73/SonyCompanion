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
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.runCatchingCancellable
import com.sonycompanion.core.ptp.ApplyPictureProfileResult
import com.sonycompanion.core.ptp.ApplyPresetResult
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.SonyCreativeLookApplier
import com.sonycompanion.core.ptp.SonyPictureProfileApplier
import com.sonycompanion.core.ptp.SonyRemoteTransport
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
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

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
 * Owns both Creative Look and Picture Profile presets, JSON backup/restore, camera readiness,
 * unified blocker resolution, and apply/revert/import operations through one shared USB/Wi-Fi path.
 */
internal class LooksController(
    private val host: CameraSessionHost,
    private val lookDao: CreativeLookDao,
    private val pictureProfileDao: PictureProfileDao,
) {
    val presets: StateFlow<ImmutableList<CreativeLookPreset>> = lookDao.observeAll()
        .map { entities -> entities.map { it.toModel() }.toImmutableList() }
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    val pictureProfiles: StateFlow<ImmutableList<PictureProfilePreset>> = pictureProfileDao.observeAll()
        .map { entities -> entities.map { it.toModel() }.toImmutableList() }
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    private val _state = MutableStateFlow(CreativeLooksUiState())
    val state: StateFlow<CreativeLooksUiState> = _state.asStateFlow()

    private val statusSeq = AtomicLong(0L)
    private var lookJob: Job? = null

    private fun nextStatusSeq(): Long = statusSeq.incrementAndGet()

    private fun CreativeLooksUiState.withStatus(
        text: String,
        isError: Boolean = false,
    ): CreativeLooksUiState = copy(
        statusText = text,
        statusIsError = isError,
        statusSequence = nextStatusSeq(),
    )

    fun setActiveSection(section: LooksSection) {
        _state.update {
            it.copy(
                activeSection = section,
                activeBlocker = null,
                pendingBlockedLook = null,
                pendingBlockedProfile = null,
                statusText = "",
                statusIsError = false,
            )
        }
    }

    fun seedStarterPresetsIfNeeded() {
        host.scope.launch {
            withContext(host.dispatchers.io) {
                syncStarterPresets(
                    lookDao = lookDao,
                    preferencesStore = host.preferencesStore,
                    defaults = StarterPresets.defaults(),
                    currentVersion = StarterPresets.CURRENT_VERSION,
                )
            }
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

    // --- Shared Target / Readiness / Status ---

    fun setLookApplyTarget(target: LookApplyTarget) {
        _state.update {
            if (it.applyTarget == target) it else it.copy(applyTarget = target, cameraReadiness = null)
        }
    }

    fun invalidateCameraReadiness() {
        _state.update {
            if (it.cameraReadiness == null) it else it.copy(cameraReadiness = null)
        }
    }

    fun clearLookStatus() {
        _state.update { it.copy(statusText = "", statusIsError = false) }
    }

    fun clearBlocker() {
        _state.update {
            it.copy(
                activeBlocker = null,
                pendingBlockedLook = null,
                pendingBlockedProfile = null,
            )
        }
    }

    fun checkCameraReadiness() {
        executeRemoteTransportOp(
            usbStartMessage = "Checking camera…",
            wifiStartMessage = "Checking camera…",
            transportOp = { transport -> SonyPictureProfileApplier.inspectReadiness(transport) },
            onSuccess = { _, readiness ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        cameraReadiness = readiness,
                        statusText = "",
                        statusIsError = false,
                    )
                }
            },
        )
    }

    // --- Creative Look Camera Operations ---

    fun probeCreativeLookOnCamera() {
        executeRemoteTransportOp(
            usbStartMessage = "Probing camera…",
            wifiStartMessage = "Probing camera…",
            transportOp = SonyCreativeLookApplier::probe,
            onSuccess = { _, text ->
                _state.update {
                    it.copy(isBusy = false, probeText = text).withStatus("Probe complete")
                }
            },
            onFailure = { label, err ->
                _state.update {
                    it.copy(isBusy = false, probeText = "$label probe failed: ${err.message}")
                        .withStatus("Probe failed: ${err.message}", isError = true)
                }
            },
        )
    }

    fun applyCreativeLookPreset(preset: CreativeLookPreset) {
        val captureBaseline = _state.value.baselineCameraLook == null
        executeLookOp(
            startMessage = "Applying '${preset.name}'…",
            attemptedLook = preset,
            transportOp = { transport -> SonyCreativeLookApplier.applyPreset(transport, preset, captureBaseline) },
            onApplied = { current, applied ->
                current.copy(
                    isBusy = false,
                    lastAppliedPresetId = preset.id,
                    baselineCameraLook = current.baselineCameraLook ?: applied.previousCameraLook,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus(applied.summary)
            },
        )
    }

    fun disablePictureProfileAndRetryLook() {
        val pending = _state.value.pendingBlockedLook
        if (pending == null) {
            resetPictureProfileToOff()
            return
        }
        val captureBaseline = _state.value.baselineCameraLook == null
        executeLookOp(
            startMessage = "Switching to Creative Look…",
            attemptedLook = pending,
            transportOp = { transport ->
                SonyCreativeLookApplier.disablePictureProfileAndApply(transport, pending, captureBaseline)
            },
            onApplied = { current, applied ->
                current.copy(
                    isBusy = false,
                    lastAppliedPresetId = pending.id,
                    baselineCameraLook = current.baselineCameraLook ?: applied.previousCameraLook,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus("Picture Profile turned Off • ${applied.summary}")
            },
        )
    }

    fun revertCameraLook() {
        val baseline = _state.value.baselineCameraLook ?: return
        executeLookOp(
            startMessage = "Reverting to ${baseline.baseLook.code}…",
            transportOp = { transport ->
                SonyCreativeLookApplier.applyPreset(transport, baseline, capturePrevious = false)
            },
            onApplied = { current, _ ->
                current.copy(
                    isBusy = false,
                    lastAppliedPresetId = null,
                    baselineCameraLook = null,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus("Reverted to ${baseline.baseLook.code}")
            },
        )
    }

    fun resetCreativeLookToDefaults() {
        executeLookOp(
            startMessage = "Resetting camera look…",
            transportOp = SonyCreativeLookApplier::resetActiveLookToDefaults,
            onApplied = { current, _ ->
                current.copy(
                    isBusy = false,
                    lastAppliedPresetId = null,
                    baselineCameraLook = null,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus("Reset look to ST")
            },
        )
    }

    fun importCreativeLookFromCamera(onLoaded: (CreativeLookPreset) -> Unit) {
        executeRemoteTransportOp(
            usbStartMessage = "Reading camera look…",
            wifiStartMessage = "Reading camera look…",
            transportOp = SonyCreativeLookApplier::readCurrentLook,
            onSuccess = { _, imported ->
                _state.update {
                    it.copy(isBusy = false).withStatus("Loaded ${imported.baseLook.code} from camera")
                }
                onLoaded(imported)
            },
        )
    }

    // --- Picture Profile Camera Operations ---

    fun applyPictureProfilePreset(profile: PictureProfilePreset) {
        val captureBaseline = _state.value.baselineCameraProfile == null
        executeProfileOp(
            startMessage = "Applying '${profile.name}'…",
            attemptedProfile = profile,
            transportOp = { transport -> SonyPictureProfileApplier.applyPreset(transport, profile, captureBaseline) },
            onApplied = { current, applied ->
                current.copy(
                    isBusy = false,
                    lastAppliedProfileId = profile.id,
                    baselineCameraProfile = current.baselineCameraProfile ?: applied.previousCameraProfile,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus(applied.summary)
            },
        )
    }

    fun disableHlgStillAndRetry() {
        val pendingLook = _state.value.pendingBlockedLook
        val pendingProfile = _state.value.pendingBlockedProfile
        when {
            pendingLook != null -> {
                val captureBaseline = _state.value.baselineCameraLook == null
                executeLookOp(
                    startMessage = "Turning off HLG Still…",
                    attemptedLook = pendingLook,
                    transportOp = { transport ->
                        SonyCreativeLookApplier.disableHlgStillAndApply(transport, pendingLook, captureBaseline)
                    },
                    onApplied = { current, applied ->
                        current.copy(
                            isBusy = false,
                            lastAppliedPresetId = pendingLook.id,
                            baselineCameraLook = current.baselineCameraLook ?: applied.previousCameraLook,
                            activeBlocker = null,
                            pendingBlockedLook = null,
                            pendingBlockedProfile = null,
                        ).withStatus("HLG Still Off • ${applied.summary}")
                    },
                )
            }
            pendingProfile != null -> {
                val captureBaseline = _state.value.baselineCameraProfile == null
                executeProfileOp(
                    startMessage = "Turning off HLG Still…",
                    attemptedProfile = pendingProfile,
                    transportOp = { transport ->
                        SonyPictureProfileApplier.disableHlgStillAndApply(transport, pendingProfile, captureBaseline)
                    },
                    onApplied = { current, applied ->
                        current.copy(
                            isBusy = false,
                            lastAppliedProfileId = pendingProfile.id,
                            baselineCameraProfile = current.baselineCameraProfile ?: applied.previousCameraProfile,
                            activeBlocker = null,
                            pendingBlockedLook = null,
                            pendingBlockedProfile = null,
                        ).withStatus("HLG Still Off • ${applied.summary}")
                    },
                )
            }
            else -> disableHlgStillAndRefreshReadiness()
        }
    }

    private fun disableHlgStillAndRefreshReadiness() {
        executeRemoteTransportOp(
            usbStartMessage = "Turning off HLG Still…",
            wifiStartMessage = "Turning off HLG Still…",
            transportOp = { transport ->
                try {
                    transport.openSdioSession()
                    val props = transport.fetchAllExtProps()
                    val hlg = props.firstOrNull { it.propCode == PtpConstants.DPC_SONY_HLG_STILL_IMAGE }
                    if (hlg != null && hlg.isWritable && hlg.currentValue == PtpConstants.HLG_STILL_ON) {
                        transport.setExtPropValue(hlg.propCode, hlg.dataType, PtpConstants.HLG_STILL_OFF)
                        Thread.sleep(120)
                    }
                    SonyPictureProfileApplier.inspectReadiness(transport.fetchAllExtProps())
                } finally {
                    transport.closeSessionQuietly()
                }
            },
            onSuccess = { _, readiness ->
                _state.update {
                    it.copy(isBusy = false, cameraReadiness = readiness).withStatus("HLG Still turned Off")
                }
            },
        )
    }

    fun retryBlockedOperation() {
        val current = _state.value
        when {
            current.pendingBlockedLook != null -> applyCreativeLookPreset(current.pendingBlockedLook)
            current.pendingBlockedProfile != null -> applyPictureProfilePreset(current.pendingBlockedProfile)
        }
    }

    fun applyBlockedProfileOnSlot(newSlot: PictureProfileSlot) {
        val pending = _state.value.pendingBlockedProfile ?: return
        val updated = pending.copy(
            slot = newSlot,
            updatedAtEpochMs = System.currentTimeMillis(),
        ).clamped()
        savePictureProfile(updated)
        clearBlocker()
        applyPictureProfilePreset(updated)
    }

    fun revertCameraProfile() {
        val baseline = _state.value.baselineCameraProfile ?: return
        executeProfileOp(
            startMessage = "Reverting to ${baseline.slot.code}…",
            transportOp = { transport ->
                SonyPictureProfileApplier.applyPreset(transport, baseline, capturePrevious = false)
            },
            onApplied = { current, _ ->
                current.copy(
                    isBusy = false,
                    lastAppliedProfileId = null,
                    baselineCameraProfile = null,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus("Reverted to ${baseline.slot.code}")
            },
        )
    }

    fun resetPictureProfileToOff() {
        executeProfileOp(
            startMessage = "Turning Picture Profile Off…",
            transportOp = SonyPictureProfileApplier::resetToOff,
            onApplied = { current, _ ->
                current.copy(
                    isBusy = false,
                    lastAppliedProfileId = null,
                    baselineCameraProfile = null,
                    activeBlocker = null,
                    pendingBlockedLook = null,
                    pendingBlockedProfile = null,
                ).withStatus("Picture Profile turned Off")
            },
        )
    }

    fun importPictureProfileFromCamera(onLoaded: (PictureProfilePreset) -> Unit) {
        executeRemoteTransportOp(
            usbStartMessage = "Reading camera profile…",
            wifiStartMessage = "Reading camera profile…",
            transportOp = SonyPictureProfileApplier::readCurrentProfile,
            onSuccess = { _, imported ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        activeBlocker = null,
                        pendingBlockedLook = null,
                        pendingBlockedProfile = null,
                    ).withStatus("Loaded ${imported.slot.code} from camera")
                }
                onLoaded(imported)
            },
        )
    }

    private fun executeLookOp(
        startMessage: String,
        attemptedLook: CreativeLookPreset? = null,
        transportOp: (SonyRemoteTransport) -> ApplyPresetResult,
        onApplied: (CreativeLooksUiState, ApplyPresetResult) -> CreativeLooksUiState,
    ) {
        executeRemoteTransportOp(
            usbStartMessage = startMessage,
            wifiStartMessage = startMessage,
            transportOp = transportOp,
            onSuccess = { _, applied ->
                val blocker = applied.blocker
                _state.update { current ->
                    val withReadiness = current.copy(
                        cameraReadiness = applied.readiness ?: current.cameraReadiness,
                    )
                    if (blocker != null) {
                        withReadiness.copy(
                            isBusy = false,
                            activeBlocker = blocker,
                            pendingBlockedLook = attemptedLook,
                            pendingBlockedProfile = null,
                            statusText = "",
                            statusIsError = false,
                        )
                    } else {
                        onApplied(withReadiness, applied)
                    }
                }
            },
        )
    }

    private fun executeProfileOp(
        startMessage: String,
        attemptedProfile: PictureProfilePreset? = null,
        transportOp: (SonyRemoteTransport) -> ApplyPictureProfileResult,
        onApplied: (CreativeLooksUiState, ApplyPictureProfileResult) -> CreativeLooksUiState,
    ) {
        executeRemoteTransportOp(
            usbStartMessage = startMessage,
            wifiStartMessage = startMessage,
            transportOp = transportOp,
            onSuccess = { _, applied ->
                val blocker = applied.blocker
                _state.update { current ->
                    val withReadiness = current.copy(
                        cameraReadiness = applied.readiness ?: current.cameraReadiness,
                    )
                    if (blocker != null) {
                        withReadiness.copy(
                            isBusy = false,
                            activeBlocker = blocker,
                            pendingBlockedLook = null,
                            pendingBlockedProfile = attemptedProfile,
                            statusText = "",
                            statusIsError = false,
                        )
                    } else {
                        onApplied(withReadiness, applied)
                    }
                }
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
                    if (bundle.presets.isEmpty() && bundle.pictureProfiles.isEmpty()) {
                        host.showStatusBanner("Backup file contains no looks or picture profiles.")
                        return@onSuccess
                    }
                    if (bundle.presets.isNotEmpty()) {
                        lookDao.upsertAll(bundle.presets.map { CreativeLookPresetEntity.fromModel(it) })
                    }
                    if (bundle.pictureProfiles.isNotEmpty()) {
                        pictureProfileDao.upsertAll(bundle.pictureProfiles.map { PictureProfilePresetEntity.fromModel(it) })
                    }
                    val parts = buildList {
                        if (bundle.presets.isNotEmpty()) {
                            add("${bundle.presets.size} Creative Look(s)")
                        }
                        if (bundle.pictureProfiles.isNotEmpty()) {
                            add("${bundle.pictureProfiles.size} Picture Profile(s)")
                        }
                    }
                    host.showStatusBanner("Imported ${parts.joinToString(" and ")}.")
                }
                .onFailure { err ->
                    val message = if (err is kotlinx.serialization.SerializationException) {
                        "Import failed: file is not a valid SonyCompanion JSON backup."
                    } else {
                        "Import failed: ${err.message ?: "unable to read file"}"
                    }
                    host.showStatusBanner(message)
                }
        }
    }

    // --- Shared USB / Wi-Fi Camera Execution Helper ---

    private fun <T> executeRemoteTransportOp(
        usbStartMessage: String,
        wifiStartMessage: String,
        transportOp: (SonyRemoteTransport) -> T,
        onSuccess: (hostLabel: String, result: T) -> Unit,
        onFailure: ((hostLabel: String, error: Throwable) -> Unit)? = null,
    ) {
        executeCameraOp(
            usbStartMessage = usbStartMessage,
            wifiStartMessage = wifiStartMessage,
            usbOp = { dev -> host.usbSession.withRemoteTransport(dev, transportOp) },
            wifiOp = { cfg -> host.ptpIpSession.withRemoteTransport(cfg, transportOp) },
            onSuccess = onSuccess,
            onFailure = onFailure,
        )
    }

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
                _state.update {
                    it.withStatus("Connect your camera via USB-C in PC Remote mode.", isError = true)
                }
                return
            }
            val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
            val runUsb = {
                lookJob?.cancel()
                lookJob = host.scope.launch {
                    host.prepareExclusivePtpSession()
                    _state.update {
                        it.copy(
                            isBusy = true,
                            activeBlocker = null,
                            statusText = usbStartMessage,
                            statusIsError = false,
                        )
                    }
                    usbOp(sonyDev)
                        .onSuccess { onSuccess("USB", it) }
                        .onFailure { err ->
                            if (onFailure != null) {
                                onFailure("USB", err)
                            } else {
                                _state.update {
                                    it.copy(isBusy = false).withStatus(err.message ?: "USB error", isError = true)
                                }
                            }
                        }
                }
                Unit
            }
            if (!usbManager.hasPermission(sonyDev)) {
                _state.update { it.withStatus("Allow USB access to continue…") }
                host.requestUsbPermission(
                    usbManager = usbManager,
                    device = sonyDev,
                    onGranted = runUsb,
                    onDenied = { _state.update { it.withStatus("USB permission denied.", isError = true) } },
                )
                return
            }
            runUsb()
        } else {
            lookJob?.cancel()
            lookJob = host.scope.launch {
                host.prepareExclusivePtpSession()
                _state.update {
                    it.copy(
                        isBusy = true,
                        activeBlocker = null,
                        statusText = wifiStartMessage,
                        statusIsError = false,
                    )
                }
                val config = runCatchingCancellable {
                    host.resolveWifiPtpConfig(host.awaitTransferSettings()) { step ->
                        _state.update { it.withStatus(step) }
                    }
                }.getOrElse { err ->
                    _state.update {
                        it.copy(isBusy = false).withStatus(err.message ?: "Wi-Fi connection failed", isError = true)
                    }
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
                            _state.update {
                                it.copy(isBusy = false).withStatus(err.message ?: "Wi-Fi error", isError = true)
                            }
                        }
                    }
            }
        }
    }
}
