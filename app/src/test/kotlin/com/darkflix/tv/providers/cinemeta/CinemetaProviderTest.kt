package com.darkflix.tv.providers.cinemeta

import com.darkflix.tv.core.ContentLanguage
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.TwoLevelProviderCache
import com.darkflix.tv.providers.wikidata.FrenchTitleSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.TimeUnit

class CinemetaProviderTest {
    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private var handler: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }

    /** French titles the fake Wikidata knows, and the ids each call asked for. */
    private val frenchNames = mutableMapOf("tt0944947" to "Le Trône de fer")
    private val titleCalls = Collections.synchronizedList(mutableListOf<List<String>>())
    private val titles = object : FrenchTitleSource {
        override suspend fun frenchTitles(imdbIds: Collection<String>, waitMillis: Long): Map<String, String> {
            titleCalls += imdbIds.toList()
            return imdbIds.mapNotNull { id -> frenchNames[id]?.let { id to it } }.toMap()
        }
    }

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

    private fun provider(language: ContentLanguage = ContentLanguage.FRENCH): CinemetaProvider {
        val context = ProviderContext(
            OkHttpClient(),
            Json,
            TwoLevelProviderCache(null),
            InMemoryProviderSettings(),
            language = { language },
        )
        return CinemetaProvider(context, server.url("/").toString().trimEnd('/'), titles)
    }

    private fun json(body: String) = MockResponse().setBody(body).addHeader("Content-Type", "application/json")

    private val movies = """{"metas":[
        {"id":"tt15239678","imdb_id":"tt15239678","type":"movie","name":"Dune: Part Two","moviedb_id":693134,"releaseInfo":"2024","genres":["Sci-Fi"]},
        {"id":"tt1160419","imdb_id":"tt1160419","type":"movie","name":"Dune","moviedb_id":438631,"releaseInfo":"2021"}
    ]}"""
    private val series = """{"metas":[
        {"id":"tt0944947","imdb_id":"tt0944947","type":"series","name":"Game of Thrones","moviedb_id":1399,"year":"2011–2019"}
    ]}"""

    @Test
    fun `info stands in for TMDB and never lists streams`() {
        val info = provider().info
        assertEquals("cinemeta", info.id)
        assertEquals("tmdb", info.standsInFor)
        assertFalse(ProviderCapability.STREAMS in info.capabilities)
        assertTrue(info.configFields.isEmpty())
        assertTrue(info.enabledByDefault)
    }

    @Test
    fun `trending interleaves films and series with French titles from one batch`() = runTest {
        handler = { req ->
            when (req.path) {
                "/catalog/movie/top.json" -> json(movies)
                "/catalog/series/top.json" -> json(series)
                else -> MockResponse().setResponseCode(404)
            }
        }

        val items = (provider().catalog(CatalogSection.TRENDING) as ProviderResult.Success).value

        assertEquals(listOf("Dune: Part Two", "Le Trône de fer", "Dune"), items.map { it.title })
        assertEquals(listOf(MediaType.MOVIE, MediaType.SERIES, MediaType.MOVIE), items.map { it.type })
        assertEquals(1, titleCalls.size)
        assertEquals(setOf("tt15239678", "tt0944947", "tt1160419"), titleCalls.single().toSet())
    }

    @Test
    fun `in English titles and genres stay as Cinemeta writes them and Wikidata is not asked`() = runTest {
        handler = { req ->
            when (req.path) {
                "/catalog/movie/top.json" -> json(movies)
                "/catalog/series/top.json" -> json(series)
                else -> MockResponse().setResponseCode(404)
            }
        }

        val items = (provider(ContentLanguage.ENGLISH).catalog(CatalogSection.TRENDING) as ProviderResult.Success).value

        assertEquals(listOf("Dune: Part Two", "Game of Thrones", "Dune"), items.map { it.title })
        assertEquals(listOf("Sci-Fi"), items.first().genres)
        assertTrue(titleCalls.isEmpty())
    }

    @Test
    fun `pages, genres and anime map to the right catalogue`() = runTest {
        handler = { json("""{"metas":[]}""") }
        val p = provider()

        p.catalog(CatalogSection.MOVIES, page = 2)
        assertEquals("/catalog/movie/top/skip=50.json", requests.last().path)
        p.catalog(CatalogSection.DOCUMENTARIES)
        assertEquals("/catalog/movie/top/genre=Documentary.json", requests.last().path)
        p.catalog(CatalogSection.NEW_RELEASES)
        assertEquals(setOf("/catalog/movie/year.json", "/catalog/series/year.json"), requests.takeLast(2).map { it.path }.toSet())
        val before = requests.size
        assertEquals(ProviderResult.Unsupported, p.catalog(CatalogSection.ANIME))
        assertEquals(before, requests.size)
    }

    @Test
    fun `cartoon row keeps only cartoons`() = runTest {
        handler = {
            json(
                """{"metas":[
                {"id":"tt1","type":"movie","name":"Toon","genres":["Animation","Family"],"country":"France"},
                {"id":"tt2","type":"movie","name":"Anime film","genres":["Animation"],"country":"Japan"}
                ]}""",
            )
        }
        val items = (provider().catalog(CatalogSection.CARTOONS) as ProviderResult.Success).value
        assertEquals(listOf("Toon"), items.map { it.title })
    }

    @Test
    fun `search encodes the query and asks only the kinds wanted`() = runTest {
        handler = { json(movies) }

        val items = (provider().search("dune 2", setOf(MediaType.MOVIE)) as ProviderResult.Success).value

        assertEquals(1, requests.size)
        assertEquals("/catalog/movie/top/search=dune%202.json", requests.single().path)
        assertEquals(listOf("Dune: Part Two", "Dune"), items.map { it.title })
    }

    @Test
    fun `one failing list keeps the other, both failing is a failure`() = runTest {
        handler = { req -> if (req.path!!.contains("/series/")) MockResponse().setResponseCode(500) else json(movies) }
        val partial = provider().catalog(CatalogSection.TRENDING)
        assertEquals(2, (partial as ProviderResult.Success).value.size)

        handler = { MockResponse().setResponseCode(503) }
        val failed = provider().catalog(CatalogSection.NEW_RELEASES)
        assertTrue((failed as ProviderResult.Failure).error is ProviderError.Http)
    }

    @Test
    fun `unreadable answers are parsing failures`() = runTest {
        handler = { json("<html>maintenance</html>") }
        val result = provider().catalog(CatalogSection.MOVIES)
        assertTrue((result as ProviderResult.Failure).error is ProviderError.Parsing)
    }

    @Test
    fun `answers are cached and concurrent callers share one request`() = runTest {
        handler = { json(movies).setBodyDelay(200, TimeUnit.MILLISECONDS) }
        val p = provider()

        coroutineScope { List(5) { async { p.catalog(CatalogSection.MOVIES) } }.awaitAll() }
        p.catalog(CatalogSection.MOVIES)

        assertEquals(1, requests.size)
    }

    @Test
    fun `details give seasons and episodes come from them`() = runTest {
        handler = {
            json(
                """{"meta":{"id":"tt0944947","type":"series","name":"Game of Thrones","moviedb_id":1399,
                "description":"Nine noble families fight.","videos":[
                  {"season":1,"episode":1,"name":"Winter Is Coming"},
                  {"season":1,"episode":2,"name":"The Kingsroad"},
                  {"season":2,"episode":1,"name":"The North Remembers"}]}}""",
            )
        }
        val p = provider()
        val ref = ProviderRef("cinemeta", "tt0944947", locator = "series")

        val media = (p.details(ref) as ProviderResult.Success).value
        assertEquals("/meta/series/tt0944947.json", requests.first().path)
        assertEquals("Le Trône de fer", media.title)
        assertEquals("en", media.synopsisLanguage)
        assertEquals(listOf(1, 2), media.seasons.map { it.number })

        val season = Season(id = "s", number = 2, title = "Saison 2", episodes = emptyList(), sourceSeasonNumber = 2)
        val episodes = (p.episodes(ref, season) as ProviderResult.Success).value
        assertEquals(listOf("The North Remembers"), episodes.map { it.title })
        assertEquals(1, requests.size)
    }

    @Test
    fun `refs of other sources or without a kind are not found`() = runTest {
        val p = provider()
        assertTrue(p.details(ProviderRef("tmdb", "tt1", locator = "movie")) is ProviderResult.Failure)
        assertTrue(p.details(ProviderRef("cinemeta", "tt1")) is ProviderResult.Failure)
        assertTrue(p.details(ProviderRef("cinemeta", "../etc", locator = "movie")) is ProviderResult.Failure)
        assertTrue(requests.isEmpty())
    }
}
