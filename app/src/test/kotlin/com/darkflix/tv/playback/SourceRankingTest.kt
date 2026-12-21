package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.SubtitleTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceRankingTest {

    @Test
    fun `parses quality labels`() {
        assertEquals(1080, SourceRanking.qualityHeight("1080p"))
        assertEquals(720, SourceRanking.qualityHeight("HD 720"))
        assertEquals(2160, SourceRanking.qualityHeight("4K HDR"))
        assertEquals(720, SourceRanking.qualityHeight("HD"))
        assertEquals(1080, SourceRanking.qualityHeight("Full HD"))
        assertEquals(0, SourceRanking.qualityHeight(null))
        assertEquals(0, SourceRanking.qualityHeight("Auto"))
    }

    @Test
    fun `french dub tags match the french preference but VOSTFR does not`() {
        assertTrue(SourceRanking.matchesLanguage(source("a", "1", language = "VF"), "fr"))
        assertTrue(SourceRanking.matchesLanguage(source("a", "1", language = "fra"), "fr"))
        assertFalse(SourceRanking.matchesLanguage(source("a", "1", language = "VOSTFR"), "fr"))
        assertFalse(SourceRanking.matchesLanguage(source("a", "1", language = null), "fr"))
    }

    @Test
    fun `native sources first, then language, then quality, then original order`() {
        val embed = source("a", "embed", language = "fr", quality = "1080p", kind = StreamKind.WEB_EMBED)
        val vost = source("b", "vost", language = "VOSTFR", quality = "1080p")
        val vf720 = source("b", "vf720", language = "VF", quality = "720p")
        val vf1080 = source("c", "vf1080", language = "VF", quality = "1080p")
        val vf1080bis = source("c", "vf1080bis", language = "VF", quality = "1080p")

        val ranked = SourceRanking.rank(listOf(embed, vost, vf720, vf1080, vf1080bis), "fr")

        assertEquals(listOf("vf1080", "vf1080bis", "vf720", "vost", "embed"), ranked.map { it.id })
    }

    @Test
    fun `groups are ordered by their best source`() {
        val groups = SourceRanking.groupByProvider(
            listOf(source("a", "a1", quality = "480p"), source("b", "b1", quality = "1080p"), source("a", "a2", quality = "720p")),
            preferredLanguage = null,
        )
        assertEquals(listOf("b", "a"), groups.map { it.first })
        assertEquals(listOf("a2", "a1"), groups[1].second.map { it.id })
    }

    @Test
    fun `stream media maps kinds, subtitles and url schemes`() {
        assertEquals(StreamMedia.MIME_HLS, StreamMedia.mimeTypeFor(StreamKind.HLS))
        assertEquals(StreamMedia.MIME_DASH, StreamMedia.mimeTypeFor(StreamKind.DASH))
        assertEquals(null, StreamMedia.mimeTypeFor(StreamKind.PROGRESSIVE))

        assertEquals(StreamMedia.MIME_SRT, StreamMedia.subtitleMimeType(SubtitleTrack("https://x.example/fr.srt", "fr", "Français")))
        assertEquals(StreamMedia.MIME_VTT, StreamMedia.subtitleMimeType(SubtitleTrack("https://x.example/sub?id=1", "fr", "Français")))
        assertEquals(
            StreamMedia.MIME_SSA,
            StreamMedia.subtitleMimeType(SubtitleTrack("https://x.example/sub?id=1", "fr", "Français", mimeType = "text/x-ssa")),
        )

        assertTrue(StreamMedia.isAllowedUrl("http://192.168.1.10:8096/video.mkv", StreamKind.PROGRESSIVE))
        assertFalse(StreamMedia.isAllowedUrl("http://player.example/embed/1", StreamKind.WEB_EMBED))
        assertFalse(StreamMedia.isAllowedUrl("file:///sdcard/video.mp4", StreamKind.PROGRESSIVE))
        assertFalse(StreamMedia.isAllowedUrl("javascript:alert(1)", StreamKind.WEB_EMBED))

        assertTrue(StreamMedia.isEmbedNavigationAllowed("player.example", "https://cdn.player.example/v/1"))
        assertTrue(StreamMedia.isEmbedNavigationAllowed("www.player.example", "https://player.example/v/1"))
        assertFalse(StreamMedia.isEmbedNavigationAllowed("player.example", "https://ads.example/click"))
        assertFalse(StreamMedia.isEmbedNavigationAllowed("player.example", "http://player.example/v/1"))
        assertFalse(StreamMedia.isEmbedNavigationAllowed("player.example", "https://player.example:8443/v/1"))
        assertFalse(StreamMedia.isEmbedNavigationAllowed("player.example", "https://user@player.example/v/1"))
        assertFalse(StreamMedia.isEmbedNavigationAllowed("player.example", "https://evilplayer.example/"))
        assertTrue(StreamMedia.isAllowedEmbedSource("https://player.example/embed/1"))
        assertTrue(StreamMedia.isAllowedEmbedSource("https://cdn.player.example/embed/1", setOf("player.example")))
        assertFalse(StreamMedia.isAllowedEmbedSource("http://player.example/embed/1"))
        assertFalse(StreamMedia.isAllowedEmbedSource("https://player.example:8443/embed/1"))
        assertFalse(StreamMedia.isAllowedEmbedSource("https://other.example/embed/1", setOf("player.example")))
    }

    @Test
    fun `only a refused main frame redirect before anything is shown is a dead end`() {
        val hosts = setOf("player.example")
        val elsewhere = "https://other.example/e/1"
        fun deadEnd(url: String, mainFrame: Boolean = true, redirect: Boolean = true, shown: Boolean = false) =
            StreamMedia.isDeadEndRedirect(hosts, url, mainFrame, redirect, shown)

        assertTrue(deadEnd(elsewhere))
        assertFalse(deadEnd("https://cdn.player.example/e/1"))
        // Ads inside the player or after it loaded stay silently ignored: the source may well be working.
        // "shown" starts at the first visible commit, earlier than the load event.
        assertFalse(deadEnd(elsewhere, mainFrame = false))
        assertFalse(deadEnd(elsewhere, redirect = false))
        assertFalse(deadEnd(elsewhere, shown = true))
    }

    @Test
    fun `blocked redirect interstitial fails only for a refused main frame navigation`() {
        val hosts = setOf("voe.sx")
        val elsewhere = "https://other.example/e/1"
        fun blocked(title: String?, url: String = elsewhere, mainFrame: Boolean = true) =
            StreamMedia.isBlockedRedirectInterstitial(title, hosts, url, mainFrame)

        assertTrue(blocked("Redirecting..."))
        assertTrue(blocked(" redirecting... "))
        assertFalse(blocked("Redirecting...", url = "https://cdn.voe.sx/e/1"))
        assertFalse(blocked("Redirecting...", mainFrame = false))
        assertFalse(blocked("Video player"))
    }

    @Test
    fun `unavailable sources rank after playable options`() {
        val unavailable = source("a", "missing", quality = "4K").copy(
            url = "",
            unavailabilityReason = "Identifiant introuvable.",
        )
        val playable = source("a", "known", kind = StreamKind.WEB_EMBED)

        assertEquals(listOf("known", "missing"), SourceRanking.rank(listOf(unavailable, playable), null).map { it.id })
    }
}
