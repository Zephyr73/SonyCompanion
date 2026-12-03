package com.sonycompanion.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SonyQrParserTest {

    @Test
    fun `parses Sony W01 QR with model suffix`() {
        val parsed = SonyQrParser.parse("W01:S:ABC123;P:secretPw;C:ILCE-6700;M:AABBCCDDEEFF;")
        assertEquals(ParsedWifiQr("DIRECT-ABC123:ILCE-6700", "secretPw"), parsed)
    }

    @Test
    fun `preserves existing DIRECT prefix in Sony W01 QR`() {
        val parsed = SonyQrParser.parse("W01:S:DIRECT-XYZ:ILCE-7M4;P:pass1234;")
        assertEquals(ParsedWifiQr("DIRECT-XYZ:ILCE-7M4", "pass1234"), parsed)
    }

    @Test
    fun `parses standard Android WIFI QR including escaped semicolons`() {
        val parsed = SonyQrParser.parse("""WIFI:S:Camera\;Net;T:WPA;P:pw\:123;;""")
        assertEquals(ParsedWifiQr("Camera;Net", "pw:123"), parsed)
    }

    @Test
    fun `returns null for blank or unsupported QR codes`() {
        assertNull(SonyQrParser.parse(null))
        assertNull(SonyQrParser.parse("   "))
        assertNull(SonyQrParser.parse("https://example.com"))
        assertNull(SonyQrParser.parse("WIFI:T:WPA;P:nopass;;"))
    }
}
