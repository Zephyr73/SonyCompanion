package com.sonycompanion.core.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns Sony Alpha BLE `8000DD00` Location Linkage initialization and throttled GPS packet writes.
 */
internal class SonyBleLocationChannel(
    private val gattQueue: BleGattQueue,
    private val state: MutableStateFlow<BleConnectionState>,
    private val scope: CoroutineScope,
    private val activeGattProvider: () -> BluetoothGatt?,
) {
    @Volatile
    private var requireTimezoneAndDst: Boolean = true
    private val isGpsWriteInFlight = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    suspend fun initialize(gatt: BluetoothGatt, locService: BluetoothGattService) {
        val configChar = locService.getCharacteristic(SonyBleConstants.LOCATION_CONFIG_CHAR_UUID)
        val lockChar = locService.getCharacteristic(SonyBleConstants.LOCATION_LOCK_CHAR_UUID)
        val enableChar = locService.getCharacteristic(SonyBleConstants.LOCATION_ENABLE_CHAR_UUID)

        if (configChar != null) {
            val (st, bytes) = gattQueue.readCharacteristic(gatt, configChar, timeoutMs = 4_000L)
            if (st == BluetoothGatt.GATT_SUCCESS && bytes != null && bytes.size >= 5) {
                requireTimezoneAndDst = (bytes[4].toInt() and 0x02) != 0
            }
        }
        if (lockChar != null) {
            gattQueue.writeCharacteristic(gatt, lockChar, byteArrayOf(0x01), timeoutMs = 4_000L)
        }
        if (enableChar != null) {
            val st = gattQueue.writeCharacteristic(gatt, enableChar, byteArrayOf(0x01), timeoutMs = 4_000L)
            if (st == BluetoothGatt.GATT_SUCCESS) {
                state.update {
                    it.copy(
                        isLocationReady = true,
                        statusMessage = "BLE Location ready — waiting for phone GPS fix…",
                    )
                }
            }
        } else {
            state.update {
                it.copy(
                    isLocationReady = true,
                    statusMessage = "BLE Location ready — waiting for phone GPS fix…",
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun sendLocationUpdate(latitude: Double, longitude: Double, epochMs: Long): Boolean {
        val gatt = activeGattProvider() ?: return false
        if (!state.value.isLocationReady) return false
        val svc = gatt.getService(SonyBleConstants.LOCATION_SERVICE_UUID) ?: return false
        val writeChar: BluetoothGattCharacteristic =
            svc.getCharacteristic(SonyBleConstants.LOCATION_WRITE_CHAR_UUID) ?: return false
        if (!isGpsWriteInFlight.compareAndSet(false, true)) return false

        val payload = SonyGpsPayloadEncoder.encode(
            latitude = latitude,
            longitude = longitude,
            epochMs = epochMs,
            includeTimezoneAndDst = requireTimezoneAndDst,
        )

        val coordText = formatCoordinates(latitude, longitude)
        state.update {
            it.copy(
                lastCoordinatesText = coordText,
                statusMessage = "Writing GPS ($coordText) to camera…",
            )
        }
        scope.launch {
            try {
                val status = gattQueue.writeCharacteristic(gatt, writeChar, payload, timeoutMs = 4_000L)
                if (activeGattProvider() !== gatt || state.value.connectedAddress == null) return@launch
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    state.update {
                        it.copy(
                            lastGpsWriteEpochMs = System.currentTimeMillis(),
                            gpsWriteCount = it.gpsWriteCount + 1,
                            statusMessage = "GPS packet ACKed (${it.lastCoordinatesText.orEmpty()})",
                        )
                    }
                } else if (status != null) {
                    state.update {
                        it.copy(
                            lastGattStatus = BleCredentialParser.formatGattStatus(status),
                            statusMessage = "GPS write failed (GATT 0x${status.toString(16)})",
                        )
                    }
                }
            } finally {
                isGpsWriteInFlight.set(false)
            }
        }
        return true
    }

    companion object {
        internal fun formatCoordinates(latitude: Double, longitude: Double): String =
            "%.5f, %.5f".format(Locale.US, latitude, longitude)
    }
}
