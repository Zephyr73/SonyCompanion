package com.sonycompanion.app

import com.sonycompanion.app.viewmodel.TransferController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferControllerTest {

    @Test
    fun `putBoundedPreviewVersion evicts eldest entry past capacity 5 and updates recency`() {
        var map = emptyMap<Int, Int>()
        for (handle in 1..5) {
            map = TransferController.putBoundedPreviewVersion(map, handle, handle * 10)
        }
        assertEquals(5, map.size)

        // Touch handle 1 so handle 2 becomes eldest before inserting handle 6.
        map = TransferController.putBoundedPreviewVersion(map, 1, 15)
        map = TransferController.putBoundedPreviewVersion(map, 6, 60)

        assertEquals(5, map.size)
        assertTrue(1 in map)
        assertEquals(15, map[1])
        assertFalse(2 in map)
        assertTrue(6 in map)
    }

    @Test
    fun `putBoundedPreviewVersion keeps monotonic max version for same handle`() {
        val initial = TransferController.putBoundedPreviewVersion(emptyMap(), 42, 3)
        val downgraded = TransferController.putBoundedPreviewVersion(initial, 42, 1)
        assertEquals(3, downgraded[42])
    }
}
