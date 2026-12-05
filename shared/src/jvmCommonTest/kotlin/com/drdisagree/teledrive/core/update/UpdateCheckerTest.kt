package com.drdisagree.teledrive.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun `android prefers the universal apk over abi splits`() {
        val release = UpdateChecker("1.6.18", UpdateTarget.ANDROID).parseRelease(SAMPLE_RELEASE)!!

        assertEquals("1.10.0", release.version)
        assertEquals(
            "https://example.com/TeleVault-1.10.0-universal-release.apk",
            release.downloadUrl
        )
        assertEquals("https://example.com/releases/v1.10.0", release.pageUrl)
    }

    @Test
    fun `desktop targets pick their native installer or fall back to the release page`() {
        val windows = UpdateChecker("1.6.18", UpdateTarget.WINDOWS).parseRelease(SAMPLE_RELEASE)!!
        val macos = UpdateChecker("1.6.18", UpdateTarget.MACOS).parseRelease(SAMPLE_RELEASE)!!
        val linux = UpdateChecker("1.6.18", UpdateTarget.LINUX).parseRelease(SAMPLE_RELEASE)!!

        assertEquals("https://example.com/TeleVault-1.10.0.msi", windows.downloadUrl)
        assertEquals("a".repeat(64), windows.sha256)
        assertNull(macos.sha256)
        assertEquals("https://example.com/TeleVault-1.10.0.dmg", macos.downloadUrl)
        assertEquals("https://example.com/releases/v1.10.0", linux.downloadUrl)
    }

    @Test
    fun `missing matching assets falls back to the release page`() {
        val minimal = """
            {
              "tag_name": "v1.10.0",
              "html_url": "https://example.com/releases/v1.10.0",
              "body": "Notes",
              "assets": []
            }
        """.trimIndent()

        val release = UpdateChecker("1.6.18", UpdateTarget.ANDROID).parseRelease(minimal)!!
        assertEquals("https://example.com/releases/v1.10.0", release.downloadUrl)
    }

    @Test
    fun `equal, older, draft, and prerelease tags are ignored`() {
        assertNull(UpdateChecker("1.10.0", UpdateTarget.ANDROID).parseRelease(SAMPLE_RELEASE))
        assertNull(UpdateChecker("1.11.0", UpdateTarget.ANDROID).parseRelease(SAMPLE_RELEASE))
        assertNull(
            UpdateChecker("1.0.0", UpdateTarget.ANDROID).parseRelease(
                SAMPLE_RELEASE.replace("\"prerelease\": false", "\"prerelease\": true")
            )
        )
        assertNull(
            UpdateChecker("1.0.0", UpdateTarget.ANDROID).parseRelease(
                SAMPLE_RELEASE.replace("\"draft\": false", "\"draft\": true")
            )
        )
    }

    private companion object {
        val SAMPLE_RELEASE = """
            {
              "tag_name": "v1.10.0",
              "html_url": "https://example.com/releases/v1.10.0",
              "body": "  Bug fixes  ",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "TeleVault-1.10.0-arm64-v8a-release.apk",
                  "browser_download_url": "https://example.com/TeleVault-1.10.0-arm64-v8a-release.apk"
                },
                {
                  "name": "TeleVault-1.10.0-universal-release.apk",
                  "browser_download_url": "https://example.com/TeleVault-1.10.0-universal-release.apk"
                },
                {
                  "name": "TeleVault-1.10.0.msi",
                  "browser_download_url": "https://example.com/TeleVault-1.10.0.msi",
                  "digest": "sha256:${"a".repeat(64)}"
                },
                {
                  "name": "TeleVault-1.10.0.dmg",
                  "browser_download_url": "https://example.com/TeleVault-1.10.0.dmg"
                }
              ]
            }
        """.trimIndent()
    }
}
