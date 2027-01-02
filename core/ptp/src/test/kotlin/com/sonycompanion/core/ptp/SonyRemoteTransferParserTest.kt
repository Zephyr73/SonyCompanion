package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SonyRemoteTransferParserTest {

    @Test
    fun `parseCapturedDateList decodes count and timestamps`() {
        val buf = ByteBuffer.allocate(4 + 16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(2)
            putLong(1700000000000L)
            putLong(1700086400000L)
        }.array()

        val dates = SonyRemoteTransferParser.parseCapturedDateList(buf)
        assertEquals(listOf(1700000000000L, 1700086400000L), dates)
    }

    @Test
    fun `parseCapturedDateList rejects overflow negative and truncated counts`() {
        // count = 0x2000_0000 (count * 8 overflows to 0)
        assertEquals(emptyList<Long>(), SonyRemoteTransferParser.parseCapturedDateList(byteArrayOf(0x00, 0x00, 0x00, 0x20)))
        // count = 0x1000_0001 (count * 8 overflows negative)
        assertEquals(emptyList<Long>(), SonyRemoteTransferParser.parseCapturedDateList(byteArrayOf(0x01, 0x00, 0x00, 0x10)))

        val intMax = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(Int.MAX_VALUE).array()
        assertEquals(emptyList<Long>(), SonyRemoteTransferParser.parseCapturedDateList(intMax))

        val negativeOne = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(-1).array()
        assertEquals(emptyList<Long>(), SonyRemoteTransferParser.parseCapturedDateList(negativeOne))

        val truncated = ByteBuffer.allocate(4 + 8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(2)
            putLong(1700000000000L)
        }.array()
        assertEquals(emptyList<Long>(), SonyRemoteTransferParser.parseCapturedDateList(truncated))
    }

    @Test
    fun `parseContentsInfoList decodes RAW and JPEG pair`() {
        val out = ByteArrayOutputStream()
        // 0x90 header
        out.write(ByteArray(0x90))

        val body = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(1) // contentCount

            // Content header
            putInt(1) // type = still
            putInt(0x00020001) // contentId
            putInt(100) // dirNumber
            putInt(1) // fileNumber
            putInt(0) // groupType
            putInt(0) // groupId
            putInt(1) // representative
            putLong(1764618000000L) // createdUtc
            putLong(1764618000000L) // modifiedUtc
            putLong(1764618000000L) // createdLocal
            putLong(1764618000000L) // modifiedLocal
            putInt(0) // rating
            putInt(0) // protected
            putInt(0) // dummy
            putInt(0) // shotMarkCount
            putInt(2) // fileCount

            // File 1: JPEG
            putInt(1) // fileId
            val jpgPath = "A:/DCIM/100MSDCF/DSC00001.JPG\u0000".toByteArray(Charsets.UTF_8)
            putInt(jpgPath.size)
            put(jpgPath)
            putInt(PtpConstants.FORMAT_EXIF_JPEG)
            putLong(12_345_678L)
            put(ByteArray(32)) // UMID
            putInt(1) // hasImageParams
            putInt(6192)
            putInt(4128)
            putInt(0) // hasVideoParams
            putInt(0) // hasAudioParams

            // File 2: ARW
            putInt(2) // fileId
            val arwPath = "A:/DCIM/100MSDCF/DSC00001.ARW\u0000".toByteArray(Charsets.UTF_8)
            putInt(arwPath.size)
            put(arwPath)
            putInt(PtpConstants.FORMAT_SONY_RAW)
            putLong(32_000_000L)
            put(ByteArray(32)) // UMID
            putInt(1) // hasImageParams
            putInt(6192)
            putInt(4128)
            putInt(0) // hasVideoParams
            putInt(0) // hasAudioParams
        }
        val bodyBytes = ByteArray(body.position())
        body.flip()
        body.get(bodyBytes)
        out.write(bodyBytes)

        val page = SonyRemoteTransferParser.parseContentsInfoList(out.toByteArray(), slot = 1)
        assertEquals(1, page.contentCount)
        assertEquals(2, page.items.size)

        val jpg = page.items[0]
        assertEquals("DSC00001.JPG", jpg.filename)
        assertEquals("slot1:A:/DCIM/100MSDCF", jpg.folder)
        assertEquals(CameraMediaKind.JPEG, jpg.kind)
        assertEquals(12_345_678L, jpg.sizeBytes)
        assertEquals(6192, jpg.width)
        assertEquals(4128, jpg.height)
        assertTrue(jpg.isRemoteTransfer)

        val arw = page.items[1]
        assertEquals("DSC00001.ARW", arw.filename)
        assertEquals("slot1:A:/DCIM/100MSDCF", arw.folder)
        assertEquals(CameraMediaKind.RAW, arw.kind)
        assertEquals(32_000_000L, arw.sizeBytes)
        assertEquals(2, arw.remoteFileId)
    }

    @Test
    fun `parseContentsInfoList differentiates slot 1 and slot 2 handles and bounds corrupt count`() {
        fun singleItemPayload(contentId: Int, fileId: Int): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(ByteArray(0x90))
            val body = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(1)
                putInt(1); putInt(contentId); putInt(100); putInt(1); putInt(0); putInt(0); putInt(1)
                putLong(1764618000000L); putLong(1764618000000L); putLong(1764618000000L); putLong(1764618000000L)
                putInt(0); putInt(0); putInt(0); putInt(0); putInt(1)
                putInt(fileId)
                val path = "A:/DCIM/100MSDCF/DSC00001.JPG\u0000".toByteArray(Charsets.UTF_8)
                putInt(path.size); put(path)
                putInt(PtpConstants.FORMAT_EXIF_JPEG)
                putLong(12_345_678L)
                put(ByteArray(32)) // UMID
                putInt(1) // hasImageParams
                putInt(6192); putInt(4128)
                putInt(0); putInt(0)
            }
            val arr = ByteArray(body.position())
            body.flip()
            body.get(arr)
            out.write(arr)
            return out.toByteArray()
        }

        val slot1Item = SonyRemoteTransferParser.parseContentsInfoList(singleItemPayload(0x1234, 1), slot = 1).items.single()
        val slot2Item = SonyRemoteTransferParser.parseContentsInfoList(singleItemPayload(0x1234, 1), slot = 2).items.single()
        assertTrue(slot1Item.objectHandle != slot2Item.objectHandle)
        assertEquals("slot1:A:/DCIM/100MSDCF", slot1Item.folder)
        assertEquals("slot2:A:/DCIM/100MSDCF", slot2Item.folder)
        assertTrue(slot1Item.folder != slot2Item.folder)

        // Corrupt contentCount = 0x7FFF_FFFF with minimal buffer must not OOM or throw
        val corrupt = ByteArray(0x90 + 4).apply {
            ByteBuffer.wrap(this, 0x90, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(Int.MAX_VALUE)
        }
        val corruptPage = SonyRemoteTransferParser.parseContentsInfoList(corrupt, slot = 1)
        assertEquals(0, corruptPage.items.size)
    }
}
