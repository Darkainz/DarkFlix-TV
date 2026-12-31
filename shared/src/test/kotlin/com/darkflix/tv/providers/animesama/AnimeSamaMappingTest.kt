package com.darkflix.tv.providers.animesama

import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.StreamKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimeSamaMappingTest {
    private fun season(
        id: String,
        number: Int,
        type: String = "Série",
        provider: String? = ANIME_SAMA_ID,
        url: String? = "https://anime-sama.tv/catalogue/x/$id/vostfr/",
        sourceNumber: Int? = number,
    ) = Season(
        id = id,
        number = number,
        title = id,
        episodes = emptyList(),
        providerId = provider,
        sourceUrl = url,
        contentType = type,
        sourceSeasonNumber = sourceNumber,
    )

    private val own = listOf(
        season("saison1", 1),
        season("saison2", 2),
        season("film", 3, type = "Film", sourceNumber = null),
    )

    @Test
    fun ownSeasonIsUsedAsIs() {
        val requested = own[1]
        assertEquals(requested, matchSeasonForRequest(own, requested, wantsFilm = false))
    }

    @Test
    fun foreignSeasonMatchesBySeasonNumberOnSerieSeasons() {
        val tmdbSeason = season("tmdb-s3", 3, provider = "tmdb", url = null)
        // Number 3 is taken by the film in the numbering; it must not match a "Série" request.
        assertNull(matchSeasonForRequest(own, tmdbSeason, wantsFilm = false))
        val tmdbSeason2 = season("tmdb-s2", 2, provider = "tmdb", url = null)
        assertEquals("saison2", matchSeasonForRequest(own, tmdbSeason2, wantsFilm = false)?.id)
    }

    @Test
    fun filmRequestTakesTheFilmSeason() {
        assertEquals("film", matchSeasonForRequest(own, null, wantsFilm = true)?.id)
        assertEquals("film", matchSeasonForRequest(own, null, wantsFilm = false)?.id)
    }

    @Test
    fun foreignFilmRequestPicksMatchingMovieAndOavStaysInOavGroup() {
        val seasons = listOf(
            season("film1", 4, type = "Film", sourceNumber = null).copy(title = "Film 1"),
            season("film2", 5, type = "Film", sourceNumber = null).copy(title = "Film 2"),
            season("oav1", 6, type = "OAV", sourceNumber = null).copy(title = "OAV 1"),
            season("oav2", 7, type = "OAV", sourceNumber = null).copy(title = "OAV 2"),
        )
        val film2 = season("tmdb-film2", 2, type = "Film", provider = "tmdb", url = null).copy(title = "Film 2")
        assertEquals("film2", matchSeasonForRequest(seasons, film2, wantsFilm = true)?.id)
        val oav2 = season("tmdb-oav2", 2, type = "OAV", provider = "tmdb", url = null).copy(title = "OAV 2")
        assertEquals("oav2", matchSeasonForRequest(seasons, oav2, wantsFilm = false)?.id)
    }

    @Test
    fun noFilmSeasonMeansNoMatch() {
        assertNull(matchSeasonForRequest(own.take(2), null, wantsFilm = true))
    }

    @Test
    fun resolverKeyRoundTrips() {
        val key = ResolverKey("https://anime-sama.tv/catalogue/one-piece/saison1/vf/", 12, "lien:3456")
        assertEquals(key, ResolverKey.decode(key.encode()))
    }

    @Test
    fun resolverKeySurvivesSeparatorsInTheUrl() {
        val key = ResolverKey("https://anime-sama.tv/catalogue/a%7Cb/saison1/vf/?x=1%7C2", 1, "lien:1")
        assertEquals(key, ResolverKey.decode(key.encode()))
    }

    @Test
    fun resolverKeyRejectsForeignHostsAndGarbage() {
        assertNull(ResolverKey.decode(ResolverKey("https://evil.example.com/catalogue/x/", 1, "lien:1").encode()))
        assertNull(ResolverKey.decode("nonsense"))
        assertNull(ResolverKey.decode("a|b|c"))
        assertNull(ResolverKey.decode("https%3A%2F%2Fanime-sama.tv%2Fcatalogue%2Fx%2F|0|lien%3A1"))
    }

    @Test
    fun classifiesUrlsByPathExtension() {
        assertEquals(StreamKind.HLS, classifyStreamUrl("https://cdn.example.com/v/index.m3u8?token=a"))
        assertEquals(StreamKind.PROGRESSIVE, classifyStreamUrl("https://cdn.example.com/v/EP1.MP4"))
        assertEquals(StreamKind.DASH, classifyStreamUrl("https://cdn.example.com/v/manifest.mpd?token=x"))
        assertEquals(StreamKind.PROGRESSIVE, classifyStreamUrl("https://cdn.example.com/v/EP1.mkv"))
        assertEquals(StreamKind.WEB_EMBED, classifyStreamUrl("https://embed.example.com/e/abc"))
        assertEquals(StreamKind.WEB_EMBED, classifyStreamUrl("https://embed.example.com/player?file=a.mp4"))
    }

    @Test
    fun originKeepsSchemeHostAndPort() {
        assertEquals("https://embed.example.com", originOf("https://embed.example.com/e/abc?x=1"))
        assertEquals("http://host:8080", originOf("http://host:8080/a"))
        assertNull(originOf("not a url"))
    }

    @Test
    fun seasonIdIsDerivedFromSlugAndPath() {
        assertEquals(
            "anime-sama:one-piece:saison1-vostfr",
            catalogSeasonId("one-piece", "https://anime-sama.tv/catalogue/one-piece/saison1/vostfr/"),
        )
    }
}
