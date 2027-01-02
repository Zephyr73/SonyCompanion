package com.sonycompanion.core.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PtpParsersTest {

    private fun writePtpString(out: ByteArrayOutputStream, text: String) {
        if (text.isEmpty()) {
            out.write(0)
            return
        }
        val withNull = text + "\u0000"
        out.write(withNull.length)
        out.write(withNull.toByteArray(Charsets.UTF_16LE))
    }

    private fun writeUint16Array(out: ByteArrayOutputStream, values: List<Int>) {
        val buf = ByteBuffer.allocate(4 + values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(values.size)
        values.forEach { buf.putShort(it.toShort()) }
        out.write(buf.array())
    }

    @Test
    fun `parseUint32Array decodes count and handles truncated buffer safely`() {
        val bytes = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(3)
            putInt(0x10001)
            putInt(0x10002)
            putInt(0x10003)
        }.array()
        assertEquals(listOf(0x10001, 0x10002, 0x10003), PtpObjectParser.parseUint32Array(bytes))
        assertEquals(emptyList<Int>(), PtpObjectParser.parseUint32Array(byteArrayOf(1, 2)))
    }

    @Test
    fun `parseUint32Array returns emptyList when count has bit 31 set`() {
        val maxUint32Only = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0xFFFFFFFF.toInt())
        }.array()
        val maxUint32WithTrailing = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0xFFFFFFFF.toInt())
            putInt(0x10001)
        }.array()
        val minIntOnly = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(Int.MIN_VALUE)
        }.array()

        assertEquals(emptyList<Int>(), PtpObjectParser.parseUint32Array(maxUint32Only))
        assertEquals(emptyList<Int>(), PtpObjectParser.parseUint32Array(maxUint32WithTrailing))
        assertEquals(emptyList<Int>(), PtpObjectParser.parseUint32Array(minIntOnly))
    }

    @Test
    fun `parseDeviceInfo detects Sony RemoteTransfer SDIO and model`() {
        val out = ByteArrayOutputStream()
        val hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(100) // standardVersion
            putInt(0x00000011) // Sony vendorExtensionId
            putShort(100) // vendorExtVersion
        }.array()
        out.write(hdr)
        writePtpString(out, "Sony Corporation")
        out.write(byteArrayOf(0x00, 0x00)) // functionalMode

        val ops = listOf(
            0x1001, 0x1002, 0x101B,
            0x9201, 0x923B, 0x923C, 0x923D, 0x923E,
        )
        writeUint16Array(out, ops)
        writeUint16Array(out, emptyList()) // events
        writeUint16Array(out, emptyList()) // props
        writeUint16Array(out, emptyList()) // captureFormats
        writeUint16Array(out, emptyList()) // imageFormats
        writePtpString(out, "Sony")
        writePtpString(out, "ILCE-6700")
        writePtpString(out, "1.03")

        val info = PtpObjectParser.parseDeviceInfo(out.toByteArray())
        assertNotNull(info)
        info!!
        assertEquals("Sony", info.manufacturer)
        assertEquals("ILCE-6700", info.model)
        assertTrue(info.supportsSonySdio)
        assertTrue(info.supportsPartialObject)
        assertTrue(info.supportsRemoteTransfer)
    }

    @Test
    fun `parseObjectInfo classifies JPEG RAW VIDEO and folders`() {
        fun buildObjectInfo(
            format: Int,
            w: Int,
            h: Int,
            size: Int,
            name: String,
            date: String,
            storageId: Int = 0x00010001,
            parentObject: Int = 0,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            val fixed = ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(storageId)
                putShort(format.toShort())
                putShort(0)
                putInt(size)
                putShort(0); putInt(0); putInt(0); putInt(0)
                putInt(w); putInt(h)
                putInt(24); putInt(parentObject); putShort(0); putInt(0); putInt(0)
            }.array()
            out.write(fixed)
            writePtpString(out, name)
            writePtpString(out, date)
            return out.toByteArray()
        }

        val arw = PtpObjectParser.parseObjectInfo(
            42,
            buildObjectInfo(PtpConstants.FORMAT_SONY_RAW, 6192, 4128, 30_000_000, "DSC00100.ARW", "20261202T101500"),
        )!!
        assertEquals(CameraMediaKind.RAW, arw.kind)
        assertEquals("DSC00100.ARW", arw.filename)
        assertEquals("00010001/00000000", arw.folder)
        assertEquals(6192, arw.width)
        assertEquals("20261202T101500", arw.captureDateRaw)

        val sameFolderHif = PtpObjectParser.parseObjectInfo(
            44,
            buildObjectInfo(PtpConstants.FORMAT_SONY_HEIF, 6192, 4128, 5_000_000, "DSC00100.HIF", "20261202T101500"),
        )!!
        assertEquals(arw.folder, sameFolderHif.folder)

        val diffParent = PtpObjectParser.parseObjectInfo(
            45,
            buildObjectInfo(
                PtpConstants.FORMAT_SONY_RAW,
                6192,
                4128,
                30_000_000,
                "DSC00100.ARW",
                "20261202T101500",
                parentObject = 0x00000010,
            ),
        )!!
        assertTrue(diffParent.folder != arw.folder)

        val diffStorage = PtpObjectParser.parseObjectInfo(
            46,
            buildObjectInfo(
                PtpConstants.FORMAT_SONY_RAW,
                6192,
                4128,
                30_000_000,
                "DSC00100.ARW",
                "20261202T101500",
                storageId = 0x00020001,
            ),
        )!!
        assertTrue(diffStorage.folder != arw.folder)

        val mp4 = PtpObjectParser.parseObjectInfo(
            43,
            buildObjectInfo(PtpConstants.FORMAT_MP4, 3840, 2160, 120_000_000, "C0001.MP4", "20261202T102000"),
        )!!
        assertEquals(CameraMediaKind.VIDEO, mp4.kind)
    }

    @Test
    fun `SonyExtPropParser parses mode 3 secondary enums and range sliders`() {
        val out = ByteArrayOutputStream()
        // 8-byte header (prop count + reserved)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(0).array())

        // Prop 1: 0x5005 WhiteBalance (UINT16, enum form=2 + secondary active enum list) -> 21 bytes
        out.write(
            ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(PtpConstants.DPC_WHITE_BALANCE.toShort())
                putShort(SonyExtPropParser.DTC_UINT16.toShort())
                put(1); put(1)
                putShort(0x0002) // default
                putShort(0x8012.toShort()) // current
                put(2) // formFlag = enum
                putShort(2); putShort(0x0002); putShort(0x8012.toShort()) // primary list
                putShort(1); putShort(0x8012.toShort()) // secondary enabled list (count=1 < 0x0200)
            }.array(),
        )

        // Prop 2: 0xD0FB Contrast (INT8, range form=1: -9..9 step 1)
        out.write(
            ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(PtpConstants.DPC_SONY_CREATIVE_LOOK_CONTRAST.toShort())
                putShort(SonyExtPropParser.DTC_INT8.toShort())
                put(1); put(1)
                put(0) // default
                put(3) // current
                put(1) // formFlag = range
                put((-9).toByte()); put(9); put(1)
            }.array(),
        )

        val parsed = SonyExtPropParser.parseAll(out.toByteArray())
        assertEquals(2, parsed.size)

        assertEquals(PtpConstants.DPC_WHITE_BALANCE, parsed[0].propCode)
        assertEquals(0x8012L, parsed[0].currentValue)
        assertEquals(listOf(0x8012L), parsed[0].enumValues)

        assertEquals(PtpConstants.DPC_SONY_CREATIVE_LOOK_CONTRAST, parsed[1].propCode)
        assertEquals(3L, parsed[1].currentValue)
        assertEquals(-9L, parsed[1].minValue)
        assertEquals(9L, parsed[1].maxValue)
        assertEquals(1L, parsed[1].stepValue)

        assertArrayEquals(byteArrayOf((-4).toByte()), SonyExtPropParser.encodeValue(SonyExtPropParser.DTC_INT8, -4))
        assertArrayEquals(byteArrayOf(0x12, 0x80.toByte()), SonyExtPropParser.encodeValue(SonyExtPropParser.DTC_UINT16, 0x8012))
    }

    @Test
    fun `SonyExtPropParser bounds malformed oversized enum counts safely`() {
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0).array())
        out.write(
            ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(PtpConstants.DPC_WHITE_BALANCE.toShort())
                putShort(SonyExtPropParser.DTC_UINT16.toShort())
                put(1); put(1)
                putShort(0x0002)
                putShort(0x0002)
                put(2) // formFlag = enum, followed by truncated/absent count
            }.array(),
        )
        // Must not throw or OOM even if count claims 65535 on 2 bytes
        out.write(byteArrayOf(0xFF.toByte(), 0xFF.toByte()))
        val parsed = SonyExtPropParser.parseAll(out.toByteArray())
        assertTrue(parsed.size <= 1)
    }
}
