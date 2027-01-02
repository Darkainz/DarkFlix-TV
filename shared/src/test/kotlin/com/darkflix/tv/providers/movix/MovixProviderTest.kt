package com.darkflix.tv.providers.movix

import com.darkflix.tv.core.AppLog
import com.darkflix.tv.playback.key
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.MockWebServer
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovixProviderTest {
    @Test
    fun `classifies a link by the extension of its path, not by its host or query`() {
        val server = MockWebServer()
        server.start()
        try {
            val api = MovixApi(providerContext(server))

            assertEquals(StreamKind.WEB_EMBED, api.classifyKind("https://www.movie4k.to/embed/1", null))
            assertEquals(StreamKind.WEB_EMBED, api.classifyKind("https://embed.test/player?file=a.m3u8", null))
            assertEquals(StreamKind.HLS, api.classifyKind("https://cdn.test/v/master.m3u8?token=1", null))
            assertEquals(StreamKind.PROGRESSIVE, api.classifyKind("https://cdn.test/v/film.MP4", null))
            assertEquals(StreamKind.HLS, api.classifyKind("https://cdn.test/stream/1", "M3U8"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `reads a language tag only as a whole word`() {
        val server = MockWebServer()
        server.start()
        try {
            val api = MovixApi(providerContext(server))

            assertEquals("VOSTFR", api.languageFromName("Lecteur | 1080p | VOSTFR"))
            assertEquals("VF", api.languageFromName("Lecteur 1 - VF"))
            assertEquals("?", api.languageFromName("Voe"))
            assertEquals("?", api.languageFromName("Lecteur | HD"))
            assertEquals("VF", api.languageFromName("Dune.2021.TRUEFRENCH.1080p"))
            assertEquals("VF", api.languageFromName("Interstellar 2014 FRENCH 1080p WEB"))
            assertEquals("MULTI", api.languageFromName("Inception.2010.MULTi.VF2.AD.1080p"))
            assertEquals("MULTI", api.languageFromName("Dune.2021.CUSTOM.MULTi.TRUEFRENCH.1080p"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `reads only HTTPS Movix domains from the active address document`() {
        val server = MockWebServer()
        server.start()
        try {
            val api = MovixApi(providerContext(server))
            val bases = api.apiBasesFromAddressJson(
                """
                {
                  "primary": {"url": "https://movix.ninja"},
                  "active": [
                    {"url": "https://movix.tokyo/watch"},
                    {"url": "http://movix.insecure"},
                    {"url": "https://example.com"},
                    {"url": "https://user@movix.credentials"}
                  ]
                }
                """.trimIndent(),
            )

            assertEquals(
                listOf("https://api.movix.ninja", "https://api.movix.tokyo"),
                bases,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `retries catalog requests on the next API mirror after a network failure`() = runTest {
        val mirror = MockWebServer()
        mirror.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().startsWith("/api/fstream/movie/603")) {
                    MockResponse().setResponseCode(200).setBody(
                        """{"players":{"vf":[{"name":"vidzy.org","url":"https://vidzy.org/embed-test","quality":"HD"}]}}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        mirror.start()
        try {
            val unavailableHost = "api.movix.unavailable.test"
            val httpClient = OkHttpClient.Builder().addInterceptor { chain ->
                if (chain.request().url.host == unavailableHost) {
                    throw IOException("Simulated unavailable Movix API mirror")
                }
                chain.proceed(chain.request())
            }.build()
            val providerContext = providerContext(mirror, httpClient)
            val api = MovixApi(
                providerContext,
                testApiBasesResolver = {
                    listOf(
                        "https://$unavailableHost",
                        mirror.url("/").toString().trimEnd('/'),
                    )
                },
            )
            val provider = MovixProvider(providerContext, api)

            val result = provider.streams(movieRequest())

            assertTrue(
                "result=$result; mirrorRequests=${mirror.requestCount}",
                result is ProviderResult.Success,
            )
            val sources = (result as ProviderResult.Success<List<StreamSource>>).value
            assertEquals(1, sources.size)
            assertEquals("Movix · FStream · vidzy.org", sources.single().label)
            assertTrue(mirror.requestCount > 0)
        } finally {
            mirror.shutdown()
        }
    }

    @Test
    fun `extracts escaped Vidzy HLS URL and preserves query signature`() {
        val api = MovixApi(context(MockWebServer()))
        val page = """{"file":"https:\/\/u14.vidzy.org\/px\/master.m3u8?token=a%2Fb&expires=123456&sig=abc=="}"""
        assertEquals(
            "https://u14.vidzy.org/px/master.m3u8?token=a%2Fb&expires=123456&sig=abc==",
            api.extractVidzyHls(page),
        )

        val plain = """{"file":"https://u14.vidzy.org/px/master.m3u8?token=x&expires=42"}"""
        assertEquals(
            "https://u14.vidzy.org/px/master.m3u8?token=x&expires=42",
            api.extractVidzyHls(plain),
        )
    }

    @Test
    fun `Vidzy check asks for the variant and segment with the master's token`() = runTest {
        val master = "https://u1.vidzy.org/hls/abc/master.m3u8?s=sig&e=42"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val signed = url.queryParameter("s") == "sig" && url.queryParameter("e") == "42"
            val body = when (url.pathSegments.last()) {
                "master.m3u8" -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nindex.m3u8\n"
                "index.m3u8" -> "#EXTM3U\n#EXTINF:4,\nseg-1.ts\n"
                else -> "data"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (signed) 200 else 403).message("")
                .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                .build()
        }.build()
        val api = MovixApi(
            ProviderContext(
                httpClient = client,
                json = Json { ignoreUnknownKeys = true },
                cache = TestProviderCache(),
                settings = InMemoryProviderSettings(),
            ),
        )

        assertTrue(api.firstSegmentResponds(master, referer = "https://vidzy.org/embed", origin = "https://vidzy.org"))
    }

    @Test
    fun `uses the Vidzy embed origin and page as HLS request headers`() = runTest {
        val embedUrl = "https://vidzy.test/embed?id=fixture"
        val embedOrigin = "https://vidzy.test"
        val hlsUrl = "https://u14.vidzy.test/master.m3u8?token=a%2Fb&sig=abc=="
        val hlsRequests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.host) {
                "vidzy.test" -> """{"file":"$hlsUrl"}"""
                "u14.vidzy.test" -> {
                    hlsRequests += request
                    "#EXTM3U\n"
                }
                else -> error("Unexpected request host: ${request.url.host}")
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                .build()
        }.build()
        val providerContext = ProviderContext(
            httpClient = client,
            json = Json { ignoreUnknownKeys = true },
            cache = TestProviderCache(),
            settings = InMemoryProviderSettings(),
        )
        val api = MovixApi(providerContext)
        val source = StreamSource(
            providerId = MovixProvider.PROVIDER_ID,
            id = "vidzy-test",
            label = "Movix · FStream · Vidzy",
            url = embedUrl,
            kind = StreamKind.WEB_EMBED,
            resolverKey = embedUrl,
        )

        val result = api.resolve(source)

        assertTrue(result is ProviderResult.Success)
        val resolved = (result as ProviderResult.Success).value
        assertEquals(hlsUrl, resolved.url)
        assertEquals(embedUrl, resolved.headers["Referer"])
        assertEquals(embedOrigin, resolved.headers["Origin"])
        assertTrue(hlsRequests.isNotEmpty())
        hlsRequests.forEach {
            assertEquals(embedUrl, it.header("Referer"))
            assertEquals(embedOrigin, it.header("Origin"))
        }
    }

    @Test
    fun `names Movix's own players and reads language and quality from the release name`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty() == "/api/links/movie/603") {
                    MockResponse().setResponseCode(200).setBody(
                        """{"success":true,"type":"movie","data":{"id":"603","links":[""" +
                            """"https://bysebuho.com/e/byse603a",""" +
                            """{"url":"https://neocine.embedseek.com/#p55b1","added_at":"2026-06-24T13:11:30.020Z"},""" +
                            """{"url":"https://embedorigin.cc/e/orig603b","added_at":"2026-11-21T19:56:59.073Z"},""" +
                            """"https://vidara.to/e/Other603"]}}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val hosterPaths = CopyOnWriteArrayList<String>()
            val api = movixApiWithHosters(server, hosterPaths) { request ->
                when (request.url.host) {
                    "embedorigin.cc" -> 200 to
                        """self.__next_f.push([1,"{\"title\":\"Stream Origin, fast upload\"}"]);""" +
                        """self.__next_f.push([1,"{\"subtitles\":[],\"title\":\"Matrix.1999.MULTi.VF2.1080p.BluRay.x264\"}"]);"""
                    "bysebuho.com" -> 200 to """{"id":1,"code":"byse603a","title":"The Matrix 1999 FRENCH 4K HDR"}"""
                    else -> error("Unexpected hoster request: ${request.url}")
                }
            }
            val result = MovixProvider(providerContext(server), api).streams(movieRequest())

            val sources = (result as ProviderResult.Success<List<StreamSource>>).value.associateBy { it.label }
            val origin = sources.getValue("Movix · Lecteur Movix 1")
            assertEquals("1080p", origin.qualityLabel)
            assertEquals("MULTI", origin.language)
            assertEquals(StreamKind.WEB_EMBED, origin.kind)
            val byse = sources.getValue("Movix · Lecteur Movix 2")
            assertEquals("2160p", byse.qualityLabel)
            assertEquals("VF", byse.language)
            val seek = sources.getValue("Movix · SeekStreaming")
            assertEquals(null, seek.qualityLabel)
            assertEquals(setOf("neocine.embedseek.com", "turboembed.com"), seek.navigationAllowedHosts)
            assertTrue(sources.containsKey("Movix · Community · vidara.to"))
            assertEquals(
                setOf("/e/orig603b", "/api/videos/byse603a/embed/details"),
                hosterPaths.toSet(),
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `keeps a Movix player whose hoster does not give its release name`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty() == "/api/links/movie/603") {
                    MockResponse().setResponseCode(200).setBody(
                        """{"success":true,"data":{"links":["https://embedorigin.cc/e/gone603","https://bysebuho.com/e/down603"]}}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val api = movixApiWithHosters(server, CopyOnWriteArrayList()) { request ->
                if (request.url.host == "bysebuho.com") throw IOException("down") else 404 to ""
            }
            val result = MovixProvider(providerContext(server), api).streams(movieRequest())

            val sources = (result as ProviderResult.Success<List<StreamSource>>).value
            assertEquals(
                setOf("Movix · Lecteur Movix 1", "Movix · Lecteur Movix 2"),
                sources.map { it.label }.toSet(),
            )
            assertTrue(sources.all { it.qualityLabel == null && it.language == null })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a hoster that names its file too late still labels the player on the next visit`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty() == "/api/links/movie/603") {
                    MockResponse().setResponseCode(200).setBody(
                        """{"success":true,"data":{"links":["https://bysebuho.com/e/slow603"]}}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val hosterPaths = CopyOnWriteArrayList<String>()
            val api = movixApiWithHosters(server, hosterPaths) {
                // Past the 4 s the list waits for, well within the time the call itself is allowed.
                Thread.sleep(5_500L)
                200 to """{"id":1,"code":"slow603","title":"The Matrix 1999 MULTi 1080p"}"""
            }
            val provider = MovixProvider(providerContext(server), api)

            val first = (provider.streams(movieRequest()) as ProviderResult.Success<List<StreamSource>>).value.single()
            assertEquals(null, first.qualityLabel)
            Thread.sleep(3_000L)
            val second = (provider.streams(movieRequest()) as ProviderResult.Success<List<StreamSource>>).value.single()

            assertEquals("1080p", second.qualityLabel)
            assertEquals("MULTI", second.language)
            // Read once: the second visit did not ask the hoster again.
            assertEquals(1, hosterPaths.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `lists only the players of the asked episode`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty() == "/api/links/tv/1396") {
                    MockResponse().setResponseCode(200).setBody(
                        """{"success":true,"type":"tv","data":[""" +
                            """{"season_number":1,"episode_number":2,"links":["https://vidara.to/e/s1e2"]},""" +
                            """{"season_number":1,"episode_number":3,"links":["https://neocine.embedseek.com/#ifjvj"]}]}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val api = movixApiWithHosters(server, CopyOnWriteArrayList()) { request ->
                error("Unexpected hoster request: ${request.url}")
            }
            val routes = api.routes(
                base = server.url("/").toString().trimEnd('/'),
                tmdbId = 1396,
                imdbId = null,
                isMovie = false,
                season = 1,
                episode = 3,
                stats = MovixApi.CatalogStats(),
                catalogs = listOf(MovixCatalog.LINKS),
            )

            assertEquals(
                listOf("https://neocine.embedseek.com/#ifjvj"),
                routes.single().sources.map { it.url },
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `reads the release name, not the site title, from a player page`() {
        val server = MockWebServer()
        server.start()
        try {
            val api = MovixApi(providerContext(server))
            val page = """{"title":"Stream Origin, fast upload"} {\"title\":\"Dune.2021.MULTi.TRUEFRENCH.1080p\"}"""

            assertEquals("Dune.2021.MULTi.TRUEFRENCH.1080p", api.releaseFromPage(page))
            assertEquals(null, api.releaseFromPage("""{"title":"404: This page could not be found."}"""))
            assertEquals(null, api.releaseFromPage("""{"title":"Stream Origin 2026 Partie 1"}"""))
            assertEquals("2160p", api.releaseQuality("Film 2019 MULTi UHD BluRay"))
            assertEquals("720p", api.releaseQuality("Film.720p.WEB"))
            assertEquals(null, api.releaseQuality("Film.2019.MULTi.WEB.x264"))
            assertEquals("1080p", api.releaseQuality("Harry Potter 2010 Partie 1 1080p"))
            assertEquals(null, api.releaseQuality("The Matrix 1999 PROPER x264 PROPER"))
            assertEquals("720p", api.releaseQuality("Film 1999 PROPER 720p"))
            assertEquals("?", api.releaseLanguage("The.French.Dispatch.2021.1080p.BluRay.x264"))
            assertEquals("VOSTFR", api.releaseLanguage("Film.2020.SUBFRENCH.1080p"))
            assertEquals("VF", api.releaseLanguage("Film.2010.VF2.1080p"))
            assertEquals("MULTI", api.releaseLanguage("Breaking Bad - S01E03 - MULTi 1080p"))
        } finally {
            server.shutdown()
        }
    }

    /** The Movix API is [server]; every request to another host goes to [hoster] and is logged in [paths]. */
    private fun movixApiWithHosters(
        server: MockWebServer,
        paths: MutableList<String>,
        hoster: (Request) -> Pair<Int, String>,
    ): MovixApi {
        val serverHost = server.url("/").host
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.host == serverHost) return@addInterceptor chain.proceed(request)
            paths += request.url.encodedPath
            val (code, body) = hoster(request)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(body.toResponseBody("text/html".toMediaType()))
                .build()
        }.build()
        val context = providerContext(server, client)
        return MovixApi(context, testApiBaseResolver = { server.url("/").toString().trimEnd('/') })
    }

    private fun vidzySource(embedUrl: String) = StreamSource(
        providerId = MovixProvider.PROVIDER_ID,
        id = "vidzy-test",
        label = "Movix · FStream · Vidzy",
        url = embedUrl,
        kind = StreamKind.WEB_EMBED,
        resolverKey = embedUrl,
    )

    /** An API whose Vidzy page points at a master playlist; [cdn] answers every request of the CDN host. */
    private fun vidzyApi(cdn: (Request) -> Pair<Int, String>): MovixApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = when (request.url.host) {
                "vidzy.test" -> 200 to """{"file":"https://u14.vidzy.test/px/id/master.m3u8"}"""
                "u14.vidzy.test" -> cdn(request)
                else -> error("Unexpected request host: ${request.url.host}")
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                .build()
        }.build()
        return MovixApi(
            ProviderContext(
                httpClient = client,
                json = Json { ignoreUnknownKeys = true },
                cache = TestProviderCache(),
                settings = InMemoryProviderSettings(),
            ),
        )
    }

    private val vidzyPlaylists: (Request) -> Pair<Int, String> = { request ->
        when {
            request.url.encodedPath.endsWith("master.m3u8") ->
                200 to "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv_hd/index.m3u8\n"
            request.url.encodedPath.endsWith("index.m3u8") -> 200 to "#EXTM3U\n#EXTINF:5,\nseg0000.ts\n"
            else -> 200 to "segment"
        }
    }

    @Test
    fun `keeps a Vidzy source whose first segment answers`() = runTest {
        val requested = CopyOnWriteArrayList<String>()
        val api = vidzyApi { request ->
            requested += request.url.encodedPath
            vidzyPlaylists(request)
        }

        val result = api.resolve(vidzySource("https://vidzy.test/embed-ok.html"))

        assertTrue(result is ProviderResult.Success)
        assertTrue(requested.any { it == "/px/id/v_hd/seg0000.ts" })
    }

    @Test
    fun `drops a Vidzy source whose segment server never answers`() = runTest {
        val api = vidzyApi { request ->
            if (request.url.encodedPath.endsWith(".ts")) throw IOException("timeout") else vidzyPlaylists(request)
        }

        val result = api.resolve(vidzySource("https://vidzy.test/embed-dead.html"))

        assertTrue(result is ProviderResult.Failure)
    }

    @Test
    fun `drops a Vidzy source whose segment is refused`() = runTest {
        val api = vidzyApi { request ->
            if (request.url.encodedPath.endsWith(".ts")) 404 to "" else vidzyPlaylists(request)
        }

        assertTrue(api.resolve(vidzySource("https://vidzy.test/embed-404.html")) is ProviderResult.Failure)
    }

    @Test
    fun `PurStream Bravo returns direct movie streams with release metadata`() = runTest {
        val sources = movieSources { path ->
            if (path != "/api/purstream/movie/603/stream") return@movieSources null
            """{"sources":[{"url":"https://cdn.example/matrix.m3u8",
                "name":"Voe | Matrix.1999.MULTi.2160p","format":"M3U8"}]}"""
        }

        val source = sources.single()
        assertEquals("Movix · Bravo · Voe", source.label)
        assertEquals("https://cdn.example/matrix.m3u8", source.url)
        assertEquals(StreamKind.HLS, source.kind)
        assertEquals("2160p", source.qualityLabel)
        assertEquals("MULTI", source.language)
    }

    @Test
    fun `PurStream Bravo requests the selected episode and classifies its direct file`() = runTest {
        val episodeRequest = StreamRequest(
            media = movieRequest().media.copy(type = MediaType.SERIES, isFilm = false),
            ref = null,
            season = com.darkflix.tv.domain.model.Season(
                id = "s1",
                number = 1,
                title = "Saison 1",
                episodes = emptyList(),
            ),
            episode = com.darkflix.tv.domain.model.Episode(
                id = "e2",
                number = 2,
                title = "Deux",
                seasonNumber = 1,
            ),
        )
        val requestedPaths = CopyOnWriteArrayList<String>()
        val sources = movieSources(episodeRequest) { path ->
            requestedPaths += path
            if (path != "/api/purstream/tv/603/stream?season=1&episode=2") return@movieSources null
            """{"sources":[{"url":"https://cdn.example/episode.mp4",
                "name":"Voe | VF 1080p","format":"MP4"}]}"""
        }

        val source = sources.single()
        assertEquals(
            listOf("/api/purstream/tv/603/stream?season=1&episode=2"),
            requestedPaths.filter { it.startsWith("/api/purstream/") },
        )
        assertEquals("Movix · Bravo · Voe", source.label)
        assertEquals(StreamKind.PROGRESSIVE, source.kind)
        assertEquals("1080p", source.qualityLabel)
        assertEquals("VF", source.language)
    }

    @Test
    fun `Ibdov returns direct movie HLS streams for VF and VOSTFR`() = runTest {
        val requestedPaths = CopyOnWriteArrayList<String>()
        val sources = movieSources { path ->
            requestedPaths += path
            if (path != "/api/ibdov/movie/603") return@movieSources null
            """{"success":true,"players":{
                "vf":[{"name":"Ibdov","url":"https://cdn.example/movie-vf.m3u8","type":"VF"}],
                "vostfr":[{"name":"Ibdov","url":"https://cdn.example/movie-vostfr.m3u8","type":"VOSTFR"}]
            }}"""
        }

        assertTrue(requestedPaths.contains("/api/ibdov/movie/603"))
        assertEquals(
            setOf(
                "https://cdn.example/movie-vf.m3u8" to "VF",
                "https://cdn.example/movie-vostfr.m3u8" to "VOSTFR",
            ),
            sources.map { it.url to it.language }.toSet(),
        )
        assertTrue(sources.all { it.kind == StreamKind.HLS })
    }

    @Test
    fun `Ibdov ignores players when the movie endpoint reports failure`() = runTest {
        val sources = movieSources { path ->
            if (path != "/api/ibdov/movie/603") return@movieSources null
            """{"success":false,"players":{"vf":[
                {"name":"Ibdov","url":"https://cdn.example/movie.m3u8","type":"VF"}
            ]}}"""
        }

        assertTrue(sources.isEmpty())
    }

    @Test
    fun `calls the mock API without browser headers and keeps its players`() = runTest {
        val apiServer = MockWebServer()
        val hlsServer = MockWebServer()
        val requestedPaths = CopyOnWriteArrayList<String>()
        val apiRequestOrigins = CopyOnWriteArrayList<Pair<String?, String?>>()
        val hlsRequestedPaths = CopyOnWriteArrayList<String>()
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requestedPaths += path
                apiRequestOrigins += request.getHeader("Origin") to request.getHeader("Referer")
                return when {
                    path.startsWith("/api/cpasmal/movie/603") ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"links":{"vf":[{"url":"https://player.test/e/603","server":"Voe"}]}}""",
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        hlsServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                hlsRequestedPaths += request.path.orEmpty()
                return MockResponse().setResponseCode(403)
            }
        }
        apiServer.start()
        hlsServer.start()
        try {
            val providerContext = providerContext(apiServer)
            val api = MovixApi(
                providerContext,
                testApiBaseResolver = { apiServer.url("/").toString().trimEnd('/') },
            )
            val provider = MovixProvider(
                providerContext,
                api,
            )
            assertFalse(api.isReachable(hlsServer.url("/blocked.m3u8").toString(), "https://api.test/"))
            val result = provider.streams(movieRequest())

            assertEquals(
                "result=${result::class.simpleName} paths=$requestedPaths",
                ProviderResult.Success::class,
                result::class,
            )
            val sources = (result as ProviderResult.Success<List<StreamSource>>).value
            assertEquals(listOf("https://player.test/e/603"), sources.map { it.url })
            assertTrue(
                "PurStream movie route was not queried: $requestedPaths",
                requestedPaths.any { it.startsWith("/api/purstream/movie/603/stream") },
            )
            assertTrue(
                "missing blocked HLS request: hls=$hlsRequestedPaths",
                hlsRequestedPaths.any { it == "/blocked.m3u8" },
            )
            assertTrue(
                "Movix API requests must not send browser origin or referer: $apiRequestOrigins",
                apiRequestOrigins.isNotEmpty() &&
                    apiRequestOrigins.all { (origin, referer) -> origin == null && referer == null },
            )
        } finally {
            hlsServer.shutdown()
            apiServer.shutdown()
        }
    }

    @Test
    fun `returns HTTP failure when every catalog call fails`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(503)
        }
        server.start()
        try {
            val providerContext = providerContext(server)
            val provider = MovixProvider(
                providerContext,
                MovixApi(
                    providerContext,
                    testApiBaseResolver = { server.url("/").toString().trimEnd('/') },
                ),
            )
            val result = provider.streams(movieRequest())

            assertTrue("result=${result::class.simpleName}", result is ProviderResult.Failure)
            val failure = (result as ProviderResult.Failure).error
            assertTrue(failure is ProviderError.Http)
            assertEquals(503, (failure as ProviderError.Http).code)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `returns NotFound when every catalog response is 404`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(404)
        }
        server.start()
        try {
            val providerContext = providerContext(server)
            val provider = MovixProvider(
                providerContext,
                MovixApi(providerContext, testApiBaseResolver = { server.url("/").toString().trimEnd('/') }),
            )
            val result = provider.streams(movieRequest())
            assertTrue(result is ProviderResult.Failure)
            assertTrue((result as ProviderResult.Failure).error is ProviderError.NotFound)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `404 plus network failure returns network instead of NotFound`() = runTest {
        val server = MockWebServer()
        val requestedPaths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestedPaths += request.path.orEmpty()
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val providerContext = providerContext(
                server,
                OkHttpClient.Builder().addInterceptor { chain ->
                    if (!chain.request().url.encodedPath.startsWith("/api/cpasmal/")) {
                        throw IOException("Simulated catalog connection failure")
                    }
                    chain.proceed(chain.request())
                }.build(),
            )
            val provider = MovixProvider(
                providerContext,
                MovixApi(providerContext, testApiBaseResolver = { server.url("/").toString().trimEnd('/') }),
            )
            val result = provider.streams(movieRequest())
            assertTrue(result is ProviderResult.Failure)
            assertTrue(
                "Expected a network failure, got ${(result as ProviderResult.Failure).error}; requests=$requestedPaths",
                result.error is ProviderError.Network,
            )
            assertEquals(listOf("/api/cpasmal/movie/603"), requestedPaths.toList())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `returns network failure when every catalog call is unreachable`() = runTest {
        val server = MockWebServer()
        server.start()
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.shutdown()

        val providerContext = providerContext(server)
        val provider = MovixProvider(
            providerContext,
            MovixApi(providerContext, testApiBaseResolver = { baseUrl }),
        )
        val result = provider.streams(movieRequest())

        assertTrue(result is ProviderResult.Failure)
        assertTrue((result as ProviderResult.Failure).error is ProviderError.Network)
    }

    @Test
    fun `returns parsing failure for malformed successful catalog response`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().startsWith("/api/cpasmal/")) {
                    MockResponse().setResponseCode(200).setBody("not-json")
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val providerContext = providerContext(server)
            val provider = MovixProvider(
                providerContext,
                MovixApi(providerContext, testApiBaseResolver = { server.url("/").toString().trimEnd('/') }),
            )
            val result = provider.streams(movieRequest())
            assertTrue(result is ProviderResult.Failure)
            assertTrue((result as ProviderResult.Failure).error is ProviderError.Parsing)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `404 and 503 choose HTTP 503 instead of NotFound`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return if (path.startsWith("/api/cpasmal/")) {
                    MockResponse().setResponseCode(503)
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val providerContext = providerContext(server)
            val provider = MovixProvider(
                providerContext,
                MovixApi(providerContext, testApiBaseResolver = { server.url("/").toString().trimEnd('/') }),
            )
            val result = provider.streams(movieRequest())
            assertTrue(result is ProviderResult.Failure)
            val failure = (result as ProviderResult.Failure).error
            assertTrue(failure is ProviderError.Http)
            assertEquals(503, (failure as ProviderError.Http).code)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `keeps partial sources when only one catalog succeeds`() = runTest {
        val server = MockWebServer()
        val requestedPaths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requestedPaths += path
                return if (path.startsWith("/api/wiflix/movie/603")) {
                    MockResponse().setResponseCode(200).setBody(
                        """{"players":{"vf":[{"name":"vidzy.org","url":"https://vidzy.org/embed-test","quality":"HD"}]}}""",
                    )
                } else {
                    MockResponse().setResponseCode(503)
                }
            }
        }
        server.start()
        try {
            val providerContext = providerContext(server)
            val provider = MovixProvider(
                providerContext,
                MovixApi(
                    providerContext,
                    testApiBaseResolver = { server.url("/").toString().trimEnd('/') },
                ),
            )
            val result = provider.streams(movieRequest())

            assertTrue("result=${result::class.simpleName} paths=$requestedPaths", result is ProviderResult.Success)
            val sources = (result as ProviderResult.Success<List<StreamSource>>).value
            assertEquals("paths=$requestedPaths labels=${sources.map { it.label }}", 1, sources.size)
            assertEquals("Movix · Lynx · vidzy.org", sources.single().label)
        } finally {
            server.shutdown()
        }
    }

    /** Streams of the movie when the API answers [answers] by path prefix and 404 elsewhere. */
    private suspend fun movieSources(
        request: StreamRequest = movieRequest(),
        answers: (path: String) -> String?,
    ): List<StreamSource> {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                answers(request.path.orEmpty())?.let { MockResponse().setBody(it) }
                    ?: MockResponse().setResponseCode(404)
        }
        server.start()
        return try {
            val providerContext = providerContext(server)
            val api = MovixApi(providerContext, testApiBaseResolver = { server.url("/").toString().trimEnd('/') })
            (MovixProvider(providerContext, api).streams(request) as ProviderResult.Success).value
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `KissKH gives direct streams with plain subtitles once the title is retrieved`() = runTest {
        var calls = 0
        val sources = movieSources { path ->
            if (!path.startsWith("/api/kisskh/movie/603")) return@movieSources null
            if (calls++ == 0) return@movieSources """{"code":"retrieval_in_progress"}"""
            """{"sources":[{"type":"hls","url":"https://cdn.example/a.m3u8"},{"type":"dash","url":"https://cdn.example/a.mpd"}],
               "subtitles":[
                 {"lang":"en","label":"English","proxyUrl":"https://sub.example/en.srt","cipher":{"mode":"none"}},
                 {"lang":"fr","label":"French","format":"srt","proxyUrl":"https://sub.example/proxy?f=1","cipher":{"mode":"none"}},
                 {"lang":"km","label":"Khmer","proxyUrl":"https://sub.example/km.srt","cipher":{"mode":"aes"}}]}"""
        }

        assertEquals(2, sources.size)
        val source = sources.first { it.kind == StreamKind.HLS }
        assertEquals("Movix · KissKH", source.label)
        assertEquals("VOSTFR", source.language)
        assertEquals(listOf("fr", "en"), source.subtitles.map { it.language })
        assertEquals("application/x-subrip", source.subtitles.first().mimeType)
        assertTrue(source.headers.isEmpty())
        val dash = sources.first { it.kind == StreamKind.DASH }
        assertEquals("https://cdn.example/a.mpd", dash.url)
        assertEquals(2, calls)
    }

    @Test
    fun `a page that only relays may send on to its player`() = runTest {
        val sources = movieSources { path ->
            if (!path.startsWith("/api/fstream/movie/603")) return@movieSources null
            """{"players":{"VFF":[{"url":"https://trakx.lol/moon2/newPlayer.php?id=1","player":"Filmoon"},
               {"url":"https://other.example/e/abcd1234","player":"Other"}]}}"""
        }.associateBy { it.label }

        assertEquals(setOf("trakx.lol", "bysebuho.com"), sources.getValue("Movix · FStream · Filmoon").navigationAllowedHosts)
        assertEquals(setOf("other.example"), sources.getValue("Movix · FStream · Other").navigationAllowedHosts)
    }

    @Test
    fun `Vodix sources open its own player page`() = runTest {
        val sources = movieSources { path ->
            if (!path.startsWith("/api/vodix/movie/603")) return@movieSources null
            """{"base":"https://vodix.example","sources":[
               {"code":"abcd1234","quality":"2160p","language":"MULTi"},
               {"code":"../x","quality":"720p","language":"VF"}]}"""
        }

        val source = sources.single()
        assertEquals("https://vodix.example/e/abcd1234", source.url)
        assertEquals(StreamKind.WEB_EMBED, source.kind)
        assertEquals("MULTI", source.language)
        assertEquals("2160p", source.qualityLabel)
        assertEquals(setOf("vodix.example"), source.navigationAllowedHosts)
    }

    @Test
    fun `Multi lists the hoster pages of a film`() = runTest {
        val sources = movieSources { path ->
            if (path != "/api/tmdb/movie/603") return@movieSources null
            """{"player_links":[
               {"decoded_url":"https://www.voe.example/e/1","quality":"Vidéo HD / PAS DE PUBLICITE","language":"French"},
               {"decoded_url":"http://plain.example/e/2","quality":"x","language":"French"}]}"""
        }

        val source = sources.single()
        assertEquals("Movix · Multi · voe.example", source.label)
        assertEquals("HD", source.qualityLabel)
        assertEquals("VF", source.language)
        assertEquals(StreamKind.WEB_EMBED, source.kind)
    }

    @Test
    fun `an episode takes the Multi and SwiftFlow players of that episode`() = runTest {
        val episodeRequest = StreamRequest(
            media = movieRequest().media.copy(type = MediaType.SERIES, isFilm = false),
            ref = null,
            season = com.darkflix.tv.domain.model.Season(id = "s1", number = 1, title = "Saison 1", episodes = emptyList()),
            episode = com.darkflix.tv.domain.model.Episode(id = "e2", number = 2, title = "Deux", seasonNumber = 1),
        )
        val sources = movieSources(episodeRequest) { path ->
            when (path) {
                "/api/tmdb/tv/603?season=1&episode=2" ->
                    """{"current_episode":{"player_links":[{"decoded_url":"https://voe.example/e/ep2","language":"French"}]}}"""
                "/api/swiftflow/tv/603/season/1?episode=2" ->
                    """{"episodes":{
                       "1":{"vf":[{"name":"SwiftFlow","url":"https://flow.example/player?e=1"}]},
                       "2":{"vf":[{"name":"SwiftFlow","url":"https://flow.example/player?e=2"}],"vostfr":[]}}}"""
                else -> null
            }
        }

        assertEquals(
            listOf("Movix · Multi · voe.example", "Movix · SwiftFlow"),
            sources.map { it.label }.sorted(),
        )
        assertEquals("https://flow.example/player?e=2", sources.single { it.label == "Movix · SwiftFlow" }.url)
    }

    @Test
    fun `SwiftFlow gives one player page per language of a film`() = runTest {
        val sources = movieSources { path ->
            if (path != "/api/swiftflow/movie/603") return@movieSources null
            """{"players":{
               "vf":[{"name":"SwiftFlow","url":"https://flow.example/player?l=vf","type":"iframe"}],
               "vostfr":[{"name":"SwiftFlow","url":"https://flow.example/player?l=vostfr","type":"iframe"}]}}"""
        }

        assertEquals(listOf("VF", "VOSTFR"), sources.mapNotNull { it.language }.sorted())
        assertTrue(sources.all { it.label == "Movix · SwiftFlow" && it.kind == StreamKind.WEB_EMBED })
    }

    @Test
    fun `SwiftFlux movie files require verification and resolve with a visible Turnstile token`() = runTest {
        val resolvedRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/swiftflow/movie/603" -> MockResponse().setBody(
                    """{"players":{},"mp4":{"available":true,"entries":[
                       {"index":2,"label":"1080p","quality":"1080p","language":"VF"}]}}""",
                )
                "/api/swiftflow/mp4/resolve" -> {
                    resolvedRequests += request
                    MockResponse().setBody(
                        """{"success":true,"url":"https://cdn.example/matrix.mp4","quality":"1080p","language":"VF"}""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val provider = swiftfluxProvider(server)
            val source = ((provider.streams(movieRequest()) as ProviderResult.Success).value)
                .single { it.resolverKey?.startsWith("swiftflux|") == true }

            assertEquals("Movix · SwiftFlux · 1080p", source.label)
            assertEquals("https://movix.ninja", source.url)
            assertEquals(StreamKind.PROGRESSIVE, source.kind)
            assertEquals("VF", source.language)
            val prepared = (provider.prepareVerification(source) as ProviderResult.Success).value
            assertEquals(source.id, prepared.id)
            assertEquals(
                "https://movix.ninja/assets/turnstileKeys-test123.js",
                prepared.manualVerification?.siteKeyModuleUrl,
            )
            assertTrue(provider.resolve(source) is ProviderResult.Failure)
            assertTrue(resolvedRequests.isEmpty())

            val resolved = provider.resolveAfterVerification(source, "verified-token")
            assertTrue("result=$resolved", resolved is ProviderResult.Success)
            val playable = (resolved as ProviderResult.Success).value
            assertEquals("https://cdn.example/matrix.mp4", playable.url)
            assertEquals(source.id, playable.id)
            assertEquals("https://movix.ninja", playable.headers["Origin"])
            assertEquals("https://movix.ninja/", playable.headers["Referer"])

            val request = resolvedRequests.single()
            assertEquals("/api/swiftflow/mp4/resolve", request.path)
            assertEquals("https://movix.ninja", request.getHeader("Origin"))
            assertEquals("https://movix.ninja/", request.getHeader("Referer"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("movie", body.getValue("kind").jsonPrimitive.content)
            assertEquals("603", body.getValue("tmdbId").jsonPrimitive.content)
            assertEquals("2", body.getValue("index").jsonPrimitive.content)
            assertEquals("verified-token", body.getValue("turnstileToken").jsonPrimitive.content)
            assertEquals("visible", body.getValue("turnstileKind").jsonPrimitive.content)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `SwiftFlux episode verification preserves the selected season and episode`() = runTest {
        val resolvedRequests = CopyOnWriteArrayList<RecordedRequest>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/swiftflow/tv/603/season/1?episode=2" -> MockResponse().setBody(
                    """{"episodes":{"2":{"vf":[]}},"mp4":{"available":true,"entries":[
                       {"index":3,"label":"Episode MP4","quality":"720p","language":"VOSTFR"}]}}""",
                )
                "/api/swiftflow/mp4/resolve" -> {
                    resolvedRequests += request
                    MockResponse().setBody("""{"success":true,"url":"https://cdn.example/episode.mp4"}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val request = StreamRequest(
                media = movieRequest().media.copy(type = MediaType.SERIES, isFilm = false),
                ref = null,
                season = com.darkflix.tv.domain.model.Season(
                    id = "s1",
                    number = 1,
                    title = "Saison 1",
                    episodes = emptyList(),
                ),
                episode = com.darkflix.tv.domain.model.Episode(
                    id = "e2",
                    number = 2,
                    title = "Deux",
                    seasonNumber = 1,
                ),
            )
            val provider = swiftfluxProvider(server)
            val source = ((provider.streams(request) as ProviderResult.Success).value)
                .single { it.resolverKey?.startsWith("swiftflux|") == true }

            val result = provider.resolveAfterVerification(source, "episode-token")

            assertTrue("result=$result", result is ProviderResult.Success)
            val body = Json.parseToJsonElement(resolvedRequests.single().body.readUtf8()).jsonObject
            assertEquals("tv", body.getValue("kind").jsonPrimitive.content)
            assertEquals("1", body.getValue("season").jsonPrimitive.content)
            assertEquals("2", body.getValue("episode").jsonPrimitive.content)
            assertEquals("3", body.getValue("index").jsonPrimitive.content)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `SwiftFlux rejects an expired verification token`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/swiftflow/movie/603" -> MockResponse().setBody(
                    """{"players":{},"mp4":{"available":true,"entries":[{"index":0,"label":"MP4"}]}}""",
                )
                "/api/swiftflow/mp4/resolve" -> MockResponse().setResponseCode(403).setBody(
                    """{"success":false,"error":"turnstile_failed"}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val provider = swiftfluxProvider(server)
            val source = ((provider.streams(movieRequest()) as ProviderResult.Success).value)
                .single { it.resolverKey?.startsWith("swiftflux|") == true }

            val result = provider.resolveAfterVerification(source, "expired-token")

            assertTrue("result=$result", result is ProviderResult.Failure)
            assertTrue(
                "result=$result",
                (result as ProviderResult.Failure).error is ProviderError.Unauthorized,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `SwiftFlux says its check is unavailable when Turnstile cannot be loaded`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/swiftflow/movie/603") {
                    MockResponse().setBody(
                        """{"players":{},"mp4":{"available":true,"entries":[{"index":0,"label":"MP4"}]}}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
        }
        server.start()
        try {
            val provider = swiftfluxProvider(server, portalAvailable = false)
            val source = ((provider.streams(movieRequest()) as ProviderResult.Success).value)
                .single { it.label.startsWith("Movix · SwiftFlux") }

            val prepared = provider.prepareVerification(source)
            assertTrue("result=$prepared", prepared is ProviderResult.Failure)
            assertEquals(
                com.darkflix.tv.core.AppStrings.get(com.darkflix.tv.core.Texts.movix_verification_unavailable),
                (prepared as ProviderResult.Failure).error.message,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `one player listed in two languages gives two sources with their own keys`() = runTest {
        val sources = movieSources { path ->
            if (path != "/api/tmdb/movie/603") return@movieSources null
            """{"player_links":[
               {"decoded_url":"https://voe.example/e/1","language":"French"},
               {"decoded_url":"https://voe.example/e/1","language":"VOSTFR"}]}"""
        }

        assertEquals(2, sources.size)
        assertEquals(2, sources.map { it.key }.toSet().size)
    }

    @Test
    fun `KissKH is still awaited when it takes a few seconds`() = runTest {
        val sources = movieSources { path ->
            if (!path.startsWith("/api/kisskh/movie/603")) return@movieSources null
            Thread.sleep(3_500)
            """{"sources":[{"type":"hls","url":"https://cdn.example/slow.m3u8"}]}"""
        }

        assertEquals("https://cdn.example/slow.m3u8", sources.single().url)
    }

    @Test
    fun `playlist warnings never carry a playlist reference`() = runTest {
        val warnings = mutableListOf<String>()
        AppLog.install(object : AppLog.Sink {
            override fun info(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) { warnings += message }
        })
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setBody(
                when (request.requestUrl?.encodedPath) {
                    "/master.m3u8" -> "#EXTM3U\nsegment.ts?token=SECRET"
                    else -> ""
                },
            )
        }
        server.start()
        try {
            val api = MovixApi(providerContext(server), testApiBaseResolver = { null })
            // Plain HTTP on the test server: the reference cannot resolve to HTTPS, which is what gets logged.
            api.firstSegmentResponds(server.url("/master.m3u8").toString(), referer = "", origin = "")

            assertTrue(warnings.isNotEmpty())
            assertTrue(warnings.toString(), warnings.none { "SECRET" in it })
        } finally {
            AppLog.install(null)
            server.shutdown()
        }
    }

    private fun providerContext(
        server: MockWebServer,
        httpClient: OkHttpClient = OkHttpClient(),
        portalUrl: String? = null,
    ): ProviderContext =
        ProviderContext(
            httpClient = httpClient,
            json = Json { ignoreUnknownKeys = true },
            cache = TestProviderCache(),
            settings = InMemoryProviderSettings(config = mutableMapOf(
                "${MovixProvider.PROVIDER_ID}.${MovixProvider.API_KEY}" to
                    server.url("/").toString().trimEnd('/'),
            ).apply {
                portalUrl?.let {
                    put(
                        "${MovixProvider.PROVIDER_ID}.${MovixProvider.PORTAL_KEY}",
                        it,
                    )
                }
            }),
        )

    /** A film with three direct files in the same language. */
    private fun threeFilesServer() = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/swiftflow/movie/603" -> MockResponse().setBody(
                    """{"players":{},"mp4":{"available":true,"entries":[
                       {"index":0,"label":"1080p","quality":"1080p","language":"VF"},
                       {"index":1,"label":"720p","quality":"720p","language":"VF"},
                       {"index":2,"label":"480p","quality":null,"language":null}]}}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    @Test
    fun `SwiftFlux lists every file, several in one language included`() = runTest {
        val server = threeFilesServer()
        try {
            val found = (swiftfluxProvider(server).streams(movieRequest()) as ProviderResult.Success).value

            // A value the site leaves empty is no value, not the word "null".
            assertEquals(listOf("1080p", "720p", null), found.map { it.qualityLabel })
            assertEquals(listOf("VF", "VF", "VF"), found.map { it.language })
            assertEquals(3, found.map { it.key }.toSet().size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the portal is only asked once a SwiftFlux source is chosen, and again each time`() = runTest {
        val server = threeFilesServer()
        try {
            val portalRequests = CopyOnWriteArrayList<String>()
            var module = "turnstileKeys-old"
            val provider = swiftfluxProvider(server, portalRequests = portalRequests, module = { module })

            val source = (provider.streams(movieRequest()) as ProviderResult.Success).value.first()
            assertEquals(emptyList<String>(), portalRequests.toList())

            suspend fun keyModule() =
                (provider.prepareVerification(source) as ProviderResult.Success).value.manualVerification?.siteKeyModuleUrl
            assertEquals("https://movix.ninja/assets/turnstileKeys-old.js", keyModule())
            // The site was published again: its files have new names.
            module = "turnstileKeys-new"
            assertEquals("https://movix.ninja/assets/turnstileKeys-new.js", keyModule())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the site key is found under the name the site gives it`() = runTest {
        val server = threeFilesServer()
        try {
            var code = "export const TURNSTILE_SITE_KEY='test-key';"
            val provider = swiftfluxProvider(server, moduleCode = { code })
            val source = (provider.streams(movieRequest()) as ProviderResult.Success).value.first()
            suspend fun export() = (provider.prepareVerification(source) as? ProviderResult.Success)
                ?.value?.manualVerification?.siteKeyExport

            assertEquals("TURNSTILE_SITE_KEY", export())
            // As the site publishes it: short names, and the key of the invisible check next to it.
            code = "function o(e){return n?{siteKey:n.siteKey,invisibleSiteKey:n.invisibleSiteKey}:r}" +
                "var s=o(h),c=s.siteKey,l=s.invisibleSiteKey;export{l as t,c as n};"
            assertEquals("n", export())
            code = "var s=o(h),\$a=s.siteKey,l=s.invisibleSiteKey;export{l,\$a};"
            assertEquals("\$a", export())
            // Only the invisible key: nothing to show the viewer.
            code = "var l=s.invisibleSiteKey;export{l as t};"
            assertEquals(null, export())
        } finally {
            server.shutdown()
        }
    }

    private fun swiftfluxProvider(
        server: MockWebServer,
        portalAvailable: Boolean = true,
        portalRequests: MutableList<String> = mutableListOf(),
        module: () -> String = { "turnstileKeys-test123" },
        moduleCode: () -> String = { "export const TURNSTILE_SITE_KEY='test-key';" },
    ): MovixProvider {
        val httpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.host != "movix.ninja") {
                chain.proceed(request)
            } else {
                portalRequests += request.url.encodedPath
                val body = if (!portalAvailable) "" else when (request.url.encodedPath) {
                    "/" -> """<html><script src="/assets/app-test.js"></script></html>"""
                    "/assets/app-test.js" -> """import "./assets/${module()}.js";"""
                    "/assets/${module()}.js" -> moduleCode()
                    else -> ""
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (body.isEmpty()) 404 else 200)
                    .message("test")
                    .body(body.toResponseBody("text/html".toMediaType()))
                    .build()
            }
        }.build()
        val context = providerContext(server, httpClient, portalUrl = "https://movix.ninja")
        val api = MovixApi(context, testApiBaseResolver = { server.url("/").toString().trimEnd('/') })
        return MovixProvider(context, api)
    }

    private fun context(server: MockWebServer): ProviderContext = providerContext(server)

    private fun movieRequest(): StreamRequest = StreamRequest(
        media = Media(
            id = "tmdb:movie:603",
            title = "The Matrix",
            type = MediaType.MOVIE,
            externalIds = ExternalIds(tmdbId = "603", imdbId = "tt0133093"),
            isFilm = true,
        ),
        ref = null,
    )

    private class TestProviderCache : com.darkflix.tv.provider.ProviderCache {
        private val values = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = values[key]
        override suspend fun put(key: String, value: String, ttlMillis: Long) { values[key] = value }
        override suspend fun remove(key: String) { values.remove(key) }
        override suspend fun clear() { values.clear() }
    }
}
