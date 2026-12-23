package com.sonycompanion.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseNotesFormatterTest {

    @Test
    fun `summarizeForUsers maps sections, strips dev jargon, and skips sub-bullets and internal items`() {
        val raw = """
            ### Added
            - **Picture Profile Color Palette & Live Tone Curve (`SonyColorMath`, `SonyLookColorPreview`)**:
              - Replaced HSV approximations with linear-light + OKLCH matrices.
            - **Real-SQLite Migration, Scheduler & Compose UI Tests + JaCoCo Coverage**: Added tests.
            - **Picture Profiles Support (`0xD23F`) & Looks Toggle**:
              - Added toggle on Looks screen.

            ### Changed
            - **Sony Alpha Industrial UI/UX & Color Hierarchy Redesign (All 5 Tabs)**:
              - Updated primitives and chrome.
            - **Codebase Hardening, Decomposition & Compose Stability**: Internal refactors.

            ### Fixed
            - **R8 Release SSH Tunneling Fix (`app/proguard-rules.pro`)**: Restored JSch keep rule.
            - **Rapid USB PTP Session Handoff (`UsbPtpSession`)**:
              - Added 220 ms reopen cooldown.
        """.trimIndent()

        val summary = ReleaseNotesFormatter.summarizeForUsers(raw)
        assertTrue(summary.hasMoreOnGitHub)
        assertEquals(listOf("What's New", "Improvements", "Fixes"), summary.sections.map { it.title })

        val added = summary.sections[0].items
        assertEquals(
            listOf(
                "Picture Profile Color Palette & Live Tone Curve",
                "Picture Profiles Support & Looks Toggle",
            ),
            added,
        )

        val changed = summary.sections[1].items
        assertEquals(
            listOf("Sony Alpha Industrial UI/UX & Color Hierarchy Redesign (All 5 Tabs)"),
            changed,
        )

        val fixed = summary.sections[2].items
        assertEquals(listOf("Rapid USB PTP Session Handoff"), fixed)
    }

    @Test
    fun `summarizeForUsers falls back to keeping technical items when no user-facing items remain`() {
        val raw = """
            ### Fixed
            - **R8 Release SSH Tunneling Fix (`app/proguard-rules.pro`)**: Restored keep rule.
            - **Static Analysis & Detekt Rules**: Tightened LargeClass threshold.
        """.trimIndent()

        val summary = ReleaseNotesFormatter.summarizeForUsers(raw)
        assertEquals(1, summary.sections.size)
        assertEquals("Fixes", summary.sections[0].title)
        assertEquals(
            listOf(
                "R8 Release SSH Tunneling Fix",
                "Static Analysis & Detekt Rules",
            ),
            summary.sections[0].items,
        )
    }

    @Test
    fun `summarizeForUsers cleans github generated notes and skips full changelog link`() {
        val raw = """
            ## What's Changed
            * feat(looks): add film grain preview by @zephyr in https://github.com/Zephyr73/SonyCompanion/pull/12
            * chore(ci): bump gradle cache by @bot in https://github.com/Zephyr73/SonyCompanion/pull/13
            * fix: prevent crash when camera disconnects (0x2003) by @zephyr in https://github.com/Zephyr73/SonyCompanion/pull/14

            **Full Changelog**: https://github.com/Zephyr73/SonyCompanion/compare/v0.1.30...v0.1.31
        """.trimIndent()

        val summary = ReleaseNotesFormatter.summarizeForUsers(raw)
        assertTrue(summary.hasMoreOnGitHub)
        assertEquals(1, summary.sections.size)
        assertEquals("Highlights", summary.sections[0].title)
        assertEquals(
            listOf(
                "Add film grain preview",
                "Prevent crash when camera disconnects",
            ),
            summary.sections[0].items,
        )
    }

    @Test
    fun `summarizeForUsers returns empty summary for blank notes`() {
        val summary = ReleaseNotesFormatter.summarizeForUsers("   \n  ")
        assertTrue(summary.sections.isEmpty())
        assertFalse(summary.hasMoreOnGitHub)
    }
}
