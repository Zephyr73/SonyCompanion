package com.sonycompanion.app.viewmodel

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import com.sonycompanion.app.AppPermissions
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.core.ble.WifiHotspotCredentials
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal object CameraConnectionHelpers {
    fun mergeBleHotspotCredentials(
        current: TransferSettings,
        ssid: String?,
        password: String?,
    ): TransferSettings {
        val hostIp = current.wifiHostIp.trim()
        val isSharedWifi = current.wifiSsid.isBlank() &&
            hostIp.isNotEmpty() &&
            !hostIp.equals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, ignoreCase = true)
        return if (isSharedWifi) {
            current
        } else {
            current.copy(
                wifiSsid = ssid?.takeIf { it.isNotBlank() } ?: current.wifiSsid,
                wifiPassword = password?.takeIf { it.isNotBlank() } ?: current.wifiPassword,
                wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
            )
        }
    }

    fun resolveWakeWifiPassword(
        creds: WifiHotspotCredentials,
        current: TransferSettings,
    ): String? = creds.password
        .ifBlank { current.wifiPassword.takeIf { current.wifiSsid == creds.ssid }.orEmpty() }
        .takeIf { it.isNotBlank() }

    @SuppressLint("MissingPermission")
    fun findBondedSonyCamera(context: Context): Pair<String, String>? {
        if (!AppPermissions.hasBleConnectPermission(context)) return null
        val btAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return null
        val bonded = runCatching { btAdapter.bondedDevices }.getOrNull().orEmpty()
        val sonyCam = bonded.firstOrNull { isSupportedSonyCameraName(it.name) } ?: return null
        return sonyCam.address to (sonyCam.name ?: "Sony Camera")
    }

    fun isSupportedSonyCameraName(name: String?): Boolean {
        val upper = name.orEmpty().uppercase()
        return upper.startsWith("ILCE-") ||
            upper.startsWith("ILME-") ||
            upper.startsWith("ZV-") ||
            upper.startsWith("DSC-") ||
            upper.startsWith("NEX-") ||
            upper.startsWith("SLT-") ||
            upper.contains("SONY")
    }

    suspend fun requestWifiDirectNetwork(
        context: Context,
        ssid: String,
        password: String,
        onRegisterCallback: (ConnectivityManager.NetworkCallback) -> Unit,
        onNetworkAvailable: (Network) -> Unit,
        onNetworkLost: (Network) -> Unit,
        onClearCallback: (ConnectivityManager.NetworkCallback) -> Unit,
    ): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        return withTimeoutOrNull(WIFI_DIRECT_JOIN_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (cont.isActive) {
                            onNetworkAvailable(network)
                            cont.resume(network)
                        }
                    }

                    override fun onLost(network: Network) {
                        onNetworkLost(network)
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                onRegisterCallback(callback)
                cm.requestNetwork(request, callback)
                cont.invokeOnCancellation {
                    onClearCallback(callback)
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
    }

    private const val WIFI_DIRECT_JOIN_TIMEOUT_MS = 20_000L
}
