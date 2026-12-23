package com.sonycompanion.app.di

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.ImportFormatPreference
import com.sonycompanion.app.SecretPrefsCipher
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.ptp.PtpConstants
import kotlinx.coroutines.withContext

/**
 * Abstraction over persisted app preferences and encrypted camera credentials,
 * allowing ViewModels and controllers to be tested without Android SharedPreferences or KeyStore.
 */
interface CameraPreferencesStore {
    fun loadConnectionState(): ConnectionUiState
    fun saveKnownCamera(address: String, name: String)
    fun clearSavedCamera()
    fun setAutoConnectEnabled(enabled: Boolean)
    fun setGpsSyncEnabled(enabled: Boolean)
    fun getStarterPresetsVersion(): Int
    fun setStarterPresetsVersion(version: Int)
    suspend fun loadTransferSettings(): TransferSettings
    suspend fun saveTransferSettings(settings: TransferSettings)
}

class AndroidCameraPreferencesStore(
    context: Context,
    private val dispatchers: AppDispatchers = AppDispatchers.default(),
) : CameraPreferencesStore {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences("sony_companion_prefs", Context.MODE_PRIVATE)
    }

    override fun loadConnectionState(): ConnectionUiState = ConnectionUiState(
        savedCameraAddress = prefs.getString(KEY_SAVED_ADDRESS, null),
        savedCameraName = prefs.getString(KEY_SAVED_NAME, null),
        autoConnectEnabled = prefs.getBoolean(KEY_AUTO_CONNECT, true),
        gpsSyncEnabled = prefs.getBoolean(KEY_GPS_SYNC, true),
    )

    override fun saveKnownCamera(address: String, name: String) {
        prefs.edit {
            putString(KEY_SAVED_ADDRESS, address)
            putString(KEY_SAVED_NAME, name)
        }
    }

    override fun clearSavedCamera() {
        prefs.edit {
            remove(KEY_SAVED_ADDRESS)
            remove(KEY_SAVED_NAME)
        }
    }

    override fun setAutoConnectEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_CONNECT, enabled) }
    }

    override fun setGpsSyncEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_GPS_SYNC, enabled) }
    }

    override fun getStarterPresetsVersion(): Int = prefs.getInt(KEY_STARTER_VERSION, 1)

    override fun setStarterPresetsVersion(version: Int) {
        prefs.edit { putInt(KEY_STARTER_VERSION, version) }
    }

    override suspend fun loadTransferSettings(): TransferSettings = withContext(dispatchers.io) {
        val formatName = prefs.getString(KEY_IMPORT_FORMAT, ImportFormatPreference.JPEG_AND_RAW.name)
        val format = ImportFormatPreference.entries.firstOrNull { it.name == formatName }
            ?: ImportFormatPreference.JPEG_AND_RAW
        val rawWifiPw = prefs.getString(KEY_WIFI_PASSWORD, "").orEmpty()
        val rawSshPw = prefs.getString(KEY_SSH_PASSWORD, "").orEmpty()
        val wifiPw = SecretPrefsCipher.decrypt(rawWifiPw)
        val sshPw = SecretPrefsCipher.decrypt(rawSshPw)

        // Upgrade legacy plaintext passwords off the main thread.
        if ((rawWifiPw.isNotEmpty() && !rawWifiPw.startsWith("v1:")) ||
            (rawSshPw.isNotEmpty() && !rawSshPw.startsWith("v1:"))
        ) {
            prefs.edit {
                putString(KEY_WIFI_PASSWORD, SecretPrefsCipher.encrypt(wifiPw))
                putString(KEY_SSH_PASSWORD, SecretPrefsCipher.encrypt(sshPw))
            }
        }

        TransferSettings(
            importFormat = format,
            includeVideos = prefs.getBoolean(KEY_INCLUDE_VIDEOS, true),
            wifiSsid = prefs.getString(KEY_WIFI_SSID, "").orEmpty(),
            wifiPassword = wifiPw,
            wifiHostIp = prefs.getString(KEY_WIFI_HOST_IP, PtpConstants.DEFAULT_CAMERA_DIRECT_IP)
                ?: PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
            useAccessAuthenSsh = prefs.getBoolean(KEY_USE_ACCESS_AUTHEN, true),
            sshUsername = prefs.getString(KEY_SSH_USERNAME, "").orEmpty(),
            sshPassword = sshPw,
        )
    }

    override suspend fun saveTransferSettings(settings: TransferSettings) = withContext(dispatchers.io) {
        val encWifi = SecretPrefsCipher.encrypt(settings.wifiPassword)
        val encSsh = SecretPrefsCipher.encrypt(settings.sshPassword)
        prefs.edit {
            putString(KEY_IMPORT_FORMAT, settings.importFormat.name)
            putBoolean(KEY_INCLUDE_VIDEOS, settings.includeVideos)
            putString(KEY_WIFI_SSID, settings.wifiSsid)
            putString(KEY_WIFI_PASSWORD, encWifi)
            putString(KEY_WIFI_HOST_IP, settings.wifiHostIp)
            putBoolean(KEY_USE_ACCESS_AUTHEN, settings.useAccessAuthenSsh)
            putString(KEY_SSH_USERNAME, settings.sshUsername)
            putString(KEY_SSH_PASSWORD, encSsh)
        }
    }

    companion object {
        private const val KEY_SAVED_ADDRESS = "saved_camera_address"
        private const val KEY_SAVED_NAME = "saved_camera_name"
        private const val KEY_AUTO_CONNECT = "auto_connect_ble"
        private const val KEY_GPS_SYNC = "gps_sync_enabled"
        private const val KEY_STARTER_VERSION = "starter_presets_version"
        private const val KEY_IMPORT_FORMAT = "import_format"
        private const val KEY_INCLUDE_VIDEOS = "include_videos"
        private const val KEY_WIFI_SSID = "wifi_ssid"
        private const val KEY_WIFI_PASSWORD = "wifi_password"
        private const val KEY_WIFI_HOST_IP = "wifi_host_ip"
        private const val KEY_USE_ACCESS_AUTHEN = "use_access_authen"
        private const val KEY_SSH_USERNAME = "ssh_username"
        private const val KEY_SSH_PASSWORD = "ssh_password"
    }
}
