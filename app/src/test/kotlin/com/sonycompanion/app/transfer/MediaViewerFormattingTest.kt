package com.sonycompanion.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaViewerFormattingTest {

    @Test
    fun `formatViewerDateTime parses EXIF colon timestamp`() {
        assertEquals(
            "Dec 22, 2026, 15:23",
            formatViewerDateTime("2026:12:22 15:23:18", "20261222T152318"),
        )
    }

    @Test
    fun `formatViewerDateTime falls back to PTP compact timestamp`() {
        assertEquals(
            "Dec 22, 2026, 15:23",
            formatViewerDateTime(null, "20261222T152318"),
        )
    }

    @Test
    fun `formatViewerDateTime parses date-only PTP value`() {
        assertEquals(
            "Dec 22, 2026",
            formatViewerDateTime("", "20261222"),
        )
    }

    @Test
    fun `formatViewerDateTime handles blank and malformed values safely`() {
        assertNull(formatViewerDateTime(null, ""))
        assertNull(formatViewerDateTime("   ", "bad"))
        assertEquals("custom-date", formatViewerDateTime("custom-date", ""))
    }

    @Test
    fun `formatResolutionWithMegapixels formats EXIF string and fallback ints`() {
        assertEquals(
            "6192 × 4128 (25.6 MP)",
            formatResolutionWithMegapixels("6192 × 4128", 0, 0),
        )
        assertEquals(
            "1920 × 1080 (2.1 MP)",
            formatResolutionWithMegapixels(null, 1920, 1080),
        )
    }

    @Test
    fun `formatResolutionWithMegapixels omits MP below 1 million pixels and handles zero`() {
        assertEquals("640 × 480", formatResolutionWithMegapixels(null, 640, 480))
        assertNull(formatResolutionWithMegapixels(null, 0, 0))
        assertNull(formatResolutionWithMegapixels("invalid", 0, 0))
    }

    @Test
    fun `parseFocalLengthParts splits primary and equivalent`() {
        assertEquals("56mm" to "84mm eq", parseFocalLengthParts("56mm (84mm eq)"))
        assertEquals("35mm" to null, parseFocalLengthParts("35mm"))
    }
}
