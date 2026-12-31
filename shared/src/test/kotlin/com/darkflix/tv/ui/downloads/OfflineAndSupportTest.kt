package com.darkflix.tv.ui.downloads

import com.darkflix.tv.core.NoticeCenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAndSupportTest {
    @Test
    fun `notice center keeps the latest notice and dismisses only it`() {
        val notices = NoticeCenter()
        assertNull(notices.current.value)

        notices.show("   ")
        assertNull(notices.current.value)

        notices.show("Téléchargement lancé")
        val first = notices.current.value!!
        assertEquals("Téléchargement lancé", first.message)
        assertEquals(5_000L, first.durationMillis)

        notices.show("Téléchargements lancés : 3", durationMillis = 3_000L)
        val second = notices.current.value!!
        assertTrue(second.id != first.id)
        assertEquals(3_000L, second.durationMillis)

        // Dismissing the replaced notice does nothing; dismissing the current one clears it.
        notices.dismiss(first.id)
        assertEquals(second, notices.current.value)
        notices.dismiss(second.id)
        assertNull(notices.current.value)
    }

    @Test
    fun `download sizes and speeds are formatted for each language`() {
        assertNull(DownloadFormatting.formatBytes(-1L, french = true))
        assertEquals("0 o", DownloadFormatting.formatBytes(0L, french = true))
        assertEquals("1023 o", DownloadFormatting.formatBytes(1023L, french = true))
        assertEquals("1,0 Ko", DownloadFormatting.formatBytes(1024L, french = true))
        assertEquals("1,5 Mo", DownloadFormatting.formatBytes(1_572_864L, french = true))
        assertEquals("2,0 Go", DownloadFormatting.formatBytes(2L * 1024 * 1024 * 1024, french = true))
        assertEquals("1.0 KB", DownloadFormatting.formatBytes(1024L, french = false))
        assertEquals("1.5 MB", DownloadFormatting.formatBytes(1_572_864L, french = false))
        assertEquals("2.0 GB", DownloadFormatting.formatBytes(2L * 1024 * 1024 * 1024, french = false))
    }
}
