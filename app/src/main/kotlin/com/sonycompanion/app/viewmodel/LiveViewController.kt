package com.sonycompanion.app.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbManager
import com.sonycompanion.app.LiveViewFrameBitmap
import com.sonycompanion.app.LiveViewUiState
import com.sonycompanion.app.RemotePropHudItem
import com.sonycompanion.core.model.runCatchingCancellable
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.SonyExtPropDesc
import com.sonycompanion.core.ptp.SonyRemotePropCodec
import com.sonycompanion.core.ptp.SonyRemoteSession
import com.sonycompanion.core.ptp.SonyRemoteStatus
import com.sonycompanion.core.ptp.SonyShutterOutcome
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the persistent PC Remote Live View session, JPEG frame decoding, exposure/AF property gating,
 * Touch AF + S1 half-press actions, and tab/background auto-start/stop lifecycle.
 */
internal class LiveViewController(
    private val host: CameraSessionHost,
    private val remoteSession: SonyRemoteSession = SonyRemoteSession(host.diagnosticsRecorder),
) {
    private val _state = MutableStateFlow(LiveViewUiState())
    val state: StateFlow<LiveViewUiState> = _state.asStateFlow()

    private val _liveViewFrame = MutableStateFlow(LiveViewFrameBitmap())
    val liveViewFrame: StateFlow<LiveViewFrameBitmap> = _liveViewFrame.asStateFlow()

    private var connectJob: Job? = null
    private var touchFocusClearJob: Job? = null
    private var isLiveTabVisible: Boolean = false
    private var manuallyPausedOnTab: Boolean = false
    @Volatile
    private var activeTransportIsUsb: Boolean = false
    private val optimisticOverrides = ConcurrentHashMap<Int, Pair<Long, Long>>()
    private val optimisticVersion = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var pendingRecExpected: Boolean? = null
    @Volatile
    private var pendingRecExpiryNs: Long = 0L

    init {
        observeRemoteSession()
        observeLiveViewFrames()
    }

    private fun observeRemoteSession() {
        host.scope.launch {
            var prevStatus = SonyRemoteStatus.DISCONNECTED
            var prevRecValue: Long? = null
            var lastPropsRef: Map<Int, SonyExtPropDesc>? = null
            var lastOptimisticVersion = -1L
            var lastHalfPressActive = false
            var cachedHud: CachedHudItems? = null

            remoteSession.state.collect { remote ->
                if ((prevStatus == SonyRemoteStatus.CONNECTED || prevStatus == SonyRemoteStatus.STREAMING) &&
                    remote.status == SonyRemoteStatus.ERROR
                ) {
                    host.stopAllCameraConnections(disconnectBle = false)
                }
                prevStatus = remote.status

                val sdioLabel = remote.capabilities?.sdioProtocolVersion?.let {
                    if (it >= PtpConstants.SDIO_PROTOCOL_V3) "SDIO v3" else "SDIO v2"
                }.orEmpty()
                val props = remote.extProps
                val optVersion = optimisticVersion.get()
                val isRemoteConnected = remote.status == SonyRemoteStatus.CONNECTED || remote.status == SonyRemoteStatus.STREAMING
                if (props !== lastPropsRef || optVersion != lastOptimisticVersion ||
                    remote.isHalfPressActive != lastHalfPressActive || cachedHud == null
                ) {
                    lastPropsRef = props
                    lastOptimisticVersion = optVersion
                    lastHalfPressActive = remote.isHalfPressActive
                    val modeDesc = props[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM] ?: props[PtpConstants.DPC_SONY_EXPOSURE_MODE]
                    val modeCur = modeDesc?.currentValue
                    val cameraVideoMode = modeCur?.let { SonyRemotePropCodec.isMovieMode(it) }
                    val canSwitch = SonyRemotePropCodec.findModeSwitchTarget(modeDesc, toVideo = true) != null &&
                        SonyRemotePropCodec.findModeSwitchTarget(modeDesc, toVideo = false) != null

                    val apertureItem = buildHudItem(
                        applyOptimistic(SonyRemotePropCodec.resolveApertureProp(props)),
                        "F",
                        SonyRemotePropCodec::formatAperture,
                        modeCur,
                    )
                    val shutterItem = buildHudItem(applyOptimistic(props[PtpConstants.DPC_SONY_SHUTTER_SPEED]), "SS", SonyRemotePropCodec::formatShutterSpeed, modeCur)
                    val isoItem = buildHudItem(applyOptimistic(props[PtpConstants.DPC_SONY_ISO]), "ISO", SonyRemotePropCodec::formatIso, modeCur)
                    val evItem = buildHudItem(
                        applyOptimistic(SonyRemotePropCodec.resolveExposureCompProp(props)),
                        "EV",
                        SonyRemotePropCodec::formatExposureComp,
                        modeCur,
                    )
                    val focusModeItem = buildHudItem(
                        applyOptimistic(SonyRemotePropCodec.resolveFocusModeProp(props)),
                        "AF",
                        SonyRemotePropCodec::formatFocusMode,
                        modeCur,
                    )
                    val focusAreaItem = buildHudItem(applyOptimistic(props[PtpConstants.DPC_SONY_FOCUS_AREA]), "AREA", SonyRemotePropCodec::formatFocusArea, modeCur)
                    val wbItem = buildHudItem(applyOptimistic(props[PtpConstants.DPC_WHITE_BALANCE]), "WB", SonyRemotePropCodec::formatWhiteBalance, modeCur)

                    val editablePropCodes = listOfNotNull(
                        apertureItem,
                        shutterItem,
                        isoItem,
                        evItem,
                        focusModeItem,
                        focusAreaItem,
                        wbItem,
                    ).filter { it.isEditable }.map { it.propCode }.toSet()

                    val candidateHud = CachedHudItems(
                        modeCur = modeCur,
                        cameraVideoMode = cameraVideoMode,
                        canSwitch = canSwitch,
                        aperture = apertureItem,
                        shutterSpeed = shutterItem,
                        iso = isoItem,
                        exposureComp = evItem,
                        focusMode = focusModeItem,
                        focusArea = focusAreaItem,
                        whiteBalance = wbItem,
                        editablePropCodes = editablePropCodes,
                    )
                    val prevHud = cachedHud
                    cachedHud = when {
                        props.isEmpty() && isRemoteConnected && prevHud != null -> prevHud
                        remote.isHalfPressActive && editablePropCodes.isEmpty() &&
                            prevHud != null && prevHud.editablePropCodes.isNotEmpty() ->
                            mergeHalfPressEditability(prevHud, candidateHud)
                        else -> candidateHud
                    }
                }

                val hud = checkNotNull(cachedHud)
                val recDesc = props[PtpConstants.DPC_SONY_RECORDING_STATE]
                val battery = props[PtpConstants.DPC_SONY_BATTERY_LEVEL]?.currentValue?.toInt()?.takeIf { it in 0..100 }
                val focusInd = props[PtpConstants.DPC_SONY_FOCUS_INDICATION]?.currentValue

                if (remote.status == SonyRemoteStatus.DISCONNECTED) {
                    _liveViewFrame.value = LiveViewFrameBitmap()
                }

                _state.update { cur ->
                    val nextIsDisconnected = remote.status == SonyRemoteStatus.DISCONNECTED
                    val nextRecVal = recDesc?.currentValue
                    val recOptimisticActive = pendingRecExpected != null && System.nanoTime() < pendingRecExpiryNs
                    val nextIsRecording = when {
                        nextIsDisconnected -> {
                            prevRecValue = null
                            pendingRecExpected = null
                            false
                        }
                        nextRecVal != null && prevRecValue != null && nextRecVal != prevRecValue -> {
                            prevRecValue = nextRecVal
                            val fallback = pendingRecExpected ?: !cur.isRecording
                            pendingRecExpected = null
                            SonyRemotePropCodec.isRecordingActive(recDesc, fallback)
                        }
                        recOptimisticActive -> pendingRecExpected ?: cur.isRecording
                        nextRecVal != null && prevRecValue == null -> {
                            prevRecValue = nextRecVal
                            // Only trust initial 0xD21F if camera explicitly uses [0, 1] Not_Recording/Recording enum.
                            if (0L in recDesc.enumValues && 1L in recDesc.enumValues) {
                                nextRecVal == 1L
                            } else {
                                cur.isRecording
                            }
                        }
                        else -> cur.isRecording
                    }
                    val nextPickerCode = cur.activePickerPropCode?.takeIf {
                        !nextIsDisconnected && it in hud.editablePropCodes
                    }
                    val nextFocusLocked = when {
                        nextIsDisconnected || cur.touchFocusPoint == null -> null
                        focusInd == 2L || focusInd == 5L || focusInd == 6L -> true
                        focusInd == 1L -> false
                        else -> cur.touchFocusLocked
                    }
                    cur.copy(
                        status = remote.status,
                        isStreaming = remote.isLiveViewActive,
                        cameraModel = remote.capabilities?.cameraModel.orEmpty(),
                        transportLabel = remote.capabilities?.transportLabel.orEmpty(),
                        sdioVersionLabel = sdioLabel,
                        fps = remote.fps,
                        latencyMs = remote.latencyMs,
                        propCount = props.size,
                        statusText = remote.statusMessage,
                        errorText = remote.lastError,
                        isVideoMode = if (nextIsDisconnected) false else (hud.cameraVideoMode ?: cur.isVideoMode),
                        canSwitchMode = hud.canSwitch,
                        modeLabel = hud.modeCur?.let { SonyRemotePropCodec.formatExposureMode(it) }.orEmpty(),
                        isRecording = nextIsRecording,
                        batteryPercent = battery,
                        aperture = hud.aperture,
                        shutterSpeed = hud.shutterSpeed,
                        iso = hud.iso,
                        exposureComp = hud.exposureComp,
                        focusMode = hud.focusMode,
                        focusArea = hud.focusArea,
                        whiteBalance = hud.whiteBalance,
                        touchFocusPoint = if (nextIsDisconnected) null else cur.touchFocusPoint,
                        touchFocusLocked = nextFocusLocked,
                        isHalfPressActive = !nextIsDisconnected && remote.isHalfPressActive,
                        halfPressFocusLocked = if (nextIsDisconnected) null else remote.halfPressFocusLocked,
                        activePickerPropCode = nextPickerCode,
                    )
                }
            }
        }
    }

    private fun observeLiveViewFrames() {
        host.scope.launch(host.dispatchers.default) {
            // 3-slot ring buffer prevents RenderThread from reading a Bitmap while BitmapFactory decodes into it.
            val bitmapPool = arrayOfNulls<Bitmap>(3)
            var slot = 0
            remoteSession.liveViewFrames.collect { frame ->
                if (frame == null) {
                    _liveViewFrame.value = LiveViewFrameBitmap()
                    for (i in bitmapPool.indices) {
                        bitmapPool[i] = null
                    }
                    slot = 0
                    return@collect
                }
                val candidate = bitmapPool[slot]?.takeIf { !it.isRecycled }
                val opts = BitmapFactory.Options().apply {
                    inMutable = true
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    if (candidate != null) {
                        inBitmap = candidate
                    }
                }
                val bmp = try {
                    BitmapFactory.decodeByteArray(frame.jpegBytes, frame.jpegOffset, frame.jpegLength, opts)
                } catch (_: IllegalArgumentException) {
                    BitmapFactory.decodeByteArray(
                        frame.jpegBytes,
                        frame.jpegOffset,
                        frame.jpegLength,
                        BitmapFactory.Options().apply {
                            inMutable = true
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        },
                    )
                } ?: return@collect
                bitmapPool[slot] = bmp
                slot = (slot + 1) % 3
                _liveViewFrame.value = LiveViewFrameBitmap(
                    bitmap = bmp,
                    sequenceNumber = frame.sequenceNumber,
                )
            }
        }
    }

    fun cancelJobs() {
        connectJob?.cancel()
        connectJob = null
        _state.update { cur ->
            val isDisconnected = cur.status == SonyRemoteStatus.DISCONNECTED
            cur.copy(
                isBusy = false,
                statusText = if (isDisconnected && cur.isBusy) {
                    STANDBY_STATUS_TEXT
                } else {
                    cur.statusText
                },
            )
        }
    }

    suspend fun ensureSessionClosed() {
        activeTransportIsUsb = false
        cancelJobs()
        if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
            runCatchingCancellable { remoteSession.disconnect() }
        }
    }

    fun shutdown() {
        cancelJobs()
        touchFocusClearJob?.cancel()
        remoteSession.shutdown()
    }

    fun connectOverWifi() {
        manuallyPausedOnTab = false
        activeTransportIsUsb = false
        connectJob?.cancel()
        connectJob = host.scope.launch {
            val currentJob = currentCoroutineContext()[Job]
            try {
                host.closeMediaSessionAndWait()
                val settings = host.awaitTransferSettings()
                _state.update {
                    it.copy(
                        isBusy = true,
                        errorText = null,
                        statusText = if (settings.wifiSsid.isNotBlank()) {
                            "Joining Wi-Fi '${settings.wifiSsid}'…"
                        } else {
                            "Connecting to Sony camera on Wi-Fi (${settings.wifiHostIp.ifBlank { "auto" }})…"
                        },
                    )
                }

                val config = runCatchingCancellable {
                    host.resolveWifiPtpConfig(settings) { step ->
                        _state.update { it.copy(statusText = step) }
                    }
                }.getOrElse { err ->
                    _state.update {
                        it.copy(
                            isBusy = false,
                            errorText = err.message ?: "Wi-Fi connection failed.",
                            statusText = err.message ?: "Wi-Fi connection failed.",
                        )
                    }
                    return@launch
                }

                val connectResult = remoteSession.connect { host.ptpIpSession.openRemoteEndpoint(config) }
                if (connectResult.isSuccess) {
                    remoteSession.startLiveView()
                }
            } finally {
                if (connectJob === currentJob) {
                    connectJob = null
                    _state.update { cur ->
                        val isDisconnected = cur.status == SonyRemoteStatus.DISCONNECTED
                        cur.copy(
                            isBusy = false,
                            statusText = if (isDisconnected && cur.isBusy && cur.errorText == null) {
                                STANDBY_STATUS_TEXT
                            } else {
                                cur.statusText
                            },
                        )
                    }
                }
            }
        }
    }

    fun connectOverUsb() {
        manuallyPausedOnTab = false
        activeTransportIsUsb = true
        host.closeMediaSessionIfOpen()
        host.withUsbDevice(
            noDeviceMessage = "No Sony USB device found. Connect your camera via USB-C in PC Remote mode.",
            onUnavailable = { msg ->
                _state.update { it.copy(errorText = msg, statusText = "No Sony USB device found.") }
            },
            onRequestingPermission = {
                _state.update { it.copy(statusText = "Waiting for USB permission…") }
            },
            onPermissionDenied = {
                _state.update { it.copy(errorText = "USB permission denied.", statusText = "USB permission denied.") }
            },
            onReady = { sonyDev ->
                connectJob?.cancel()
                connectJob = host.scope.launch {
                    val currentJob = currentCoroutineContext()[Job]
                    try {
                        host.closeMediaSessionAndWait()
                        _state.update {
                            it.copy(
                                isBusy = true,
                                errorText = null,
                                statusText = "Opening USB-C PC Remote session…",
                            )
                        }
                        val connectResult = remoteSession.connect { host.usbSession.openRemoteEndpoint(sonyDev) }
                        if (connectResult.isSuccess) {
                            remoteSession.startLiveView()
                        }
                    } finally {
                        if (connectJob === currentJob) {
                            connectJob = null
                            _state.update { it.copy(isBusy = false) }
                        }
                    }
                }
            },
        )
    }

    fun disconnect() {
        manuallyPausedOnTab = true
        activeTransportIsUsb = false
        cancelJobs()
        host.scope.launch {
            remoteSession.disconnect()
            if (host.activeWifiNetwork != null && !host.hasActiveMediaSession) {
                host.releaseWifiNetwork()
            }
        }
    }

    fun onUsbDetached() {
        val isUsbSession = activeTransportIsUsb ||
            remoteSession.state.value.capabilities?.transportLabel?.startsWith("USB") == true
        if (!isUsbSession || host.usbProbe.findFirstSonyDevice() != null) return
        activeTransportIsUsb = false
        cancelJobs()
        host.scope.launch {
            if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                runCatchingCancellable { remoteSession.disconnect() }
            }
            _state.update { it.copy(errorText = "USB camera disconnected.", statusText = "USB camera disconnected.") }
        }
    }

    fun setLiveTabActive(active: Boolean) {
        isLiveTabVisible = active
        if (active) {
            maybeAutoConnect()
        } else {
            manuallyPausedOnTab = false
            cancelJobs()
            host.scope.launch {
                if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                    runCatchingCancellable { remoteSession.disconnect() }
                }
            }
        }
    }

    fun onAppBackgrounded() {
        cancelJobs()
        host.scope.launch {
            if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) {
                runCatchingCancellable { remoteSession.disconnect() }
            }
        }
    }

    fun onAppForegrounded() {
        if (isLiveTabVisible) {
            maybeAutoConnect()
        }
    }

    fun onWifiBecameAvailable() {
        if (isLiveTabVisible) {
            maybeAutoConnect()
        }
    }

    private fun maybeAutoConnect() {
        if (manuallyPausedOnTab) return
        if (remoteSession.state.value.status != SonyRemoteStatus.DISCONNECTED) return
        if (_state.value.isBusy) return
        when {
            host.hasActiveWifi -> connectOverWifi()
            host.isUsbCameraConnected -> {
                val sonyDev = host.usbProbe.findFirstSonyDevice() ?: return
                val usbManager = host.app.getSystemService(Context.USB_SERVICE) as UsbManager
                if (usbManager.hasPermission(sonyDev)) {
                    connectOverUsb()
                }
            }
        }
    }

    fun toggleGrid() {
        _state.update { it.copy(showGrid = !it.showGrid) }
    }

    fun selectPropPicker(propCode: Int?) {
        _state.update { cur ->
            val next = if (cur.activePickerPropCode == propCode) null else propCode
            cur.copy(activePickerPropCode = next)
        }
    }

    fun setPropValue(propCode: Int, dataType: Int, value: Long) {
        optimisticOverrides[propCode] = value to (System.currentTimeMillis() + 3_000L)
        optimisticVersion.incrementAndGet()
        _state.update { cur -> cur.withOptimisticPropValue(propCode, value).copy(errorText = null) }
        host.scope.launch {
            remoteSession.setProperty(propCode, dataType, value)
                .onSuccess { rc ->
                    if (rc != PtpConstants.RESP_OK) {
                        revertOptimisticProp(propCode, "Camera rejected setting (0x%04X)".format(rc))
                    }
                }
                .onFailure { err ->
                    revertOptimisticProp(propCode, err.message ?: "Failed to update setting")
                }
        }
    }

    private fun revertOptimisticProp(propCode: Int, errorMessage: String) {
        optimisticOverrides.remove(propCode)
        optimisticVersion.incrementAndGet()
        val remoteProps = remoteSession.state.value.extProps
        val modeCur = (remoteProps[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM]
            ?: remoteProps[PtpConstants.DPC_SONY_EXPOSURE_MODE])?.currentValue
        _state.update { cur ->
            val patched = when (propCode) {
                PtpConstants.DPC_SONY_F_NUMBER, PtpConstants.DPC_F_NUMBER ->
                    cur.copy(aperture = buildHudItem(SonyRemotePropCodec.resolveApertureProp(remoteProps), "F", SonyRemotePropCodec::formatAperture, modeCur) ?: cur.aperture)
                PtpConstants.DPC_SONY_SHUTTER_SPEED ->
                    cur.copy(shutterSpeed = buildHudItem(remoteProps[propCode], "SS", SonyRemotePropCodec::formatShutterSpeed, modeCur) ?: cur.shutterSpeed)
                PtpConstants.DPC_SONY_ISO ->
                    cur.copy(iso = buildHudItem(remoteProps[propCode], "ISO", SonyRemotePropCodec::formatIso, modeCur) ?: cur.iso)
                PtpConstants.DPC_EXPOSURE_COMP, PtpConstants.DPC_SONY_EXPOSURE_COMP ->
                    cur.copy(exposureComp = buildHudItem(SonyRemotePropCodec.resolveExposureCompProp(remoteProps), "EV", SonyRemotePropCodec::formatExposureComp, modeCur) ?: cur.exposureComp)
                PtpConstants.DPC_FOCUS_MODE, PtpConstants.DPC_SONY_FOCUS_MODE ->
                    cur.copy(focusMode = buildHudItem(SonyRemotePropCodec.resolveFocusModeProp(remoteProps), "AF", SonyRemotePropCodec::formatFocusMode, modeCur) ?: cur.focusMode)
                PtpConstants.DPC_SONY_FOCUS_AREA ->
                    cur.copy(focusArea = buildHudItem(remoteProps[propCode], "AREA", SonyRemotePropCodec::formatFocusArea, modeCur) ?: cur.focusArea)
                PtpConstants.DPC_WHITE_BALANCE ->
                    cur.copy(whiteBalance = buildHudItem(remoteProps[propCode], "WB", SonyRemotePropCodec::formatWhiteBalance, modeCur) ?: cur.whiteBalance)
                else -> cur
            }
            patched.copy(errorText = errorMessage)
        }
    }

    private fun applyOptimistic(desc: SonyExtPropDesc?): SonyExtPropDesc? {
        desc ?: return null
        val entry = optimisticOverrides[desc.propCode] ?: return desc
        val (targetVal, expiresAt) = entry
        val now = System.currentTimeMillis()
        if (desc.currentValue == targetVal || now >= expiresAt) {
            optimisticOverrides.remove(desc.propCode, entry)
            return desc
        }
        return desc.copy(currentValue = targetVal)
    }

    private fun LiveViewUiState.withOptimisticPropValue(propCode: Int, value: Long): LiveViewUiState {
        fun RemotePropHudItem?.patch(): RemotePropHudItem? {
            if (this == null || this.propCode != propCode) return this
            val label = options.firstOrNull { it.rawValue == value }?.label ?: return this
            return copy(currentValue = value, displayValue = label)
        }
        return copy(
            aperture = aperture.patch(),
            shutterSpeed = shutterSpeed.patch(),
            iso = iso.patch(),
            exposureComp = exposureComp.patch(),
            focusMode = focusMode.patch(),
            focusArea = focusArea.patch(),
            whiteBalance = whiteBalance.patch(),
        )
    }

    fun setPhotoVideoMode(toVideo: Boolean) {
        val props = remoteSession.state.value.extProps
        val modeDesc = props[PtpConstants.DPC_SONY_EXPOSURE_PROGRAM] ?: props[PtpConstants.DPC_SONY_EXPOSURE_MODE]
        val target = SonyRemotePropCodec.findModeSwitchTarget(modeDesc, toVideo)
        if (modeDesc != null && target != null) {
            setPropValue(modeDesc.propCode, modeDesc.dataType, target)
        } else {
            _state.update {
                it.copy(errorText = "Photo/Video mode is locked by the camera's physical dial.")
            }
        }
    }

    fun triggerHalfPressFocus() {
        host.scope.launch {
            _state.update { it.copy(isActionBusy = true, errorText = null) }
            try {
                remoteSession.toggleHalfPressFocus()
                    .onSuccess { res ->
                        if (res.responseCode != PtpConstants.RESP_OK) {
                            _state.update {
                                it.copy(errorText = "AF rejected (0x${res.responseCode.toString(16).uppercase()})")
                            }
                        }
                    }
                    .onFailure { err ->
                        _state.update { it.copy(errorText = err.message ?: "AF failed") }
                    }
            } finally {
                _state.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun triggerShutter() {
        host.scope.launch {
            _state.update { it.copy(isActionBusy = true, errorText = null) }
            try {
                remoteSession.triggerShutter()
                    .onSuccess { res ->
                        when (res.outcome) {
                            SonyShutterOutcome.CAPTURED -> Unit
                            SonyShutterOutcome.AF_NOT_LOCKED -> _state.update {
                                it.copy(errorText = "AF did not lock — photo may not have been taken")
                            }
                            SonyShutterOutcome.REJECTED -> _state.update {
                                it.copy(errorText = "Shutter rejected (0x%04X)".format(res.responseCode))
                            }
                        }
                    }
                    .onFailure { err ->
                        _state.update { it.copy(errorText = err.message ?: "Shutter trigger failed") }
                    }
            } finally {
                _state.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun toggleMovieRecording() {
        host.scope.launch {
            _state.update { it.copy(isActionBusy = true, errorText = null) }
            try {
                remoteSession.toggleMovieRecording()
                    .onSuccess { rc ->
                        if (rc == PtpConstants.RESP_OK) {
                            val expected = !_state.value.isRecording
                            pendingRecExpected = expected
                            pendingRecExpiryNs = System.nanoTime() + 2_000_000_000L
                            _state.update { it.copy(isRecording = expected) }
                        } else {
                            _state.update { it.copy(errorText = "Record toggle rejected (0x%04X)".format(rc)) }
                        }
                    }
                    .onFailure { err ->
                        _state.update { it.copy(errorText = err.message ?: "Movie record toggle failed") }
                    }
            } finally {
                _state.update { it.copy(isActionBusy = false) }
            }
        }
    }

    fun tapToFocus(normalizedX: Float, normalizedY: Float) {
        val nx = normalizedX.coerceIn(0f, 1f)
        val ny = normalizedY.coerceIn(0f, 1f)
        touchFocusClearJob?.cancel()
        _state.update { it.copy(touchFocusPoint = nx to ny, touchFocusLocked = false, errorText = null) }
        host.scope.launch {
            remoteSession.sendTouchFocus(nx, ny)
                .onSuccess { rc ->
                    if (rc != PtpConstants.RESP_OK) {
                        _state.update {
                            it.copy(
                                touchFocusPoint = null,
                                touchFocusLocked = null,
                                errorText = "Touch AF rejected (0x${rc.toString(16).uppercase()}) — check Focus Area / dial mode",
                            )
                        }
                    } else {
                        touchFocusClearJob?.cancel()
                        touchFocusClearJob = host.scope.launch {
                            delay(2_500L)
                            _state.update { it.copy(touchFocusPoint = null, touchFocusLocked = null) }
                        }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            touchFocusPoint = null,
                            touchFocusLocked = null,
                            errorText = err.message ?: "Touch focus failed",
                        )
                    }
                }
        }
    }

    private fun buildHudItem(
        desc: SonyExtPropDesc?,
        label: String,
        formatter: (Long) -> String,
        exposureModeRaw: Long? = null,
    ): RemotePropHudItem? {
        desc ?: return null
        val cur = desc.currentValue ?: return null
        val options = SonyRemotePropCodec.extractOptions(desc, formatter)
        val modeAllowsEdit = SonyRemotePropCodec.isPropertyEditableForExposureMode(desc.propCode, exposureModeRaw)
        return RemotePropHudItem(
            propCode = desc.propCode,
            label = label,
            displayValue = formatter(cur),
            isEditable = desc.isWritable && modeAllowsEdit && options.size > 1,
            dataType = desc.dataType,
            currentValue = cur,
            options = options.toImmutableList(),
        )
    }

    companion object {
        internal const val STANDBY_STATUS_TEXT = "Connect over Wi-Fi or USB-C in PC Remote mode."
    }
}

private data class CachedHudItems(
    val modeCur: Long?,
    val cameraVideoMode: Boolean?,
    val canSwitch: Boolean,
    val aperture: RemotePropHudItem?,
    val shutterSpeed: RemotePropHudItem?,
    val iso: RemotePropHudItem?,
    val exposureComp: RemotePropHudItem?,
    val focusMode: RemotePropHudItem?,
    val focusArea: RemotePropHudItem?,
    val whiteBalance: RemotePropHudItem?,
    val editablePropCodes: Set<Int>,
)

private fun mergeHalfPressEditability(prev: CachedHudItems, next: CachedHudItems): CachedHudItems {
    fun keepEditable(item: RemotePropHudItem?): RemotePropHudItem? =
        if (item != null && item.propCode in prev.editablePropCodes && item.options.size > 1) {
            item.copy(isEditable = true)
        } else {
            item
        }
    val ap = keepEditable(next.aperture)
    val ss = keepEditable(next.shutterSpeed)
    val iso = keepEditable(next.iso)
    val ev = keepEditable(next.exposureComp)
    val fm = keepEditable(next.focusMode)
    val fa = keepEditable(next.focusArea)
    val wb = keepEditable(next.whiteBalance)
    val editableCodes = listOfNotNull(ap, ss, iso, ev, fm, fa, wb)
        .filter { it.isEditable }
        .map { it.propCode }
        .toSet()
    return next.copy(
        aperture = ap,
        shutterSpeed = ss,
        iso = iso,
        exposureComp = ev,
        focusMode = fm,
        focusArea = fa,
        whiteBalance = wb,
        editablePropCodes = editableCodes,
    )
}
