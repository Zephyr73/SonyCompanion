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

    private fun hvccBox(chromaFormat: Int): ByteArray {
        val payload = ByteArray(23)
        payload[16] = chromaFormat.toByte()
        payload[17] = 2 // 10-bit luma
        payload[18] = 2 // 10-bit chroma
        return box("hvcC", payload)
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

    private fun buildGridHeifWithChroma(tileChroma: Int, thumbChroma: Int = 1): ByteArray {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        fun infe(id: Int, type: String) = fullBox("infe", 2, 0, u16(id) + u16(0) + type.toByteArray())
        val iinf = fullBox("iinf", 0, 0, u16(4) + infe(1, "hvc1") + infe(5, "grid") + infe(7, "hvc1") + infe(9, "Exif"))
        val dimg = box("dimg", u16(5) + u16(1) + u16(1))
        val thmb = box("thmb", u16(7) + u16(1) + u16(5))
        val iref = fullBox("iref", 0, 0, dimg + thmb)
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val irot = box("irot", byteArrayOf(0))
        val tileHvcc = hvccBox(tileChroma)
        val thumbHvcc = hvccBox(thumbChroma)
        // prop indices (1-based): 1=ispe, 2=irot, 3=tileHvcc, 4=thumbHvcc
        val ipco = box("ipco", ispe + irot + tileHvcc + thumbHvcc)
        val ipma = fullBox(
            "ipma",
            0,
            0,
            u32(3) +
                u16(1) + byteArrayOf(1, 3) +
                u16(5) + byteArrayOf(2, 1, 2) +
                u16(7) + byteArrayOf(1, 4),
        )
        val iprp = box("iprp", ipco + ipma)
        val exifItem = u32(0) + tiff()
        fun ilocBody(exifOffset: Int): ByteArray =
            u16(0x4400) + u16(1) +
                u16(9) + u16(0) + u16(1) + u32(exifOffset) + u32(exifItem.size)
        val metaLen = 12 + pitm.size + iinf.size + iref.size + (8 + 4 + ilocBody(0).size) + iprp.size
        val exifOffset = ftyp.size + metaLen
        val iloc = fullBox("iloc", 0, 0, ilocBody(exifOffset))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iref + iloc + iprp)
        return ftyp + meta + exifItem
    }

    private fun buildSingleImageHeifWithChroma(primaryChroma: Int): ByteArray {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(1))
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val hvcc = hvccBox(primaryChroma)
        val ipco = box("ipco", ispe + hvcc)
        val ipma = fullBox("ipma", 0, 0, u32(1) + u16(1) + byteArrayOf(2, 1, 2))
        val iprp = box("iprp", ipco + ipma)
        val meta = fullBox("meta", 0, 0, pitm + iprp)
        return ftyp + meta
    }

    @Test
    fun `grid primary with 422 tile and 420 thumbnail reports chroma 422`() {
        val info = checkNotNull(HeifContainer.parse(buildGridHeifWithChroma(tileChroma = 2, thumbChroma = 1)))
        assertEquals(HeifInfo.CHROMA_422, info.chromaFormat)
        assertTrue(info.is422)
        assertEquals(6192, info.width)
        assertEquals(4128, info.height)
    }

    @Test
    fun `grid primary with 420 tile reports chroma 420 and is422 false`() {
        val info = checkNotNull(HeifContainer.parse(buildGridHeifWithChroma(tileChroma = 1, thumbChroma = 1)))
        assertEquals(HeifInfo.CHROMA_420, info.chromaFormat)
        assertFalse(info.is422)
    }

    @Test
    fun `single image primary with 422 hvcC reports is422 true`() {
        val info = checkNotNull(HeifContainer.parse(buildSingleImageHeifWithChroma(primaryChroma = 2)))
        assertEquals(HeifInfo.CHROMA_422, info.chromaFormat)
        assertTrue(info.is422)
    }

    @Test
    fun `malformed iref with oversized refCount does not throw or OOM`() {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        val badDimg = box("dimg", u16(5) + u16(0xFFFF) + u16(1))
        val iref = fullBox("iref", 0, 0, badDimg)
        val ispe = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val ipco = box("ipco", ispe)
        val ipma = fullBox("ipma", 0, 0, u32(1) + u16(5) + byteArrayOf(1, 1))
        val iprp = box("iprp", ipco + ipma)
        val meta = fullBox("meta", 0, 0, pitm + iref + iprp)
        val info = checkNotNull(HeifContainer.parse(ftyp + meta))
        assertEquals(6192, info.width)
        assertEquals(4128, info.height)
        assertEquals(HeifInfo.CHROMA_UNKNOWN, info.chromaFormat)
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

    private fun buildGridHeifWithThumbnails(
        screennailBytes: ByteArray,
        smallThumbBytes: ByteArray,
        rotation: Int = 1,
        includeLargeThumb: Boolean = true,
    ): ByteArray {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heixmiaf".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(5))
        fun infe(id: Int, type: String) = fullBox("infe", 2, 0, u16(id) + u16(0) + type.toByteArray())
        val iinf = if (includeLargeThumb) {
            fullBox("iinf", 0, 0, u16(5) + infe(1, "hvc1") + infe(5, "grid") + infe(6, "hvc1") + infe(7, "hvc1") + infe(9, "Exif"))
        } else {
            fullBox("iinf", 0, 0, u16(4) + infe(1, "hvc1") + infe(5, "grid") + infe(7, "hvc1") + infe(9, "Exif"))
        }
        val dimg = box("dimg", u16(5) + u16(1) + u16(1))
        val thmb6 = box("thmb", u16(6) + u16(1) + u16(5))
        val thmb7 = box("thmb", u16(7) + u16(1) + u16(5))
        val iref = fullBox("iref", 0, 0, if (includeLargeThumb) dimg + thmb6 + thmb7 else dimg + thmb7)

        val ispePrimary = fullBox("ispe", 0, 0, u32(6192) + u32(4128))
        val ispeScreen = fullBox("ispe", 0, 0, u32(1616) + u32(1080))
        val ispeSmall = fullBox("ispe", 0, 0, u32(320) + u32(212))
        val irot = box("irot", byteArrayOf(rotation.toByte()))
        val hvcc = hvccBox(2)
        val colr = box("colr", "nclx".toByteArray() + u16(1) + u16(13) + u16(5) + byteArrayOf(0x80.toByte()))
        // 1=ispePrimary, 2=ispeScreen, 3=ispeSmall, 4=irot, 5=hvcc, 6=colr
        val ipco = box("ipco", ispePrimary + ispeScreen + ispeSmall + irot + hvcc + colr)
        val ipmaEntries = if (includeLargeThumb) {
            u32(4) +
                u16(1) + byteArrayOf(1, 5) +
                u16(5) + byteArrayOf(2, 1, 4) +
                u16(6) + byteArrayOf(4, 2, 4, 5, 6) +
                u16(7) + byteArrayOf(3, 3, 4, 5)
        } else {
            u32(3) +
                u16(1) + byteArrayOf(1, 5) +
                u16(5) + byteArrayOf(2, 1, 4) +
                u16(7) + byteArrayOf(3, 3, 4, 5)
        }
        val ipma = fullBox("ipma", 0, 0, ipmaEntries)
        val iprp = box("iprp", ipco + ipma)
        val exifItem = u32(0) + tiff()

        fun ilocBody(exifOff: Int, screenOff: Int, smallOff: Int): ByteArray = if (includeLargeThumb) {
            u16(0x4400) + u16(3) +
                u16(6) + u16(0) + u16(1) + u32(screenOff) + u32(screennailBytes.size) +
                u16(7) + u16(0) + u16(1) + u32(smallOff) + u32(smallThumbBytes.size) +
                u16(9) + u16(0) + u16(1) + u32(exifOff) + u32(exifItem.size)
        } else {
            u16(0x4400) + u16(2) +
                u16(7) + u16(0) + u16(1) + u32(smallOff) + u32(smallThumbBytes.size) +
                u16(9) + u16(0) + u16(1) + u32(exifOff) + u32(exifItem.size)
        }

        val metaLen = 12 + pitm.size + iinf.size + iref.size + (8 + 4 + ilocBody(0, 0, 0).size) + iprp.size
        val exifOff = ftyp.size + metaLen
        val smallOff = exifOff + exifItem.size
        val screenOff = smallOff + smallThumbBytes.size
        val iloc = fullBox("iloc", 0, 0, ilocBody(exifOff, screenOff, smallOff))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iref + iloc + iprp)
        return if (includeLargeThumb) {
            ftyp + meta + exifItem + smallThumbBytes + screennailBytes
        } else {
            ftyp + meta + exifItem + smallThumbBytes
        }
    }

    @Test
    fun `parsePreviewLocation selects largest screennail thmb over smaller thmb`() {
        val small = ByteArray(16) { 0x11 }
        val screen = ByteArray(128) { 0x22 }
        val bytes = buildGridHeifWithThumbnails(screen, small, rotation = 2)
        val loc = checkNotNull(HeifContainer.parsePreviewLocation(bytes))
        assertEquals(1616, loc.width)
        assertEquals(1080, loc.height)
        assertEquals(screen.size.toLong(), loc.length)
        assertEquals(2, loc.rotationQuarterTurns)
        assertEquals(1, loc.colorPrimaries)
        assertEquals(13, loc.transferCharacteristics)
        assertEquals(5, loc.matrixCoefficients)
        assertTrue(loc.fullRange)
    }

    @Test
    fun `parsePreviewLocation skips undersized thmb and never falls back to grid primary`() {
        val small = ByteArray(16) { 0x11 }
        val bytes = buildGridHeifWithThumbnails(ByteArray(0), small, includeLargeThumb = false)
        assertNull(HeifContainer.parsePreviewLocation(bytes))
    }

    @Test
    fun `parsePreviewLocation accepts standalone hvc1 primary within bounds`() {
        val sample = ByteArray(64) { 0x33 }
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heix".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(1))
        val iinf = fullBox("iinf", 0, 0, u16(1) + fullBox("infe", 2, 0, u16(1) + u16(0) + "hvc1".toByteArray()))
        val ispe = fullBox("ispe", 0, 0, u32(1616) + u32(1080))
        val hvcc = hvccBox(2)
        val ipco = box("ipco", ispe + hvcc)
        val ipma = fullBox("ipma", 0, 0, u32(1) + u16(1) + byteArrayOf(2, 1, 2))
        val iprp = box("iprp", ipco + ipma)
        fun ilocBody(off: Int) = u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(1) + u32(off) + u32(sample.size)
        val metaLen = 12 + pitm.size + iinf.size + (8 + 4 + ilocBody(0).size) + iprp.size
        val iloc = fullBox("iloc", 0, 0, ilocBody(ftyp.size + metaLen))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iloc + iprp)
        val full = ftyp + meta + sample

        val loc = checkNotNull(HeifContainer.parsePreviewLocation(full))
        assertEquals(1616, loc.width)
        assertEquals(1080, loc.height)
        assertEquals(sample.size.toLong(), loc.length)
    }

    @Test
    fun `wrapSingleItemHeif round-trips through parsePreviewLocation and extractPreviewPayload`() {
        val hvcc = ByteArray(23).apply {
            this[16] = 2
            this[21] = 3
        }
        val sample = ByteArray(96) { (it * 3).toByte() }
        val loc = HeifPreviewLocation(
            width = 1616,
            height = 1080,
            offset = 0L,
            length = sample.size.toLong(),
            hvcc = hvcc,
            rotationQuarterTurns = 3,
            colorPrimaries = 1,
            transferCharacteristics = 13,
            matrixCoefficients = 5,
            fullRange = true,
        )
        val wrapped = HeifContainer.wrapSingleItemHeif(loc, sample)
        val parsedLoc = checkNotNull(HeifContainer.parsePreviewLocation(wrapped))
        assertEquals(1616, parsedLoc.width)
        assertEquals(1080, parsedLoc.height)
        assertEquals(3, parsedLoc.rotationQuarterTurns)
        assertEquals(1, parsedLoc.colorPrimaries)
        assertEquals(13, parsedLoc.transferCharacteristics)
        assertEquals(5, parsedLoc.matrixCoefficients)
        assertTrue(parsedLoc.fullRange)
        assertEquals(sample.size.toLong(), parsedLoc.length)
        assertTrue(hvcc.contentEquals(parsedLoc.hvcc))

        val payload = checkNotNull(HeifContainer.extractPreviewPayload(wrapped))
        assertTrue(sample.contentEquals(payload.sampleBytes))
    }

    @Test
    fun `extractPreviewPayload concatenates multiple iloc extents`() {
        val partA = ByteArray(20) { 0x0A }
        val partB = ByteArray(30) { 0x0B }
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heix".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(1))
        val iinf = fullBox("iinf", 0, 0, u16(1) + fullBox("infe", 2, 0, u16(1) + u16(0) + "hvc1".toByteArray()))
        val ispe = fullBox("ispe", 0, 0, u32(1616) + u32(1080))
        val hvcc = hvccBox(2)
        val ipco = box("ipco", ispe + hvcc)
        val ipma = fullBox("ipma", 0, 0, u32(1) + u16(1) + byteArrayOf(2, 1, 2))
        val iprp = box("iprp", ipco + ipma)
        fun ilocBody(offA: Int, offB: Int) = u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(2) +
            u32(offA) + u32(partA.size) +
            u32(offB) + u32(partB.size)
        val metaLen = 12 + pitm.size + iinf.size + (8 + 4 + ilocBody(0, 0).size) + iprp.size
        val offA = ftyp.size + metaLen
        val offB = offA + partA.size + 10
        val iloc = fullBox("iloc", 0, 0, ilocBody(offA, offB))
        val meta = fullBox("meta", 0, 0, pitm + iinf + iloc + iprp)
        val full = ftyp + meta + partA + ByteArray(10) + partB

        val payload = checkNotNull(HeifContainer.extractPreviewPayload(full))
        assertTrue((partA + partB).contentEquals(payload.sampleBytes))
    }

    @Test
    fun `malformed truncated metadata boxes return null without throwing`() {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heix".toByteArray())
        val truncatedBoxes = listOf(
            ftyp + fullBox("meta", 0, 0, fullBox("pitm", 0, 0, byteArrayOf(0))),
            ftyp + fullBox("meta", 0, 0, fullBox("iinf", 0, 0, byteArrayOf(0))),
            ftyp + fullBox("meta", 0, 0, fullBox("iinf", 0, 0, u16(1) + fullBox("infe", 2, 0, byteArrayOf(1)))),
            ftyp + fullBox("meta", 0, 0, fullBox("iloc", 0, 0, byteArrayOf(0x44))),
            ftyp + fullBox("meta", 0, 0, fullBox("iprp", 0, 0, box("ipco", ByteArray(0)) + fullBox("ipma", 0, 0, byteArrayOf(0)))),
            ftyp + fullBox("meta", 0, 0, fullBox("pitm", 0, 0, u16(1)) + fullBox("iprp", 0, 0, box("ipco", box("colr", "nclx".toByteArray())) + fullBox("ipma", 0, 0, u32(1) + u16(1) + byteArrayOf(1, 1)))),
            ftyp + fullBox("meta", 0, 0, fullBox("pitm", 0, 0, u16(1)) + fullBox("iinf", 0, 0, u16(1) + fullBox("infe", 2, 0, u16(1) + u16(0) + "hvc1".toByteArray())) + fullBox("iprp", 0, 0, box("ipco", fullBox("ispe", 0, 0, u32(1616) + u32(1080)) + box("hvcC", ByteArray(10))) + fullBox("ipma", 0, 0, u32(1) + u16(1) + byteArrayOf(2, 1, 2)))),
        )
        for (sample in truncatedBoxes) {
            assertNull(HeifContainer.parsePreviewLocation(sample))
            assertNull(HeifContainer.extractPreviewPayload(sample))
            HeifContainer.parse(sample)
        }
    }

    @Test
    fun `malformed iloc offsets lengths counts and oversized ispe are rejected`() {
        val ftyp = box("ftyp", "heix".toByteArray() + u32(0) + "mif1heix".toByteArray())
        val pitm = fullBox("pitm", 0, 0, u16(1))
        val iinf = fullBox("iinf", 0, 0, u16(1) + fullBox("infe", 2, 0, u16(1) + u16(0) + "hvc1".toByteArray()))
        val hvcc = hvccBox(2)

        fun buildWith(w: Int, h: Int, ilocPayload: ByteArray): ByteArray {
            val ispe = fullBox("ispe", 0, 0, u32(w) + u32(h))
            val ipco = box("ipco", ispe + hvcc)
            val ipma = fullBox("ipma", 0, 0, u32(1) + u16(1) + byteArrayOf(2, 1, 2))
            val iprp = box("iprp", ipco + ipma)
            val iloc = fullBox("iloc", 0, 0, ilocPayload)
            return ftyp + fullBox("meta", 0, 0, pitm + iinf + iloc + iprp)
        }

        // Oversized ispe (> 2048)
        assertNull(HeifContainer.parsePreviewLocation(buildWith(4096, 2048, u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(1) + u32(0) + u32(32))))
        // Too many pixels (2048 * 2048 > 2.5M)
        assertNull(HeifContainer.parsePreviewLocation(buildWith(2048, 2048, u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(1) + u32(0) + u32(32))))
        // iloc length == 0
        assertNull(HeifContainer.parsePreviewLocation(buildWith(1616, 1080, u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(1) + u32(0) + u32(0))))
        // iloc length > 4MB
        assertNull(HeifContainer.parsePreviewLocation(buildWith(1616, 1080, u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(1) + u32(0) + u32(HeifContainer.MAX_PREVIEW_PAYLOAD_BYTES + 1))))
        // iloc offset past EOF on extractPreviewPayload
        assertNull(HeifContainer.extractPreviewPayload(buildWith(1616, 1080, u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(1) + u32(99_999) + u32(64))))
        // Huge iloc item_count & extent_count
        assertNull(HeifContainer.parsePreviewLocation(buildWith(1616, 1080, u16(0x4400) + u16(0xFFFF))))
        assertNull(HeifContainer.parsePreviewLocation(buildWith(1616, 1080, u16(0x4400) + u16(1) + u16(1) + u16(0) + u16(0xFFFF))))
        // Huge ipma entries count
        val hugeIpma = ftyp + fullBox("meta", 0, 0, pitm + iinf + fullBox("iprp", 0, 0, box("ipco", fullBox("ispe", 0, 0, u32(1616) + u32(1080)) + hvcc) + fullBox("ipma", 0, 0, u32(0x01000000))))
        assertNull(HeifContainer.parsePreviewLocation(hugeIpma))
        // > 512 box storm terminates cleanly
        val storm = ByteArrayOutputStream().apply {
            write(ftyp)
            repeat(600) { write(box("free", ByteArray(0))) }
            write(fullBox("meta", 0, 0, pitm + iinf))
        }.toByteArray()
        assertNull(HeifContainer.parsePreviewLocation(storm))
        assertNull(HeifContainer.parse(storm))
    }
}
