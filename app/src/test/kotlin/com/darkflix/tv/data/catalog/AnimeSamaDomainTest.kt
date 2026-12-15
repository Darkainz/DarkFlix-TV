package com.darkflix.tv.data.catalog

import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class AnimeSamaDomainTest {
    @Before
    fun resetHosts() = AnimeSamaHosts.reset()

    @After
    fun restoreHosts() = AnimeSamaHosts.reset()

    // ----------------------------------------------------------- resolver

    @Test
    fun resolverReadsThePublishedOfficialDestination() = runTest {
        val resolver = resolverWithHtml(
            """
            <a href="https://anime-sama.at">Accéder à Anime-Sama</a>
            <a href="https://anime-sama.si">Accéder à Anime-Sama</a>
            """.trimIndent(),
        )

        assertEquals("https://anime-sama.si", resolver.resolve())
    }

    @Test
    fun resolverUsesTheDestinationNamedByTheOfficialTransferPage() = runTest {
        val client = clientAnswering { host ->
            if (host == "anime-sama.pw") {
                200 to """<a href="https://anime-sama.si">Accéder à Anime-Sama</a>"""
            } else {
                200 to """
                    <title>Anime-Sama : transfert vers anime-sama.tv</title>
                    <h1>Anime-Sama déménage sur anime-sama.tv</h1>
                """.trimIndent()
            }
        }

        assertEquals("https://anime-sama.tv", AnimeSamaDomainResolver(client, instantLimiter()).resolve())
    }

    @Test
    fun aTransferNoticeNamingAFakeHostIsIgnored() = runTest {
        val client = clientAnswering { host ->
            if (host == "anime-sama.pw") {
                200 to """<a href="https://anime-sama.si">Accéder à Anime-Sama</a>"""
            } else {
                200 to "Anime-Sama déménage sur anime-sama.vip"
            }
        }

        assertEquals("https://anime-sama.si", AnimeSamaDomainResolver(client, instantLimiter()).resolve())
    }

    @Test
    fun anUnreachableDestinationFallsBackToTheOneTheRelayPublishes() = runTest {
        val client = clientAnswering { host ->
            if (host == "anime-sama.pw") {
                200 to """<a href="https://anime-sama.si">Accéder à Anime-Sama</a>"""
            } else {
                throw IOException("unreachable")
            }
        }

        assertEquals("https://anime-sama.si", AnimeSamaDomainResolver(client, instantLimiter()).resolve())
    }

    @Test
    fun resolverRejectsUntrustedOrMissingDestinations() = runTest {
        listOf(
            """<a href="https://anime-sama.com.ro">Accéder à Anime-Sama</a>""",
            """<a href="http://anime-sama.si">Accéder à Anime-Sama</a>""",
            """<a href="https://anime-sama.si/catalogue">Accéder à Anime-Sama</a>""",
            """<a href="https://evil.example">Accéder à Anime-Sama</a>""",
            """<a href="https://anime-sama.si">Autre lien</a>""",
            "<p>rien</p>",
        ).forEach { html ->
            val failure = runCatching { resolverWithHtml(html).resolve() }.exceptionOrNull()
            assertTrue("expected a refusal for $html, got $failure", failure is IOException)
        }
    }

    @Test
    fun resolverFailsOnAnHttpErrorFromTheRelay() = runTest {
        val resolver = AnimeSamaDomainResolver(clientAnswering { 503 to "down" }, instantLimiter())

        val failure = runCatching { resolver.resolve() }.exceptionOrNull()

        assertTrue(failure is AnimeSamaHttpException)
    }

    @Test
    fun baseUrlValidationRequiresHttpsAnOfficialShapeAndNoKnownFakeHost() {
        assertEquals("https://anime-sama.si", normalizeAnimeSamaBaseUrl("https://anime-sama.si"))
        assertEquals("https://anime-sama.si", normalizeAnimeSamaBaseUrl("https://www.anime-sama.si/"))
        assertNull(normalizeAnimeSamaBaseUrl("http://anime-sama.si"))
        assertNull(normalizeAnimeSamaBaseUrl("https://anime-sama.pw"))
        assertNull(normalizeAnimeSamaBaseUrl("https://anime-sama.si:8443"))
        assertNull(normalizeAnimeSamaBaseUrl("https://user@anime-sama.si"))
        assertNull(normalizeAnimeSamaBaseUrl("https://anime-sama.si/path"))
        assertNull(normalizeAnimeSamaBaseUrl("https://anime-sama.si/?q=1"))
        assertNull(normalizeAnimeSamaBaseUrl("https://anime-sama.si.evil.example"))
        assertNull(normalizeAnimeSamaBaseUrl("https://sub.anime-sama.si"))
        assertNull(normalizeAnimeSamaBaseUrl("https://anime-sama-fr.xyz"))
        listOf("at", "com.ro", "store", "com", "vip", "net", "org.uk").forEach { tld ->
            assertNull("anime-sama.$tld", normalizeAnimeSamaBaseUrl("https://anime-sama.$tld"))
        }
        listOf("animesama.at", "animesama.li", "animes-sama.fr", "sama-anime.biz").forEach { host ->
            assertNull(host, normalizeAnimeSamaBaseUrl("https://$host"))
        }
    }

    // ------------------------------------------------------- active host

    @Test
    fun theOfficialAliasesAreAlwaysAcceptedAndRewrittenToTheDefaultHost() {
        assertTrue(isAnimeSamaHost("anime-sama.org"))
        assertTrue(isAnimeSamaHost("WWW.anime-sama.to"))
        assertFalse(isAnimeSamaHost("anime-sama.fr"))
        assertEquals("https://anime-sama.tv/a", normalizeAnimeSamaSiteUrl("https://anime-sama.si/a"))
    }

    @Test
    fun anActivatedHostIsAcceptedAndPreviousLinksAreRewrittenToIt() {
        assertTrue(AnimeSamaHosts.activate("anime-sama.fr"))

        assertTrue(isAnimeSamaHost("anime-sama.fr"))
        assertTrue(isAnimeSamaHost("anime-sama.tv"))
        assertEquals("anime-sama.fr", activeAnimeSamaHost)
        assertEquals(
            "https://anime-sama.fr/catalogue/one-piece/",
            normalizeAnimeSamaDetailUrl("https://anime-sama.tv/catalogue/one-piece/", "one-piece"),
        )
        assertEquals(
            "https://anime-sama.fr/catalogue/one-piece/saison1/vostfr/",
            normalizeAnimeSamaSeasonLanguageUrl("https://anime-sama.tv/catalogue/one-piece/saison1/vostfr/"),
        )
        assertTrue(isAnimeSamaCatalogUrl("https://anime-sama.tv/catalogue/one-piece/saison1/vostfr/"))
    }

    @Test
    fun aFormerActiveHostStaysKnownAfterTheNextChangeButNeverAnUnknownOne() {
        AnimeSamaHosts.activate("anime-sama.fr")
        AnimeSamaHosts.activate("anime-sama.io")

        assertTrue(isAnimeSamaHost("anime-sama.fr"))
        assertTrue(isAnimeSamaHost("anime-sama.io"))
        assertFalse(isAnimeSamaHost("anime-sama.xyz"))
        assertEquals(listOf("anime-sama.fr", "anime-sama.tv"), AnimeSamaHosts.previous)
    }

    @Test
    fun theActiveHostRefusesFakeHostsLookalikesAndAnUnchangedHost() {
        assertFalse(AnimeSamaHosts.activate("anime-sama.vip"))
        assertFalse(AnimeSamaHosts.activate("anime-sama.pw"))
        assertFalse(AnimeSamaHosts.activate("evil.example"))
        assertFalse(AnimeSamaHosts.activate("anime-sama.tv.evil.example"))
        assertFalse(AnimeSamaHosts.activate("anime-sama.tv"))
        assertEquals("anime-sama.tv", activeAnimeSamaHost)
    }

    @Test
    fun restoringASavedStateDropsInvalidEntries() {
        AnimeSamaHosts.restore("anime-sama.fr", listOf("anime-sama.si", "evil.example", "anime-sama.vip", "anime-sama.fr"))

        assertEquals("anime-sama.fr", activeAnimeSamaHost)
        assertEquals(listOf("anime-sama.si"), AnimeSamaHosts.previous)

        AnimeSamaHosts.restore("evil.example", emptyList())
        assertEquals("anime-sama.fr", activeAnimeSamaHost)
    }

    @Test
    fun searchResultsAreParsedOnTheResolvedDomain() {
        AnimeSamaHosts.activate("anime-sama.si")

        val results = parseAnimeSamaSearchResults(
            """<a href="/catalogue/one-piece/"><h2>One Piece</h2></a>""",
            "https://anime-sama.si",
        )

        assertEquals("https://anime-sama.si/catalogue/one-piece/", results.single().detailUrl)
    }

    // ------------------------------------------------------------ manager

    @Test
    fun theResolvedHostIsPersistedAndRestoredInTheNextProcess() = runTest {
        val cache = TwoLevelProviderCache(store = null)
        val relay = relayServing("https://anime-sama.fr")
        val manager = AnimeSamaDomainManager(AnimeSamaDomainResolver(relay.client, instantLimiter()), cache)

        assertTrue(manager.recover(failedHost = "anime-sama.tv"))
        assertEquals("anime-sama.fr", activeAnimeSamaHost)
        assertTrue(cache.get(AnimeSamaDomainManager.CACHE_KEY)!!.contains("anime-sama.fr"))

        AnimeSamaHosts.reset() // a new process starts on the default host
        AnimeSamaDomainManager(resolver = null, cache = cache).ensureLoaded()

        assertEquals("anime-sama.fr", activeAnimeSamaHost)
        assertTrue(isAnimeSamaHost("anime-sama.tv"))
    }

    @Test
    fun anExpiredOrCorruptedSavedHostFallsBackToTheDefault() = runTest {
        var now = 1_000L
        val cache = TwoLevelProviderCache(store = null, clock = { now })
        cache.put(AnimeSamaDomainManager.CACHE_KEY, """{"active":"anime-sama.fr"}""", ttlMillis = 10_000L)
        now += 20_000L
        AnimeSamaDomainManager(null, cache).ensureLoaded()
        assertEquals("anime-sama.tv", activeAnimeSamaHost)

        cache.put(AnimeSamaDomainManager.CACHE_KEY, "{not json", ttlMillis = 10_000L)
        AnimeSamaDomainManager(null, cache).ensureLoaded()
        assertEquals("anime-sama.tv", activeAnimeSamaHost)

        cache.put(AnimeSamaDomainManager.CACHE_KEY, """{"active":"evil.example"}""", ttlMillis = 10_000L)
        AnimeSamaDomainManager(null, cache).ensureLoaded()
        assertEquals("anime-sama.tv", activeAnimeSamaHost)
    }

    @Test
    fun aFailedResolutionKeepsTheLastKnownHostAndIsNotRepeatedDuringTheCooldown() = runTest {
        var now = 0L
        val relay = relayServing(failure = IOException("offline"))
        val manager = AnimeSamaDomainManager(
            AnimeSamaDomainResolver(relay.client, instantLimiter()),
            cache = null,
            clock = { now },
            cooldownMillis = 60_000L,
        )

        assertFalse(manager.recover("anime-sama.tv"))
        assertFalse(manager.recover("anime-sama.tv"))
        assertEquals(1, relay.requests.get())
        assertEquals("anime-sama.tv", activeAnimeSamaHost)

        now += 61_000L
        assertFalse(manager.recover("anime-sama.tv"))
        assertEquals(2, relay.requests.get())
    }

    @Test
    fun resolvingToTheSameHostChangesNothing() = runTest {
        val relay = relayServing("https://anime-sama.tv")
        val manager = AnimeSamaDomainManager(AnimeSamaDomainResolver(relay.client, instantLimiter()), cache = null)

        assertFalse(manager.recover("anime-sama.tv"))
        assertEquals("anime-sama.tv", activeAnimeSamaHost)
    }

    @Test
    fun aHostAlreadyMovedByAnotherCallerIsNotResolvedAgain() = runTest {
        val relay = relayServing("https://anime-sama.fr")
        val manager = AnimeSamaDomainManager(AnimeSamaDomainResolver(relay.client, instantLimiter()), cache = null)
        AnimeSamaHosts.activate("anime-sama.io")

        assertTrue(manager.recover(failedHost = "anime-sama.tv"))
        assertEquals(0, relay.requests.get())
    }

    // ------------------------------------------------------------ helpers

    private fun instantLimiter() = AnimeSamaRateLimiter(minIntervalMillis = 0L)

    private fun resolverWithHtml(html: String) =
        AnimeSamaDomainResolver(clientAnswering { 200 to html }, instantLimiter())

    private class Relay(val client: OkHttpClient, val requests: AtomicInteger)

    /** A relay page publishing [destination] and a destination page that carries no transfer notice. */
    private fun relayServing(destination: String? = null, failure: IOException? = null): Relay {
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests.incrementAndGet()
                failure?.let { throw it }
                val host = chain.request().url.host
                val html = if (host == "anime-sama.pw") {
                    """<a href="$destination">Accéder à Anime-Sama</a>"""
                } else {
                    "<html>Bienvenue</html>"
                }
                response(chain.request(), 200, html)
            }
            .build()
        return Relay(client, requests)
    }

    /** An HTTP layer that answers (status to body) from the requested host, without any network. */
    private fun clientAnswering(respond: (host: String) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val (status, body) = respond(chain.request().url.host)
                response(chain.request(), status, body)
            }
            .build()

    private fun response(request: okhttp3.Request, status: Int, body: String) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(status)
        .message("test")
        .body(body.toResponseBody())
        .build()
}
