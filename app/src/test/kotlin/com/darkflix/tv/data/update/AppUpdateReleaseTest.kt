package com.darkflix.tv.data.update

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateReleaseTest {
    @Test
    fun `parses trusted release metadata and normalizes its checksum`() {
        val release = AppUpdateRelease.parse(metadata(sha256 = "A".repeat(64)))

        assertTrue(release.isNewerThan(currentVersionCode = 5))
        assertFalse(release.isNewerThan(currentVersionCode = 6))
        assertTrue(release.sha256.all { it == 'a' })
    }

    @Test
    fun `rejects invalid versions codes checksums and release asset urls`() {
        assertRejected(metadata(versionName = "latest"))
        assertRejected(metadata(versionCode = 0))
        assertRejected(metadata(sha256 = "not-a-checksum"))
        assertRejected(metadata(apkUrl = "https://example.com/DarkFlix-TV-0.3.4.apk"))
        assertRejected(metadata(apkUrl = "http://github.com/Darkainz/DarkFlix-TV/releases/download/v0.3.4/DarkFlix-TV-0.3.4.apk"))
        assertRejected(metadata(apkUrl = "https://github.com/Darkainz/DarkFlix-TV/releases/download/v0.3.3/DarkFlix-TV-0.3.4.apk"))
        assertRejected("""{"versionName":"0.3.4","versionCode":6,"apkUrl":"https://github.com/Darkainz/DarkFlix-TV/releases/download/v0.3.4/DarkFlix-TV-0.3.4.apk"}""")
    }

    @Test
    fun `checksum verification detects changed APK bytes`() {
        val release = AppUpdateRelease.parse(
            metadata(sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
        )

        assertTrue(release.checksumMatches("abc".toByteArray()))
        assertFalse(release.checksumMatches("abd".toByteArray()))
    }

    private fun assertRejected(json: String) {
        val error = runCatching { AppUpdateRelease.parse(json) }.exceptionOrNull()
        assertTrue("Expected invalid metadata to be rejected, got $error", error is IOException || error is IllegalArgumentException)
    }

    private fun metadata(
        versionName: String = "0.3.4",
        versionCode: Int = 6,
        apkUrl: String = "https://github.com/Darkainz/DarkFlix-TV/releases/download/v$versionName/DarkFlix-TV-$versionName.apk",
        sha256: String = "a".repeat(64),
    ): String = """
        {
          "versionName": "$versionName",
          "versionCode": $versionCode,
          "apkUrl": "$apkUrl",
          "sha256": "$sha256"
        }
    """.trimIndent()
}
