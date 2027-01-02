package com.sonycompanion.core.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.os.SystemClock
import com.sonycompanion.core.ble.BleCredentialParser.toHexPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns Sony Alpha BLE `8000CC00` Camera Control basics, CC08 Wi-Fi Direct wake/off commands,
 * CC09 status polling, and CC06/CC07/CC0C hotspot credential reading.
 */
internal class SonyBleWifiWakeController(
    private val gattQueue: BleGattQueue,
    private val state: MutableStateFlow<BleConnectionState>,
    private val hasConnectPermission: () -> Boolean,
    private val activeGattProvider: () -> BluetoothGatt?,
    private val appendWakeLog: (String) -> Unit,
) {

    @SuppressLint("MissingPermission")
    suspend fun readCameraControlBasics(gatt: BluetoothGatt) {
        val ccSvc = gatt.getService(SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID) ?: return

        ccSvc.getCharacteristic(SonyBleConstants.MODEL_NAME_CHAR_UUID)?.let { ch ->
            val (st, bytes) = gattQueue.readCharacteristic(gatt, ch, timeoutMs = 4_000L)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val model = BleCredentialParser.parseSonyCredentialString(bytes)
                if (model.isNotBlank()) state.update { it.copy(cameraModel = model) }
            }
        }
        ccSvc.getCharacteristic(SonyBleConstants.FIRMWARE_VERSION_CHAR_UUID)?.let { ch ->
            val (st, bytes) = gattQueue.readCharacteristic(gatt, ch, timeoutMs = 4_000L)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val fw = BleCredentialParser.parseSonyCredentialString(bytes)
                if (fw.isNotBlank()) state.update { it.copy(cameraFirmware = fw) }
            }
        }
        ccSvc.getCharacteristic(SonyBleConstants.CAMERA_STATUS_CHAR_UUID)?.let { ch ->
            gattQueue.enableNotifications(gatt, ch, timeoutMs = 3_500L)
            readAndParseStatusChar(gatt, ch)
        }
        ccSvc.getCharacteristic(SonyBleConstants.WIFI_SSID_CHAR_UUID)?.let { ch ->
            val (st, bytes) = gattQueue.readCharacteristic(gatt, ch, timeoutMs = 4_000L)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val ssid = BleCredentialParser.parseSonyCredentialString(bytes)
                if (ssid.isNotBlank()) state.update { it.copy(wifiHotspotSsid = ssid) }
            }
        }
        ccSvc.getCharacteristic(SonyBleConstants.WIFI_PASSWORD_CHAR_UUID)?.let { ch ->
            val (st, bytes) = gattQueue.readCharacteristic(gatt, ch, timeoutMs = 4_000L)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
                val pw = BleCredentialParser.parseSonyCredentialString(bytes)
                if (pw.isNotBlank()) state.update { it.copy(wifiHotspotPassword = pw) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun wakeCameraWifi(timeoutMs: Long = 16_000L): Result<WifiHotspotCredentials> {
        if (!hasConnectPermission()) {
            return Result.failure(SecurityException("Bluetooth Connect permission required."))
        }
        if (activeGattProvider() == null) {
            return Result.failure(IllegalStateException("Camera is not connected over Bluetooth."))
        }
        if (!state.value.isConnected || !state.value.isBonded) {
            return Result.failure(IllegalStateException("Wait for Bluetooth pairing & connection to finish first."))
        }
        if (!state.value.isServicesReady) {
            val settled = withTimeoutOrNull(timeoutMs.coerceAtMost(5_000L)) {
                state.first { it.isServicesReady || !it.isConnected || !it.isBonded }
            }
            if (settled == null || !settled.isServicesReady) {
                return Result.failure(IllegalStateException("Wait for Bluetooth service discovery to finish first."))
            }
        }
        val gatt = activeGattProvider()
            ?: return Result.failure(IllegalStateException("Camera is not connected over Bluetooth."))
        val ccSvc = gatt.getService(SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID)
            ?: return Result.failure(IllegalStateException("Camera Control BLE service (8000CC00) not available."))

        val wifiOnChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_ON_CHAR_UUID)
        val ssidChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_SSID_CHAR_UUID)
        val pwChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_PASSWORD_CHAR_UUID)
        val bssidChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_BSSID_CHAR_UUID)
        val statusChar = ccSvc.getCharacteristic(SonyBleConstants.CAMERA_STATUS_CHAR_UUID)
        val pushChar = ccSvc.getCharacteristic(SonyBleConstants.CAMERA_CONTROL_PUSH_NOTIFY_CHAR_UUID)

        if (ssidChar == null || pwChar == null) {
            return Result.failure(IllegalStateException("Camera did not expose CC06/CC07 Wi-Fi credentials characteristics."))
        }

        state.update { it.copy(isWakingWifi = true, wakeStatusText = "Subscribing to camera status…") }
        appendWakeLog("Starting BLE Wi-Fi wake sequence")

        return try {
            if (statusChar != null) {
                val notifyRes = gattQueue.enableNotifications(gatt, statusChar, timeoutMs = 3_500L)
                appendWakeLog("CC09 notify CCCD: $notifyRes")
                readAndParseStatusChar(gatt, statusChar)
            }
            if (pushChar != null) {
                val pushRes = gattQueue.enableNotifications(gatt, pushChar, timeoutMs = 3_500L)
                appendWakeLog("CC03 notify CCCD: $pushRes")
            }

            if (wifiOnChar != null) {
                if (state.value.wifiModuleState == 2) {
                    appendWakeLog("CC09 already reports Wi-Fi Launched (2); skipping CC08 write")
                } else {
                    state.update { it.copy(wakeStatusText = "Sending BLE Wi-Fi wake command…") }
                    val writeStatus = gattQueue.writeCharacteristic(gatt, wifiOnChar, byteArrayOf(0x01), timeoutMs = 4_000L)
                    appendWakeLog("Write CC08=[01] -> status=${BleCredentialParser.formatGattStatus(writeStatus)}")
                    if (writeStatus != BluetoothGatt.GATT_SUCCESS) {
                        val hint = if (writeStatus == 0x9D) {
                            "Check camera screen / Bluetooth settings (0x9D)"
                        } else {
                            "GATT ${BleCredentialParser.formatGattStatus(writeStatus)}"
                        }
                        return Result.failure(IllegalStateException("Camera rejected BLE Wi-Fi wake ($hint)"))
                    }
                }
            } else {
                appendWakeLog("CC08 missing; trying direct CC06/CC07 read")
            }

            awaitWifiApReady(gatt, statusChar, ssidChar, timeoutMs)
            readHotspotCredentials(gatt, ssidChar, pwChar, bssidChar)
        } finally {
            state.update { it.copy(isWakingWifi = false) }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun turnOffCameraWifi(): Boolean {
        if (!hasConnectPermission()) return false
        val gatt = activeGattProvider() ?: return false
        if (!state.value.isConnected || !state.value.isBonded) return false
        val ccSvc = gatt.getService(SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID) ?: return false
        val wifiOnChar = ccSvc.getCharacteristic(SonyBleConstants.WIFI_ON_CHAR_UUID) ?: return false

        val status = gattQueue.writeCharacteristic(gatt, wifiOnChar, byteArrayOf(0x00), timeoutMs = 2_000L)
        appendWakeLog("Write CC08=[00] (Wi-Fi OFF) -> status=${BleCredentialParser.formatGattStatus(status)}")
        if (status == BluetoothGatt.GATT_SUCCESS) {
            state.update { it.copy(wifiModuleState = 0) }
            return true
        }
        return false
    }

    private suspend fun awaitWifiApReady(
        gatt: BluetoothGatt,
        statusChar: BluetoothGattCharacteristic?,
        ssidChar: BluetoothGattCharacteristic,
        timeoutMs: Long,
    ) {
        state.update { it.copy(wakeStatusText = "Waiting for camera Wi-Fi hotspot to start…") }
        val deadline = SystemClock.elapsedRealtime() + (timeoutMs - 3_500L).coerceAtLeast(4_000L)
        var waitedOnce = false
        while (SystemClock.elapsedRealtime() < deadline) {
            if (state.value.wifiModuleState == 2) break
            delay(900L)
            waitedOnce = true
            if (statusChar != null) {
                readAndParseStatusChar(gatt, statusChar)
                if (state.value.wifiModuleState == 2) break
            }
            if (waitedOnce) {
                val (sStatus, sBytes) = gattQueue.readCharacteristic(gatt, ssidChar, timeoutMs = 4_000L)
                if (sStatus == BluetoothGatt.GATT_SUCCESS && sBytes != null) {
                    val probeSsid = BleCredentialParser.parseSonyCredentialString(sBytes)
                    if (probeSsid.isNotBlank()) {
                        appendWakeLog("CC06 early hit: '$probeSsid'")
                        break
                    }
                }
            }
        }
    }

    private suspend fun readHotspotCredentials(
        gatt: BluetoothGatt,
        ssidChar: BluetoothGattCharacteristic,
        pwChar: BluetoothGattCharacteristic,
        bssidChar: BluetoothGattCharacteristic?,
    ): Result<WifiHotspotCredentials> {
        state.update { it.copy(wakeStatusText = "Reading Wi-Fi name & password…") }
        var ssid = ""
        var password = ""
        var lastSsidStatus: Int? = null
        var lastPwStatus: Int? = null

        repeat(3) { attempt ->
            val (sSt, sBytes) = gattQueue.readCharacteristic(gatt, ssidChar, timeoutMs = 4_000L)
            val (pSt, pBytes) = gattQueue.readCharacteristic(gatt, pwChar, timeoutMs = 4_000L)
            lastSsidStatus = sSt
            lastPwStatus = pSt
            appendWakeLog(
                BleCredentialParser.formatCredentialReadSummary(
                    attempt = attempt,
                    ssidStatus = sSt,
                    ssidBytes = sBytes,
                    pwStatus = pSt,
                    pwBytes = pBytes,
                ),
            )
            if (sSt == BluetoothGatt.GATT_SUCCESS && sBytes != null) {
                ssid = BleCredentialParser.parseSonyCredentialString(sBytes)
            }
            if (pSt == BluetoothGatt.GATT_SUCCESS && pBytes != null) {
                password = BleCredentialParser.parseSonyCredentialString(pBytes)
            }
            if (ssid.isNotBlank() && password.isNotBlank()) return@repeat
            delay(800L)
        }

        var bssid: String? = null
        if (bssidChar != null) {
            val (bSt, bBytes) = gattQueue.readCharacteristic(gatt, bssidChar, timeoutMs = 4_000L)
            if (bSt == BluetoothGatt.GATT_SUCCESS && bBytes != null) {
                bssid = BleCredentialParser.parseBssid(bBytes)
                appendWakeLog("CC0C BSSID=${bssid ?: bBytes.toHexPreview()}")
            }
        }

        if (ssid.isBlank()) {
            val errHint = when {
                lastSsidStatus == 0x9D || lastPwStatus == 0x9D ->
                    "Camera hasn't approved Wi-Fi handoff yet (ATT 0x9D). Open PC Remote / Smartphone Connection once on your camera."
                lastSsidStatus != BluetoothGatt.GATT_SUCCESS && lastSsidStatus != null ->
                    "Reading SSID failed (${BleCredentialParser.formatGattStatus(lastSsidStatus)})."
                else ->
                    "Camera returned an empty Wi-Fi SSID after wake. Turn PC Remote ON or scan the Wi-Fi Direct QR once."
            }
            return Result.failure(IllegalStateException(errHint))
        }

        val currentState = state.value
        val cachedPassword = currentState.wifiHotspotPassword
            ?.takeIf { it.isNotBlank() && (currentState.wifiHotspotSsid == null || currentState.wifiHotspotSsid == ssid) }
        val resolvedPassword = password.ifBlank { cachedPassword.orEmpty() }
        if (resolvedPassword.isBlank()) {
            val errHint = when {
                lastPwStatus == 0x9D ->
                    "Camera hasn't approved Wi-Fi handoff yet (ATT 0x9D). Open PC Remote / Smartphone Connection once on your camera."
                lastPwStatus != BluetoothGatt.GATT_SUCCESS && lastPwStatus != null ->
                    "Reading Wi-Fi password failed (${BleCredentialParser.formatGattStatus(lastPwStatus)})."
                else ->
                    "Camera returned an empty Wi-Fi password after wake. Turn PC Remote ON or scan the Wi-Fi Direct QR once."
            }
            return Result.failure(IllegalStateException(errHint))
        }

        val creds = WifiHotspotCredentials(ssid = ssid, password = resolvedPassword, bssid = bssid)
        state.update {
            it.copy(
                wifiHotspotSsid = ssid,
                wifiHotspotPassword = resolvedPassword,
                wifiHotspotBssid = bssid ?: it.wifiHotspotBssid,
                wakeStatusText = "Camera hotspot ready: $ssid",
            )
        }
        return Result.success(creds)
    }

    private suspend fun readAndParseStatusChar(
        gatt: BluetoothGatt,
        statusChar: BluetoothGattCharacteristic,
    ) {
        val (st, bytes) = gattQueue.readCharacteristic(gatt, statusChar, timeoutMs = 4_000L)
        if (st == BluetoothGatt.GATT_SUCCESS && bytes != null) {
            appendWakeLog("CC09 read (${bytes.size}B): ${bytes.toHexPreview()}")
            val wifiState = BleCredentialParser.extractCc09WifiStatus(bytes) ?: return
            state.update { it.copy(wifiModuleState = wifiState) }
        }
    }
}
