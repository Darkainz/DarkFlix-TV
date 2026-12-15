package com.darkflix.tv.providers.jellyfin

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ProviderSettingsStore
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

class JellyfinProviderTest {
    private lateinit var server: MockWebServer
    private val requests = mutableListOf<RecordedRequest>()
    private var routes: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }
    private val config = mutableMapOf<String, String>()

    private inner class FakeSettings : ProviderSettingsStore {
        override val changes: StateFlow<Int> = MutableStateFlow(0)
        override fun isEnabled(info: ProviderInfo) = true
        override fun setEnabled(providerId: String, enabled: Boolean) = Unit
        override fun configValue(providerId: String, key: String): String? = config[key]
        override fun setConfigValue(providerId: String, key: String, value: String?) = Unit
    }

    private fun provider() = JellyfinProvider(
        ProviderContext(OkHttpClient(), Json { ignoreUnknownKeys = true }, TwoLevelProviderCache(null), FakeSettings()),
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return routes(request)
            }
        }
        server.start()
        config["serverUrl"] = server.url("/").toString() + " "
        config["apiKey"] = "secret-key"
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val itemsBody = """
        {"Items":[
          {"Id":"m1","Name":"Matrix","Type":"Movie","ProductionYear":1999,"Overview":"Neo.","Genres":["Science-Fiction"],
           "CommunityRating":8.7,"RunTimeTicks":81600000000,"ProviderIds":{"Tmdb":"603","Imdb":"tt0133093"},
           "ImageTags":{"Primary":"pt"},"BackdropImageTags":["bt"]},
          {"Id":"s1","Name":"Naruto","Type":"Series","Genres":["Anime","Animation"],"ProviderIds":{"Imdb":"tt0409591"}},
          {"Id":"d1","Name":"Planet Earth","Type":"Series","Genres":["Documentary"]},
          {"Id":"c1","Name":"Toy Story","Type":"Movie","Genres":["Animation","Family"]},
          {"Id":"x1","Name":"Local video","Type":"Movie"},
          {"Id":"f1","Name":"A folder","Type":"Folder"}
        ],"TotalRecordCount":6}
    """.trimIndent()

    @Test
    fun unconfiguredProviderIsUnsupportedEverywhere() = runTest {
        config.clear()
        val p = provider()
        val media = Media(id = "x", title = "t", type = MediaType.MOVIE)
        assertEquals(ProviderResult.Unsupported, p.search("x"))
        assertEquals(ProviderResult.Unsupported, p.catalog(CatalogSection.MOVIES))
        assertEquals(ProviderResult.Unsupported, p.details(ProviderRef("jellyfin", "1")))
        assertEquals(ProviderResult.Unsupported, p.episodes(ProviderRef("jellyfin", "1"), Season("s", 1, "S1", emptyList())))
        assertEquals(ProviderResult.Unsupported, p.streams(StreamRequest(media, null)))
        config["serverUrl"] = "http://host:8096" // key still missing
        assertEquals(ProviderResult.Unsupported, p.search("x"))
        assertEquals(0, requests.size)
    }

    @Test
    fun invalidSchemeIsANotConfiguredFailure() = runTest {
        config["serverUrl"] = "ftp://host/"
        val result = provider().search("x")
        assertTrue((result as ProviderResult.Failure).error is ProviderError.NotConfigured)
        assertEquals(0, requests.size)
    }

    @Test
    fun normalizeAddsSchemeAndStripsSlash() {
        assertEquals("http://192.168.1.10:8096/", JellyfinServer.normalize(" 192.168.1.10:8096/ ")!!.toString())
        assertEquals("https://jf.example.com/jellyfin", JellyfinServer.normalize("https://jf.example.com/jellyfin/")!!.toString())
        assertNull(JellyfinServer.normalize("http://jf.example.com/jellyfin"))
        assertNull(JellyfinServer.normalize("file:///etc"))
        assertNull(JellyfinServer.normalize("  "))
    }

    @Test
    fun cleartextHttpIsAcceptedForLanHostsOnly() {
        listOf(
            "http://nas:8096" to "http://nas:8096/",
            "jellyfin:8096" to "http://jellyfin:8096/",
            "http://192.168.1.10:8096" to "http://192.168.1.10:8096/",
            "http://100.64.0.5:8096" to "http://100.64.0.5:8096/",
            "http://100.127.255.254:8096" to "http://100.127.255.254:8096/",
            "http://10.0.0.2" to "http://10.0.0.2/",
            "http://172.20.1.1:8096" to "http://172.20.1.1:8096/",
            "http://media.home.arpa:8096" to "http://media.home.arpa:8096/",
            "http://jellyfin.lan" to "http://jellyfin.lan/",
            "http://[::1]:8096" to "http://[::1]:8096/",
        ).forEach { (typed, expected) ->
            assertEquals(typed, expected, JellyfinServer.normalize(typed)?.toString())
        }
        listOf(
            "http://jf.example.com",
            "http://8.8.8.8:8096",
            "http://100.128.0.1:8096", // just outside 100.64.0.0/10
            "http://172.32.0.1:8096", // just outside 172.16.0.0/12
            "jf.example.com:8096", // no scheme typed: assumed http, which a public host must not use
        ).forEach { typed ->
            assertNull(typed, JellyfinServer.normalize(typed))
        }
        assertEquals("https://jf.example.com/", JellyfinServer.normalize("https://jf.example.com")!!.toString())
    }

    @Test
    fun searchMapsItemsAndSendsTokenHeader() = runTest {
        routes = { json(itemsBody) }
        val configuredUrl = config["serverUrl"]!!.trim()
        assertTrue("MockWebServer URL should normalize: $configuredUrl", JellyfinServer.normalize(configuredUrl) != null)
        val response = provider().search("matrix")
        assertTrue("expected search success, got $response", response is ProviderResult.Success)
        val result = (response as ProviderResult.Success).value
        val req = requests.single()
        assertEquals("secret-key", req.getHeader("X-Emby-Token"))
        assertEquals("matrix", req.requestUrl!!.queryParameter("searchTerm"))
        assertEquals("Movie,Series", req.requestUrl!!.queryParameter("IncludeItemTypes"))
        assertFalse(req.path!!.contains("secret-key"))

        assertEquals(listOf("Matrix", "Naruto", "Planet Earth", "Toy Story", "Local video"), result.map { it.title })
        assertEquals(
            listOf(MediaType.MOVIE, MediaType.ANIME, MediaType.DOCUMENTARY, MediaType.CARTOON, MediaType.MOVIE),
            result.map { it.type },
        )
        val matrix = result[0]
        assertEquals("tmdb:movie:603", matrix.id)
        assertEquals(ExternalIds(tmdbId = "603", imdbId = "tt0133093"), matrix.externalIds)
        assertEquals(1999, matrix.releaseYear)
        assertEquals(136, matrix.runtimeMinutes)
        assertEquals(8.7, matrix.rating!!, 0.001)
        assertEquals(listOf(ProviderRef("jellyfin", "m1")), matrix.sources)
        assertTrue(matrix.posterUrl!!.endsWith("/Items/m1/Images/Primary?tag=pt"))
        assertTrue(matrix.backdropUrl!!.endsWith("/Items/m1/Images/Backdrop/0?tag=bt"))
        assertFalse(matrix.posterUrl!!.contains("secret-key"))
        assertTrue(matrix.isFilm)
        assertEquals("imdb:tt0409591", result[1].id)
        assertFalse(result[1].isFilm)
        assertEquals("jellyfin:d1", result[2].id)
        assertNull(result[4].posterUrl)
        assertNull(result[4].rating)
    }

    @Test
    fun searchHonoursTypeFilter() = runTest {
        routes = { json(itemsBody) }
        val result = (provider().search("x", setOf(MediaType.ANIME)) as ProviderResult.Success).value
        assertEquals(listOf("Naruto"), result.map { it.title })
    }

    @Test
    fun catalogQueriesPerSection() = runTest {
        routes = { json(itemsBody) }
        val p = provider()
        p.catalog(CatalogSection.NEW_RELEASES)
        p.catalog(CatalogSection.MOVIES, page = 3)
        p.catalog(CatalogSection.ANIME)
        val cartoons = (p.catalog(CatalogSection.CARTOONS) as ProviderResult.Success).value
        assertEquals(listOf("Toy Story"), cartoons.map { it.title })
        assertEquals(ProviderResult.Success(emptyList<Media>()), p.catalog(CatalogSection.TRENDING))

        val urls = requests.map { it.requestUrl!! }
        assertEquals("DateCreated", urls[0].queryParameter("SortBy"))
        assertEquals("Descending", urls[0].queryParameter("SortOrder"))
        assertEquals("Movie", urls[1].queryParameter("IncludeItemTypes"))
        assertEquals("CommunityRating,SortName", urls[1].queryParameter("SortBy"))
        assertEquals("60", urls[1].queryParameter("StartIndex"))
        assertEquals("Anime", urls[2].queryParameter("Genres"))
        assertEquals(4, requests.size)
    }

    @Test
    fun detailsLoadsCastAndSeasonsForSeries() = runTest {
        routes = { req ->
            when {
                req.requestUrl!!.encodedPath == "/Items/s1" -> json(
                    """{"Id":"s1","Name":"Naruto","Type":"Series","Overview":"Ninja","Genres":["Anime"],
                        "People":[{"Name":"Junko Takeuchi","Id":"p1","Type":"Actor","Role":"Naruto","PrimaryImageTag":"x"},
                                  {"Name":"Director","Id":"p2","Type":"Director"},
                                  {"Name":"No photo","Id":"p3","Type":"Actor"}]}""",
                )
                req.requestUrl!!.encodedPath == "/Shows/s1/Seasons" -> json(
                    """{"Items":[{"Id":"se2","Name":"Saison 2","IndexNumber":2},{"Id":"se1","Name":"Saison 1","IndexNumber":1,"ImageTags":{"Primary":"t"}}]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val media = (provider().details(ProviderRef("jellyfin", "s1")) as ProviderResult.Success).value
        assertEquals(MediaType.ANIME, media.type)
        assertEquals(listOf("Junko Takeuchi", "No photo"), media.cast.map { it.name })
        assertTrue(media.cast[0].photoUrl!!.endsWith("/Items/p1/Images/Primary?tag=x"))
        assertNull(media.cast[1].photoUrl)
        assertEquals(listOf(1, 2), media.seasons.map { it.number })
        assertEquals("jellyfin:se1", media.seasons[0].id)
        assertEquals("jellyfin", media.seasons[0].providerId)
        assertTrue("People" in requests.first().requestUrl!!.queryParameter("Fields")!!)
    }

    @Test
    fun missingItemIsNotFound() = runTest {
        routes = { MockResponse().setResponseCode(404) }
        val result = provider().details(ProviderRef("jellyfin", "nope"))
        assertTrue((result as ProviderResult.Failure).error is ProviderError.NotFound)
    }

    @Test
    fun rejectedKeyIsAnAuthenticationFailure() = runTest {
        for (code in listOf(401, 403)) {
            routes = { MockResponse().setResponseCode(code).setBody("""{"detail":"api-key-leak"}""") }
            val error = (provider().search("x") as ProviderResult.Failure).error
            assertTrue("HTTP $code", error is ProviderError.Unauthorized)
            assertTrue(!error.message.contains("api-key-leak"))
        }
    }

    @Test
    fun otherHttpErrorsStayHttpFailures() = runTest {
        routes = { MockResponse().setResponseCode(500) }
        val error = (provider().search("x") as ProviderResult.Failure).error
        assertEquals(500, (error as ProviderError.Http).code)
    }

    @Test
    fun episodesUseSeasonIdAndMapFields() = runTest {
        routes = {
            json(
                """{"Items":[
                  {"Id":"e2","Name":"Deux","IndexNumber":2,"ParentIndexNumber":1,"RunTimeTicks":13200000000},
                  {"Id":"e1","Name":"Un","IndexNumber":1,"ParentIndexNumber":1,"Overview":"Début","ImageTags":{"Primary":"z"}},
                  {"Id":"special","Name":"Sans numéro"}]}""",
            )
        }
        val season = Season("jellyfin:se1", 1, "Saison 1", emptyList(), providerId = "jellyfin")
        val episodes = (provider().episodes(ProviderRef("jellyfin", "s1"), season) as ProviderResult.Success).value
        assertEquals("se1", requests.single().requestUrl!!.queryParameter("seasonId"))
        assertEquals("/Shows/s1/Episodes", requests.single().requestUrl!!.encodedPath)
        assertEquals(listOf(1, 2), episodes.map { it.number })
        assertEquals("jellyfin:e1", episodes[0].id)
        assertEquals("e1", episodes[0].sourceReference)
        assertEquals(22, episodes[1].durationMinutes)
        assertEquals(1, episodes[1].seasonNumber)
        assertTrue(episodes[0].posterUrl!!.endsWith("/Items/e1/Images/Primary?tag=z"))
    }

    @Test
    fun foreignSeasonIsResolvedByNumber() = runTest {
        routes = { req ->
            if (req.requestUrl!!.encodedPath.endsWith("/Seasons")) {
                json("""{"Items":[{"Id":"se9","Name":"S","IndexNumber":3}]}""")
            } else {
                json("""{"Items":[{"Id":"e1","Name":"Un","IndexNumber":1}]}""")
            }
        }
        val season = Season("tmdb-season-3", 3, "Saison 3", emptyList(), providerId = "tmdb")
        provider().episodes(ProviderRef("jellyfin", "s1"), season)
        assertEquals("se9", requests.last().requestUrl!!.queryParameter("seasonId"))
    }

    private val playbackInfo = """
        {"MediaSources":[{"Id":"ms1","Name":"Matrix 1080p","SupportsTranscoding":true,
          "MediaStreams":[
            {"Type":"Video","Index":0,"Height":1080},
            {"Type":"Audio","Index":1,"Language":"eng"},
            {"Type":"Subtitle","Index":2,"Language":"fre","IsExternal":true,"DisplayTitle":"Français (SRT)"},
            {"Type":"Subtitle","Index":3,"Language":"eng","IsExternal":false}
          ]}]}
    """.trimIndent()

    private val matrixMedia = Media(
        id = "tmdb:movie:603", title = "Matrix", type = MediaType.MOVIE, releaseYear = 1999,
        externalIds = ExternalIds(tmdbId = "603"),
    )

    @Test
    fun streamsBuildDirectAndHlsUrlsWithHeaderAuth() = runTest {
        routes = { req -> if (req.method == "POST") json(playbackInfo) else MockResponse().setResponseCode(404) }
        val sources = (provider().streams(StreamRequest(matrixMedia, ProviderRef("jellyfin", "m1"))) as ProviderResult.Success).value
        assertEquals("/Items/m1/PlaybackInfo", requests.single().requestUrl!!.encodedPath)
        assertEquals("secret-key", requests.single().getHeader("X-Emby-Token"))
        assertEquals(2, sources.size)

        val direct = sources[0]
        assertEquals(StreamKind.PROGRESSIVE, direct.kind)
        assertEquals("/Videos/m1/stream", direct.url.substringAfter(":${server.port}").substringBefore('?'))
        assertTrue(direct.url.contains("static=true"))
        assertTrue(direct.url.contains("MediaSourceId=ms1"))
        assertEquals("1080p", direct.qualityLabel)
        assertEquals(mapOf("X-Emby-Token" to "secret-key"), direct.headers)

        val hls = sources[1]
        assertEquals(StreamKind.HLS, hls.kind)
        assertTrue(hls.url.contains("/Videos/m1/master.m3u8?"))
        assertTrue(hls.url.contains("VideoCodec=h264"))
        assertTrue(hls.url.contains("AudioCodec=aac"))
        assertEquals(mapOf("X-Emby-Token" to "secret-key"), hls.headers)

        // The key never appears in stream URLs
        assertTrue(sources.none { "secret-key" in it.url })
    }

    @Test
    fun streamsExposeExternalSubtitlesOnly() = runTest {
        routes = { json(playbackInfo) }
        val sources = (provider().streams(StreamRequest(matrixMedia, ProviderRef("jellyfin", "m1"))) as ProviderResult.Success).value
        val subs = sources.first().subtitles
        assertEquals(1, subs.size)
        assertEquals("fre", subs[0].language)
        assertEquals("Français (SRT)", subs[0].label)
        assertEquals("text/vtt", subs[0].mimeType)
        assertTrue(subs[0].url.contains("/Videos/m1/ms1/Subtitles/2/0/Stream.vtt"))
        assertTrue(subs[0].url.contains("api_key=secret-key"))
        assertEquals(subs, sources[1].subtitles)
    }

    @Test
    fun streamsFindMovieByTmdbIdWhenNoRef() = runTest {
        routes = { req ->
            when {
                req.method == "POST" -> json(playbackInfo)
                req.requestUrl!!.queryParameter("AnyProviderIdEquals") == "tmdb.603" ->
                    json("""{"Items":[{"Id":"m1","Name":"Matrix","ProviderIds":{"Tmdb":"603"}}]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val sources = (provider().streams(StreamRequest(matrixMedia, null)) as ProviderResult.Success).value
        assertEquals(2, sources.size)
        assertEquals("Movie", requests.first().requestUrl!!.queryParameter("IncludeItemTypes"))
        assertEquals("/Items/m1/PlaybackInfo", requests.last().requestUrl!!.encodedPath)
    }

    @Test
    fun ignoredProviderFilterDoesNotMatchTheWrongItem() = runTest {
        // Server ignores AnyProviderIdEquals and returns everything; title search finds nothing relevant.
        routes = { json("""{"Items":[{"Id":"zz","Name":"Other film","ProviderIds":{"Tmdb":"1"},"ProductionYear":1999}]}""") }
        val result = provider().streams(StreamRequest(matrixMedia, null))
        assertEquals(ProviderResult.Success(emptyList<Any>()), result)
    }

    @Test
    fun streamsFallBackToTitleAndYear() = runTest {
        val noIds = matrixMedia.copy(externalIds = ExternalIds())
        routes = { req ->
            when {
                req.method == "POST" -> json(playbackInfo)
                req.requestUrl!!.queryParameter("searchTerm") == "Matrix" ->
                    json("""{"Items":[{"Id":"old","Name":"Matrix","ProductionYear":1950},{"Id":"m9","Name":"The MATRIX!","ProductionYear":1999}]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        // "The MATRIX!" normalizes to "thematrix", not "matrix": only the exact normalized title with matching year matches.
        val first = provider().streams(StreamRequest(noIds, null))
        assertEquals(ProviderResult.Success(emptyList<Any>()), first)

        routes = { req ->
            when {
                req.method == "POST" -> json(playbackInfo)
                else -> json("""{"Items":[{"Id":"old","Name":"Matrix","ProductionYear":1950},{"Id":"m9","Name":"matrix!","ProductionYear":1999}]}""")
            }
        }
        val sources = (provider().streams(StreamRequest(noIds, null)) as ProviderResult.Success).value
        assertTrue(sources.first().id.startsWith("jellyfin:m9:ms1"))
    }

    @Test
    fun streamsPickEpisodeBySeasonAndNumber() = runTest {
        val series = Media(
            id = "tmdb:tv:1", title = "Show", type = MediaType.SERIES, externalIds = ExternalIds(tmdbId = "1"), isFilm = false,
        )
        routes = { req ->
            val path = req.requestUrl!!.encodedPath
            when {
                req.method == "POST" -> json(playbackInfo)
                path == "/Shows/s1/Episodes" ->
                    json("""{"Items":[{"Id":"e5","IndexNumber":5,"ParentIndexNumber":2},{"Id":"e1","IndexNumber":1,"ParentIndexNumber":2}]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val request = StreamRequest(
            media = series,
            ref = ProviderRef("jellyfin", "s1"),
            season = Season("jellyfin:se2", 2, "S2", emptyList()),
            episode = Episode(id = "tmdb-ep", number = 5, title = "Cinq"),
        )
        provider().streams(request)
        assertEquals("/Items/e5/PlaybackInfo", requests.last().requestUrl!!.encodedPath)
        assertEquals("2", requests.first().requestUrl!!.queryParameter("season"))
    }

    @Test
    fun jellyfinEpisodeSkipsLookup() = runTest {
        val series = Media(id = "x", title = "Show", type = MediaType.SERIES, isFilm = false)
        routes = { json(playbackInfo) }
        val episode = Episode(id = "jellyfin:e7", number = 7, title = "Sept", sourceReference = "e7")
        provider().streams(StreamRequest(series, ProviderRef("jellyfin", "s1"), episode = episode))
        assertEquals(listOf("/Items/e7/PlaybackInfo"), requests.map { it.requestUrl!!.encodedPath })
    }

    @Test
    fun playbackInfoFailureFallsBackToItemMediaSources() = runTest {
        routes = { req ->
            if (req.method == "POST") MockResponse().setResponseCode(400) else json(playbackInfo)
        }
        val sources = (provider().streams(StreamRequest(matrixMedia, ProviderRef("jellyfin", "m1"))) as ProviderResult.Success).value
        assertEquals(2, sources.size)
        assertEquals("/Items/m1", requests.last().requestUrl!!.encodedPath)
    }

    @Test
    fun transcodingDisabledOmitsHls() = runTest {
        routes = { json("""{"MediaSources":[{"Id":"ms1","SupportsTranscoding":false}]}""") }
        val sources = (provider().streams(StreamRequest(matrixMedia, ProviderRef("jellyfin", "m1"))) as ProviderResult.Success).value
        assertEquals(listOf(StreamKind.PROGRESSIVE), sources.map { it.kind })
    }

    @Test
    fun unreachableServerIsANetworkFailure() = runTest {
        server.shutdown()
        val error = (provider().search("x") as ProviderResult.Failure).error
        assertTrue(error is ProviderError.Network)
    }

    @Test
    fun malformedBodyIsAParsingFailure() = runTest {
        routes = { MockResponse().setBody("not json") }
        assertTrue(((provider().search("x")) as ProviderResult.Failure).error is ProviderError.Parsing)
        routes = { json("""{"nothing":true}""") }
        assertTrue(((provider().search("x")) as ProviderResult.Failure).error is ProviderError.Parsing)
    }
}
