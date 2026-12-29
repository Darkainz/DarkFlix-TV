package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.SubtitleTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun `language first, then native sources, then quality, then original order`() {
        val embed = source("a", "embed", language = "fr", quality = "1080p", kind = StreamKind.WEB_EMBED)
        val vost = source("b", "vost", language = "VOSTFR", quality = "1080p")
        val vf720 = source("b", "vf720", language = "VF", quality = "720p")
        val vf1080 = source("c", "vf1080", language = "VF", quality = "1080p")
        val vf1080bis = source("c", "vf1080bis", language = "VF", quality = "1080p")

        val ranked = SourceRanking.rank(listOf(embed, vost, vf720, vf1080, vf1080bis), "fr")

        // A French web page is worth more to a French viewer than a native VOSTFR stream.
        assertEquals(listOf("vf1080", "vf1080bis", "vf720", "embed", "vost"), ranked.map { it.id })
    }

    @Test
    fun `MULTI matches the french preference only`() {
        assertTrue(SourceRanking.matchesLanguage(source("a", "1", language = "MULTI"), "fr"))
        assertTrue(SourceRanking.matchesLanguage(source("a", "1", language = "multi"), "fra"))
        assertFalse(SourceRanking.matchesLanguage(source("a", "1", language = "MULTI"), "en"))
    }

    @Test
    fun `a wide film keeps its quality class`() {
        assertEquals(2160, SourceRanking.pictureHeight(3840, 1604))
        assertEquals(360, SourceRanking.pictureHeight(640, 360))
        assertEquals(1080, SourceRanking.pictureHeight(1440, 1080))
        assertEquals(0, SourceRanking.pictureHeight(-1, -1))
    }

    @Test
    fun `the picture a source really gave beats its label, and HD beats a source that played in SD`() {
        val uqload = source("m", "uqload", language = "VF", quality = "HD", kind = StreamKind.WEB_EMBED)
        val voe = source("m", "voe", language = "VF", quality = "HD", kind = StreamKind.WEB_EMBED)
        val vodix = source("m", "vodix", language = "MULTI", quality = "2160p", kind = StreamKind.WEB_EMBED)
        val unknown = source("m", "auto", language = "VF", quality = "Auto", kind = StreamKind.WEB_EMBED)
        val played = mapOf("uqload" to 3, "voe" to 0)

        val ranked = SourceRanking.rank(
            listOf(uqload, unknown, voe, vodix),
            "fr",
            memory = { played[it.id] ?: 0 },
            playedHeight = { if (it.id == "uqload") 360 else 0 },
        )

        assertEquals(listOf("vodix", "voe", "auto", "uqload"), ranked.map { it.id })
    }

    @Test
    fun `full HD comes before plain HD that played, and a played source leads its own class`() {
        val playedHd = source("m", "played-hd", language = "VF", quality = "720p")
        val fresh4k = source("m", "fresh-4k", language = "MULTI", quality = "2160p")
        val played1080 = source("m", "played-1080", language = "VF", quality = "1080p")
        val played = setOf("played-hd", "played-1080")

        val ranked = SourceRanking.rank(listOf(playedHd, fresh4k, played1080), "fr", memory = { if (it.id in played) 1 else 0 })

        assertEquals(listOf("played-1080", "fresh-4k", "played-hd"), ranked.map { it.id })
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
    fun `the same video on another address of its host is followed, nothing else is`() {
        val page = "https://voe.example/e/tras9z1vspqn"
        assertEquals("mirror.example", StreamMedia.mirrorHost(page, "https://mirror.example/e/tras9z1vspqn"))
        assertEquals("mirror.example", StreamMedia.mirrorHost(page, "https://www.mirror.example/e/tras9z1vspqn/?a=1"))
        assertEquals(
            "b.example",
            StreamMedia.mirrorHost("https://a.example/embed-lasa4b4tc6jl.html", "https://b.example/embed-lasa4b4tc6jl.html"),
        )
        // An ad, another video, a page without a code, a clear or local address.
        assertNull(StreamMedia.mirrorHost(page, "https://ads.example/win?v=tras9z1vspqn"))
        assertNull(StreamMedia.mirrorHost(page, "https://mirror.example/e/zzzz9z1vspqn"))
        assertNull(StreamMedia.mirrorHost("https://a.example/premium", "https://b.example/premium"))
        assertNull(StreamMedia.mirrorHost("https://a.example/", "https://b.example/"))
        assertNull(StreamMedia.mirrorHost(page, "http://mirror.example/e/tras9z1vspqn"))
        assertNull(StreamMedia.mirrorHost(page, "https://192.168.1.10/e/tras9z1vspqn"))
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
