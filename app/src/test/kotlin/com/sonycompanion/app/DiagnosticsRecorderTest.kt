package com.sonycompanion.app

import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.app.viewmodel.DiagnosticsController
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsRecorderTest {

    @Test
    fun `ring buffer enforces maxEntries and preserves chronological order`() {
        val recorder = DiagnosticsRecorder(maxEntries = 3)
        recorder.record(DiagChannel.BLE, DiagSeverity.INFO, "T1", "msg1")
        recorder.record(DiagChannel.USB, DiagSeverity.INFO, "T2", "msg2")
        recorder.record(DiagChannel.PTP_IP, DiagSeverity.WARN, "T3", "msg3")
        recorder.record(DiagChannel.MEDIA, DiagSeverity.ERROR, "T4", "msg4")

        val all = recorder.snapshot()
        assertEquals(3, all.size)
        assertEquals(listOf("msg2", "msg3", "msg4"), all.map { it.message })
        assertEquals(1, recorder.snapshot(DiagChannel.USB).size)
    }

    @Test
    fun `multi-channel snapshot includes selected channels in chronological order`() {
        val recorder = DiagnosticsRecorder(maxEntries = 10)
        recorder.record(DiagChannel.BLE, DiagSeverity.INFO, "BLE", "ble1")
        recorder.record(DiagChannel.PTP_IP, DiagSeverity.INFO, "PTP", "ptp1")
        recorder.record(DiagChannel.USB, DiagSeverity.INFO, "USB", "usb1")
        recorder.record(DiagChannel.MEDIA, DiagSeverity.WARN, "MEDIA", "media1")
        recorder.record(DiagChannel.LIVE, DiagSeverity.ERROR, "LIVE", "live1")

        val wifiGroup = recorder.snapshot(setOf(DiagChannel.PTP_IP, DiagChannel.MEDIA, DiagChannel.LIVE))
        assertEquals(listOf("ptp1", "media1", "live1"), wifiGroup.map { it.message })

        val formatted = recorder.formatEntries(setOf(DiagChannel.PTP_IP, DiagChannel.MEDIA, DiagChannel.LIVE))
        assertTrue(formatted.contains("ptp1"))
        assertTrue(formatted.contains("media1"))
        assertTrue(formatted.contains("live1"))
        assertFalse(formatted.contains("ble1"))
        assertFalse(formatted.contains("usb1"))
    }

    @Test
    fun `redact masks MAC, GPS coords, Direct SSID, and LAN host tail while keeping camera AP IP`() {
        val raw = "Connected to AA:BB:CC:DD:EE:FF on DIRECT-kJU1:ILCE-6700 at 37.77492, -122.41942 " +
            "(LAN 192.168.43.88, Direct 192.168.122.1, Loopback 127.0.0.1)"
        val redacted = DiagnosticsRecorder.redact(raw)

        assertFalse(redacted.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(redacted.contains("DIRECT-kJU1:ILCE-6700"))
        assertFalse(redacted.contains("37.77492"))
        assertFalse(redacted.contains("192.168.43.88"))
        assertTrue(redacted.contains("192.168.43.xxx"))
        assertTrue(redacted.contains("192.168.122.1"))
        assertTrue(redacted.contains("127.0.0.1"))
    }

    @Test
    fun `redact masks comma-decimal GPS coordinates`() {
        val raw = "GPS Writes: 2 | Last Coords: 48,85661, 2,35222\n" +
            "BLE Status: GPS packet ACKed (-33,86882, 151,20929)"
        val redacted = DiagnosticsRecorder.redact(raw)

        assertFalse(redacted.contains("48,85661"))
        assertFalse(redacted.contains("2,35222"))
        assertFalse(redacted.contains("-33,86882"))
        assertFalse(redacted.contains("151,20929"))
        assertTrue(redacted.contains("Last Coords: <lat, lon redacted>"))
        assertTrue(redacted.contains("GPS packet ACKed (<lat, lon redacted>)"))
    }

    @Test
    fun `redact masks ASCII-hex encoded DIRECT SSID payloads`() {
        val raw = "Read# 1: CC06=0x00(0)(26B=01 00 17 44 49 52 45 43 54 2D 6B 4A 55 31 3A 49 4C 43 45 2D 36 37 30 30 …(+2)), CC07=0x00(0)(8B)"
        val redacted = DiagnosticsRecorder.redact(raw)

        assertFalse(redacted.contains("44 49 52 45 43 54"))
        assertFalse(redacted.contains("6B 4A 55 31"))
        assertTrue(redacted.contains("<DIRECT hex redacted>"))
    }

    @Test
    fun `redact masks SSH username patterns and formatSshAuthenSummary omits username`() {
        val raw = "SSH Access Authen: Enabled (user=alice_cam)\n" +
            "SSH Access Authen. failed for 'alice_cam' at 192.168.1.50: Auth fail\n" +
            "SSH Access Authen: Off (user=<empty>)"
        val redacted = DiagnosticsRecorder.redact(raw)

        assertFalse(redacted.contains("alice_cam"))
        assertTrue(redacted.contains("user=<redacted>"))
        assertTrue(redacted.contains("failed for '<redacted>'"))
        assertTrue(redacted.contains("user=<empty>"))

        val setSummary = DiagnosticsController.formatSshAuthenSummary(useSsh = true, sshUsername = "alice_cam")
        assertFalse(setSummary.contains("alice_cam"))
        assertEquals("SSH Access Authen: Enabled (user set)", setSummary)
        assertEquals(
            "SSH Access Authen: Off (no user)",
            DiagnosticsController.formatSshAuthenSummary(useSsh = false, sshUsername = "  "),
        )
    }
}
