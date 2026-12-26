package com.darkflix.tv.providers.streambert

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.InMemoryProviderSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamBertRoutesTest {
    @Test
    fun buildsMovieRoutesFromTheLegacyRouteTable() {
        val identity = StreamBertIdentity(
            type = StreamBertMediaKind.MOVIE,
            tmdbId = 123,
            imdbId = "tt1234567",
            kinopoiskId = "98765",
        )
        val expected = mapOf(
            StreamBertSource.VIDSRC to "https://vsembed.su/embed/movie/123?autoplay=1",
            StreamBertSource.VIDFAST to "https://vidfast.vc/movie/123?autoPlay=true&poster=true&title=true&pip=hide",
            StreamBertSource.VIDLOVE to "https://player.vidlove.cc/embed/movie/123?autoplay=true&autonext=false&tour=true&showNextEpisode=false&hideautonext=true&hidenextbutton=true",
            StreamBertSource.AETHER to "https://aether.ist/media/tmdb-movie-123",
            StreamBertSource.VIDRIFT to "https://embed.vidrift.net/embed/movie/123?title=true&hide=next%2Cepisodes%2Ccast",
            StreamBertSource.VIDNEST to "https://vidnest.fun/movie/123",
            StreamBertSource.DEVIDEOSRC to "https://devideosrc.co/custom/movie/tt1234567?autoplay=1&muted=0",
            StreamBertSource.FREMBED to "https://frembed.cv/embed/movie/123",
            StreamBertSource.KINOHUB to "https://on.kinohub.vip/movie/98765",
            StreamBertSource.HIANIME to null,
        )

        assertEquals(expected, StreamBertSource.entries.associateWith { buildStreamBertSourceUrl(it, identity) })
    }

    @Test
    fun buildsSeriesAndAnimeRoutesForEachSupportedPlayer() {
        val series = StreamBertIdentity(
            type = StreamBertMediaKind.SERIES,
            tmdbId = 123,
            imdbId = "tt1234567",
            season = 2,
            episode = 5,
        )
        val expectedSeries = mapOf(
            StreamBertSource.VIDSRC to "https://vsembed.su/embed/tv/123/2/5?autoplay=1",
            StreamBertSource.VIDFAST to "https://vidfast.vc/tv/123/2/5?autoPlay=true&poster=true&title=true&pip=hide",
            StreamBertSource.VIDLOVE to "https://player.vidlove.cc/embed/tv/123/2/5?autoplay=true&autonext=false&tour=true&showNextEpisode=false&hideautonext=true&hidenextbutton=true",
            StreamBertSource.AETHER to "https://aether.ist/media/tmdb-tv-123/2/5",
            StreamBertSource.VIDRIFT to "https://embed.vidrift.net/embed/tv/123/2/5?title=true&hide=next%2Cepisodes%2Ccast",
            StreamBertSource.VIDNEST to "https://vidnest.fun/tv/123/2/5",
            StreamBertSource.DEVIDEOSRC to "https://devideosrc.co/custom/serial/tt1234567/2/5?autoplay=1&muted=0",
            StreamBertSource.FREMBED to "https://frembed.cv/embed/serie/123?sa=2&epi=5",
            StreamBertSource.KINOHUB to null,
            StreamBertSource.HIANIME to null,
        )
        assertEquals(expectedSeries, StreamBertSource.entries.associateWith { buildStreamBertSourceUrl(it, series) })

        val anime = series.copy(
            type = StreamBertMediaKind.ANIME,
            anilistId = 456,
            language = "dub",
        )
        val expectedAnime = expectedSeries.toMutableMap().apply {
            put(StreamBertSource.VIDNEST, "https://vidnest.fun/anime/456/5/dub")
            put(StreamBertSource.HIANIME, "https://hianime.fm")
        }
        assertEquals(expectedAnime, StreamBertSource.entries.associateWith { buildStreamBertSourceUrl(it, anime) })
    }

    @Test
    fun animeRoutesKeepTheirOwnEpisodeWhileTmdbRoutesUseTmdbNumbering() {
        // Second cour of a show: episode 1 of the anime is episode 13 of TMDB season 2.
        val identity = StreamBertIdentity(
            StreamBertMediaKind.ANIME,
            tmdbId = 100,
            anilistId = 456,
            season = 2,
            episode = 13,
            animeEpisode = 1,
        )
        assertEquals("https://vsembed.su/embed/tv/100/2/13?autoplay=1", buildStreamBertSourceUrl(StreamBertSource.VIDSRC, identity))
        assertEquals("https://vidnest.fun/anime/456/1/sub", buildStreamBertSourceUrl(StreamBertSource.VIDNEST, identity))
    }

    @Test
    fun rejectsInvalidIdsAndEpisodeCoordinates() {
        val invalidIdentities = listOf(
            StreamBertIdentity(
                StreamBertMediaKind.MOVIE,
                tmdbId = 0,
                imdbId = "https://example.test/tt123",
                kinopoiskId = "0",
            ),
            StreamBertIdentity(StreamBertMediaKind.SERIES, tmdbId = -1, season = 0, episode = 2),
            StreamBertIdentity(StreamBertMediaKind.SERIES, tmdbId = 123, season = 1, episode = -1),
            StreamBertIdentity(StreamBertMediaKind.ANIME, anilistId = -1, season = 1, episode = 2),
            StreamBertIdentity(StreamBertMediaKind.ANIME, anilistId = 123, season = 1, episode = 2, language = "VF"),
        )
        assertNull(buildStreamBertSourceUrl(StreamBertSource.VIDSRC, invalidIdentities[0]))
        assertNull(buildStreamBertSourceUrl(StreamBertSource.DEVIDEOSRC, invalidIdentities[0]))
        assertNull(buildStreamBertSourceUrl(StreamBertSource.KINOHUB, invalidIdentities[0]))
        assertNull(buildStreamBertSourceUrl(StreamBertSource.VIDSRC, invalidIdentities[1]))
        assertNull(buildStreamBertSourceUrl(StreamBertSource.VIDSRC, invalidIdentities[2]))
        assertNull(buildStreamBertSourceUrl(StreamBertSource.VIDNEST, invalidIdentities[3]))
        assertNull(buildStreamBertSourceUrl(StreamBertSource.VIDNEST, invalidIdentities[4]))
    }

    @Test
    fun resolvesMediaKindAndSupportsTokenlessKnownIdentityRoutes() = runTest {
        assertEquals(
            StreamBertMediaKind.MOVIE,
            resolveStreamBertMediaKind(MediaType.MOVIE, isFilm = false),
        )
        assertEquals(
            StreamBertMediaKind.MOVIE,
            resolveStreamBertMediaKind(MediaType.SERIES, isFilm = false, seasonContentType = "Film"),
        )
        assertEquals(
            StreamBertMediaKind.ANIME,
            resolveStreamBertMediaKind(MediaType.ANIME, isFilm = false, seasonContentType = "Série"),
        )
        assertEquals(
            StreamBertMediaKind.SERIES,
            resolveStreamBertMediaKind(MediaType.SERIES, isFilm = false),
        )

        val server = MockWebServer().apply {
            enqueue(MockResponse().setBody("""{"results":{"bindings":[]}}"""))
            enqueue(MockResponse().setBody("""{"results":{"bindings":[]}}"""))
            start()
        }
        try {
            val context = context(server)
            val provider = StreamBertProvider(context, StreamBertIdentityResolver(context, endpoints(server)))
            val media = Media(
                id = "tmdb:movie:123",
                title = "Known series",
                type = MediaType.MOVIE,
                externalIds = ExternalIds(tmdbId = "123"),
            )
            val results = provider.routes(StreamRequest(media, ref = null))
            assertTrue(results.first { it.source == StreamBertSource.VIDSRC }.available)
            assertTrue(results.first { it.source == StreamBertSource.VIDFAST }.available)
            assertEquals(1, server.requestCount)
            assertEquals("/sparql", server.takeRequest().requestUrl?.encodedPath)

            val streamResults = provider.streams(StreamRequest(media, ref = null))
            assertTrue(streamResults is ProviderResult.Success)
            val sources = (streamResults as ProviderResult.Success<List<StreamSource>>).value
            assertEquals(StreamBertSource.entries.size, sources.size)
            assertTrue(sources.all { it.kind == StreamKind.WEB_EMBED })
            assertTrue(sources.all { it.navigationAllowedHosts.size == 1 })
            assertEquals(
                setOf(
                    "vsembed.su",
                    "vidfast.vc",
                    "player.vidlove.cc",
                    "aether.ist",
                    "embed.vidrift.net",
                    "vidnest.fun",
                    "devideosrc.co",
                    "frembed.cv",
                    "on.kinohub.vip",
                    "hianime.fm",
                ),
                sources.mapNotNull { it.navigationAllowedHosts.firstOrNull() }.toSet(),
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun exposesReasonForUnavailableRoutes() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            val context = context(server)
            val provider = StreamBertProvider(context, StreamBertIdentityResolver(context, endpoints(server)))
            val media = Media(id = "catalog:12", title = "Unknown", type = MediaType.SERIES)
            val routes = provider.routes(
                StreamRequest(
                    media,
                    ref = null,
                    season = Season("s1", 1, "Season 1", emptyList()),
                    episode = Episode("e1", 1, "Episode 1"),
                ),
            )
            assertFalse(routes.first { it.source == StreamBertSource.KINOHUB }.available)
            assertNotNull(routes.first { it.source == StreamBertSource.KINOHUB }.unavailableReason)
            assertTrue(routes.first { it.source == StreamBertSource.VIDSRC }.unavailableReason.orEmpty().contains("TMDB"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cartoonsAndDocumentariesAreServedLikeSeriesAndFilms() {
        val provider = StreamBertProvider(context(MockWebServer()))
        assertTrue(MediaType.CARTOON in provider.info.supportedTypes)
        assertTrue(MediaType.DOCUMENTARY in provider.info.supportedTypes)
        assertEquals(StreamBertMediaKind.SERIES, resolveStreamBertMediaKind(MediaType.CARTOON, isFilm = false))
        assertEquals(StreamBertMediaKind.MOVIE, resolveStreamBertMediaKind(MediaType.CARTOON, isFilm = true))
        assertEquals(StreamBertMediaKind.SERIES, resolveStreamBertMediaKind(MediaType.DOCUMENTARY, isFilm = false))
        assertEquals(StreamBertMediaKind.MOVIE, resolveStreamBertMediaKind(MediaType.DOCUMENTARY, isFilm = true))
    }

    private fun context(server: MockWebServer): ProviderContext {
        val settings = InMemoryProviderSettings()
        return ProviderContext(
            httpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true },
            cache = TestProviderCache(),
            settings = settings,
        )
    }

    private fun endpoints(server: MockWebServer) = StreamBertEndpoints(
        tmdbBaseUrl = server.url("3/").toString(),
        aniListUrl = server.url("graphql").toString(),
        wikidataUrl = server.url("sparql").toString(),
    )

    private class TestProviderCache : com.darkflix.tv.provider.ProviderCache {
        private val values = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = values[key]
        override suspend fun put(key: String, value: String, ttlMillis: Long) {
            values[key] = value
        }
        override suspend fun remove(key: String) {
            values.remove(key)
        }
        override suspend fun clear() {
            values.clear()
        }
    }
}
