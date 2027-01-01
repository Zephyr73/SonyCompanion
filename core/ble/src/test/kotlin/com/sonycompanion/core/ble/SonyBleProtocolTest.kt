package com.sonycompanion.core.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SonyBleProtocolTest {

    @Test
    fun `parseSonyManufacturerData decodes TLV tags with zero marker and length byte`() {
        // 6-byte header + tag 0x21 (Camera On + Wi-Fi Supported + Wi-Fi Enabled = 0x70) + tag 0x22 (Pairing = 0x40)
        val mfgZeroMarker = byteArrayOf(
            0x03, 0x00, 0x01, 0x00, 0x57, 0x01,
            0x21, 0x00, 0x70,
            0x22, 0x00, 0x40,
        )
        val flags1 = SonyBleScanner.parseSonyManufacturerData(mfgZeroMarker)
        assertTrue(flags1.cameraOn)
        assertTrue(flags1.wifiHandoverSupported)
        assertTrue(flags1.wifiHandoverEnabled)
        assertTrue(flags1.pairingModeActive)

        // Length-prefixed variant: [tag, len=1, value]
        val mfgLenPrefixed = byteArrayOf(
            0x03, 0x00, 0x01, 0x00, 0x57, 0x01,
            0x21, 0x01, 0x20,
            0x22, 0x01, 0x00,
        )
        val flags2 = SonyBleScanner.parseSonyManufacturerData(mfgLenPrefixed)
        assertFalse(flags2.cameraOn)
        assertTrue(flags2.wifiHandoverSupported)
        assertFalse(flags2.wifiHandoverEnabled)
        assertFalse(flags2.pairingModeActive)
    }

    @Test
    fun `parseSonyCredentialString handles Sony 3-byte prefix and raw ASCII`() {
        val prefixed = byteArrayOf(0x01, 0x00, 0x0B) + "DIRECT-Sony".toByteArray() + byteArrayOf(0x00)
        assertEquals("DIRECT-Sony", BleCredentialParser.parseSonyCredentialString(prefixed))

        val raw = "ILCE-6700\u0000\u0000".toByteArray()
        assertEquals("ILCE-6700", BleCredentialParser.parseSonyCredentialString(raw))

        assertEquals("", BleCredentialParser.parseSonyCredentialString(byteArrayOf()))
    }

    @Test
    fun `parseBssid decodes binary MAC and ASCII MAC`() {
        val rawMac = byteArrayOf(0x00, 0x1A, 0x2B, 0x3C, 0x4D, 0x5E)
        assertEquals("00:1A:2B:3C:4D:5E", BleCredentialParser.parseBssid(rawMac))

        val asciiMac = "AA:BB:CC:DD:EE:FF\u0000".toByteArray()
        assertEquals("AA:BB:CC:DD:EE:FF", BleCredentialParser.parseBssid(asciiMac))

        assertNull(BleCredentialParser.parseBssid(byteArrayOf(0x01, 0x02)))
    }

    @Test
    fun `extractCc09WifiStatus parses TLV tag 0x0001 with and without length prefix`() {
        val withLengthPrefix = byteArrayOf(
            0x08, // total bytes following
            0x00, 0x02, 0x01, 0x05, // unrelated TLV tag 0x0002
            0x00, 0x01, 0x01, 0x02, // tag 0x0001 -> state 2 (Launched)
        )
        assertEquals(2, BleCredentialParser.extractCc09WifiStatus(withLengthPrefix))

        val directTuple = byteArrayOf(0x00, 0x01, 0x01, 0x01)
        assertEquals(1, BleCredentialParser.extractCc09WifiStatus(directTuple))

        assertNull(BleCredentialParser.extractCc09WifiStatus(byteArrayOf(0x00, 0x02)))
    }

    @Test
    fun `BleCredentialParser decodes prefixed strings, binary or text BSSIDs, and status codes`() {
        val prefixedSsid = byteArrayOf(0x00, 0x0E, 0x00) + "DIRECT-ILCE6700".toByteArray(Charsets.UTF_8) + byteArrayOf(0x00)
        assertEquals("DIRECT-ILCE6700", BleCredentialParser.parseSonyCredentialString(prefixedSsid))
        assertEquals("PlainPass123", BleCredentialParser.parseSonyCredentialString("PlainPass123\u0000".toByteArray()))
        assertEquals("", BleCredentialParser.parseSonyCredentialString(byteArrayOf()))

        val rawMac = byteArrayOf(0x04, 0x5D, 0x4B, 0x10, 0x20, 0x30)
        assertEquals("04:5D:4B:10:20:30", BleCredentialParser.parseBssid(rawMac))
        assertEquals("04:5D:4B:10:20:30", BleCredentialParser.parseBssid("04:5D:4B:10:20:30\u0000".toByteArray()))
        assertNull(BleCredentialParser.parseBssid("short".toByteArray()))

        assertEquals("timeout", BleCredentialParser.formatGattStatus(null))
        assertEquals("0x85(133)", BleCredentialParser.formatGattStatus(133))
    }

    @Test
    fun `formatCoordinates uses dot decimal separator even in comma-decimal locales`() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("48.85661, 2.35222", SonyBleLocationChannel.formatCoordinates(48.85661, 2.35222))
            assertEquals("-33.86882, 151.20929", SonyBleLocationChannel.formatCoordinates(-33.86882, 151.20929))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun `formatCredentialReadSummary omits CC06 and CC07 raw byte previews`() {
        val ssidBytes = byteArrayOf(0x01, 0x00, 0x15) + "DIRECT-kJU1:ILCE-6700".toByteArray(Charsets.UTF_8)
        val pwBytes = "secretPass".toByteArray(Charsets.UTF_8)
        val summary = BleCredentialParser.formatCredentialReadSummary(
            attempt = 0,
            ssidStatus = 0,
            ssidBytes = ssidBytes,
            pwStatus = 0,
            pwBytes = pwBytes,
        )

        assertEquals("Read# 1: CC06=0x00(0)(24B), CC07=0x00(0)(10B)", summary)
        assertFalse(summary.contains("44 49 52 45 43 54"))
        assertFalse(summary.contains("DIRECT"))
    }
}
