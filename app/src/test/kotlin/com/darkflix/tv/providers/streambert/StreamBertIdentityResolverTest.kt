package com.darkflix.tv.providers.streambert

import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.domain.model.TmdbEpisodeRange
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderCache
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamBertIdentityResolverTest {
    @Test
    fun reusesDarkFlixIdentifierVariantsWithoutTitleSearch() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            val resolver = resolver(server)
            val byExternalIds = resolver.resolve(
                Media(
                    id = "unrelated-id",
                    title = "Series",
                    type = MediaType.SERIES,
                    externalIds = ExternalIds(tmdbId = "41", imdbId = "tt123"),
                ),
            )
            val byCanonicalId = resolver.resolve(
                Media(id = "tmdb:tv:42", title = "Series", type = MediaType.SERIES),
            )
            val byProviderRef = resolver.resolve(
                Media(
                    id = "provider:item",
                    title = "Series",
                    type = MediaType.SERIES,
                    sources = listOf(ProviderRef("tmdb", "tv:43")),
                ),
            )
            val byKnownIMDb = resolver.resolve(
                Media(id = "imdb:tt9876", title = "Series", type = MediaType.SERIES),
            )
            val byKinopoisk = resolver.resolve(
                Media(
                    id = "kinopoisk:12345",
                    title = "Movie",
                    type = MediaType.MOVIE,
                ),
            )
            val byAniList = resolver.resolve(
                Media(id = "anilist:456", title = "Anime", type = MediaType.ANIME),
            )
            val vfEpisode = resolver.resolve(
                Media(id = "anilist:456", title = "Anime", type = MediaType.ANIME),
                season = Season("vf", 1, "VF", emptyList(), language = "VF"),
                episodeNumber = 3,
            )

            assertEquals(41L, byExternalIds.tmdbId)
            assertEquals("tt123", byExternalIds.imdbId)
            assertEquals(42L, byCanonicalId.tmdbId)
            assertEquals(43L, byProviderRef.tmdbId)
            assertEquals("tt9876", byKnownIMDb.imdbId)
            assertEquals("12345", byKinopoisk.kinopoiskId)
            assertEquals(456L, byAniList.anilistId)
            assertEquals("sub", byAniList.language)
            assertEquals(3, vfEpisode.episode)
            assertEquals("dub", vfEpisode.language)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resolvesExactTmdbTitleAndFallsBackFromTmdbToImdbForKinopoisk() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"results":[
          {"id":321,"title":"Example film","release_date":"2020-05-01"},
          {"id":322,"title":"Example film","release_date":"2019-01-01"},
          {"id":323,"title":"Example film: the sequel","release_date":"2020-01-01"}
        ]}"""))
        server.enqueue(MockResponse().setBody("""{"imdb_id":"tt1234567"}"""))
        server.enqueue(MockResponse().setBody("""{"results":{"bindings":[]}}"""))
        server.enqueue(MockResponse().setBody("""{"results":{"bindings":[{"id":{"value":"98765"}}]}}"""))
        server.start()
        try {
            val resolver = resolver(server, token = "test-token")
            val identity = resolver.resolve(
                Media(
                    id = "catalog:1",
                    title = "Example film",
                    type = MediaType.MOVIE,
                    releaseYear = 2020,
                ),
            )

            assertEquals(321L, identity.tmdbId)
            assertEquals("tt1234567", identity.imdbId)
            assertEquals("98765", identity.kinopoiskId)
            val search = server.takeRequest()
            assertEquals("/3/search/movie", search.requestUrl?.encodedPath)
            assertEquals("Example film", search.requestUrl?.queryParameter("query"))
            assertEquals("2020", search.requestUrl?.queryParameter("year"))
            assertEquals("Bearer test-token", search.getHeader("Authorization"))
            assertEquals("/3/movie/321/external_ids", server.takeRequest().requestUrl?.encodedPath)
            val byTmdb = server.takeRequest()
            assertEquals("P4947", byTmdb.requestUrl?.queryParameter("query")?.let(::propertyFromQuery))
            val byImdb = server.takeRequest()
            assertEquals("P345", byImdb.requestUrl?.queryParameter("query")?.let(::propertyFromQuery))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun matchesAniListByExactTitleAndPrefersMatchingYear() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"Page":{"media":[
                  {"id":100,"seasonYear":2019,"title":{"romaji":"Éxample anime"},"synonyms":[]},
                  {"id":101,"seasonYear":2021,"title":{"english":"Example anime"},"synonyms":[]},
                  {"id":102,"seasonYear":2021,"title":{"romaji":"Example anime: side story"},"synonyms":[]}
                ]}}}""",
            ),
        )
        server.start()
        try {
            val resolver = resolver(server)
            val identity = resolver.resolve(
                Media(
                    id = "catalog:anime",
                    title = "Example anime",
                    type = MediaType.ANIME,
                    releaseYear = 2021,
                ),
            )
            assertEquals(101L, identity.anilistId)
            val request = server.takeRequest()
            assertEquals("/graphql", request.requestUrl?.encodedPath)
            assertEquals("application/json; charset=utf-8", request.getHeader("Content-Type"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun usesTheTmdbSeasonAndShiftedEpisodeOfAnAnimeCour() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            val identity = resolver(server).resolve(
                Media(
                    id = "anilist:456",
                    title = "Anime",
                    type = MediaType.ANIME,
                    externalIds = ExternalIds(tmdbId = "100"),
                ),
                season = Season(
                    "kitsu:7:s1", 1, "Saison 1", emptyList(),
                    sourceSeasonNumber = 1,
                    tmdbEpisodeRanges = listOf(TmdbEpisodeRange(1, 12, tmdbSeason = 2, episodeOffset = 12)),
                ),
                episodeNumber = 1,
            )

            assertEquals(100L, identity.tmdbId)
            assertEquals(2, identity.season)
            assertEquals(13, identity.episode)
            assertEquals(1, identity.animeEpisode)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private fun resolver(server: MockWebServer, token: String? = null): StreamBertIdentityResolver {
        val settings = InMemoryProviderSettings()
        settings.setConfigValue(StreamBertProvider.PROVIDER_ID, StreamBertProvider.TMDB_TOKEN_KEY, token)
        return StreamBertIdentityResolver(
            ProviderContext(
                httpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                cache = TestCache(),
                settings = settings,
            ),
            StreamBertEndpoints(
                tmdbBaseUrl = server.url("3/").toString(),
                aniListUrl = server.url("graphql").toString(),
                wikidataUrl = server.url("sparql").toString(),
            ),
        )
    }

    private fun propertyFromQuery(query: String): String? =
        Regex("""wdt:(P\d+)""").find(query)?.groupValues?.get(1)

    private class TestCache : ProviderCache {
        private val entries = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = entries[key]
        override suspend fun put(key: String, value: String, ttlMillis: Long) {
            entries[key] = value
        }
        override suspend fun remove(key: String) {
            entries.remove(key)
        }
        override suspend fun clear() {
            entries.clear()
        }
    }
}
