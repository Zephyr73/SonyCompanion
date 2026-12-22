package com.sonycompanion.app.transfer

import com.sonycompanion.app.TransferMethod
import com.sonycompanion.app.TransferUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferToolbarTest {

    @Test
    fun `formatTransferSummary formats method and counts cleanly`() {
        assertEquals("Wi-Fi · 3,701", formatTransferSummary(TransferMethod.WIFI, 3701, 3701))
        assertEquals("USB · 42", formatTransferSummary(TransferMethod.USB, 42, 42))
        assertEquals("Wi-Fi · 1,880 / 3,701", formatTransferSummary(TransferMethod.WIFI, 1880, 3701))
        assertEquals("120", formatTransferSummary(null, 120, 120))
    }

    @Test
    fun `resolveTransferNotice hides normal found summary when idle`() {
        val state = TransferUiState(
            isScanning = false,
            statusText = "Wi-Fi (192.168.122.1): Found 3701 file(s) (1880 JPG, 1821 RAW, 0 Video).",
        )
        assertNull(resolveTransferNotice(state))
    }

    @Test
    fun `resolveTransferNotice surfaces download progress first`() {
        val state = TransferUiState(
            isScanning = true,
            statusText = "Wi-Fi: Scanning 10/100…",
            downloadProgressText = "Saving 2/5: DSC00012.ARW",
        )
        assertEquals("Saving 2/5: DSC00012.ARW" to true, resolveTransferNotice(state))
    }

    @Test
    fun `resolveTransferNotice shows scanning status and error notices`() {
        val scanning = TransferUiState(
            isScanning = true,
            statusText = "Wi-Fi: Scanning 100/3701 (100 media)…",
        )
        assertEquals("Wi-Fi: Scanning 100/3701 (100 media)…" to false, resolveTransferNotice(scanning))

        val disconnected = TransferUiState(
            isScanning = false,
            statusText = "USB camera disconnected.",
        )
        assertEquals("USB camera disconnected." to true, resolveTransferNotice(disconnected))

        val failed = TransferUiState(
            isScanning = false,
            statusText = "Wi-Fi scan failed: connection timed out",
        )
        assertEquals("Wi-Fi scan failed: connection timed out" to true, resolveTransferNotice(failed))
    }
}
