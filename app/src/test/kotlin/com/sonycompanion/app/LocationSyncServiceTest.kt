package com.sonycompanion.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.LocationManager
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
import org.robolectric.shadows.ShadowLocationManager
import org.robolectric.shadows.ShadowService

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
