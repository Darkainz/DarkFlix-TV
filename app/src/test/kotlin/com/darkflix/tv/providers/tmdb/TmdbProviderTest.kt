package com.darkflix.tv.providers.tmdb

import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TmdbProviderTest {
    private lateinit var server: MockWebServer
    private val requests = mutableListOf<RecordedRequest>()
    private var handler: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return handler(request)
                }
            }
            start()
        }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun provider(token: String? = "tok", buildToken: String? = null): TmdbProvider {
        val settings = InMemoryProviderSettings()
        if (token != null) settings.setConfigValue("tmdb", "readAccessToken", token)
        val context = ProviderContext(
            httpClient = OkHttpClient(),
            json = Json,
            cache = TwoLevelProviderCache(null),
            settings = settings,
            buildSecrets = if (buildToken != null) mapOf(AppContainer.TMDB_TOKEN_SECRET to buildToken) else emptyMap(),
        )
        return TmdbProvider(context, server.url("/3").toString().trimEnd('/'))
    }

    private fun json(body: String) = MockResponse().setBody(body).addHeader("Content-Type", "application/json")

    private val searchBody = """
        {"results":[
          {"id":1,"media_type":"movie","title":"Film","genre_ids":[18],"original_language":"fr","release_date":"2020-05-01","poster_path":"/p.jpg","vote_average":7.5,"vote_count":10},
          {"id":2,"media_type":"tv","name":"Serie","genre_ids":[18],"original_language":"en","first_air_date":"2019-01-01"},
          {"id":3,"media_type":"tv","name":"Anime","genre_ids":[16,35],"original_language":"ja"},
          {"id":4,"media_type":"movie","title":"Docu","genre_ids":[99],"original_language":"en"},
          {"id":5,"media_type":"movie","title":"Toon","genre_ids":[16],"original_language":"en"},
          {"id":6,"media_type":"person","name":"Someone"}
        ]}
    """.trimIndent()

    @Test
    fun `missing token returns Unsupported everywhere and makes no request`() = runTest {
        val p = provider(token = null)
        assertEquals(ProviderResult.Unsupported, p.search("x"))
        assertEquals(ProviderResult.Unsupported, p.catalog(CatalogSection.TRENDING))
        assertEquals(ProviderResult.Unsupported, p.details(ProviderRef("tmdb", "movie:1")))
        assertEquals(0, requests.size)
    }

    @Test
    fun `build secret is used when no user token`() = runTest {
        handler = { json(searchBody) }
        val result = provider(token = null, buildToken = "built").search("x")
        assertTrue(result is ProviderResult.Success)
        assertEquals("Bearer built", requests.single().getHeader("Authorization"))
    }

    @Test
    fun `search maps types ids and drops people`() = runTest {
        handler = { json(searchBody) }
        val items = (provider().search("x") as ProviderResult.Success).value
        assertEquals(5, items.size)
        assertEquals(
            listOf(MediaType.MOVIE, MediaType.SERIES, MediaType.ANIME, MediaType.DOCUMENTARY, MediaType.CARTOON),
            items.map { it.type },
        )
        assertEquals("tmdb:movie:1", items[0].id)
        assertEquals("tmdb:tv:2", items[1].id)
        assertEquals(ProviderRef("tmdb", "tv:3"), items[2].sources.single())
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", items[0].posterUrl)
        assertEquals(2020, items[0].releaseYear)
        assertEquals(7.5, items[0].rating!!, 0.0)
        assertNull(items[1].rating)
        assertTrue(items[0].isFilm)
    }

    @Test
    fun `search filters by requested types and sends fr-FR`() = runTest {
        handler = { json(searchBody) }
        val items = (provider().search("x", setOf(MediaType.ANIME)) as ProviderResult.Success).value
        assertEquals(listOf("tmdb:tv:3"), items.map { it.id })
        assertEquals("fr-FR", requests.single().requestUrl!!.queryParameter("language"))
    }

    @Test
    fun `same title has same id in search and catalog`() = runTest {
        handler = { req ->
            if (req.path!!.startsWith("/3/movie/popular")) json("""{"results":[{"id":1,"title":"Film","genre_ids":[18]}]}""")
            else json(searchBody)
        }
        val p = provider()
        val fromSearch = (p.search("x") as ProviderResult.Success).value.first { it.sources.single().itemId == "movie:1" }
        val fromRow = (p.catalog(CatalogSection.MOVIES) as ProviderResult.Success).value.single()
        assertEquals(fromSearch.id, fromRow.id)
    }

    @Test
    fun `cartoons section drops japanese animation`() = runTest {
        handler = {
            json(
                """{"results":[{"id":1,"title":"A","genre_ids":[16],"original_language":"ja"},
                    {"id":2,"title":"B","genre_ids":[16],"original_language":"en"}]}""",
            )
        }
        val items = (provider().catalog(CatalogSection.CARTOONS) as ProviderResult.Success).value
        assertEquals(listOf("tmdb:tv:2"), items.map { it.id }.map { it.replace("movie", "tv") })
        assertEquals(MediaType.CARTOON, items.single().type)
    }

    @Test
    fun `new releases interleaves movies and series`() = runTest {
        handler = { req ->
            if (req.path!!.contains("now_playing")) json("""{"results":[{"id":1,"title":"M1"},{"id":2,"title":"M2"}]}""")
            else json("""{"results":[{"id":10,"name":"S1"},{"id":11,"name":"S2"}]}""")
        }
        val items = (provider().catalog(CatalogSection.NEW_RELEASES) as ProviderResult.Success).value
        assertEquals(listOf("M1", "S1", "M2", "S2"), items.map { it.title })
    }

    @Test
    fun `details maps cast seasons ids and imdb`() = runTest {
        handler = {
            json(
                """{"id":7,"name":"Show","original_name":"Show VO","genres":[{"id":18,"name":"Drame"}],
                "episode_run_time":[45],"vote_average":8.1,"vote_count":5,"backdrop_path":"/b.jpg",
                "external_ids":{"imdb_id":"tt123"},
                "credits":{"cast":[{"name":"A","character":"X","profile_path":"/a.jpg"},{"name":"B"}]},
                "seasons":[{"season_number":0,"name":"Épisodes spéciaux","episode_count":2},
                  {"season_number":1,"name":"Saison 1","episode_count":10,"poster_path":"/s1.jpg"}]}""",
            )
        }
        val media = (provider().details(ProviderRef("tmdb", "tv:7")) as ProviderResult.Success).value
        assertEquals("tmdb:tv:7", media.id)
        assertEquals("tt123", media.externalIds.imdbId)
        assertEquals(listOf("Drame"), media.genres)
        assertEquals(45, media.runtimeMinutes)
        assertEquals("https://image.tmdb.org/t/p/w1280/b.jpg", media.backdropUrl)
        assertEquals(2, media.cast.size)
        assertEquals("https://image.tmdb.org/t/p/w185/a.jpg", media.cast[0].photoUrl)
        assertNull(media.cast[1].photoUrl)
        val season = media.seasons.single()
        assertEquals("tmdb:tv:7:s1", season.id)
        assertEquals(10, season.episodeCount)
        assertEquals("tmdb", season.providerId)
        assertTrue(requests.single().path!!.contains("append_to_response=credits%2Cexternal_ids"))
    }

    @Test
    fun `only season zero is kept when alone`() = runTest {
        handler = { json("""{"id":7,"name":"Show","seasons":[{"season_number":0,"name":"Spéciaux"}]}""") }
        val media = (provider().details(ProviderRef("tmdb", "tv:7")) as ProviderResult.Success).value
        assertEquals(listOf(0), media.seasons.map { it.number })
    }

    @Test
    fun `episodes map stills and ids`() = runTest {
        handler = {
            json("""{"episodes":[{"episode_number":2,"name":"Deux","runtime":40,"still_path":"/e.jpg","overview":"o"},{"episode_number":1}]}""")
        }
        val season = Season(id = "tmdb:tv:7:s1", number = 1, title = "S1", episodes = emptyList())
        val eps = (provider().episodes(ProviderRef("tmdb", "tv:7"), season) as ProviderResult.Success).value
        assertEquals(listOf(1, 2), eps.map { it.number })
        assertEquals("Épisode 1", eps[0].title)
        assertEquals("tmdb:tv:7:s1:e2", eps[1].id)
        assertEquals("https://image.tmdb.org/t/p/w300/e.jpg", eps[1].posterUrl)
        assertEquals(40, eps[1].durationMinutes)
        assertEquals(1, eps[1].seasonNumber)
    }

    @Test
    fun `http errors become failures`() = runTest {
        handler = { MockResponse().setResponseCode(401) }
        val r401 = provider().search("x") as ProviderResult.Failure
        assertEquals(401, (r401.error as ProviderError.Http).code)
        handler = { MockResponse().setResponseCode(500) }
        val r500 = provider().catalog(CatalogSection.SERIES) as ProviderResult.Failure
        assertEquals(500, (r500.error as ProviderError.Http).code)
    }

    @Test
    fun `malformed json is a parsing failure`() = runTest {
        handler = { json("{not json") }
        val r = provider().search("x") as ProviderResult.Failure
        assertTrue(r.error is ProviderError.Parsing)
    }

    @Test
    fun `lists are cached`() = runTest {
        handler = { json(searchBody) }
        val p = provider()
        p.catalog(CatalogSection.TRENDING)
        p.catalog(CatalogSection.TRENDING)
        assertEquals(1, requests.size)
    }
}
