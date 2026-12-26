package com.darkflix.tv.providers.wikidata

import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.TimeUnit

// runBlocking, not runTest: the lookups run on real threads and the callers wait on real time.
class WikidataFrenchTitlesTest {
    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    @Volatile private var labels = mapOf("tt0944947" to "Le Trône de fer", "tt15239678" to "Dune : Deuxième partie")
    @Volatile private var failing = false
    @Volatile private var delayMillis = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    if (failing) return MockResponse().setResponseCode(500)
                    val query = URLDecoder.decode(request.body.readUtf8().removePrefix("query="), "UTF-8")
                    val asked = Regex("\"(tt\\d+)\"").findAll(query).map { it.groupValues[1] }.toList()
                    val bindings = asked.mapNotNull { id ->
                        labels[id]?.let { """{"imdb":{"type":"literal","value":"$id"},"label":{"xml:lang":"fr","type":"literal","value":"$it"}}""" }
                    }
                    return MockResponse()
                        .setBody("""{"head":{"vars":["imdb","label"]},"results":{"bindings":[${bindings.joinToString(",")}]}}""")
                        .addHeader("Content-Type", "application/sparql-results+json")
                        .setBodyDelay(delayMillis, TimeUnit.MILLISECONDS)
                }
            }
            start()
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private val cache = TwoLevelProviderCache(null)

    private fun titles(batchSize: Int = 50) =
        WikidataFrenchTitles(OkHttpClient(), cache, server.url("/sparql").toString(), scope, batchSize)

    @Test
    fun `known titles come back in French, others are left out`() = runBlocking {
        val result = titles().frenchTitles(listOf("tt0944947", "tt1160419", "tt15239678"), 5_000)

        assertEquals(mapOf("tt0944947" to "Le Trône de fer", "tt15239678" to "Dune : Deuxième partie"), result)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("application/sparql-results+json", request.getHeader("Accept"))
        assertTrue(request.getHeader("User-Agent")!!.startsWith("DarkFlixTV"))
    }

    @Test
    fun `ids are asked in batches of fifty`() = runBlocking {
        val ids = (1..120).map { "tt$it" }
        labels = mapOf("tt1" to "Un", "tt120" to "Cent vingt")

        val result = titles().frenchTitles(ids, 5_000)

        assertEquals(3, requests.size)
        assertEquals(mapOf("tt1" to "Un", "tt120" to "Cent vingt"), result)
    }

    @Test
    fun `answers are cached, a missing title too`() = runBlocking {
        val t = titles()
        t.frenchTitles(listOf("tt0944947", "tt1160419"), 5_000)

        val again = t.frenchTitles(listOf("tt0944947", "tt1160419"), 5_000)

        assertEquals(1, requests.size)
        assertEquals(mapOf("tt0944947" to "Le Trône de fer"), again)
    }

    @Test
    fun `callers asking at once share one request`() = runBlocking {
        delayMillis = 300
        val t = titles()

        val results = List(6) { async { t.frenchTitles(listOf("tt0944947"), 5_000) } }.awaitAll()

        assertEquals(1, requests.size)
        assertTrue(results.all { it["tt0944947"] == "Le Trône de fer" })
    }

    @Test
    fun `a failed request caches nothing and is tried again`() = runBlocking {
        failing = true
        val t = titles()
        assertTrue(t.frenchTitles(listOf("tt0944947"), 5_000).isEmpty())

        failing = false
        assertEquals("Le Trône de fer", t.frenchTitles(listOf("tt0944947"), 5_000)["tt0944947"])
        assertEquals(2, requests.size)
    }

    @Test
    fun `a slow answer does not hold the caller back and is kept for next time`() = runBlocking {
        delayMillis = 800
        val t = titles()

        val started = System.nanoTime()
        val first = t.frenchTitles(listOf("tt0944947"), 100)
        val waitedMillis = (System.nanoTime() - started) / 1_000_000

        assertTrue(first.isEmpty())
        assertTrue("waited $waitedMillis ms", waitedMillis < 700)
        delay(1_500)
        delayMillis = 0
        assertEquals("Le Trône de fer", t.frenchTitles(listOf("tt0944947"), 100)["tt0944947"])
        assertEquals(1, requests.size)
    }

    @Test
    fun `invalid ids never reach the query`() = runBlocking {
        val result = titles().frenchTitles(listOf("""tt1" } ?x ?y { "a""", "nm0000123", ""), 5_000)

        assertTrue(result.isEmpty())
        assertTrue(requests.isEmpty())
        val query = WikidataFrenchTitles.query(listOf("tt1", "bad\" }", "tt2"))
        assertTrue(query.contains("VALUES ?imdb { \"tt1\" \"tt2\" }"))
        assertFalse(query.contains("bad"))
    }

    @Test
    fun `parsing keeps the first label and rejects unreadable answers`() {
        val json = Json { ignoreUnknownKeys = true }
        val body = """{"results":{"bindings":[
            {"imdb":{"value":"tt1"},"label":{"value":" Premier "}},
            {"imdb":{"value":"tt1"},"label":{"value":"Second"}},
            {"imdb":{"value":"nope"},"label":{"value":"Ignoré"}},
            {"imdb":{"value":"tt2"},"label":{"value":""}}
        ]}}"""
        assertEquals(mapOf("tt1" to "Premier"), WikidataFrenchTitles.parseLabels(json, body))
        assertNull(WikidataFrenchTitles.parseLabels(json, "<html>"))
        assertNull(WikidataFrenchTitles.parseLabels(json, """{"error":"timeout"}"""))
    }
}
