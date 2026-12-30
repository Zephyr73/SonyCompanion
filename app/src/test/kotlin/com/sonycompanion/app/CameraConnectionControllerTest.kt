package com.sonycompanion.app

import com.sonycompanion.app.viewmodel.CameraConnectionController
import com.sonycompanion.core.ptp.PtpConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraConnectionControllerTest {

    @Test
    fun `mergeBleHotspotCredentials preserves Shared Wi-Fi auto configuration`() {
        val autoShared = TransferSettings(
            wifiSsid = "",
            wifiPassword = "",
            wifiHostIp = "auto",
            useAccessAuthenSsh = true,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = autoShared,
            ssid = "DIRECT-SONY-6700",
            password = "secret-password",
        )
        assertEquals(autoShared, merged)
    }

    @Test
    fun `mergeBleHotspotCredentials preserves static Shared LAN IP when hotspot SSID is blank`() {
        val staticLan = TransferSettings(
            wifiSsid = "",
            wifiPassword = "",
            wifiHostIp = "192.168.1.50",
            useAccessAuthenSsh = true,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = staticLan,
            ssid = "DIRECT-SONY-6700",
            password = "secret-password",
        )
        assertEquals(staticLan, merged)
    }

    @Test
    fun `mergeBleHotspotCredentials populates credentials when default Direct AP IP has blank SSID`() {
        val defaultDirect = TransferSettings(
            wifiSsid = "",
            wifiPassword = "",
            wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = defaultDirect,
            ssid = "DIRECT-SONY-6700",
            password = "secret-password",
        )
        assertEquals("DIRECT-SONY-6700", merged.wifiSsid)
        assertEquals("secret-password", merged.wifiPassword)
        assertEquals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, merged.wifiHostIp)
    }

    @Test
    fun `mergeBleHotspotCredentials populates direct hotspot credentials and default camera IP`() {
        val direct = TransferSettings(
            wifiSsid = "DIRECT-OLD",
            wifiPassword = "old",
            wifiHostIp = "192.168.1.50",
        )
        val merged = CameraConnectionController.mergeBleHotspotCredentials(
            current = direct,
            ssid = "DIRECT-NEW-A6700",
            password = "new-pass",
        )
        assertEquals("DIRECT-NEW-A6700", merged.wifiSsid)
        assertEquals("new-pass", merged.wifiPassword)
        assertEquals(PtpConstants.DEFAULT_CAMERA_DIRECT_IP, merged.wifiHostIp)
    }

    @Test
    fun `isSupportedSonyCameraName covers Alpha ZV Cinema Line and Sony prefixes`() {
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("ILCE-6700"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("ilme-fx3"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("ZV-E10M2"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("DSC-RX100M7"))
        assertTrue(CameraConnectionController.isSupportedSonyCameraName("Sony Alpha"))
        assertFalse(CameraConnectionController.isSupportedSonyCameraName("Canon EOS R5"))
        assertFalse(CameraConnectionController.isSupportedSonyCameraName(null))
    }
}
