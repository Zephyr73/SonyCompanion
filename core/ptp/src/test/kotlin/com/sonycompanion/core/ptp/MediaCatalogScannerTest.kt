package com.sonycompanion.core.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MediaCatalogScannerTest {

    private class FakeEndpoint(
        private val objectInfos: Map<Int, ByteArray>,
    ) : PtpEndpoint {
        override val label: String = "Fake"
        override fun execute(opCode: Short, params: IntArray, expectDataOut: Boolean): PtpResult {
            if (opCode == PtpConstants.OP_GET_OBJECT_INFO && params.isNotEmpty()) {
                val data = objectInfos[params[0]]
                return if (data != null) PtpResult(PtpConstants.RESP_OK, data) else PtpResult(0x2009, null)
            }
            return PtpResult(PtpConstants.RESP_OPERATION_NOT_SUPPORTED, null)
        }

        override fun sendCommandWithData(opCode: Short, params: IntArray, payload: ByteArray): Int =
            PtpConstants.RESP_OPERATION_NOT_SUPPORTED

        override fun streamData(
            opCode: Short,
            params: IntArray,
            destination: OutputStream,
            onProgress: (Long) -> Unit,
        ): Int = PtpConstants.RESP_OPERATION_NOT_SUPPORTED

        override fun closeQuietly() = Unit
        override fun close() = Unit
    }

    private fun buildObjectInfo(format: Int, filename: String, sizeBytes: Int = 1024): ByteArray {
        val nameChars = filename + "\u0000"
        val dateStr = "20260101T120000\u0000"
        val buf = ByteBuffer.allocate(52 + 1 + nameChars.length * 2 + 1 + dateStr.length * 2 + 2)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x00010001) // storageId
        buf.putShort(format.toShort()) // objectFormat
        buf.putShort(0) // protectionStatus
        buf.putInt(sizeBytes) // objectCompressedSize
        buf.position(52)
        // filename (PTP string: uint8 char count + UTF-16LE chars)
        buf.put(nameChars.length.toByte())
        nameChars.forEach { buf.putShort(it.code.toShort()) }
        // captureDate
        buf.put(dateStr.length.toByte())
        dateStr.forEach { buf.putShort(it.code.toShort()) }
        // modificationDate + keywords (empty)
        buf.put(0)
        buf.put(0)
        return buf.array()
    }

    @Test
    fun `buildNewestFirstWindows returns single window for 8 or fewer dates`() {
        val day = 86_400_000L
        val dates = listOf(1 * day, 2 * day, 3 * day)
        val windows = MediaCatalogScanner.buildNewestFirstWindows(dates)
        assertEquals(1, windows.size)
        assertEquals(0L, windows[0].afterStartMs)
        assertEquals(Long.MAX_VALUE, windows[0].stopAfterUtcMs)
        assertEquals(dates, windows[0].datesInWindow)
    }

    @Test
    fun `buildNewestFirstWindows chunks more than 8 dates newest-first with 1-day padding`() {
        val day = 86_400_000L
        val dates = (1..10).map { it * 10 * day }
        val windows = MediaCatalogScanner.buildNewestFirstWindows(dates, windowSize = 8)
        assertEquals(2, windows.size)
        // First window covers the newest 8 dates (indices 2..9 -> days 30..100).
        assertEquals(dates[2] - day, windows[0].afterStartMs)
        assertEquals(Long.MAX_VALUE, windows[0].stopAfterUtcMs)
        assertEquals(dates.subList(2, 10), windows[0].datesInWindow)
        // Second window covers the oldest 2 dates (indices 0..1 -> days 10..20).
        assertEquals(0L, windows[1].afterStartMs)
        assertEquals(dates[2] + day, windows[1].stopAfterUtcMs)
        assertEquals(dates.subList(0, 2), windows[1].datesInWindow)
    }

    @Test
    fun `legacy scanner paginates in chunks, skips folders, and emits completion`() {
        val infos = mapOf(
            1 to buildObjectInfo(format = 0x3801, filename = "DSC00001.JPG"),
            2 to buildObjectInfo(format = PtpConstants.FORMAT_ASSOCIATION, filename = "DCIM"),
            3 to buildObjectInfo(format = 0x3801, filename = "DSC00003.JPG"),
            4 to buildObjectInfo(format = 0x3801, filename = "DSC00004.JPG"),
        )
        val endpoint = FakeEndpoint(infos)
        val scanner = MediaCatalogScanner(legacyChunkSize = 2)
        val updates = mutableListOf<Triple<List<String>, Int, Int>>()
        var completed: List<String>? = null

        scanner.start(MediaSessionSource.LegacyPtp(devInfo = null, handles = listOf(1, 2, 3, 4))) {
            completed = it.map { item -> item.filename }
        }
        assertTrue(scanner.hasPendingWork)

        // Chunk 1 processes reversed handles [4, 3].
        scanner.step(
            endpoint = endpoint,
            isCurrentSession = { true },
            onSeedVisible = {},
            onCatalogUpdate = { list, scanned, total -> updates.add(Triple(list.map { it.filename }, scanned, total)) },
            onCatalogComplete = { completed = it.map { item -> item.filename } },
            onCatalogError = { throw it },
        )
        assertTrue(scanner.hasPendingWork)
        assertEquals(2, updates.last().second)
        assertEquals(listOf("DSC00004.JPG", "DSC00003.JPG"), updates.last().first)

        // Chunk 2 processes [2 (folder, skipped), 1].
        scanner.step(
            endpoint = endpoint,
            isCurrentSession = { true },
            onSeedVisible = {},
            onCatalogUpdate = { list, scanned, total -> updates.add(Triple(list.map { it.filename }, scanned, total)) },
            onCatalogComplete = { completed = it.map { item -> item.filename } },
            onCatalogError = { throw it },
        )
        assertFalse(scanner.hasPendingWork)
        assertEquals(listOf("DSC00004.JPG", "DSC00003.JPG", "DSC00001.JPG"), completed)
    }

    @Test
    fun `legacy scanner completes immediately on empty handle list`() {
        val scanner = MediaCatalogScanner()
        var completedCount = -1
        scanner.start(MediaSessionSource.LegacyPtp(devInfo = null, handles = emptyList())) {
            completedCount = it.size
        }
        assertFalse(scanner.hasPendingWork)
        assertEquals(0, completedCount)
    }
}
