package com.darkflix.tv.download

import androidx.media3.datasource.cache.Cache
import com.darkflix.tv.data.local.DarkFlixDatabase
import com.darkflix.tv.data.local.DarkFlixDownloadDatabase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class DownloadStorageTest {
    /** A download row holds the stream's headers and keys (Jellyfin token, cookies): it stays on the device. */
    @Test
    fun `downloads live in a database that no backup includes`() {
        assertFalse(DarkFlixDatabase::class.java.methods.any { it.name == "downloadDao" })
        for (rules in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val text = File("src/main/res/xml/$rules").readText()
            val included = Regex("""<include domain="database" path="([^"]+)"""").findAll(text).map { it.groupValues[1] }.toSet()
            assertTrue(rules, "darkflix-library" in included)
            assertFalse(rules, DarkFlixDownloadDatabase.NAME in included)
        }
    }

    /** targetSdk 36: without these the service cannot run in the foreground. */
    @Test
    fun `the download service is declared as a data sync foreground service`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val service = Regex("""<service[^>]*DarkFlixDownloadService[^>]*>""").find(manifest)!!.value
        assertTrue("android:foregroundServiceType=\"dataSync\"" in service)
        for (name in listOf("FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "POST_NOTIFICATIONS")) {
            assertTrue(name, "android.permission.$name\"" in manifest)
        }
    }

    @Test
    fun `a full or unwritable disk is told apart from a cut connection`() {
        assertTrue(isStorageFailure(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(isStorageFailure(IOException("segment", Cache.CacheException("cannot create file"))))
        assertFalse(isStorageFailure(IOException("Connection reset")))
        assertFalse(isStorageFailure(null))
    }
}
