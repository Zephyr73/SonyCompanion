package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MediaMetadataExtractorTest {

    @Test
    fun `extract parses truncated TIFF ARW header via TIFF IFD fallback`() {
        val data = ByteArray(2048)
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

        // TIFF Header: II*\0 + IFD0 offset 8
        buf.put(0, 'I'.code.toByte())
        buf.put(1, 'I'.code.toByte())
        buf.putShort(2, 0x002A.toShort())
        buf.putInt(4, 8)

        // IFD0 at offset 8: 4 entries (Make, Model, ExifIFD, StripOffsets pointing past EOF)
        buf.putShort(8, 4.toShort())
        var p = 10

        val makeStr = "SONY\u0000".toByteArray(Charsets.US_ASCII)
        val makeOff = 128
        System.arraycopy(makeStr, 0, data, makeOff, makeStr.size)
        buf.putShort(p, 0x010F.toShort()); buf.putShort(p + 2, 2); buf.putInt(p + 4, makeStr.size); buf.putInt(p + 8, makeOff); p += 12

        val modelStr = "ILCE-6700\u0000".toByteArray(Charsets.US_ASCII)
        val modelOff = 160
        System.arraycopy(modelStr, 0, data, modelOff, modelStr.size)
        buf.putShort(p, 0x0110.toShort()); buf.putShort(p + 2, 2); buf.putInt(p + 4, modelStr.size); buf.putInt(p + 8, modelOff); p += 12

        val exifIfdOff = 256
        buf.putShort(p, 0x8769.toShort()); buf.putShort(p + 2, 4); buf.putInt(p + 4, 1); buf.putInt(p + 8, exifIfdOff); p += 12

        // StripOffsets pointing outside the truncated 2 KB slice (simulates truncated ARW header)
        buf.putShort(p, 0x0111.toShort()); buf.putShort(p + 2, 4); buf.putInt(p + 4, 1); buf.putInt(p + 8, 999_999)

        // ExifIFD at 256: 6 entries (ExposureTime, FNumber, ISO, DateTimeOriginal, FocalLength, LensModel)
        buf.putShort(exifIfdOff, 6.toShort())
        var ep = exifIfdOff + 2

        val expOff = 512
        buf.putInt(expOff, 1); buf.putInt(expOff + 4, 250) // 1/250 s
        buf.putShort(ep, 0x829A.toShort()); buf.putShort(ep + 2, 5); buf.putInt(ep + 4, 1); buf.putInt(ep + 8, expOff); ep += 12

        val fnumOff = 528
        buf.putInt(fnumOff, 28); buf.putInt(fnumOff + 4, 10) // f/2.8
        buf.putShort(ep, 0x829D.toShort()); buf.putShort(ep + 2, 5); buf.putInt(ep + 4, 1); buf.putInt(ep + 8, fnumOff); ep += 12

        buf.putShort(ep, 0x8827.toShort()); buf.putShort(ep + 2, 3); buf.putInt(ep + 4, 1); buf.putShort(ep + 8, 400.toShort()); ep += 12

        val dtStr = "2026:12:01 19:30:00\u0000".toByteArray(Charsets.US_ASCII)
        val dtOff = 544
        System.arraycopy(dtStr, 0, data, dtOff, dtStr.size)
        buf.putShort(ep, 0x9003.toShort()); buf.putShort(ep + 2, 2); buf.putInt(ep + 4, dtStr.size); buf.putInt(ep + 8, dtOff); ep += 12

        val flOff = 576
        buf.putInt(flOff, 50); buf.putInt(flOff + 4, 1) // 50 mm
        buf.putShort(ep, 0x920A.toShort()); buf.putShort(ep + 2, 5); buf.putInt(ep + 4, 1); buf.putInt(ep + 8, flOff); ep += 12

        val lensStr = "FE 50mm F1.4 GM\u0000".toByteArray(Charsets.US_ASCII)
        val lensOff = 608
        System.arraycopy(lensStr, 0, data, lensOff, lensStr.size)
        buf.putShort(ep, 0xA434.toShort()); buf.putShort(ep + 2, 2); buf.putInt(ep + 4, lensStr.size); buf.putInt(ep + 8, lensOff)

        val meta = MediaMetadataExtractor.extract(data, 6192, 4128)
        assertTrue(meta.hasCameraTags)
        assertEquals("SONY ILCE-6700", meta.cameraModel)
        assertEquals("FE 50mm F1.4 GM", meta.lensModel)
        assertEquals("50 mm", meta.focalLength)
        assertEquals("f/2.8", meta.aperture)
        assertEquals("1/250s", meta.shutterSpeed)
        assertEquals("ISO 400", meta.iso)
        assertEquals("2026:12:01 19:30:00", meta.dateTimeOriginal)
        assertEquals("6192 × 4128", meta.dimensions)
    }
}
