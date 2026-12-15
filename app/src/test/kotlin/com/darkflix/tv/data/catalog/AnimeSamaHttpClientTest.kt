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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ProtocolException

class AnimeSamaHttpClientTest {
    private val server = MockWebServer()

    @After
    fun tearDown() {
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
