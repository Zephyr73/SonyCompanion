package com.sonycompanion.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `isNewerVersion compares major minor patch accurately`() {
        assertTrue(AppUpdater.isNewerVersion("v0.1.16", "0.1.15"))
        assertTrue(AppUpdater.isNewerVersion("0.2.0", "0.1.99"))
        assertTrue(AppUpdater.isNewerVersion("1.0.0", "0.9.9"))
        assertTrue(AppUpdater.isNewerVersion("V0.1.20-rc1", "0.1.19"))

        assertFalse(AppUpdater.isNewerVersion("v0.1.15", "0.1.15"))
        assertFalse(AppUpdater.isNewerVersion("0.1.14", "0.1.15"))
        assertFalse(AppUpdater.isNewerVersion("0.0.99", "0.1.0"))
    }

    @Test
    fun `isTrustedGithubUrl allows only https github and githubusercontent hosts`() {
        assertTrue(AppUpdater.isTrustedGithubUrl("https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.16/app.apk"))
        assertTrue(AppUpdater.isTrustedGithubUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))

        assertFalse(AppUpdater.isTrustedGithubUrl("http://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.16/app.apk"))
        assertFalse(AppUpdater.isTrustedGithubUrl("https://github.com.attacker.tld/app.apk"))
        assertFalse(AppUpdater.isTrustedGithubUrl("https://evil.example.com/app.apk"))
        assertFalse(AppUpdater.isTrustedGithubUrl("not a url"))
    }

    @Test
    fun `parseReleaseJson picks trusted apk asset with size and release notes`() {
        val json = """
            {
              "tag_name": "v0.1.16",
              "body": "### Fixed\n- Release signing for in-place updates",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.16/checksums.txt"
                },
                {
                  "name": "evil.apk",
                  "size": 100,
                  "browser_download_url": "https://evil.example.com/evil.apk"
                },
                {
                  "name": "SonyCompanion-v0.1.16.apk",
                  "size": 15432100,
                  "browser_download_url": "https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.16/SonyCompanion-v0.1.16.apk"
                },
                {
                  "name": "SonyCompanion-v0.1.16.apk.sha256",
                  "size": 98,
                  "browser_download_url": "https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.16/SonyCompanion-v0.1.16.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdater.parseReleaseJson(json)
        assertEquals("v0.1.16", info.tagName)
        assertEquals("0.1.16", info.versionName)
        assertEquals("SonyCompanion-v0.1.16.apk", info.apkName)
        assertEquals(15432100L, info.apkSizeBytes)
        assertTrue(info.releaseNotes.contains("Release signing"))
        assertTrue(info.apkUrl.startsWith("https://github.com/"))
        assertEquals(
            "https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.16/SonyCompanion-v0.1.16.apk.sha256",
            info.sha256Url,
        )
        assertEquals(
            "https://github.com/Zephyr73/SonyCompanion/releases/tag/v0.1.16",
            info.releaseUrl,
        )
    }

    @Test
    fun `parseReleaseJson uses trusted html_url and falls back when untrusted`() {
        val trustedJson = """
            {
              "tag_name": "v0.1.58",
              "html_url": "https://github.com/Zephyr73/SonyCompanion/releases/tag/v0.1.58",
              "assets": [
                {
                  "name": "SonyCompanion-v0.1.58.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.58/SonyCompanion-v0.1.58.apk"
                }
              ]
            }
        """.trimIndent()
        assertEquals(
            "https://github.com/Zephyr73/SonyCompanion/releases/tag/v0.1.58",
            AppUpdater.parseReleaseJson(trustedJson, "Zephyr73/SonyCompanion").releaseUrl,
        )

        val untrustedJson = trustedJson.replace(
            "https://github.com/Zephyr73/SonyCompanion/releases/tag/v0.1.58",
            "https://evil.example.com/fake-release",
        )
        assertEquals(
            "https://github.com/Zephyr73/SonyCompanion/releases/tag/v0.1.58",
            AppUpdater.parseReleaseJson(untrustedJson, "Zephyr73/SonyCompanion").releaseUrl,
        )
        assertEquals(
            "https://github.com/Zephyr73/SonyCompanion/blob/main/CHANGELOG.md",
            AppUpdater.buildFullChangelogUrl("Zephyr73/SonyCompanion"),
        )
    }

    @Test
    fun `extractSha256Hex parses gnu sha256sum output and rejects malformed digests`() {
        val digest = "A1B2C3D4".repeat(8)
        assertEquals(
            digest.lowercase(),
            AppUpdater.extractSha256Hex("$digest  SonyCompanion-v0.1.30.apk\n"),
        )
        assertEquals(null, AppUpdater.extractSha256Hex("short-checksum"))
    }
}
