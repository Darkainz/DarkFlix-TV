package com.darkflix.tv.providers.movix

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.domain.model.TmdbEpisodeRange
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Movix leaves anime episodes to Anime-Sama, whose players it embeds itself, and keeps anime films. A season
 * that carries TMDB episode ranges is still asked by its TMDB season and episode.
 */
class MovixAnimeTest {
    private lateinit var server: MockWebServer
    private val paths = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    paths += path
                    // Only the cpasmal catalogue answers; its path names the TMDB season and episode.
                    return if (path.startsWith("/api/cpasmal/")) {
                        val target = path.removePrefix("/api/cpasmal/")
                        MockResponse().setBody("""{"links":{"vf":[{"url":"https://player.test/$target","server":"Voe"}]}}""")
                    } else {
                        MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun provider(): MovixProvider {
        val base = server.url("/").toString().trimEnd('/')
        val context = ProviderContext(
            httpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true },
            cache = MemoryCache(),
            settings = InMemoryProviderSettings(config = mutableMapOf("${MovixProvider.PROVIDER_ID}.${MovixProvider.API_KEY}" to base)),
        )
        return MovixProvider(context, MovixApi(context, testApiBaseResolver = { base }))
    }

    private fun series(tmdbId: String) = Media(
        id = "cinemeta:tt1",
        title = "Series",
        type = MediaType.SERIES,
        externalIds = ExternalIds(tmdbId = tmdbId),
        sources = listOf(ProviderRef("cinemeta", "tt1")),
    )

    private fun season(ranges: List<TmdbEpisodeRange>) = Season(
        id = "cinemeta:tt1:s1",
        number = 1,
        title = "Saison 1",
        episodes = emptyList(),
        providerId = "cinemeta",
        sourceSeasonNumber = 1,
        tmdbEpisodeRanges = ranges,
    )

    private fun episode(number: Int) = Episode(id = "cinemeta:tt1:s1:e$number", number = number, title = "Épisode $number")

    private fun sourceUrls(result: ProviderResult<List<StreamSource>>): List<String> =
        (result as ProviderResult.Success).value.map { it.url }

    private fun anime(tmdbId: String?, film: Boolean) = Media(
        id = "kitsu:12",
        title = "Anime",
        type = MediaType.ANIME,
        externalIds = ExternalIds(tmdbId = tmdbId, kitsuId = "12"),
        sources = listOf(ProviderRef("kitsu", "12")),
        isFilm = film,
    )

    @Test
    fun `an anime episode is left to Anime-Sama without a request`() = runTest {
        val ranged = season(listOf(TmdbEpisodeRange(1, 61, tmdbSeason = 1)))

        val result = provider().streams(StreamRequest(anime("37854", film = false), null, ranged, episode(1)))

        assertEquals(emptyList<String>(), sourceUrls(result))
        assertTrue(paths.isEmpty())
    }

    @Test
    fun `an anime film is asked as a TMDB movie`() = runTest {
        assertTrue(MediaType.ANIME in provider().info.supportedTypes)

        val result = provider().streams(StreamRequest(anime("129", film = true), null))

        assertEquals(listOf("https://player.test/movie/129"), sourceUrls(result))
    }

    @Test
    fun `an anime film without a TMDB id gives no source and no error`() = runTest {
        val result = provider().streams(StreamRequest(anime(null, film = true), null))

        assertEquals(emptyList<String>(), sourceUrls(result))
        assertTrue(paths.isEmpty())
    }

    @Test
    fun `a season with TMDB ranges asks Movix for the TMDB season and episode`() = runTest {
        val ranged = season(
            listOf(TmdbEpisodeRange(1, 61, tmdbSeason = 1), TmdbEpisodeRange(62, 77, tmdbSeason = 2)),
        )

        val result = provider().streams(StreamRequest(series("37854"), null, ranged, episode(70)))

        assertEquals(listOf("https://player.test/tv/37854/2/70"), sourceUrls(result))
        assertTrue(paths.none { it.startsWith("/api/cpasmal/tv/37854/1/") })
    }

    @Test
    fun `an episode outside every known range gives no source`() = runTest {
        val partial = season(listOf(TmdbEpisodeRange(1, 61, tmdbSeason = 1)))

        val result = provider().streams(StreamRequest(series("37854"), null, partial, episode(62)))

        assertEquals(emptyList<String>(), sourceUrls(result))
        assertTrue(paths.isEmpty())
    }

    @Test
    fun `a season without ranges keeps its own numbering`() = runTest {
        val result = provider().streams(StreamRequest(series("1399"), null, season(emptyList()), episode(4)))

        assertEquals(listOf("https://player.test/tv/1399/1/4"), sourceUrls(result))
    }

    private class MemoryCache : ProviderCache {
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
