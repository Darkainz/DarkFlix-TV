package com.darkflix.tv.providers.kitsu

import com.darkflix.tv.core.ContentLanguage
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.domain.model.TmdbEpisodeRange
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.TwoLevelProviderCache
import com.darkflix.tv.providers.anibridge.AnimeIdMappings
import com.darkflix.tv.providers.anibridge.AnimeTmdbIds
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KitsuProviderTest {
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

    private val malLookups = mutableListOf<String>()
    private var prefetches = 0
    private val animeIds = object : AnimeIdMappings {
        override fun prefetch() {
            prefetches++
        }

        override suspend fun tmdbIdsForMal(malId: String, waitMillis: Long): AnimeTmdbIds? {
            malLookups += malId
            return when (malId) {
                "1" -> AnimeTmdbIds(showId = 30991)
                "2" -> AnimeTmdbIds(showId = 100, episodeRanges = listOf(TmdbEpisodeRange(1, 12, tmdbSeason = 2, episodeOffset = 12)))
                "199" -> AnimeTmdbIds(movieId = 129)
                else -> null
            }
        }
    }

    private fun provider(language: ContentLanguage = ContentLanguage.FRENCH): KitsuProvider {
        val context = ProviderContext(
            OkHttpClient(),
            Json,
            TwoLevelProviderCache(null),
            InMemoryProviderSettings(),
            language = { language },
        )
        return KitsuProvider(context, server.url("/api/edge").toString().trimEnd('/'), animeIds)
    }

    private fun detailsWithMal(subtype: String, malId: String) = json(
        """{"data":{"id":"7","type":"anime","attributes":{"canonicalTitle":"Titre","subtype":"$subtype","episodeCount":12}},
        "included":[
          {"id":"9","type":"categories","attributes":{"title":"Action"}},
          {"id":"50","type":"mappings","attributes":{"externalSite":"anidb","externalId":"123"}},
          {"id":"51","type":"mappings","attributes":{"externalSite":"myanimelist/anime","externalId":"$malId"}}
        ]}""",
    )

    @Test
    fun `details ask for mappings and attach the TMDB season of a later cour`() = runTest {
        handler = { detailsWithMal("TV", "2") }

        val media = (provider().details(ProviderRef("kitsu", "7")) as ProviderResult.Success).value

        assertEquals("categories,mappings", requests.single().requestUrl!!.queryParameter("include"))
        assertEquals(listOf("2"), malLookups)
        assertEquals("100", media.externalIds.tmdbId)
        assertEquals("kitsu:7", media.id)
        val season = media.seasons.single()
        assertEquals(listOf(TmdbEpisodeRange(1, 12, tmdbSeason = 2, episodeOffset = 12)), season.tmdbEpisodeRanges)
        // Anime-Sama matches on the source's own numbering: it must not move.
        assertEquals(1, season.sourceSeasonNumber)
        assertTrue(prefetches > 0)
    }

    @Test
    fun `a film gets its TMDB movie id`() = runTest {
        handler = { detailsWithMal("movie", "199") }

        val media = (provider().details(ProviderRef("kitsu", "7")) as ProviderResult.Success).value

        assertEquals("129", media.externalIds.tmdbId)
        assertTrue(media.seasons.all { it.tmdbEpisodeRanges.isEmpty() })
    }

    @Test
    fun `an anime the table does not know stays as it was`() = runTest {
        handler = { detailsWithMal("TV", "424242") }

        val media = (provider().details(ProviderRef("kitsu", "7")) as ProviderResult.Success).value

        assertNull(media.externalIds.tmdbId)
        assertTrue(media.seasons.single().tmdbEpisodeRanges.isEmpty())
    }

    @Test
    fun `a show without usable episode ranges gets no TMDB id`() = runTest {
        // "1" maps to a TMDB show, but with no range a player could not find the episode.
        handler = { detailsWithMal("TV", "1") }

        val media = (provider().details(ProviderRef("kitsu", "7")) as ProviderResult.Success).value

        assertNull(media.externalIds.tmdbId)
    }

    @Test
    fun `a film without a TMDB movie in the table gets no show id`() = runTest {
        handler = { detailsWithMal("movie", "1") }

        val media = (provider().details(ProviderRef("kitsu", "7")) as ProviderResult.Success).value

        assertNull(media.externalIds.tmdbId)
    }

    private fun json(body: String) = MockResponse().setBody(body).addHeader("Content-Type", "application/vnd.api+json")

    private val listBody = """
        {"data":[
          {"id":"1","type":"anime","attributes":{"canonicalTitle":"Cowboy Bebop","titles":{"en":"Cowboy Bebop","fr_fr":"Cowboy Bebop FR","ja_jp":"カウボーイビバップ"},
            "averageRating":"82.5","startDate":"1998-04-03","subtype":"TV","episodeCount":26,
            "posterImage":{"large":"https://media.kitsu.io/p.jpg"},"coverImage":{"large":"https://media.kitsu.io/c.jpg"}}},
          {"id":"2","type":"anime","attributes":{"canonicalTitle":"Un film","subtype":"movie","episodeLength":95,"averageRating":null,"posterImage":null}},
          {"id":"3","type":"anime","attributes":{"titles":{}}}
        ],"links":{}}
    """.trimIndent()

    @Test
    fun `search maps french title ids and films`() = runTest {
        handler = { json(listBody) }
        val items = (provider().search("bebop") as ProviderResult.Success).value
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("kitsu:1", first.id)
        assertEquals("Cowboy Bebop FR", first.title)
        assertEquals(MediaType.ANIME, first.type)
        assertEquals("1", first.externalIds.kitsuId)
        assertEquals(ProviderRef("kitsu", "1"), first.sources.single())
        assertEquals(8.25, first.rating!!, 0.001)
        assertEquals(1998, first.releaseYear)
        assertEquals("https://media.kitsu.io/p.jpg", first.posterUrl)
        assertFalse(first.isFilm)
        assertTrue(items[1].isFilm)
        assertEquals(95, items[1].runtimeMinutes)
        assertNull(items[1].rating)
        assertEquals("bebop", requests.single().requestUrl!!.queryParameter("filter[text]"))
    }

    @Test
    fun `in English the English title is shown`() = runTest {
        handler = { json(listBody) }
        val items = (provider(ContentLanguage.ENGLISH).search("bebop") as ProviderResult.Success).value
        assertEquals("Cowboy Bebop", items[0].title)
        assertEquals("Un film", items[1].title)
    }

    @Test
    fun `search without anime type returns nothing without a request`() = runTest {
        val r = provider().search("x", setOf(MediaType.MOVIE)) as ProviderResult.Success
        assertTrue(r.value.isEmpty())
        assertEquals(0, requests.size)
    }

    @Test
    fun `catalog supports anime and trending only`() = runTest {
        handler = { json(listBody) }
        val p = provider()
        assertTrue(p.catalog(CatalogSection.ANIME, page = 2) is ProviderResult.Success)
        assertEquals("20", requests.last().requestUrl!!.queryParameter("page[offset]"))
        assertEquals("popularityRank", requests.last().requestUrl!!.queryParameter("sort"))
        assertTrue(p.catalog(CatalogSection.TRENDING) is ProviderResult.Success)
        assertTrue(requests.last().path!!.startsWith("/api/edge/trending/anime"))
        assertEquals(ProviderResult.Unsupported, p.catalog(CatalogSection.MOVIES))
    }

    @Test
    fun `details gives categories and one season`() = runTest {
        handler = {
            json(
                """{"data":{"id":"1","type":"anime","attributes":{"canonicalTitle":"Bebop","subtype":"TV","episodeCount":26,"posterImage":{"large":"https://x/p.jpg"}}},
                "included":[{"id":"9","type":"categories","attributes":{"title":"Science-fiction"}}]}""",
            )
        }
        val media = (provider().details(ProviderRef("kitsu", "1")) as ProviderResult.Success).value
        assertEquals(listOf("Science-fiction"), media.genres)
        val season = media.seasons.single()
        assertEquals("kitsu", season.providerId)
        assertEquals(1, season.number)
        assertEquals(26, season.episodeCount)
        assertEquals("kitsu:1:s1", season.id)
    }

    @Test
    fun `episodes paginate and cap`() = runTest {
        handler = { req ->
            val offset = req.requestUrl!!.queryParameter("page[offset]")!!.toInt()
            val data = (offset + 1..offset + 20).joinToString(",") {
                """{"id":"$it","type":"episodes","attributes":{"number":$it,"canonicalTitle":"Ep $it","length":24}}"""
            }
            // Always advertises a next page: the 500 cap must stop the loop.
            json("""{"data":[$data],"links":{"next":"https://kitsu.io/next"}}""")
        }
        val season = Season(id = "kitsu:1:s1", number = 1, title = "S1", episodes = emptyList())
        val eps = (provider().episodes(ProviderRef("kitsu", "1"), season) as ProviderResult.Success).value
        assertEquals(500, eps.size)
        assertEquals(25, requests.size)
        assertEquals("kitsu:1:s1:e1", eps.first().id)
        assertEquals(24, eps.first().durationMinutes)
    }

    @Test
    fun `episodes stop when there is no next page`() = runTest {
        handler = { json("""{"data":[{"id":"1","attributes":{"number":1}}],"links":{}}""") }
        val season = Season(id = "kitsu:1:s1", number = 1, title = "S1", episodes = emptyList())
        val eps = (provider().episodes(ProviderRef("kitsu", "1"), season) as ProviderResult.Success).value
        assertEquals(1, eps.size)
        assertEquals("Épisode 1", eps.single().title)
        assertEquals(1, requests.size)
    }

    @Test
    fun `http errors become failures`() = runTest {
        handler = { MockResponse().setResponseCode(500) }
        val r = provider().search("x") as ProviderResult.Failure
        assertEquals(500, (r.error as ProviderError.Http).code)
        handler = { MockResponse().setResponseCode(401) }
        val r401 = provider().catalog(CatalogSection.ANIME) as ProviderResult.Failure
        assertEquals(401, (r401.error as ProviderError.Http).code)
    }

    @Test
    fun `malformed json is a parsing failure`() = runTest {
        handler = { json("<html>") }
        val r = provider().search("x") as ProviderResult.Failure
        assertTrue(r.error is ProviderError.Parsing)
    }
}
