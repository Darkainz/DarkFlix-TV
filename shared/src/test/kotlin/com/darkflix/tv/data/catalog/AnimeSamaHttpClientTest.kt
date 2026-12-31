package com.darkflix.tv.data.catalog

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import com.darkflix.tv.provider.TwoLevelProviderCache
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ProtocolException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

class AnimeSamaHttpClientTest {
    private val server = MockWebServer()

    @Before
    fun resetHosts() = AnimeSamaHosts.reset()

    @After
    fun tearDown() {
        AnimeSamaHosts.reset()
        runCatching { server.shutdown() }
    }

    /** Answers every request itself (no network) and remembers what was asked. */
    private class Recorder(private val body: String = "<html>ok</html>") : Interceptor {
        val requests = mutableListOf<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            requests += chain.request()
            return Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("text/html".toMediaType()))
                .build()
        }
    }

    private suspend fun assertRejected(url: String, call: suspend () -> Unit) {
        val error = runCatching { call() }.exceptionOrNull()
        assertTrue("expected $url to be refused, got $error", error is IllegalArgumentException)
    }

    private fun clientWith(recorder: Recorder) = AnimeSamaHttpClient(
        client = OkHttpClient.Builder().addInterceptor(recorder).build(),
        limiter = AnimeSamaRateLimiter(minIntervalMillis = 0L),
    )

    // ------------------------------------------------------ page cache

    @Test
    fun aSeasonPageReadTwiceIsFetchedOnce() = runTest {
        val recorder = Recorder()
        val client = clientWith(recorder)
        val season = "https://anime-sama.tv/catalogue/x/saison1/vostfr/"

        client.getCatalogCached(season)
        client.getCatalogCached(season)
        client.getCatalogCached("https://anime-sama.tv/catalogue/x/saison1/vf/")

        assertEquals(2, recorder.requests.size)
    }

    @Test
    fun theUncachedReadAlwaysAsksTheSiteAgain() = runTest {
        val recorder = Recorder()
        val client = clientWith(recorder)
        val season = "https://anime-sama.tv/catalogue/x/saison1/vostfr/"

        client.getCatalogCached(season)
        client.getCatalog(season) // the page whose playback token is used must be fresh

        assertEquals(2, recorder.requests.size)
    }

    // ------------------------------------------------------ retry policy

    /** Answers from [script] (one entry per request, the last one repeats) and counts the requests. */
    private class Scripted(private val script: List<(Request) -> Response>) : Interceptor {
        val requests = AtomicInteger()
        val hosts = mutableListOf<String>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val index = requests.getAndIncrement().coerceAtMost(script.lastIndex)
            hosts += chain.request().url.host
            return script[index](chain.request())
        }
    }

    private fun answer(status: Int, body: String = "ok", vararg headers: Pair<String, String>): (Request) -> Response =
        { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("test")
                .apply { headers.forEach { (name, value) -> addHeader(name, value) } }
                .body(body.toResponseBody("text/html".toMediaType()))
                .build()
        }

    private fun fail(error: IOException): (Request) -> Response = { throw error }

    private fun scriptedClient(
        vararg script: (Request) -> Response,
        limiter: AnimeSamaRateLimiter = AnimeSamaRateLimiter(minIntervalMillis = 0L),
        domain: AnimeSamaDomainManager? = null,
    ): Pair<AnimeSamaHttpClient, Scripted> {
        val scripted = Scripted(script.toList())
        val client = AnimeSamaHttpClient(
            client = OkHttpClient.Builder().addInterceptor(scripted).build(),
            limiter = limiter,
            domain = domain,
        )
        return client to scripted
    }

    private val catalogUrl = "https://anime-sama.tv/catalogue/x/"

    @Test
    fun aTransientHttpFailureIsRetriedOnce() = runTest {
        val (client, scripted) = scriptedClient(answer(503, "down"), answer(200, "ok"))

        assertEquals("ok", client.getCatalog(catalogUrl))
        assertEquals(2, scripted.requests.get())
    }

    @Test
    fun anEmptyBodyIsRetriedOnceAndThenReported() = runTest {
        val (retried, retriedCalls) = scriptedClient(answer(200, ""), answer(200, "ok"))
        assertEquals("ok", retried.getCatalog(catalogUrl))
        assertEquals(2, retriedCalls.requests.get())

        val (empty, emptyCalls) = scriptedClient(answer(200, ""))
        val failure = runCatching { empty.getCatalog(catalogUrl) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(2, emptyCalls.requests.get())
    }

    @Test
    fun anIoFailureIsRetriedOnce() = runTest {
        val (client, scripted) = scriptedClient(fail(IOException("temporary")), answer(200, "ok"))

        assertEquals("ok", client.getCatalog(catalogUrl))
        assertEquals(2, scripted.requests.get())
    }

    @Test
    fun aPermanentHttpErrorIsNeverRetried() = runTest {
        listOf(400, 401, 403, 404, 410).forEach { status ->
            val (client, scripted) = scriptedClient(answer(status, "no"))

            val failure = runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull()

            assertEquals(status, (failure as AnimeSamaHttpException).statusCode)
            assertEquals("status $status", 1, scripted.requests.get())
        }
    }

    @Test
    fun aSecondFailureIsReportedWithoutAThirdRequest() = runTest {
        val (client, scripted) = scriptedClient(answer(503, "down"), answer(502, "down"))

        val failure = runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull()

        assertEquals(502, (failure as AnimeSamaHttpException).statusCode)
        assertEquals(2, scripted.requests.get())
    }

    @Test
    fun aRefusedRedirectIsNotRetried() = runTest {
        val (client, scripted) = scriptedClient(fail(ProtocolException("Anime-Sama redirected to an untrusted URL.")))

        assertTrue(runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull() is ProtocolException)
        assertEquals(1, scripted.requests.get())
    }

    @Test
    fun retryAfterInSecondsIsHonouredBeforeTheRetry() = runTest {
        val (client, scripted) = scriptedClient(answer(429, "slow", "Retry-After" to "2"), answer(200, "ok"))

        assertEquals("ok", client.getCatalog(catalogUrl))
        assertEquals(2, scripted.requests.get())
        assertEquals(2_000L, testScheduler.currentTime)
    }

    @Test
    fun aRetryAfterBeyondTheLimitIsNotWaitedFor() = runTest {
        val (client, scripted) = scriptedClient(answer(503, "down", "Retry-After" to "120"), answer(200, "ok"))

        val failure = runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull()

        assertEquals(503, (failure as AnimeSamaHttpException).statusCode)
        assertEquals(1, scripted.requests.get())
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun aReusedSeasonPageNeverGetsYoungerThanItsFetch() = runTest {
        var now = 0L
        val recorder = Recorder("""var epsJeton = "t";""")
        val client = AnimeSamaHttpClient(
            client = OkHttpClient.Builder().addInterceptor(recorder).build(),
            limiter = AnimeSamaRateLimiter(minIntervalMillis = 0L),
            clock = { now },
        )
        val provider = AnimeSamaPlaybackProvider(client)
        val season = "https://anime-sama.tv/catalogue/x/saison1/vostfr/"
        fun seasonFetches() = recorder.requests.count { it.url.encodedPath.startsWith("/catalogue/") }

        provider.listReaders(season, 1)
        now = 30_000L
        provider.resolvePlaybackDetailed(season, 1, "1")
        assertEquals(1, seasonFetches())

        // Still in the page cache, but too old for its token: listing again must not renew it.
        now = 240_000L
        provider.listReaders(season, 1)
        provider.resolvePlaybackDetailed(season, 1, "1")
        assertEquals(2, seasonFetches())
    }

    @Test
    fun aReaderPageOnAnOfficialHostKeepsTheSiteSpacing() = runTest {
        val limiter = AnimeSamaRateLimiter(minIntervalMillis = 3_000L, clock = { 100_000L + testScheduler.currentTime })
        val client = AnimeSamaHttpClient(
            client = OkHttpClient.Builder().addInterceptor(Recorder()).build(),
            limiter = limiter,
        )

        client.getReaderPage("https://player.example/embed/1")
        client.getReaderPage("https://player.example/embed/2")
        assertEquals(0L, testScheduler.currentTime)

        client.getReaderPage("https://anime-sama.tv/embed/1")
        client.getReaderPage("https://www.anime-sama.org/embed/2")
        assertEquals(3_000L, testScheduler.currentTime)
    }

    @Test
    fun retriesGoThroughTheSharedRateLimiter() = runTest {
        val limiter = AnimeSamaRateLimiter(minIntervalMillis = 3_000L, clock = { 100_000L + testScheduler.currentTime })
        val (client, scripted) = scriptedClient(answer(503, "down"), answer(200, "ok"), limiter = limiter)

        assertEquals("ok", client.getCatalog(catalogUrl))

        assertEquals(2, scripted.requests.get())
        assertEquals(3_000L, testScheduler.currentTime)
    }

    @Test
    fun readerPagesAreRetriedOnceToo() = runTest {
        val (client, scripted) = scriptedClient(answer(500, "oops"), answer(200, "<html>player</html>"))

        assertEquals("<html>player</html>", client.getReaderPage("https://player.example/embed/1"))
        assertEquals(2, scripted.requests.get())
    }

    @Test
    fun retryAfterAcceptsSecondsOrAnHttpDateAndNothingElse() {
        val retryTime = Instant.parse("2025-01-01T00:00:10Z")
        val header = DateTimeFormatter.RFC_1123_DATE_TIME.format(retryTime.atZone(ZoneOffset.UTC))

        assertEquals(2_000L, parseRetryAfterMillis("2", nowMillis = 0L))
        assertEquals(0L, parseRetryAfterMillis("0"))
        assertEquals(10_000L, parseRetryAfterMillis(header, nowMillis = retryTime.minusSeconds(10).toEpochMilli()))
        assertEquals(0L, parseRetryAfterMillis(header, nowMillis = retryTime.plusSeconds(60).toEpochMilli()))
        assertNull(parseRetryAfterMillis("-3"))
        assertNull(parseRetryAfterMillis("soon"))
        assertNull(parseRetryAfterMillis("Wed, 01 Jan 2025 00:00:10 GMT and more"))
        assertTrue(408.isRetryableAnimeSamaStatus())
        assertTrue(429.isRetryableAnimeSamaStatus())
        assertTrue(503.isRetryableAnimeSamaStatus())
        assertFalse(404.isRetryableAnimeSamaStatus())
        assertFalse(403.isRetryableAnimeSamaStatus())
    }

    // ----------------------------------------------------- domain change

    private val oldHostDown = fail(UnknownHostException("anime-sama.tv"))

    private fun relay(destination: String, requests: AtomicInteger = AtomicInteger()): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests.incrementAndGet()
                val html = if (chain.request().url.host == "anime-sama.pw") {
                    """<a href="$destination">Accéder à Anime-Sama</a>"""
                } else {
                    "<html>Bienvenue</html>"
                }
                answer(200, html)(chain.request())
            }
            .build()

    private fun managerFor(destination: String, requests: AtomicInteger = AtomicInteger()) = AnimeSamaDomainManager(
        resolver = AnimeSamaDomainResolver(relay(destination, requests), AnimeSamaRateLimiter(minIntervalMillis = 0L)),
        cache = TwoLevelProviderCache(store = null),
    )

    @Test
    fun whenTheActiveHostIsUnreachableTheDomainIsResolvedAndTheRequestSentToTheNewHost() = runTest {
        val resolverRequests = AtomicInteger()
        val (client, scripted) = scriptedClient(
            oldHostDown,
            oldHostDown,
            answer(200, "<html>new home</html>"),
            domain = managerFor("https://anime-sama.fr", resolverRequests),
        )

        val body = client.getCatalog("https://anime-sama.tv/catalogue/x/saison1/vostfr/")

        assertEquals("<html>new home</html>", body)
        assertEquals(listOf("anime-sama.tv", "anime-sama.tv", "anime-sama.fr"), scripted.hosts)
        assertEquals(2, resolverRequests.get()) // relay page, then the destination page
        assertEquals("anime-sama.fr", AnimeSamaHosts.active)
    }

    @Test
    fun theHostIsResolvedOnlyAfterAFailureNeverOnASuccessfulRequest() = runTest {
        val resolverRequests = AtomicInteger()
        val (client, scripted) = scriptedClient(
            answer(200, "ok"),
            domain = managerFor("https://anime-sama.fr", resolverRequests),
        )

        repeat(3) { assertEquals("ok", client.getCatalog(catalogUrl)) }

        assertEquals(3, scripted.requests.get())
        assertEquals(0, resolverRequests.get())
        assertEquals("anime-sama.tv", AnimeSamaHosts.active)
    }

    @Test
    fun aMissingPageOrARateLimitDoesNotTriggerAResolution() = runTest {
        listOf(404, 429, 400).forEach { status ->
            val resolverRequests = AtomicInteger()
            val (client, _) = scriptedClient(answer(status, "x"), domain = managerFor("https://anime-sama.fr", resolverRequests))

            assertTrue(runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull() is AnimeSamaHttpException)
            assertEquals("status $status", 0, resolverRequests.get())
        }
    }

    @Test
    fun aFailedResolutionThrowsTheOriginalErrorAndKeepsTheLastKnownHost() = runTest {
        val failingRelay = AnimeSamaDomainResolver(
            OkHttpClient.Builder().addInterceptor { throw IOException("relay offline") }.build(),
            AnimeSamaRateLimiter(minIntervalMillis = 0L),
        )
        val (client, scripted) = scriptedClient(
            fail(UnknownHostException("anime-sama.tv")),
            domain = AnimeSamaDomainManager(failingRelay, cache = null),
        )

        val failure = runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull()

        assertTrue(failure is UnknownHostException)
        assertEquals(2, scripted.requests.get()) // the first try and its single retry, nothing more
        assertEquals("anime-sama.tv", AnimeSamaHosts.active)
    }

    @Test
    fun aResolutionToTheSameHostDoesNotSendAThirdRequest() = runTest {
        val (client, scripted) = scriptedClient(
            fail(IOException("flaky")),
            domain = managerFor("https://anime-sama.tv"),
        )

        assertTrue(runCatching { client.getCatalog(catalogUrl) }.exceptionOrNull() is IOException)
        assertEquals(2, scripted.requests.get())
    }

    @Test
    fun afterADomainChangeOldCachedLinksAreSentToTheNewHostWithMatchingHeaders() = runTest {
        AnimeSamaHosts.activate("anime-sama.fr")
        val recorder = Recorder()

        val client = clientWith(recorder)
        client.getCatalog("https://anime-sama.tv/catalogue/x/saison1/vostfr/")
        client.postForm("https://anime-sama.tv/template-php/defaut/fetch.php", mapOf("query" to "x"))

        assertEquals("https://anime-sama.fr/catalogue/x/saison1/vostfr/", recorder.requests[0].url.toString())
        val post = recorder.requests[1]
        assertEquals("https://anime-sama.fr/template-php/defaut/fetch.php", post.url.toString())
        assertEquals("https://anime-sama.fr", post.header("Origin"))
        assertEquals("https://anime-sama.fr/", post.header("Referer"))
    }

    @Test
    fun theSavedHostIsRestoredBeforeTheFirstRequest() = runTest {
        val cache = TwoLevelProviderCache(store = null)
        cache.put(AnimeSamaDomainManager.CACHE_KEY, """{"active":"anime-sama.fr","previous":["anime-sama.tv"]}""", 60_000L)
        val recorder = Recorder()
        val client = AnimeSamaHttpClient(
            client = OkHttpClient.Builder().addInterceptor(recorder).build(),
            limiter = AnimeSamaRateLimiter(minIntervalMillis = 0L),
            domain = AnimeSamaDomainManager(resolver = null, cache = cache),
        )

        client.getCatalog("https://anime-sama.tv/catalogue/x/")

        assertEquals("https://anime-sama.fr/catalogue/x/", recorder.requests.single().url.toString())
    }

    @Test
    fun domainChangeSuggestionsFollowTheFailureKind() {
        assertTrue(UnknownHostException("x").suggestsDomainChange())
        assertTrue(java.net.SocketTimeoutException().suggestsDomainChange())
        assertTrue(ProtocolException("untrusted").suggestsDomainChange())
        assertTrue(AnimeSamaHttpException(503).suggestsDomainChange())
        assertTrue(AnimeSamaHttpException(403).suggestsDomainChange())
        assertFalse(AnimeSamaHttpException(404).suggestsDomainChange())
        assertFalse(AnimeSamaHttpException(429).suggestsDomainChange())
        assertFalse(EmptyResponseException().suggestsDomainChange())
    }

    @Test
    fun catalogRequestsAreRewrittenToTheActiveHostAndKeepTheirRawQuery() = runTest {
        val recorder = Recorder()

        val body = clientWith(recorder).getCatalog("https://www.anime-sama.org/catalogue/x/?j=a%2Bb%3D&l=lien%3A1#frag")

        assertEquals("<html>ok</html>", body)
        val request = recorder.requests.single()
        assertEquals("https://anime-sama.tv/catalogue/x/?j=a%2Bb%3D&l=lien%3A1", request.url.toString())
        assertEquals("DarkFlixTV/0.2 (prototype Android TV)", request.header("User-Agent"))
    }

    @Test
    fun postFormGoesToTheActiveHostWithItsOriginAndReferer() = runTest {
        val recorder = Recorder()

        clientWith(recorder).postForm("https://anime-sama.si/template-php/defaut/fetch.php", mapOf("query" to "blue lock"))

        val request = recorder.requests.single()
        assertEquals("https://anime-sama.tv/template-php/defaut/fetch.php", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("https://anime-sama.tv", request.header("Origin"))
        assertEquals("https://anime-sama.tv/", request.header("Referer"))
        assertEquals("DarkFlixTV/0.2 (prototype Android TV)", request.header("User-Agent"))
    }

    @Test
    fun catalogRequestsRefuseAnythingButAnOfficialHttpsUrl() = runTest {
        val recorder = Recorder()
        val client = clientWith(recorder)

        listOf(
            "http://anime-sama.tv/catalogue/x/",
            "https://anime-sama.tv.evil.example/catalogue/x/",
            "https://evil.example/catalogue/x/",
            "https://anime-sama.tv:8443/catalogue/x/",
            "https://user@anime-sama.tv/catalogue/x/",
            "https://127.0.0.1/catalogue/x/",
            "not a url",
        ).forEach { url ->
            assertRejected(url) { client.getCatalog(url) }
            assertRejected(url) { client.postForm(url, emptyMap()) }
        }
        assertTrue(recorder.requests.isEmpty())
    }

    @Test
    fun readerRequestsNeedHttpsAndAPublicHostName() = runTest {
        val recorder = Recorder()
        val client = clientWith(recorder)

        listOf(
            "http://player.example/embed/1",
            "https://127.0.0.1/embed/1",
            "https://192.168.1.10/embed/1",
            "https://100.64.0.5/embed/1",
            "https://nas/embed/1",
            "https://player.local/embed/1",
            "https://[::1]/embed/1",
            "https://2130706433/embed/1",
            "https://player.example:8443/embed/1",
            "https://user:pw@player.example/embed/1",
            "//player.example/embed/1",
        ).forEach { url ->
            assertRejected(url) { client.getReaderPage(url) }
        }
        assertTrue(recorder.requests.isEmpty())

        assertEquals("<html>ok</html>", client.getReaderPage("https://player.example/embed/1"))
        assertEquals("https://player.example/embed/1", recorder.requests.single().url.toString())
    }

    @Test
    fun readerHostRulesAcceptTheSiteDeclaredHostItsSubdomainsAndOfficialHostsOnly() {
        assertTrue(isAllowedAnimeSamaReaderUrl("https://player.example/embed/1"))
        assertFalse(isAllowedAnimeSamaReaderUrl("http://player.example/embed/1"))
        assertTrue(isAllowedAnimeSamaReaderUrl("https://www.player.example/e", initialHost = "player.example"))
        assertTrue(isAllowedAnimeSamaReaderUrl("https://cdn.player.example/e", initialHost = "player.example"))
        assertTrue(isAllowedAnimeSamaReaderUrl("https://anime-sama.org/e", initialHost = "player.example"))
        assertFalse(isAllowedAnimeSamaReaderUrl("https://other.example/e", initialHost = "player.example"))
        assertFalse(isAllowedAnimeSamaReaderUrl("https://player.example.evil.example/e", initialHost = "player.example"))
        assertFalse(isAllowedAnimeSamaReaderUrl("https://evilplayer.example/e", initialHost = "player.example"))
        assertFalse(isAllowedAnimeSamaReaderUrl("https://192.168.0.9/e", initialHost = "192.168.0.9"))
        assertFalse(isAllowedAnimeSamaReaderHost(null))
        assertFalse(isAllowedAnimeSamaReaderHost("redirect.local", initialHost = "redirect.local"))
    }

    @Test
    fun anOfficialUrlNeverNormalizesToAnotherHost() {
        assertEquals("https://anime-sama.tv/a/b?q=1", normalizeAnimeSamaSiteUrl("https://anime-sama.to/a/b?q=1#x"))
        assertEquals("https://anime-sama.tv", normalizeAnimeSamaSiteUrl("https://www.anime-sama.tv"))
        assertNull(normalizeAnimeSamaSiteUrl("https://anime-sama.com/a"))
        assertNull(normalizeAnimeSamaSiteUrl("ftp://anime-sama.tv/a"))
        assertNull(normalizeAnimeSamaSiteUrl("https://anime-sama.tv\\@evil.example/a"))
    }

    @Test
    fun redirectsAreFollowedOnlyWhenEveryHopIsAllowed() {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/allowed/next"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("landed"))
        server.start()
        val client = OkHttpClient().withRedirectPolicy { "/allowed/" in it }

        client.newCall(Request.Builder().url(server.url("/start")).build()).execute().use { response ->
            assertEquals("landed", response.body?.string())
            assertEquals("/allowed/next", response.request.url.encodedPath)
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aRedirectOutsideThePolicyFailsTheCallAndIsNeverRequested() {
        server.enqueue(MockResponse().setResponseCode(301).addHeader("Location", "http://forbidden.example/secret"))
        server.start()
        val client = OkHttpClient().withRedirectPolicy { "forbidden" !in it }

        val error = assertThrows(IOException::class.java) {
            client.newCall(Request.Builder().url(server.url("/start")).build()).execute()
        }

        assertTrue(error is ProtocolException)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aRedirectWithoutLocationFailsTheCall() {
        server.enqueue(MockResponse().setResponseCode(302))
        server.start()
        val client = OkHttpClient().withRedirectPolicy { true }

        assertThrows(ProtocolException::class.java) {
            client.newCall(Request.Builder().url(server.url("/start")).build()).execute()
        }
    }

    @Test
    fun theRedirectPolicyOverridesTheTemplateClientSetting() {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/next"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("landed"))
        server.start()
        val noFollowTemplate = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()

        noFollowTemplate.withRedirectPolicy { true }
            .newCall(Request.Builder().url(server.url("/start")).build()).execute().use {
                assertEquals("landed", it.body?.string())
            }
    }
}
