package com.sonycompanion.core.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Serializes Android [BluetoothGatt] read, write, and CCCD descriptor operations under a single
 * coroutine [Mutex] with bounded timeouts and API-level compatibility.
 */
internal class BleGattQueue {

    private val gattMutex = Mutex()

    @Volatile
    private var inFlightOp: InFlightGattOp? = null

    private sealed interface InFlightGattOp {
        val uuid: UUID

        data class Read(
            override val uuid: UUID,
            val deferred: CompletableDeferred<Pair<Int, ByteArray?>>,
        ) : InFlightGattOp

        data class Write(
            override val uuid: UUID,
            val deferred: CompletableDeferred<Int>,
        ) : InFlightGattOp

        data class DescriptorWrite(
            override val uuid: UUID,
            val deferred: CompletableDeferred<Int>,
        ) : InFlightGattOp
    }

    @SuppressLint("MissingPermission")
    suspend fun readCharacteristic(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        timeoutMs: Long = 4_000L,
    ): Pair<Int?, ByteArray?> = gattMutex.withLock {
        val deferred = CompletableDeferred<Pair<Int, ByteArray?>>()
        inFlightOp = InFlightGattOp.Read(ch.uuid, deferred)
        val started = runCatching { gatt.readCharacteristic(ch) }.getOrDefault(false)
        if (!started) {
            inFlightOp = null
            return@withLock null to null
        }
        try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: (null to null)
        } finally {
            if ((inFlightOp as? InFlightGattOp.Read)?.deferred === deferred) {
                inFlightOp = null
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun writeCharacteristic(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        value: ByteArray,
        timeoutMs: Long = 4_000L,
    ): Int? = gattMutex.withLock {
        val deferred = CompletableDeferred<Int>()
        inFlightOp = InFlightGattOp.Write(ch.uuid, deferred)
        val started = runCatching { writeCharCompat(gatt, ch, value) }.getOrDefault(false)
        if (!started) {
            inFlightOp = null
            return@withLock null
        }
        try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            if ((inFlightOp as? InFlightGattOp.Write)?.deferred === deferred) {
                inFlightOp = null
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun enableNotifications(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        timeoutMs: Long = 3_500L,
    ): Boolean = gattMutex.withLock {
        val cccd = ch.getDescriptor(SonyBleConstants.CCCD_UUID) ?: return@withLock false
        val notifyEnabled = runCatching { gatt.setCharacteristicNotification(ch, true) }.getOrDefault(false)
        if (!notifyEnabled) return@withLock false

        val deferred = CompletableDeferred<Int>()
        inFlightOp = InFlightGattOp.DescriptorWrite(ch.uuid, deferred)
        val started = runCatching {
            writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }.getOrDefault(false)
        if (!started) {
            inFlightOp = null
            return@withLock false
        }
        return@withLock try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } == BluetoothGatt.GATT_SUCCESS
        } finally {
            if ((inFlightOp as? InFlightGattOp.DescriptorWrite)?.deferred === deferred) {
                inFlightOp = null
            }
        }
    }

    fun completeRead(uuid: UUID, status: Int, bytes: ByteArray?) {
        val op = inFlightOp as? InFlightGattOp.Read ?: return
        if (op.uuid == uuid) {
            inFlightOp = null
            op.deferred.complete(status to bytes)
        }
    }

    fun completeWrite(uuid: UUID, status: Int) {
        val op = inFlightOp as? InFlightGattOp.Write ?: return
        if (op.uuid == uuid) {
            inFlightOp = null
            op.deferred.complete(status)
        }
    }

    fun completeDescriptorWrite(uuid: UUID, status: Int) {
        val op = inFlightOp as? InFlightGattOp.DescriptorWrite ?: return
        if (op.uuid == uuid) {
            inFlightOp = null
            op.deferred.complete(status)
        }
    }

    fun failInFlight(status: Int) {
        when (val op = inFlightOp) {
            is InFlightGattOp.Read -> op.deferred.complete(status to null)
            is InFlightGattOp.Write -> op.deferred.complete(status)
            is InFlightGattOp.DescriptorWrite -> op.deferred.complete(status)
            null -> Unit
        }
        inFlightOp = null
    }

    @SuppressLint("MissingPermission")
    private fun writeCharCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = value
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }
}
