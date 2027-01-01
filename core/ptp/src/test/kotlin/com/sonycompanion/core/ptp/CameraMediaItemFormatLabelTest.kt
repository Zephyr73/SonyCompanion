package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraMediaItemFormatLabelTest {

    private fun item(name: String, kind: CameraMediaKind, format: Int = 0) = CameraMediaItem(
        objectHandle = 1,
        filename = name,
        objectFormat = format,
        sizeBytes = 1L,
        width = 0,
        height = 0,
        captureDateRaw = "",
        kind = kind,
    )

    @Test
    fun `HIF file is labelled HIF not JPG`() {
        assertEquals("HIF", item("A6702794.HIF", CameraMediaKind.JPEG).formatLabel)
    }

    @Test
    fun `extension drives the label for other formats`() {
        assertEquals("JPG", item("DSC00001.JPG", CameraMediaKind.JPEG).formatLabel)
        assertEquals("JPG", item("DSC00001.JPEG", CameraMediaKind.JPEG).formatLabel)
        assertEquals("ARW", item("DSC00001.ARW", CameraMediaKind.RAW).formatLabel)
        assertEquals("MOV", item("C0001.MOV", CameraMediaKind.VIDEO).formatLabel)
        assertEquals("MP4", item("C0001.MP4", CameraMediaKind.VIDEO).formatLabel)
    }

    @Test
    fun `falls back to object format then kind when the name has no extension`() {
        assertEquals("HIF", item("NOEXT", CameraMediaKind.JPEG, PtpConstants.FORMAT_SONY_HEIF).formatLabel)
        assertEquals("JPG", item("NOEXT", CameraMediaKind.JPEG).formatLabel)
        assertEquals("RAW", item("NOEXT", CameraMediaKind.RAW).formatLabel)
    }
}
