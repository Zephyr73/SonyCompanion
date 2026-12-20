package com.sonycompanion.core.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class SonyBleAdvFlags(
    val cameraOn: Boolean = false,
    val wifiHandoverSupported: Boolean = false,
    val wifiHandoverEnabled: Boolean = false,
    val pairingModeActive: Boolean = false,
    val summary: String = "",
)

data class DiscoveredSonyBleDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val manufacturerDataHex: String,
    val advFlags: SonyBleAdvFlags = SonyBleAdvFlags(),
    val device: BluetoothDevice,
)

/**
 * Diagnostic BLE scanner filtering for Sony manufacturer advertising data (0x012D).
 */
class SonyBleScanner(private val context: Context) {

    @SuppressLint("MissingPermission")
    fun scanSonyCameras(): Flow<List<DiscoveredSonyBleDevice>> = callbackFlow {
        val missingPerm = requiredRuntimePermissions().firstOrNull { perm ->
            context.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missingPerm != null) {
            trySend(emptyList())
            close(SecurityException("Missing Bluetooth scan permission ($missingPerm)"))
            return@callbackFlow
        }

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        val scanner = adapter?.bluetoothLeScanner

        if (scanner == null || !adapter.isEnabled) {
            trySend(emptyList())
            close(IllegalStateException("Bluetooth adapter is disabled or unavailable"))
            return@callbackFlow
        }

        val found = linkedMapOf<String, DiscoveredSonyBleDevice>()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val mfgBytes = result.scanRecord?.getManufacturerSpecificData(SonyBleConstants.SONY_COMPANY_ID)
                    ?: return
                val deviceName = result.scanRecord?.deviceName
                    ?: result.device.name
                    ?: "Sony Camera"
                val hex = mfgBytes.joinToString(" ") { "%02X".format(it) }
                found[result.device.address] = DiscoveredSonyBleDevice(
                    address = result.device.address,
                    name = deviceName,
                    rssi = result.rssi,
                    manufacturerDataHex = hex,
                    advFlags = parseSonyManufacturerData(mfgBytes),
                    device = result.device,
                )
                trySend(found.values.toList())
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("BLE scan failed with code $errorCode"))
            }
        }

        val filter = ScanFilter.Builder()
            .setManufacturerData(SonyBleConstants.SONY_COMPANY_ID, byteArrayOf())
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(listOf(filter), settings, callback)
        } catch (e: SecurityException) {
            close(e)
            return@callbackFlow
        }

        awaitClose {
            runCatching { scanner.stopScan(callback) }
        }
    }

    companion object {
        fun requiredRuntimePermissions(): List<String> = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(android.Manifest.permission.BLUETOOTH_SCAN)
                add(android.Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(android.Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        /**
         * Parses Sony 0x012D manufacturer advertising TLV tags (0x21 Power/Wi-Fi, 0x22 Features/Pairing).
         * Supports both `[tag, len, bytes...]` and `[tag, 0x00, value]` Sony camera formats.
         */
        fun parseSonyManufacturerData(mfg: ByteArray): SonyBleAdvFlags {
            // Header: 03 00 <proto> 00 <model2bytes> (at least 6 bytes)
            if (mfg.size < 6) return SonyBleAdvFlags()
            var cameraOn = false
            var wifiSupported = false
            var wifiEnabled = false
            var pairingActive = false

            var i = 6
            while (i + 2 < mfg.size) {
                val tag = mfg[i].toInt() and 0xFF
                val next = mfg[i + 1].toInt() and 0xFF
                val valueByte: Int
                val step: Int
                if (next == 0x00) {
                    valueByte = mfg[i + 2].toInt() and 0xFF
                    step = 3
                } else if (i + 2 + next <= mfg.size) {
                    valueByte = mfg[i + 2].toInt() and 0xFF
                    step = 2 + next
                } else {
                    break
                }

                when (tag) {
                    0x21 -> {
                        cameraOn = (valueByte and 0x40) != 0
                        wifiSupported = (valueByte and 0x20) != 0
                        wifiEnabled = (valueByte and 0x10) != 0
                    }
                    0x22 -> {
                        pairingActive = (valueByte and 0x40) != 0
                    }
                }
                i += step
            }

            val parts = buildList {
                if (pairingActive) add("Pairing Mode")
                if (cameraOn) add("Camera On")
                if (wifiEnabled) add("Wi-Fi Active") else if (wifiSupported) add("Wi-Fi Wake Ready")
            }
            return SonyBleAdvFlags(
                cameraOn = cameraOn,
                wifiHandoverSupported = wifiSupported,
                wifiHandoverEnabled = wifiEnabled,
                pairingModeActive = pairingActive,
                summary = parts.joinToString(" • "),
            )
        }
    }
}
