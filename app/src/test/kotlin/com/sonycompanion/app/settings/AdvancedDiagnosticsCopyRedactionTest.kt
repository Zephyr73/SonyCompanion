package com.sonycompanion.app.settings

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.ConnectionUiState
import com.sonycompanion.app.DiagnosticsUiState
import com.sonycompanion.app.SonyCompanionTheme
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.DiagSeverity
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class AdvancedDiagnosticsCopyRedactionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rawMac = "AA:BB:CC:DD:EE:FF"
    private val rawCoords = "37.77492, -122.41942"
    private val rawSsid = "DIRECT-kJU1:ILCE-6700"
    private val rawLanIp = "192.168.43.88"

    private val piiSample = "Peer $rawMac on $rawSsid at $rawCoords via $rawLanIp"

    private fun readClipboardText(): String {
        val cm = ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip
        assertNotNull("Expected clipboard primaryClip to be set", clip)
        return clip!!.getItemAt(0).text.toString()
    }

    private fun assertRedacted(copied: String) {
        assertFalse("Expected MAC to be redacted in: $copied", copied.contains(rawMac))
        assertFalse("Expected coords to be redacted in: $copied", copied.contains("37.77492"))
        assertFalse("Expected Direct SSID to be redacted in: $copied", copied.contains(rawSsid))
        assertFalse("Expected LAN IP to be redacted in: $copied", copied.contains(rawLanIp))
        assertTrue("Expected masked MAC in: $copied", copied.contains("XX:XX:XX:XX:XX:XX"))
        assertTrue("Expected redacted coords marker in: $copied", copied.contains("<lat, lon redacted>"))
        assertTrue("Expected redacted SSID marker in: $copied", copied.contains("DIRECT-<redacted>"))
        assertTrue("Expected masked LAN IP in: $copied", copied.contains("192.168.43.xxx"))
    }

    private fun assertUnredacted(copied: String) {
        assertTrue("Expected raw MAC in: $copied", copied.contains(rawMac))
        assertTrue("Expected raw coords in: $copied", copied.contains(rawCoords))
        assertTrue("Expected raw Direct SSID in: $copied", copied.contains(rawSsid))
        assertTrue("Expected raw LAN IP in: $copied", copied.contains(rawLanIp))
    }

    private fun renderDiagnostics() {
        val entries = persistentListOf(
            DiagEntry(1_000L, DiagChannel.BLE, DiagSeverity.INFO, "BLE", piiSample),
            DiagEntry(2_000L, DiagChannel.USB, DiagSeverity.INFO, "USB", piiSample),
            DiagEntry(3_000L, DiagChannel.PTP_IP, DiagSeverity.INFO, "WiFi", piiSample),
        )
        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    AdvancedDiagnosticsView(
                        bleConnection = BleConnectionState(
                            discoveredServicesSummary = "GATT $piiSample",
                        ),
                        connection = ConnectionUiState(),
                        diagnostics = DiagnosticsUiState(
                            bleLog = "BLE-PROBE $piiSample",
                            usbLog = "USB-PROBE $piiSample",
                            ptpLog = "PTP-PROBE $piiSample",
                        ),
                        entries = entries,
                        actions = DiagnosticsActions(),
                        onBack = {},
                    )
                }
            }
        }
    }

    @Test
    fun `All tab inline Copy links redact PII by default`() {
        renderDiagnostics()

        composeRule.onNodeWithText("Copy").performScrollTo().performClick()
        assertRedacted(readClipboardText())

        listOf("BLE GATT Services", "USB Probe Output", "Wi-Fi / PTP Probe Output").forEach { title ->
            composeRule.onNodeWithText(title).performScrollTo().performClick()
            composeRule.waitForIdle()
            val copyNodes = composeRule.onAllNodesWithText("Copy")
            val lastIdx = copyNodes.fetchSemanticsNodes().lastIndex
            copyNodes[lastIdx].performScrollTo().performClick()
            assertRedacted(readClipboardText())
            composeRule.onNodeWithText(title).performScrollTo().performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun `BLE, USB, and Wi-Fi tabs inline Copy links redact PII by default`() {
        renderDiagnostics()

        // BLE tab: BLE Events + expanded GATT Services + expanded BLE Probe Output
        composeRule.onNodeWithText("BLE").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Copy").performScrollTo().performClick()
        assertRedacted(readClipboardText())

        listOf("Discovered GATT Services", "BLE Probe Output").forEach { title ->
            composeRule.onNodeWithText(title).performScrollTo().performClick()
            composeRule.waitForIdle()
            val copyNodes = composeRule.onAllNodesWithText("Copy")
            copyNodes[copyNodes.fetchSemanticsNodes().lastIndex].performScrollTo().performClick()
            assertRedacted(readClipboardText())
            composeRule.onNodeWithText(title).performScrollTo().performClick()
            composeRule.waitForIdle()
        }

        // USB tab: USB Events + already-expanded USB Probe Output
        composeRule.onNodeWithText("USB").performClick()
        composeRule.waitForIdle()
        val usbCopies = composeRule.onAllNodesWithText("Copy")
        usbCopies[0].performScrollTo().performClick()
        assertRedacted(readClipboardText())
        usbCopies[1].performScrollTo().performClick()
        assertRedacted(readClipboardText())

        // Wi-Fi / PTP tab: Wi-Fi Events + already-expanded Wi-Fi / PTP Probe Output
        composeRule.onNodeWithText("Wi-Fi / PTP").performClick()
        composeRule.waitForIdle()
        val wifiCopies = composeRule.onAllNodesWithText("Copy")
        wifiCopies[0].performScrollTo().performClick()
        assertRedacted(readClipboardText())
        wifiCopies[1].performScrollTo().performClick()
        assertRedacted(readClipboardText())
    }

    @Test
    fun `inline Copy links honor toggling redactSensitive off and back on`() {
        renderDiagnostics()

        // Turn redaction OFF in Export dialog
        composeRule.onNodeWithContentDescription("Export Log").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isToggleable()).performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        // Event stream inline Copy now yields raw PII
        composeRule.onNodeWithText("Copy").performScrollTo().performClick()
        assertUnredacted(readClipboardText())

        // Probe output inline Copy now yields raw PII
        composeRule.onNodeWithText("USB Probe Output").performScrollTo().performClick()
        composeRule.waitForIdle()
        val rawCopies = composeRule.onAllNodesWithText("Copy")
        rawCopies[rawCopies.fetchSemanticsNodes().lastIndex].performScrollTo().performClick()
        assertUnredacted(readClipboardText())

        // Turn redaction back ON
        composeRule.onNodeWithContentDescription("Export Log").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isToggleable()).performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        val redactedCopies = composeRule.onAllNodesWithText("Copy")
        redactedCopies[0].performScrollTo().performClick()
        assertRedacted(readClipboardText())
        redactedCopies[redactedCopies.fetchSemanticsNodes().lastIndex].performScrollTo().performClick()
        assertRedacted(readClipboardText())
    }

    @Test
    fun `DiagEventStreamSection honors redactSensitive parameter`() {
        val entries = persistentListOf(
            DiagEntry(1_000L, DiagChannel.PTP_IP, DiagSeverity.INFO, "WiFi", piiSample),
        )
        var copiedRedacted = ""
        composeRule.setContent {
            SonyCompanionTheme {
                DiagEventStreamSection(
                    title = "Test Stream",
                    entries = entries,
                    totalBufferCount = 1,
                    emptyText = "Empty",
                    onCopyText = { copiedRedacted = it },
                    redactSensitive = true,
                )
            }
        }

        composeRule.onNodeWithText("Copy").performClick()
        assertRedacted(copiedRedacted)
    }

    @Test
    fun `DiagEventStreamSection passes raw text when redactSensitive is false`() {
        val entries = persistentListOf(
            DiagEntry(1_000L, DiagChannel.PTP_IP, DiagSeverity.INFO, "WiFi", piiSample),
        )
        var copiedRaw = ""
        composeRule.setContent {
            SonyCompanionTheme {
                DiagEventStreamSection(
                    title = "Test Stream Raw",
                    entries = entries,
                    totalBufferCount = 1,
                    emptyText = "Empty",
                    onCopyText = { copiedRaw = it },
                    redactSensitive = false,
                )
            }
        }

        composeRule.onNodeWithText("Copy").performClick()
        assertUnredacted(copiedRaw)
    }
}
