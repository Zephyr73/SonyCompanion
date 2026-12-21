package com.sonycompanion.core.ptp

/**
 * Shared chronological sort comparators for camera media items across [MediaSessionActor]
 * and UI catalog pipelines.
 */
object MediaComparators {
    val DESC_CAPTURE: Comparator<CameraMediaItem> = Comparator { a, b ->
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

    val ASC_CAPTURE: Comparator<CameraMediaItem> = Comparator { a, b ->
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
}
