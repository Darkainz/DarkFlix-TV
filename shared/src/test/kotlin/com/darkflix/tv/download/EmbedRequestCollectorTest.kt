package com.darkflix.tv.download

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedRequestCollectorTest {
    private val embedUrl = "https://movix.example/embed/123"
    private val userAgent = "Mozilla/5.0 (Linux; Android 14) Chrome/126.0 Mobile Safari/537.36"

    @Test
    fun `collector keeps only HLS and DASH manifests on public non-ad hosts`() {
        val collector = EmbedRequestCollector(embedUrl, userAgent)

        assertNotNull(collector.onRequest("https://cdn.example/master.m3u8?token=abc", emptyMap()))
        assertNotNull(collector.onRequest("https://cdn.example/video.m3u", emptyMap()))
        assertNotNull(collector.onRequest("https://cdn.example/stream.mpd", emptyMap()))

        // Segments and playlists chunks are never standalone download candidates.
        assertNull(collector.onRequest("https://cdn.example/seg-001.ts", emptyMap()))
        assertNull(collector.onRequest("https://cdn.example/init.m4s", emptyMap()))
        assertNull(collector.onRequest("https://cdn.example/index.html", emptyMap()))
        // Known ad/tracker hosts and LAN/loopback addresses are refused.
        assertNull(collector.onRequest("https://doubleclick.net/ad.m3u8", emptyMap()))
        assertNull(collector.onRequest("http://192.168.1.20/router.m3u8", emptyMap()))
        assertNull(collector.onRequest("http://127.0.0.1/local.m3u8", emptyMap()))
        // Non-http schemes never pass.
        assertNull(collector.onRequest("file:///tmp/a.m3u8", emptyMap()))

        assertEquals(3, collector.candidates().size)
        assertEquals(StreamKind.HLS, collector.candidates()[0].kindHint)
        assertEquals(StreamKind.DASH, collector.candidates()[2].kindHint)
    }

    @Test
    fun `collector replays safe headers only and never cookies`() {
        val collector = EmbedRequestCollector(embedUrl, userAgent)
        val candidate = collector.onRequest(
            "https://cdn.example/master.m3u8",
            mapOf(
                "Referer" to "https://player.example/embed",
                "Origin" to "https://player.example",
                "Cookie" to "session=secret",
            ),
        )!!

        assertEquals("https://player.example/embed", candidate.headers["Referer"])
        assertEquals("https://player.example", candidate.headers["Origin"])
        assertEquals(userAgent, candidate.headers["User-Agent"])
        assertNull(candidate.headers["Cookie"])
    }

    @Test
    fun `collector captures subtitle languages and respects capacity limits`() {
        val collector = EmbedRequestCollector(embedUrl, userAgent, maxCandidates = 1, maxSubtitles = 2)
        collector.onRequest("https://cdn.example/subs/movie.fr.vtt", emptyMap())
        collector.onRequest("https://cdn.example/subs/audio.srt?lang=fra", emptyMap())
        collector.onRequest("https://cdn.example/subs/extra.en.vtt", emptyMap())

        val tracks = collector.subtitleSnapshot()
        assertEquals(2, tracks.size)
        assertEquals("fr", tracks[0].language)
        assertTrue(tracks[0].label.isNotBlank())
        assertEquals("fr", tracks[1].language)

        collector.onRequest("https://cdn.example/one.m3u8", emptyMap())
        collector.onRequest("https://cdn.example/two.m3u8", emptyMap())
        assertEquals(1, collector.candidates().size)
    }

    @Test
    fun `None bridge and launch order stay predictable`() = runTest {
        val embed = StreamSource("movix", "e", "Embed", "https://movix.example/e", StreamKind.WEB_EMBED)
        assertTrue(EmbedCaptureBridge.None.capture(embed).isEmpty())

        fun route(id: String, lang: String?) = StreamSource(
            "movix", id, id, "https://movix.example/$id", StreamKind.WEB_EMBED, language = lang,
        )
        val ordered = embedLaunchOrder(
            listOf(route("vf1", "VF"), route("vf2", "VF"), route("vostfr", "VOSTFR"), route("vo", "VO")),
        )
        assertEquals(listOf("vf1", "vostfr", "vo", "vf2"), ordered.map { it.id })
    }

    @Test
    fun `collector accepts non standard manifest paths and orders strong hints first`() {
        val collector = EmbedRequestCollector(embedUrl, userAgent)
        assertNotNull(collector.onRequest("https://cdn.example/AbCdEf/manifest.vfm", emptyMap()))
        assertNotNull(collector.onRequest("https://cdn.example/player/playlist", emptyMap()))
        assertNotNull(collector.onRequest("https://cdn.example/master.m3u8?token=x", emptyMap()))
        // Scripts and static assets named like manifests are never probed.
        assertNull(collector.onRequest("https://cdn.example/assets/manifest.js", emptyMap()))
        assertNull(collector.onRequest("https://cdn.example/assets/manifest.css", emptyMap()))

        val urls = collector.candidates().map { it.url }
        assertEquals("https://cdn.example/master.m3u8?token=x", urls.first())
        assertEquals(3, urls.size)
    }

    @Test
    fun `launch order never lets untagged routes precede tagged French routes`() {
        fun route(id: String, lang: String?) = StreamSource(
            "movix", id, id, "https://movix.example/$id", StreamKind.WEB_EMBED, language = lang,
        )
        val ordered = embedLaunchOrder(
            listOf(route("u1", null), route("u2", null), route("multi", "MULTI"), route("vf", "VF")),
        )
        assertEquals(listOf("vf", "multi", "u1", "u2"), ordered.map { it.id })
    }
}
