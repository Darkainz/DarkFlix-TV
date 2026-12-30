package com.darkflix.tv.download

import com.darkflix.tv.playback.source
import com.darkflix.tv.provider.StreamKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPlannerTest {
    private fun hls(id: String, quality: String?, kind: StreamKind = StreamKind.HLS) =
        source("a", id, quality = quality, kind = kind)

    @Test
    fun `only native playable sources are candidates`() {
        val candidates = DownloadPlanner.candidates(
            listOf(
                hls("ok", "720p"),
                source("a", "embed", kind = StreamKind.WEB_EMBED),
                source("a", "unavailable", kind = StreamKind.PROGRESSIVE).copy(unavailabilityReason = "Compte requis"),
                source("a", "bad-url", kind = StreamKind.DASH).copy(url = "/relative.mpd"),
                source("a", "dash", kind = StreamKind.DASH),
                source("a", "progressive", kind = StreamKind.PROGRESSIVE),
            ),
        )
        assertEquals(listOf("ok", "dash", "progressive"), candidates.map { it.id })
    }

    @Test
    fun `exact requested height wins`() {
        val sources = listOf(hls("1080", "1080p"), hls("720", "720p"), hls("480", "480p"))
        assertEquals("720", DownloadPlanner.select(sources, DownloadQuality.P720)?.id)
    }

    @Test
    fun `closest below the target wins over anything above`() {
        val sources = listOf(hls("1080", "1080p"), hls("480", "480p"), hls("360", "360p"))
        assertEquals("480", DownloadPlanner.select(sources, DownloadQuality.P720)?.id)
    }

    @Test
    fun `when everything is above the target the smallest above wins`() {
        val sources = listOf(hls("2160", "2160p"), hls("1080", "1080p"), hls("720", "720p"))
        assertEquals("720", DownloadPlanner.select(sources, DownloadQuality.P480)?.id)
    }

    @Test
    fun `best takes the highest known quality and unknown labels come last`() {
        val sources = listOf(hls("unknown", null), hls("480", "480p"), hls("1080", "1080p"), hls("720", "720p"))
        assertEquals("1080", DownloadPlanner.select(sources, DownloadQuality.BEST)?.id)
    }

    @Test
    fun `ties keep the provider order`() {
        val sources = listOf(hls("first", "720p"), hls("second", "720p"))
        assertEquals("first", DownloadPlanner.select(sources, DownloadQuality.P720)?.id)
        assertEquals("first", DownloadPlanner.select(sources, DownloadQuality.BEST)?.id)
    }

    @Test
    fun `only unknown qualities fall back to the first source`() {
        val sources = listOf(hls("first", null), hls("second", null))
        assertEquals("first", DownloadPlanner.select(sources, DownloadQuality.P720)?.id)
    }

    @Test
    fun `no candidate selects nothing`() {
        assertNull(DownloadPlanner.select(emptyList(), DownloadQuality.BEST))
        assertNull(DownloadPlanner.select(listOf(source("a", "embed", kind = StreamKind.WEB_EMBED)), DownloadQuality.BEST))
    }

    @Test
    fun `quality label shows the real height or falls back to the provider label`() {
        assertEquals("1080p", DownloadPlanner.qualityLabel(hls("x", "1080p"), DownloadQuality.P720))
        assertEquals("720p", DownloadPlanner.qualityLabel(hls("x", "HD"), DownloadQuality.P720))
        assertEquals("Auto", DownloadPlanner.qualityLabel(hls("x", "Auto"), DownloadQuality.P720))
        assertEquals("720p", DownloadPlanner.qualityLabel(hls("x", null), DownloadQuality.P720))
        assertEquals(DownloadQuality.BEST.label, DownloadPlanner.qualityLabel(hls("x", "  "), DownloadQuality.BEST))
        assertTrue(DownloadQuality.BEST.label.isNotBlank())
        assertEquals("720p", DownloadQuality.P720.label)
        assertNull(DownloadQuality.BEST.height)
    }

    @Test
    fun `download quality heights follow the advertised resolutions`() {
        assertEquals(
            listOf(null, 1080, 720, 480, 360),
            DownloadQuality.presets.map { it.height },
        )
    }
}
