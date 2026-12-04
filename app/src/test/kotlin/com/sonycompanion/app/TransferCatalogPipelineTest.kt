package com.sonycompanion.app

import com.sonycompanion.app.viewmodel.TransferCatalogPipeline
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class TransferCatalogPipelineTest {

    private fun item(
        handle: Int,
        name: String,
        kind: CameraMediaKind,
        date: String,
    ) = CameraMediaItem(
        objectHandle = handle,
        filename = name,
        objectFormat = 0x3801,
        sizeBytes = 1024L,
        width = 6000,
        height = 4000,
        captureDateRaw = date,
        kind = kind,
    )

    @Test
    fun `compute filters by format, groups by day with Today and Yesterday, and builds anchors`() {
        val today = LocalDate.of(2026, 12, 4)
        val items = listOf(
            item(1, "DSC0001.JPG", CameraMediaKind.JPEG, "20261204T100000"),
            item(2, "DSC0001.ARW", CameraMediaKind.RAW, "20261204T100000"),
            item(3, "C0001.MP4", CameraMediaKind.VIDEO, "20261203T090000"),
            item(4, "DSC0002.JPG", CameraMediaKind.JPEG, "20261110T080000"),
        )

        val res = TransferCatalogPipeline.compute(
            items = items,
            settings = TransferSettings(
                importFormat = ImportFormatPreference.JPEG_ONLY,
                includeVideos = false,
            ),
            groupBy = MediaGroupBy.DAY,
            sortDescending = true,
            today = today,
        )

        assertEquals(2, res.filteredItems.size)
        assertEquals(listOf("Today", "Nov 10, 2026"), res.sections.map { it.title })
        assertEquals(listOf(0, 2), res.scrollAnchors.map { it.startIndex })
        assertEquals(4, res.totalGridItems)
    }

    @Test
    fun `compute sorts ascending when sortDescending is false`() {
        val items = listOf(
            item(1, "B.JPG", CameraMediaKind.JPEG, "20261204T100000"),
            item(2, "A.JPG", CameraMediaKind.JPEG, "20261201T100000"),
        )
        val res = TransferCatalogPipeline.compute(
            items = items,
            settings = TransferSettings(importFormat = ImportFormatPreference.JPEG_ONLY),
            groupBy = MediaGroupBy.YEAR,
            sortDescending = false,
            today = LocalDate.of(2026, 12, 4),
        )
        assertEquals(listOf(2, 1), res.filteredItems.map { it.objectHandle })
        assertEquals(listOf("2026"), res.sections.map { it.title })
    }
}
