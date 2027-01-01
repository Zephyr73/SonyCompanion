package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Synthetic layout mirroring a real Î±6700 4:2:2 10-bit HIF (grid primary, Exif item before the tiles). */
class HeifContainerTest {

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(4).putInt(8 + payload.size).array())
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray =
        box(type, byteArrayOf(version.toByte(), 0, 0, flags.toByte()) + payload)

    private fun u16(v: Int) = ByteBuffer.allocate(2).putShort(v.toShort()).array()
    private fun u32(v: Int) = ByteBuffer.allocate(4).putInt(v).array()

    private fun tiff(): ByteArray {
        val data = ByteArray(64)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 'I'.code.toByte()); b.put(1, 'I'.code.toByte()); b.putShort(2, 0x2A); b.putInt(4, 8)
        b.putShort(8, 2)
        val make = "SONY\u0000".toByteArray(Charsets.US_ASCII)
        val model = "ILCE-6700\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(make, 0, data, 40, make.size)
        System.arraycopy(model, 0, data, 48, model.size)
        b.putShort(10, 0x010F); b.putShort(12, 2); b.putInt(14, make.size); b.putInt(18, 40)
        b.putShort(22, 0x0110); b.putShort(24, 2); b.putInt(26, model.size); b.putInt(30, 48)
        return data
    }

    /** ftyp + meta(pitm=5, iinf, iloc, iprp) + Exif item data. Item 5 = grid primary, item 9 = Exif. */
    private fun buildHeif(rotation: Int = 0, padAfter: Int = 0): ByteArray {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        fun infe(id: Int, type: String) = fullBox("infe", 2, 0, u16(id) + u16(0) + type.toByteArray())
        val iinf = fullBox("iinf", 0, 0, u16(2) + infe(5, "grid") + infe(9, "Exif"))
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val irot = box("irot", byteArrayOf(rotation.toByte()))
        val ipco = box("ipco", ispe + irot)
        val ipma = fullBox("ipma", 0, 0, u32(1) + u16(5) + byteArrayOf(2, 1, 2))
        val iprp = box("iprp", ipco + ipma)

        val exifItem = u32(0) + tiff()
        // iloc v0: offset_size=4, length_size=4, base_offset_size=0; items 5 (no data) and 9 (Exif).
        fun ilocBody(exifOffset: Int): ByteArray =
            u16(0x4400) + u16(2) +
                u16(5) + u16(0) + u16(0) + // item 5: dref 0, 0 extents
                u16(9) + u16(0) + u16(1) + u32(exifOffset) + u32(exifItem.size)
        val metaLen = 12 + pitm.size + iinf.size + (8 + 4 + ilocBody(0).size) + iprp.size
        val exifOffset = ftyp.size + metaLen
        val iloc = fullBox("iloc", 0, 0, ilocBody(exifOffset))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iloc + iprp)
        assertEquals(metaLen, meta.size)
        return ftyp + meta + exifItem + ByteArray(padAfter)
    }

    @Test
    fun `parse reads exif item primary size and rotation without a decoder`() {
        val info = checkNotNull(HeifContainer.parse(buildHeif(rotation = 0)))
        assertEquals(6192, info.width)
        assertEquals(4128, info.height)
        assertNotNull(info.exifTiff)
        assertEquals('I'.code.toByte(), info.exifTiff!![0])
    }

    @Test
    fun `irot quarter turn swaps display dimensions`() {
        val info = checkNotNull(HeifContainer.parse(buildHeif(rotation = 1)))
        assertEquals(4128, info.displayWidth)
        assertEquals(6192, info.displayHeight)
    }

    @Test
    fun `extractor returns camera tags and primary dimensions for HEIF`() {
        // Fallback dims mimic the camera's 160x120 (4:3) thumbnail size reported by the listing.
        val meta = MediaMetadataExtractor.extract(buildHeif(), 160, 120)
        assertTrue(meta.hasCameraTags)
        assertEquals("SONY ILCE-6700", meta.cameraModel)
        assertEquals("6192 × 4128", meta.dimensions)
    }

    @Test
    fun `extractor reports rotated dimensions for portrait HEIF`() {
        assertEquals("4128 × 6192", MediaMetadataExtractor.extract(buildHeif(rotation = 1), 160, 120).dimensions)
    }

    @Test
    fun `truncated exif item yields no tags but keeps primary dimensions`() {
        val full = buildHeif()
        val meta = MediaMetadataExtractor.extract(full.copyOf(full.size - 20), 0, 0)
        assertFalse(meta.hasCameraTags)
        assertEquals("6192 × 4128", meta.dimensions)
    }

    @Test
    fun `non heif bytes are not treated as heif`() {
        assertFalse(HeifContainer.isHeif(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)))
        assertNull(HeifContainer.parse(ByteArray(64)))
    }

    @Test
    fun `huge 64-bit box size is rejected without overflow or infinite loop`() {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val ipco = box("ipco", ispe)
        val ipma = fullBox("ipma", 0, 0, u32(1) + u16(5) + byteArrayOf(1, 1))
        val iprp = box("iprp", ipco + ipma)
        val meta = fullBox("meta", 0, 0, pitm + iprp)
        val prefix = ftyp + meta
        val hugeSize = Long.MAX_VALUE - prefix.size + 1L
        val hugeBox = ByteBuffer.allocate(16)
            .putInt(1)
            .put("free".toByteArray(Charsets.ISO_8859_1))
            .putLong(hugeSize)
            .array()
        val info = HeifContainer.parse(prefix + hugeBox)
        assertNotNull(info)
        assertEquals(6192, info!!.width)
    }
}
