package com.sonycompanion.app

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.ble.SonyBleConstants
import com.sonycompanion.core.model.AppDispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    shadows = [
        SonyBleConnectorTest.FakeBluetoothDeviceShadow::class,
        SonyBleConnectorTest.FakeBluetoothGattShadow::class,
    ],
)
class SonyBleConnectorTest {

    private lateinit var app: SonyCompanionApp
    private lateinit var btManager: BluetoothManager

    @Before
    fun setUp() {
        FakeBluetoothState.reset()
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    }

    private fun testDispatchers(scope: TestScope): AppDispatchers {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        return AppDispatchers(io = dispatcher, default = dispatcher, main = dispatcher)
    }

    private fun createCameraServices(): List<BluetoothGattService> {
        val locSvc = BluetoothGattService(
            SonyBleConstants.LOCATION_SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        ).apply {
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.LOCATION_CONFIG_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.LOCATION_LOCK_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE,
                ),
            )
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.LOCATION_ENABLE_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE,
                ),
            )
        }
        val ccSvc = BluetoothGattService(
            SonyBleConstants.WIFI_HANDOVER_SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        ).apply {
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.MODEL_NAME_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.CAMERA_STATUS_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ).apply {
                    addDescriptor(
                        BluetoothGattDescriptor(
                            SonyBleConstants.CCCD_UUID,
                            BluetoothGattDescriptor.PERMISSION_WRITE,
                        ),
                    )
                },
            )
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.WIFI_ON_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE,
                ),
            )
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.WIFI_SSID_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
            addCharacteristic(
                BluetoothGattCharacteristic(
                    SonyBleConstants.WIFI_PASSWORD_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
        }
        return listOf(locSvc, ccSvc)
    }

    @Test
    fun `unbonded service discovery before pairing resets flag and rediscovers after bond`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:01")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE
        FakeBluetoothState.services = createCameraServices()

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!

            // GATT connects while device is still bonding; MTU request declines so discovery starts immediately.
            FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDING
            FakeBluetoothState.requestMtuResult = false
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            assertEquals(1, FakeBluetoothState.discoverServicesCalls)

            // First onServicesDiscovered finishes before the user confirms pairing on the camera.
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            assertEquals(BluetoothDevice.BOND_BONDING, connector.state.value.bondState)

            // User confirms pairing; bond broadcast transitions device to BOND_BONDED.
            FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
            app.sendBroadcast(
                Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                    .putExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_BONDED),
            )
            ShadowLooper.idleMainLooper()

            assertEquals(2, FakeBluetoothState.discoverServicesCalls)

            // Second onServicesDiscovered now initializes 8000DD00 (Location) and 8000CC00 (Camera Control).
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            advanceUntilIdle()

            assertTrue(connector.state.value.isLocationReady)
            assertEquals("ILCE-6700", connector.state.value.cameraModel)
            assertTrue(FakeBluetoothState.readUuids.contains(SonyBleConstants.LOCATION_CONFIG_CHAR_UUID))
            assertTrue(FakeBluetoothState.writeUuids.contains(SonyBleConstants.LOCATION_ENABLE_CHAR_UUID))
            assertTrue(FakeBluetoothState.readUuids.contains(SonyBleConstants.MODEL_NAME_CHAR_UUID))
        } finally {
            connector.release()
        }
    }

    @Test
    fun `unbonded onServicesDiscovered checks bond before missing location service and handles race`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:02")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE
        FakeBluetoothState.services = emptyList()

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!

            FakeBluetoothState.requestMtuResult = false
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            assertEquals(1, FakeBluetoothState.discoverServicesCalls)

            // Simulate bond confirming while the first discovery is still in flight (stale unbonded read inside callback).
            FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
            app.sendBroadcast(
                Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                    .putExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_BONDED),
            )
            ShadowLooper.idleMainLooper()
            assertEquals(1, FakeBluetoothState.discoverServicesCalls)

            // Now stale unbonded callback finishes (with empty services): must rediscover instead of failing on missing 8000DD00.
            FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDING
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            assertEquals(2, FakeBluetoothState.discoverServicesCalls)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `discoverServices failure and non-success status allow retry`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:03")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
        FakeBluetoothState.services = createCameraServices()
        FakeBluetoothState.discoverServicesResult = false

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!

            FakeBluetoothState.requestMtuResult = false
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            assertEquals(1, FakeBluetoothState.discoverServicesCalls)

            // Retry after discoverServices() returned false succeeds once GATT accepts it.
            FakeBluetoothState.discoverServicesResult = true
            callback.onMtuChanged(gatt, 185, BluetoothGatt.GATT_SUCCESS)
            assertEquals(2, FakeBluetoothState.discoverServicesCalls)

            // Non-success discovery resets flag so a subsequent call runs again.
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_FAILURE)
            callback.onMtuChanged(gatt, 185, BluetoothGatt.GATT_SUCCESS)
            assertEquals(3, FakeBluetoothState.discoverServicesCalls)

            advanceTimeBy(100)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `wakeCameraWifi waits for isServicesReady after STATE_CONNECTED`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:04")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
        FakeBluetoothState.services = emptyList()
        FakeBluetoothState.requestMtuResult = false
        FakeBluetoothState.readOverrides[SonyBleConstants.CAMERA_STATUS_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to byteArrayOf(0x00, 0x01, 0x01, 0x02)
        FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_SSID_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to "DIRECT-A6700".toByteArray(Charsets.UTF_8)
        FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_PASSWORD_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to "pass1234".toByteArray(Charsets.UTF_8)

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!

            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            assertTrue(connector.state.value.isConnected)
            assertTrue(connector.state.value.isBonded)
            assertFalse(connector.state.value.isServicesReady)

            // Start wake BEFORE onServicesDiscovered finishes; it must wait rather than failing immediately.
            val wakeDeferred = async { connector.wakeCameraWifi(timeoutMs = 10_000L) }
            runCurrent()
            assertFalse(wakeDeferred.isCompleted)

            // Populate camera services and complete discovery.
            FakeBluetoothState.services = createCameraServices()
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            advanceUntilIdle()

            assertTrue(connector.state.value.isServicesReady)
            val result = wakeDeferred.await()
            assertTrue("Expected wake success, got: ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals("DIRECT-A6700", result.getOrThrow().ssid)
            assertEquals("pass1234", result.getOrThrow().password)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `isServicesReady is set even when 8000DD00 location service is absent`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:05")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
        FakeBluetoothState.services = emptyList()
        FakeBluetoothState.requestMtuResult = false

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!

            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            assertFalse(connector.state.value.isServicesReady)

            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            assertTrue(connector.state.value.isServicesReady)
            assertFalse(connector.state.value.isLocationReady)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `wakeCameraWifi fails cleanly if service discovery times out`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:06")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
        FakeBluetoothState.services = emptyList()
        FakeBluetoothState.requestMtuResult = false

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)

            val wakeDeferred = async { connector.wakeCameraWifi(timeoutMs = 10_000L) }
            advanceTimeBy(5_100L)
            advanceUntilIdle()

            val result = wakeDeferred.await()
            assertTrue(result.isFailure)
            assertEquals(
                "Wait for Bluetooth service discovery to finish first.",
                result.exceptionOrNull()?.message,
            )
        } finally {
            connector.release()
        }
    }

    @Test
    fun `bond cancellation broadcast closes gatt and clears connectedAddress`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:07")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            assertEquals("AA:BB:CC:DD:EE:07", connector.state.value.connectedAddress)

            FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE
            app.sendBroadcast(
                Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    .putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                    .putExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE),
            )
            ShadowLooper.idleMainLooper()

            assertNull(connector.state.value.connectedAddress)
            assertFalse(connector.state.value.isConnected)
            assertFalse(connector.state.value.isServicesReady)
            assertEquals("Pairing cancelled or removed", connector.state.value.statusMessage)
            assertEquals(1, FakeBluetoothState.closedCount)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `bond watch cleans up when bonding transitions back to BOND_NONE`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:08")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDING

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            advanceTimeBy(450L)
            runCurrent()

            FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE
            advanceTimeBy(450L)
            runCurrent()

            assertNull(connector.state.value.connectedAddress)
            assertEquals("Pairing cancelled or rejected", connector.state.value.statusMessage)
            assertEquals(1, FakeBluetoothState.closedCount)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `bond watch cleans up after timeout when device never bonds`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:09")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_NONE

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            advanceTimeBy(120 * 400L + 500L)
            runCurrent()

            assertNull(connector.state.value.connectedAddress)
            assertEquals("Pairing timed out", connector.state.value.statusMessage)
            assertEquals(1, FakeBluetoothState.closedCount)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `wakeCameraWifi fails with 0x9D hint when CC06 succeeds and CC07 fails without cache`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:11")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
        FakeBluetoothState.services = createCameraServices()
        FakeBluetoothState.requestMtuResult = false
        FakeBluetoothState.readOverrides[SonyBleConstants.CAMERA_STATUS_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to byteArrayOf(0x00, 0x01, 0x01, 0x02)
        FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_SSID_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to "DIRECT-A6700".toByteArray(Charsets.UTF_8)
        FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_PASSWORD_CHAR_UUID] =
            0x9D to byteArrayOf()

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            advanceUntilIdle()

            val result = connector.wakeCameraWifi(timeoutMs = 10_000L)
            assertTrue(result.isFailure)
            assertTrue(
                "Expected 0x9D hint, got: ${result.exceptionOrNull()?.message}",
                result.exceptionOrNull()?.message?.contains("0x9D") == true,
            )
            assertNull(connector.state.value.wifiHotspotPassword)
        } finally {
            connector.release()
        }
    }

    @Test
    fun `wakeCameraWifi falls back to cached password when CC07 fails for matching SSID`() = runTest {
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:12")
        FakeBluetoothState.bondState = BluetoothDevice.BOND_BONDED
        FakeBluetoothState.services = createCameraServices()
        FakeBluetoothState.requestMtuResult = false
        FakeBluetoothState.readOverrides[SonyBleConstants.CAMERA_STATUS_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to byteArrayOf(0x00, 0x01, 0x01, 0x02)
        FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_SSID_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to "DIRECT-A6700".toByteArray(Charsets.UTF_8)
        FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_PASSWORD_CHAR_UUID] =
            BluetoothGatt.GATT_SUCCESS to "cachedPass".toByteArray(Charsets.UTF_8)

        val connector = SonyBleConnector(app, dispatchers = testDispatchers(this))
        try {
            connector.pairAndConnect(device, "ILCE-6700", autoConnect = false)
            val callback = FakeBluetoothState.lastCallback!!
            val gatt = FakeBluetoothState.lastGatt!!
            callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
            callback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
            advanceUntilIdle()
            assertEquals("cachedPass", connector.state.value.wifiHotspotPassword)

            // Subsequent wake fails to read CC07 (0x9D), but SSID matches cached value.
            FakeBluetoothState.readOverrides[SonyBleConstants.WIFI_PASSWORD_CHAR_UUID] = 0x9D to byteArrayOf()
            val result = connector.wakeCameraWifi(timeoutMs = 10_000L)
            assertTrue("Expected fallback success, got: ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals("DIRECT-A6700", result.getOrThrow().ssid)
            assertEquals("cachedPass", result.getOrThrow().password)
            assertEquals("cachedPass", connector.state.value.wifiHotspotPassword)
        } finally {
            connector.release()
        }
    }

    object FakeBluetoothState {
        var bondState: Int = BluetoothDevice.BOND_NONE
        var services: List<BluetoothGattService> = emptyList()
        var requestMtuResult: Boolean = false
        var lastRequestedMtu: Int? = null
        var discoverServicesResult: Boolean = true
        var discoverServicesCalls: Int = 0
        var lastCallback: BluetoothGattCallback? = null
        var lastGatt: BluetoothGatt? = null
        val readUuids = mutableListOf<UUID>()
        val writeUuids = mutableListOf<UUID>()
        val writtenPayloads = mutableMapOf<UUID, Pair<ByteArray, Int>>()
        val writtenDescriptors = mutableMapOf<UUID, ByteArray>()
        val notifiedUuids = mutableSetOf<UUID>()
        val readOverrides = mutableMapOf<UUID, Pair<Int, ByteArray>>()
        var setNotificationResult: Boolean = true
        var closedCount: Int = 0

        fun reset() {
            bondState = BluetoothDevice.BOND_NONE
            services = emptyList()
            requestMtuResult = false
            lastRequestedMtu = null
            discoverServicesResult = true
            discoverServicesCalls = 0
            lastCallback = null
            lastGatt = null
            readUuids.clear()
            writeUuids.clear()
            writtenPayloads.clear()
            writtenDescriptors.clear()
            notifiedUuids.clear()
            readOverrides.clear()
            setNotificationResult = true
            closedCount = 0
        }
    }

    @Implements(BluetoothDevice::class)
    class FakeBluetoothDeviceShadow : ShadowBluetoothDevice() {
        @RealObject
        lateinit var deviceObj: BluetoothDevice

        @Implementation
        override fun getBondState(): Int = FakeBluetoothState.bondState

        @Implementation
        override fun createBond(): Boolean = true

        @Implementation
        override fun connectGatt(
            context: Context,
            autoConnect: Boolean,
            callback: BluetoothGattCallback,
            transport: Int,
        ): BluetoothGatt {
            FakeBluetoothState.lastCallback = callback
            val gatt = Shadow.newInstanceOf(BluetoothGatt::class.java)
            val shadowGatt = Shadow.extract<FakeBluetoothGattShadow>(gatt)
            shadowGatt.deviceRef = deviceObj
            shadowGatt.callbackRef = callback
            FakeBluetoothState.lastGatt = gatt
            return gatt
        }
    }

    @Implements(BluetoothGatt::class)
    class FakeBluetoothGattShadow {
        @RealObject
        lateinit var realGatt: BluetoothGatt
        var deviceRef: BluetoothDevice? = null
        var callbackRef: BluetoothGattCallback? = null

        @Implementation
        fun getDevice(): BluetoothDevice? = deviceRef

        @Implementation
        fun requestMtu(mtu: Int): Boolean {
            FakeBluetoothState.lastRequestedMtu = mtu
            return FakeBluetoothState.requestMtuResult
        }

        @Implementation
        fun discoverServices(): Boolean {
            FakeBluetoothState.discoverServicesCalls++
            return FakeBluetoothState.discoverServicesResult
        }

        @Implementation
        fun getServices(): List<BluetoothGattService> = FakeBluetoothState.services

        @Implementation
        fun getService(uuid: UUID): BluetoothGattService? =
            FakeBluetoothState.services.firstOrNull { it.uuid == uuid }

        @Implementation
        fun readCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
            FakeBluetoothState.readUuids.add(characteristic.uuid)
            val override = FakeBluetoothState.readOverrides[characteristic.uuid]
            if (override != null) {
                callbackRef?.onCharacteristicRead(realGatt, characteristic, override.second, override.first)
                return true
            }
            val payload = when (characteristic.uuid) {
                SonyBleConstants.LOCATION_CONFIG_CHAR_UUID -> byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00)
                SonyBleConstants.MODEL_NAME_CHAR_UUID -> "ILCE-6700".toByteArray(Charsets.UTF_8)
                else -> byteArrayOf()
            }
            callbackRef?.onCharacteristicRead(realGatt, characteristic, payload, BluetoothGatt.GATT_SUCCESS)
            return true
        }

        @Implementation
        fun writeCharacteristic(
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            writeType: Int,
        ): Int {
            FakeBluetoothState.writeUuids.add(characteristic.uuid)
            FakeBluetoothState.writtenPayloads[characteristic.uuid] = value.copyOf() to writeType
            callbackRef?.onCharacteristicWrite(realGatt, characteristic, BluetoothGatt.GATT_SUCCESS)
            return 0 // BluetoothStatusCodes.SUCCESS
        }

        @Implementation
        fun writeCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
            FakeBluetoothState.writeUuids.add(characteristic.uuid)
            callbackRef?.onCharacteristicWrite(realGatt, characteristic, BluetoothGatt.GATT_SUCCESS)
            return true
        }

        @Implementation
        fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Int {
            FakeBluetoothState.writtenDescriptors[descriptor.characteristic.uuid] = value.copyOf()
            callbackRef?.onDescriptorWrite(realGatt, descriptor, BluetoothGatt.GATT_SUCCESS)
            return 0
        }

        @Implementation
        fun setCharacteristicNotification(characteristic: BluetoothGattCharacteristic, enable: Boolean): Boolean {
            if (enable) {
                FakeBluetoothState.notifiedUuids.add(characteristic.uuid)
            } else {
                FakeBluetoothState.notifiedUuids.remove(characteristic.uuid)
            }
            return FakeBluetoothState.setNotificationResult
        }

        @Implementation
        fun disconnect() = Unit

        @Implementation
        fun close() {
            FakeBluetoothState.closedCount++
        }
    }
}
