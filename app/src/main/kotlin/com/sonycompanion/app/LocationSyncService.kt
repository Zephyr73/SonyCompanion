package com.sonycompanion.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.sonycompanion.core.model.AppDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Persistent foreground service that keeps Sony BLE connected and feeds phone GPS
 * coordinates to the paired Sony camera even when the app UI is closed.
 */
class LocationSyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + AppDispatchers.default().main)
    private var stateJob: Job? = null
    private var periodicJob: Job? = null
    private var lastLocation: Location? = null
    private var wasLocationReady = false
    private var gpsEnabled = true
    private var isLocationRegistered = false
    private var foregroundStarted = false
    private var foregroundHasLocationType = false
    private var registeredWithFineLocation = false
    private var isStopping = false
    private var locationManager: LocationManager? = null
    private var lastNotificationText: String? = null
    private var lastNotificationElapsedMs: Long = 0L
    private var pendingNotifyJob: Job? = null

    private val locationListener = LocationListener { loc ->
        if (!gpsEnabled || !AppPermissions.isLocationServicesEnabled(this)) return@LocationListener
        lastLocation = loc
        pushLocationIfReady(loc)
    }

    private val locationModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != LocationManager.MODE_CHANGED_ACTION) return
            val connector = (application as SonyCompanionApp).bleConnector
            if (!AppPermissions.isLocationServicesEnabled(this@LocationSyncService)) {
                lastLocation = null
                refreshNotification(connector.state.value)
            } else if (gpsEnabled && hasLocationPermission() && connector.state.value.connectedAddress != null) {
                startLocationUpdates()
                ensurePeriodicJobRunning()
                refreshNotification(connector.state.value)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ContextCompat.registerReceiver(
            this,
            locationModeReceiver,
            IntentFilter(LocationManager.MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val connector = (application as SonyCompanionApp).bleConnector
        if (intent == null && connector.state.value.connectedAddress == null) {
            stopLocationUpdates()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            isStopping = true
            stopLocationUpdates()
            periodicJob?.cancel()
            periodicJob = null
            cancelPendingNotification(removePosted = true)
            connector.disconnect()
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            foregroundHasLocationType = false
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_SET_GPS_ENABLED) {
            if (connector.state.value.connectedAddress == null || !foregroundStarted) {
                isStopping = true
                stopLocationUpdates()
                periodicJob?.cancel()
                periodicJob = null
                cancelPendingNotification(removePosted = foregroundStarted)
                if (foregroundStarted) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    foregroundStarted = false
                    foregroundHasLocationType = false
                }
                stopSelf()
                return START_NOT_STICKY
            }
            gpsEnabled = intent.getBooleanExtra(EXTRA_GPS_ENABLED, true)
            val wantLocType = gpsEnabled && hasLocationPermission()
            if (foregroundHasLocationType != wantLocType) {
                if (!startForegroundCompat(connector.state.value.statusMessage)) {
                    isStopping = true
                    stopLocationUpdates()
                    periodicJob?.cancel()
                    periodicJob = null
                    lastLocation = null
                    cancelPendingNotification(removePosted = foregroundStarted)
                    if (foregroundStarted) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        foregroundStarted = false
                        foregroundHasLocationType = false
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            if (wantLocType) {
                val hasFine = AppPermissions.hasFineLocationPermission(this)
                if (!isLocationRegistered || registeredWithFineLocation != hasFine) {
                    startLocationUpdates()
                }
                ensurePeriodicJobRunning()
            } else {
                stopLocationUpdates()
                periodicJob?.cancel()
                periodicJob = null
                lastLocation = null
            }
            refreshNotification(connector.state.value)
            return START_NOT_STICKY
        }

        val cameraAddress = intent?.getStringExtra(EXTRA_ADDRESS)
        val cameraName = intent?.getStringExtra(EXTRA_NAME) ?: "Sony Camera"
        if (intent?.hasExtra(EXTRA_GPS_ENABLED) == true) {
            gpsEnabled = intent.getBooleanExtra(EXTRA_GPS_ENABLED, true)
        }

        if (!startForegroundCompat("Connecting to $cameraName…")) {
            isStopping = true
            stopLocationUpdates()
            cancelPendingNotification(removePosted = false)
            foregroundStarted = false
            foregroundHasLocationType = false
            stopSelf()
            return START_NOT_STICKY
        }

        var connectStarted = connector.state.value.connectedAddress != null
        if (cameraAddress != null && connector.state.value.connectedAddress != cameraAddress) {
            connectStarted = connector.connectByAddress(cameraAddress, cameraName, autoConnect = true) || connectStarted
        }
        if (!connectStarted && connector.state.value.connectedAddress == null) {
            isStopping = true
            stopLocationUpdates()
            cancelPendingNotification(removePosted = true)
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            foregroundHasLocationType = false
            stopSelf()
            return START_NOT_STICKY
        }
        isStopping = false

        if (gpsEnabled && hasLocationPermission()) {
            startLocationUpdates()
            ensurePeriodicJobRunning()
        } else {
            stopLocationUpdates()
            periodicJob?.cancel()
            periodicJob = null
        }

        var sawActiveAddress = connector.state.value.connectedAddress != null
        stateJob?.cancel()
        stateJob = scope.launch {
            connector.state.collect { bleState ->
                if (bleState.connectedAddress != null) {
                    sawActiveAddress = true
                } else if (sawActiveAddress) {
                    isStopping = true
                    stopLocationUpdates()
                    periodicJob?.cancel()
                    periodicJob = null
                    cancelPendingNotification(removePosted = true)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    foregroundStarted = false
                    foregroundHasLocationType = false
                    stopSelf()
                    return@collect
                }
                if (gpsEnabled && bleState.isLocationReady && !wasLocationReady) {
                    wasLocationReady = true
                    lastLocation?.let { pushLocationIfReady(it) }
                } else if (!bleState.isLocationReady) {
                    wasLocationReady = false
                }
                refreshNotification(bleState)
            }
        }

        return START_NOT_STICKY
    }

    private fun ensurePeriodicJobRunning() {
        if (periodicJob?.isActive == true) return
        periodicJob = scope.launch {
            while (isActive && gpsEnabled) {
                delay(PERIODIC_KEEPALIVE_MS)
                if (!gpsEnabled) break
                if (!hasLocationPermission() || !AppPermissions.isLocationServicesEnabled(this@LocationSyncService)) {
                    lastLocation = null
                    refreshNotification((application as SonyCompanionApp).bleConnector.state.value)
                } else {
                    lastLocation?.let { pushLocationIfReady(it) }
                }
            }
        }
    }

    private fun refreshNotification(bleState: com.sonycompanion.core.ble.BleConnectionState) {
        if (isStopping) return
        val camLabel = bleState.connectedName ?: "Sony Camera"
        val text = when {
            !gpsEnabled && bleState.isConnected ->
                "Connected to $camLabel • Location paused"
            !gpsEnabled ->
                "Waiting for $camLabel • Location paused"
            !hasLocationPermission() ->
                "Connected to $camLabel • Location permission needed"
            !AppPermissions.isLocationServicesEnabled(this) ->
                "Connected to $camLabel • Phone Location is off"
            bleState.gpsWriteCount > 0 && lastLocation != null ->
                "Synced #${bleState.gpsWriteCount} • $camLabel (±${lastLocation!!.accuracy.toInt()}m)"
            bleState.isLocationReady && lastLocation == null ->
                "BLE ready • Waiting for phone location fix…"
            bleState.isLocationReady ->
                "Sending GPS to $camLabel…"
            else -> bleState.statusMessage
        }
        if (text == lastNotificationText) return
        val elapsed = SystemClock.elapsedRealtime() - lastNotificationElapsedMs
        if (elapsed >= MIN_NOTIFY_INTERVAL_MS) {
            pendingNotifyJob?.cancel()
            pendingNotifyJob = null
            postNotification(text)
        } else {
            pendingNotifyJob?.cancel()
            val waitMs = (MIN_NOTIFY_INTERVAL_MS - elapsed).coerceAtLeast(1L)
            pendingNotifyJob = scope.launch {
                delay(waitMs)
                if (text != lastNotificationText) {
                    postNotification(text)
                }
            }
        }
    }

    private fun postNotification(text: String) {
        if (isStopping) return
        lastNotificationText = text
        lastNotificationElapsedMs = SystemClock.elapsedRealtime()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun cancelPendingNotification(removePosted: Boolean = false) {
        pendingNotifyJob?.cancel()
        pendingNotifyJob = null
        lastNotificationText = null
        if (removePosted) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(NOTIFICATION_ID)
        }
    }

    private fun hasLocationPermission(): Boolean = AppPermissions.hasAnyLocationPermission(this)

    private fun startForegroundCompat(contentText: String): Boolean {
        val hasBlePerm = AppPermissions.hasBleConnectPermission(this)
        val hasLocPerm = gpsEnabled && hasLocationPermission()
        var serviceType = 0
        if (hasBlePerm) {
            serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        if (hasLocPerm) {
            serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        if (serviceType == 0) {
            return false
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(contentText), serviceType)
        foregroundStarted = true
        foregroundHasLocationType = hasLocPerm
        lastNotificationText = contentText
        lastNotificationElapsedMs = SystemClock.elapsedRealtime()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        val lm = locationManager ?: return
        if (isLocationRegistered) {
            stopLocationUpdates()
        }
        val allProviders = lm.allProviders
        val activeProviders = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                allProviders.contains(LocationManager.FUSED_PROVIDER) -> {
                listOf(LocationManager.FUSED_PROVIDER)
            }
            else -> listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { allProviders.contains(it) }
        }
        if (AppPermissions.isLocationServicesEnabled(this)) {
            val seedCandidates = (activeProviders + LocationManager.PASSIVE_PROVIDER)
                .distinct()
                .filter { allProviders.contains(it) }

            // Pick the freshest existing fix (within last 24h) across available providers immediately
            val nowMs = System.currentTimeMillis()
            val freshest = seedCandidates
                .mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
                .filter { nowMs - it.time <= MAX_CACHED_FIX_AGE_MS }
                .maxByOrNull { it.time }

            if (freshest != null) {
                lastLocation = freshest
                pushLocationIfReady(freshest)
            }
        }

        // Subscribe to FUSED on API 31+ (or GPS + Network on older devices) with a 5m displacement filter
        val hasFine = AppPermissions.hasFineLocationPermission(this)
        activeProviders.forEach { provider ->
            runCatching {
                lm.requestLocationUpdates(
                    provider,
                    LOCATION_MIN_INTERVAL_MS,
                    LOCATION_MIN_DISTANCE_M,
                    locationListener,
                    Looper.getMainLooper(),
                )
                isLocationRegistered = true
                registeredWithFineLocation = hasFine
            }
        }
    }

    private fun stopLocationUpdates() {
        isLocationRegistered = false
        registeredWithFineLocation = false
        runCatching { locationManager?.removeUpdates(locationListener) }
    }

    private fun pushLocationIfReady(loc: Location) {
        if (!gpsEnabled || !hasLocationPermission() || !AppPermissions.isLocationServicesEnabled(this)) return
        val connector = (application as SonyCompanionApp).bleConnector
        if (connector.state.value.isLocationReady) {
            connector.sendLocationUpdate(
                latitude = loc.latitude,
                longitude = loc.longitude,
                epochMs = System.currentTimeMillis(),
            )
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Camera GPS Link",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps GPS location synced to your paired Sony camera"
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LocationSyncService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sony_gps)
            .setContentTitle("SonyCompanion GPS")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopIntent)
            .build()
    }

    override fun onDestroy() {
        isStopping = true
        runCatching { unregisterReceiver(locationModeReceiver) }
        stopLocationUpdates()
        periodicJob?.cancel()
        periodicJob = null
        cancelPendingNotification(removePosted = true)
        foregroundStarted = false
        foregroundHasLocationType = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "sony_gps_sync"
        private const val NOTIFICATION_ID = 1001
        private const val MAX_CACHED_FIX_AGE_MS = 24L * 60 * 60 * 1000
        private const val LOCATION_MIN_INTERVAL_MS = 5_000L
        private const val LOCATION_MIN_DISTANCE_M = 5f
        private const val PERIODIC_KEEPALIVE_MS = 15_000L
        private const val MIN_NOTIFY_INTERVAL_MS = 400L
        const val ACTION_START = "com.sonycompanion.app.action.START_GPS"
        const val ACTION_STOP = "com.sonycompanion.app.action.STOP_GPS"
        const val ACTION_SET_GPS_ENABLED = "com.sonycompanion.app.action.SET_GPS_ENABLED"
        const val EXTRA_ADDRESS = "extra_address"
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_GPS_ENABLED = "extra_gps_enabled"

        fun start(context: Context, address: String?, name: String?, gpsEnabled: Boolean = true) {
            val intent = Intent(context, LocationSyncService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ADDRESS, address)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_GPS_ENABLED, gpsEnabled)
            }
            runCatching { context.startForegroundService(intent) }
                .onFailure { err ->
                    android.util.Log.w("LocationSyncService", "Failed to start foreground service", err)
                }
        }

        fun setGpsEnabled(context: Context, enabled: Boolean) {
            val intent = Intent(context, LocationSyncService::class.java).apply {
                action = ACTION_SET_GPS_ENABLED
                putExtra(EXTRA_GPS_ENABLED, enabled)
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocationSyncService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
