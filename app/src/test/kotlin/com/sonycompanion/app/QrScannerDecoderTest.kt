package com.sonycompanion.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.sonycompanion.app.qr.decodeQrFromTightLuma
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrScannerDecoderTest {

    private fun renderQrAsLuma(payload: String, inverted: Boolean = false): Triple<ByteArray, Int, Int> {
        val rawMatrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0)
        val scale = 7
        val width = rawMatrix.width * scale
        val height = rawMatrix.height * scale
        val whiteByte = 235.toByte()
        val blackByte = 16.toByte()
        val luma = ByteArray(width * height) { idx ->
            val x = (idx % width) / scale
            val y = (idx / width) / scale
            val isDark = rawMatrix.get(x, y)
            when {
                inverted && isDark -> whiteByte
                inverted && !isDark -> blackByte
                isDark -> blackByte
                else -> whiteByte
            }
        }
        return Triple(luma, width, height)
    }

    @Test
    fun `decodeQrFromTightLuma decodes standard Sony Wi-Fi Direct QR payload`() {
        val payload = "W01:S:DIRECT-ab12:ILCE-6700;P:PassWord1234;C:ILCE-6700;M:AABBCCDDEEFF;"
        val (luma, w, h) = renderQrAsLuma(payload, inverted = false)

        val decoded = decodeQrFromTightLuma(luma, w, h)

        assertEquals(payload, decoded)
    }

    @Test
    fun `decodeQrFromTightLuma decodes inverted polarity camera screen QR`() {
        val payload = "W01:S:DIRECT-ab12:ILCE-6700;P:PassWord1234;C:ILCE-6700;M:AABBCCDDEEFF;"
        val (luma, w, h) = renderQrAsLuma(payload, inverted = true)

        val decoded = decodeQrFromTightLuma(luma, w, h)

        assertEquals(payload, decoded)
    }

    @Test
    fun `decodeQrFromTightLuma decodes WIFI semicolon format QR`() {
        val payload = "WIFI:T:WPA;S:DIRECT-ab12:ILCE-6700;P:PassWord1234;;"
        val (normalLuma, w, h) = renderQrAsLuma(payload, inverted = false)
        assertEquals(payload, decodeQrFromTightLuma(normalLuma, w, h))

        val (invertedLuma, iw, ih) = renderQrAsLuma(payload, inverted = true)
        assertEquals(payload, decodeQrFromTightLuma(invertedLuma, iw, ih))
    }

    @Test
    fun `decodeQrFromTightLuma rejects invalid dimensions or undersized buffer`() {
        assertNull(decodeQrFromTightLuma(ByteArray(100), 10, 10))
        assertNull(decodeQrFromTightLuma(ByteArray(4), 10, 10))
        assertNull(decodeQrFromTightLuma(ByteArray(16), 0, 4))
    }
}
