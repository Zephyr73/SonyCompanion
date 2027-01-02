package com.sonycompanion.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import com.sonycompanion.core.ble.SonyBleConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothGatt
import org.robolectric.shadows.ShadowLocationManager
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowService
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocationSyncServiceTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var app: SonyCompanionApp
    private lateinit var shadowLocationManager: ShadowLocationManager

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = androidx.test.core.app.ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowLocationManager = shadowOf(lm)
        shadowLocationManager.setLocationEnabled(true)
        shadowLocationManager.setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
        shadowLocationManager.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        setBleState(
            app.bleConnector.state.value.copy(
                connectedAddress = "AA:BB:CC:DD:EE:FF",
                connectedName = "ILCE-6700",
                isConnected = true,
                isLocationReady = true,
                statusMessage = "Connected",
            ),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `granting location permission and sending ACTION_SET_GPS_ENABLED upgrades FGS and registers listener`() {
        shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()

        service.onStartCommand(startIntent(gpsEnabled = true), 0, 1)
        testDispatcher.scheduler.runCurrent()

        val initialType = service.foregroundServiceType
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, initialType)
        assertTrue(shadowLocationManager.requestLocationUpdateListeners.isEmpty())
        assertNull(getField<Job?>(service, "periodicJob"))

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        service.onStartCommand(setGpsIntent(enabled = true), 0, 2)
        testDispatcher.scheduler.runCurrent()

        val upgradedType = service.foregroundServiceType
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            upgradedType,
        )
        assertFalse(shadowLocationManager.requestLocationUpdateListeners.isEmpty())
        val periodicJob = getField<Job?>(service, "periodicJob")
        assertNotNull(periodicJob)
        assertTrue(periodicJob!!.isActive)

        controller.destroy()
    }

    @Test
    fun `ACTION_SET_GPS_ENABLED when disconnected stops cleanly without starting foreground service`() {
        setBleState(
            app.bleConnector.state.value.copy(
                connectedAddress = null,
                isConnected = false,
                isLocationReady = false,
            ),
        )
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()
        val shadowService: ShadowService = shadowOf(service)

        service.onStartCommand(setGpsIntent(enabled = true), 0, 1)

        assertTrue(shadowService.isStoppedBySelf)
        assertNull(shadowService.lastForegroundNotification)
        assertTrue(shadowLocationManager.requestLocationUpdateListeners.isEmpty())

        controller.destroy()
    }

    @Test
    fun `ACTION_SET_GPS_ENABLED before ACTION_START stops cleanly without starting foreground service`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()
        val shadowService: ShadowService = shadowOf(service)

        service.onStartCommand(setGpsIntent(enabled = true), 0, 1)

        assertTrue(shadowService.isStoppedBySelf)
        assertNull(shadowService.lastForegroundNotification)
        assertTrue(shadowLocationManager.requestLocationUpdateListeners.isEmpty())
        assertNull(getField<Job?>(service, "periodicJob"))

        controller.destroy()
    }

    @Test
    fun `ACTION_SET_GPS_ENABLED re-registers listener when upgraded from coarse to fine location`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()

        service.onStartCommand(startIntent(gpsEnabled = true), 0, 1)
        testDispatcher.scheduler.runCurrent()
        assertFalse(getField<Boolean>(service, "registeredWithFineLocation"))

        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        service.onStartCommand(setGpsIntent(enabled = true), 0, 2)
        testDispatcher.scheduler.runCurrent()
        assertTrue(getField<Boolean>(service, "registeredWithFineLocation"))

        controller.destroy()
    }

    @Test
    fun `disabling location services clears cached fix stops stale pushes and updates notification`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val gatt = createLocationGatt()
        setField(app.bleConnector, "activeGatt", gatt)
        val nm: ShadowNotificationManager = shadowOf(
            app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager,
        )

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()
        service.onStartCommand(startIntent(gpsEnabled = true), 0, 1)
        testDispatcher.scheduler.runCurrent()

        val fix = Location(LocationManager.FUSED_PROVIDER).apply {
            latitude = 35.68123
            longitude = 139.76712
            accuracy = 8f
            time = System.currentTimeMillis()
        }
        val listener = getField<LocationListener>(service, "locationListener")
        listener.onLocationChanged(fix)
        testDispatcher.scheduler.runCurrent()

        assertNotNull(getField<Location?>(service, "lastLocation"))
        assertEquals("35.68123, 139.76712", app.bleConnector.state.value.lastCoordinatesText)

        // Reset observed coordinates so we can assert no further write occurs after location turns off.
        setBleState(app.bleConnector.state.value.copy(lastCoordinatesText = null))

        // Turn off phone Location Services and deliver MODE_CHANGED_ACTION.
        shadowLocationManager.setLocationEnabled(false)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_000L))
        app.sendBroadcast(Intent(LocationManager.MODE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()

        assertNull(getField<Location?>(service, "lastLocation"))
        assertNull(app.bleConnector.state.value.lastCoordinatesText)

        // Advance periodic keepalive tick and verify still no stale push.
        ShadowSystemClock.advanceBy(Duration.ofMillis(15_000L))
        testDispatcher.scheduler.advanceTimeBy(15_000L)
        testDispatcher.scheduler.runCurrent()

        assertNull(getField<Location?>(service, "lastLocation"))
        assertNull(app.bleConnector.state.value.lastCoordinatesText)
        val notifText = nm.getNotification(1001)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertNotNull(notifText)
        assertTrue("Expected 'Phone Location is off' in '$notifText'", notifText!!.contains("Phone Location is off"))

        // Also ensure incoming cached callback while disabled is ignored.
        listener.onLocationChanged(fix)
        assertNull(getField<Location?>(service, "lastLocation"))
        assertNull(app.bleConnector.state.value.lastCoordinatesText)

        controller.destroy()
    }

    @Test
    fun `periodic tick clears stale location even if MODE_CHANGED_ACTION was missed`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val gatt = createLocationGatt()
        setField(app.bleConnector, "activeGatt", gatt)

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()
        service.onStartCommand(startIntent(gpsEnabled = true), 0, 1)
        testDispatcher.scheduler.runCurrent()

        val fix = Location(LocationManager.FUSED_PROVIDER).apply {
            latitude = 35.68123
            longitude = 139.76712
            accuracy = 8f
            time = System.currentTimeMillis()
        }
        setField(service, "lastLocation", fix)
        setBleState(app.bleConnector.state.value.copy(lastCoordinatesText = null))

        // Disable Location Services without broadcasting MODE_CHANGED_ACTION.
        shadowLocationManager.setLocationEnabled(false)
        ShadowSystemClock.advanceBy(Duration.ofMillis(15_500L))
        testDispatcher.scheduler.advanceTimeBy(15_500L)
        testDispatcher.scheduler.runCurrent()

        assertNull(getField<Location?>(service, "lastLocation"))
        assertNull(app.bleConnector.state.value.lastCoordinatesText)

        controller.destroy()
    }

    @Test
    fun `auto-stop cancels throttled notification job and leaves no orphaned notification`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val nm: ShadowNotificationManager = shadowOf(
            app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager,
        )

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()
        val shadowService: ShadowService = shadowOf(service)

        service.onStartCommand(startIntent(gpsEnabled = true), 0, 1)
        testDispatcher.scheduler.runCurrent()

        // Within the 400ms throttle window, trigger a state change that schedules pendingNotifyJob.
        setBleState(
            app.bleConnector.state.value.copy(
                gpsWriteCount = 1,
                statusMessage = "Updated",
            ),
        )
        testDispatcher.scheduler.runCurrent()
        val scheduledNotify = getField<Job?>(service, "pendingNotifyJob")
        assertNotNull(scheduledNotify)
        assertTrue(scheduledNotify!!.isActive)

        // Transition connectedAddress to null to trigger auto-stop before the 400ms timer fires.
        setBleState(
            app.bleConnector.state.value.copy(
                connectedAddress = null,
                isConnected = false,
                isLocationReady = false,
            ),
        )
        testDispatcher.scheduler.runCurrent()

        assertTrue(shadowService.isStoppedBySelf)
        assertNull(getField<Job?>(service, "pendingNotifyJob"))
        assertFalse(getField<Boolean>(service, "foregroundStarted"))
        assertFalse(getField<Boolean>(service, "foregroundHasLocationType"))

        // Advance well past the 400ms throttle interval and confirm no notification is re-posted.
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_000L))
        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(nm.getNotification(1001))
        assertTrue(nm.allNotifications.isEmpty())

        // Even a direct postNotification call after stop must be ignored.
        val postMethod = LocationSyncService::class.java.getDeclaredMethod("postNotification", String::class.java)
        postMethod.isAccessible = true
        postMethod.invoke(service, "late notification")
        assertNull(nm.getNotification(1001))

        controller.destroy()
    }

    @Test
    fun `ACTION_STOP resets foreground tracking and removes notification`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val nm: ShadowNotificationManager = shadowOf(
            app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager,
        )

        val controller = Robolectric.buildService(LocationSyncService::class.java).create()
        val service = controller.get()
        val shadowService: ShadowService = shadowOf(service)

        service.onStartCommand(startIntent(gpsEnabled = true), 0, 1)
        testDispatcher.scheduler.runCurrent()
        assertTrue(getField<Boolean>(service, "foregroundStarted"))

        service.onStartCommand(
            Intent(app, LocationSyncService::class.java).setAction(LocationSyncService.ACTION_STOP),
            0,
            2,
        )
        testDispatcher.scheduler.advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(shadowService.isStoppedBySelf)
        assertFalse(getField<Boolean>(service, "foregroundStarted"))
        assertFalse(getField<Boolean>(service, "foregroundHasLocationType"))
        assertNull(nm.getNotification(1001))

        controller.destroy()
    }

    private fun createLocationGatt(): BluetoothGatt {
        val btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val device = btManager.adapter.getRemoteDevice("AA:BB:CC:DD:EE:FF")
        val gatt = ShadowBluetoothGatt.newInstance(device)
        val locService = BluetoothGattService(
            SonyBleConstants.LOCATION_SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        )
        locService.addCharacteristic(
            BluetoothGattCharacteristic(
                SonyBleConstants.LOCATION_WRITE_CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            ),
        )
        shadowOf(gatt).addDiscoverableService(locService)
        val discoverMethod = BluetoothGatt::class.java.getDeclaredMethod("discoverServices")
        discoverMethod.invoke(gatt)
        return gatt
    }

    private fun setField(target: Any, name: String, value: Any?) {
        val field = target::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(target, value)
    }

    private fun startIntent(gpsEnabled: Boolean): Intent =
        Intent(app, LocationSyncService::class.java).apply {
            action = LocationSyncService.ACTION_START
            putExtra(LocationSyncService.EXTRA_ADDRESS, "AA:BB:CC:DD:EE:FF")
            putExtra(LocationSyncService.EXTRA_NAME, "ILCE-6700")
            putExtra(LocationSyncService.EXTRA_GPS_ENABLED, gpsEnabled)
        }

    private fun setGpsIntent(enabled: Boolean): Intent =
        Intent(app, LocationSyncService::class.java).apply {
            action = LocationSyncService.ACTION_SET_GPS_ENABLED
            putExtra(LocationSyncService.EXTRA_GPS_ENABLED, enabled)
        }

    @Suppress("UNCHECKED_CAST")
    private fun setBleState(newState: com.sonycompanion.core.ble.BleConnectionState) {
        val field = app.bleConnector::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(app.bleConnector) as MutableStateFlow<com.sonycompanion.core.ble.BleConnectionState>
        flow.value = newState
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> getField(target: Any, name: String): T {
        val field = target::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(target) as T
    }
}
