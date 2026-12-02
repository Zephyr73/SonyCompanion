package com.sonycompanion.core.model

/**
 * Locally persisted pairing metadata for a Sony camera.
 */
data class PairedCamera(
    val id: String,
    val displayName: String,
    val modelName: String = "Sony Camera",
    val bleAddress: String? = null,
    val wifiSsid: String? = null,
    val lastIpAddress: String = "192.168.122.1",
    val accessAuthenEnabled: Boolean = true,
    val accessAuthenUsername: String = "",
    val accessAuthenPassword: String = "",
    val gpsSyncEnabled: Boolean = true,
)

enum class LinkStatus {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
    ERROR,
}

data class CameraConnectionSnapshot(
    val bleStatus: LinkStatus = LinkStatus.DISCONNECTED,
    val wifiStatus: LinkStatus = LinkStatus.DISCONNECTED,
    val usbStatus: LinkStatus = LinkStatus.DISCONNECTED,
    val cameraName: String? = null,
    val lastGpsSyncEpochMs: Long? = null,
    val lastGpsAccuracyMeters: Float? = null,
    val statusDetail: String = "Not connected",
)
