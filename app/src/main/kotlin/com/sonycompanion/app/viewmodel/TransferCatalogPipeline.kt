package com.sonycompanion.app.viewmodel

import com.sonycompanion.app.ImportFormatPreference
import com.sonycompanion.app.MediaGroupBy
import com.sonycompanion.app.MediaSectionUi
import com.sonycompanion.app.SectionScrollAnchor
import com.sonycompanion.app.TransferSettings
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ComputedTransferCatalog(
    val filteredItems: ImmutableList<CameraMediaItem>,
    val sections: ImmutableList<MediaSectionUi>,
    val scrollAnchors: ImmutableList<SectionScrollAnchor>,
    val totalGridItems: Int,
)

/**
 * Pure, off-main-thread catalog filter, sort, date-section grouper, and fast-scrollbar anchor builder.
 */
internal object TransferCatalogPipeline {

    private val descComparator = Comparator<CameraMediaItem> { a, b ->
        val aDate = a.captureDateRaw
        val bDate = b.captureDateRaw
        when {
            aDate.isNotEmpty() && bDate.isNotEmpty() -> {
                val cmp = bDate.compareTo(aDate)
                if (cmp != 0) cmp else b.objectHandle.compareTo(a.objectHandle)
            }
            aDate.isNotEmpty() -> -1
            bDate.isNotEmpty() -> 1
            else -> b.objectHandle.compareTo(a.objectHandle)
        }
    }

    private val ascComparator = Comparator<CameraMediaItem> { a, b ->
        val aDate = a.captureDateRaw
        val bDate = b.captureDateRaw
        when {
            aDate.isNotEmpty() && bDate.isNotEmpty() -> {
                val cmp = aDate.compareTo(bDate)
                if (cmp != 0) cmp else a.objectHandle.compareTo(b.objectHandle)
            }
            aDate.isNotEmpty() -> 1
            bDate.isNotEmpty() -> -1
            else -> a.objectHandle.compareTo(b.objectHandle)
        }
    }

    fun compute(
        items: List<CameraMediaItem>,
        settings: TransferSettings,
        groupBy: MediaGroupBy,
        sortDescending: Boolean,
        today: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault(),
    ): ComputedTransferCatalog {
        if (items.isEmpty()) {
            return ComputedTransferCatalog(persistentListOf(), persistentListOf(), persistentListOf(), 0)
        }
        val dayFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
        val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
        val yearFmt = DateTimeFormatter.ofPattern("yyyy", locale)
        val monthYearFmt = DateTimeFormatter.ofPattern("MMM yyyy", locale)

        val filtered = items.filter { item ->
            when (item.kind) {
                CameraMediaKind.JPEG -> settings.importFormat == ImportFormatPreference.JPEG_ONLY ||
                    settings.importFormat == ImportFormatPreference.JPEG_AND_RAW
                CameraMediaKind.RAW -> settings.importFormat == ImportFormatPreference.RAW_ONLY ||
                    settings.importFormat == ImportFormatPreference.JPEG_AND_RAW
                CameraMediaKind.VIDEO -> settings.includeVideos
                CameraMediaKind.OTHER -> false
            }
        }.sortedWith(if (sortDescending) descComparator else ascComparator).toImmutableList()

        val yesterday = today.minusDays(1)
        val parsedDates = HashMap<String, LocalDate?>(filtered.size)
        val grouped = linkedMapOf<String, MutableList<CameraMediaItem>>()

        for (item in filtered) {
            val raw = item.captureDateRaw
            val date = parsedDates.getOrPut(raw) { parseCaptureDate(raw) }
            val key = when {
                date == null -> "Unknown Date"
                groupBy == MediaGroupBy.DAY && date == today -> "Today"
                groupBy == MediaGroupBy.DAY && date == yesterday -> "Yesterday"
                groupBy == MediaGroupBy.DAY -> date.format(dayFmt)
                groupBy == MediaGroupBy.MONTH -> date.format(monthFmt)
                else -> date.format(yearFmt)
            }
            grouped.getOrPut(key) { mutableListOf() }.add(item)
        }

        val sections = grouped.map { (title, list) ->
            MediaSectionUi(
                title = title,
                items = list.toImmutableList(),
                handles = list.map { it.objectHandle }.toImmutableList(),
            )
        }.toImmutableList()

        val anchors = ArrayList<SectionScrollAnchor>(sections.size)
        var cursor = 0
        for (sec in sections) {
            val firstRaw = sec.items.firstOrNull()?.captureDateRaw.orEmpty()
            val firstDate = parsedDates[firstRaw] ?: parseCaptureDate(firstRaw)
            val label = firstDate?.format(monthYearFmt)?.uppercase(locale) ?: sec.title
            anchors.add(SectionScrollAnchor(startIndex = cursor, monthYearLabel = label))
            cursor += 1 + sec.items.size
        }

        return ComputedTransferCatalog(
            filteredItems = filtered,
            sections = sections,
            scrollAnchors = anchors.toImmutableList(),
            totalGridItems = cursor,
        )
    }

    fun parseCaptureDate(raw: String): LocalDate? {
        if (raw.length < 8) return null
        return runCatching { LocalDate.parse(raw.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
    }
}
