package com.darkflix.tv.providers.anibridge

import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
import java.io.StringReader
import java.util.Collections

class AnibridgeMappingsTest {
    /** Shaped like mappings.min.json from anibridge-mappings v3. */
    private val dataset = """
        {
          "${'$'}meta": {"version": "3.0.3", "nested": {"a": [1, 2, {"b": "x}"}], "n": null, "t": true}},
          "anidb:1:R": {"tmdb_show:999:s1": {"1-26": "1-26"}},
          "mal:1": {"tmdb_show:30991:s1": {"1-26": "1-26"}, "anidb:1:R": {"1-26": "1-26"}},
          "mal:199": {"imdb_movie:tt0245429": {"1": "1"}, "tmdb_movie:129": {"1": "1"}},
          "mal:2": {"tmdb_show:100:s2": {"1-12": "13-24"}},
          "mal:3": {"tmdb_show:200:s1": {"1-10": "1-5|2"}},
          "mal:4": {"tmdb_show:300:s0": {"1": "1"}},
          "mal:5": {"tmdb_show:400:s2": {"13-24": "1-12"}, "tmdb_show:400:s1": {"1-12": "14-25"}},
          "mal:6": {"tmdb_show:500:s1": {"1-": "1-"}},
          "mal:7": {"tmdb_show:600:s1": {"1-5": "1-5", "6-10": "7-11"}},
          "mal:8": {"tmdb_show:700:s3": {"1-3": "1,3,5"}},
          "mal:9": {"tmdb_movie:\u0031\u0032": {"1": "1"}},
          "mal:10": {},
          "mal:x": {"tmdb_movie:1": {"1": "1"}},
          "mal:11": {"tmdb_show:800:s1": {"1-12": "1-x"}}
        }
    """.trimIndent()

    @Test
    fun `the scanner keeps MyAnimeList entries pointing at TMDB`() {
        val table = AnibridgeMappings.parse(StringReader(dataset))

        assertEquals(AnimeTmdbIds(showId = 30991, showSeason = 1), table["1"])
        assertEquals(AnimeTmdbIds(movieId = 129), table["199"])
        assertEquals(AnimeTmdbIds(movieId = 12), table["9"])
        assertEquals(AnimeTmdbIds(showId = 500, showSeason = 1), table["6"])
        assertEquals(setOf("1", "199", "2", "5", "6", "9"), table.keys)
    }

    @Test
    fun `a later cour lands in its TMDB season with shifted episodes`() {
        val table = AnibridgeMappings.parse(StringReader(dataset))

        assertEquals(AnimeTmdbIds(showId = 100, showSeason = 2, episodeOffset = 12), table["2"])
        // The season holding the entry's first episode wins, whatever the order in the file.
        assertEquals(AnimeTmdbIds(showId = 400, showSeason = 1, episodeOffset = 13), table["5"])
    }

    @Test
    fun `mappings that split, merge or skip episodes are left out`() {
        val table = AnibridgeMappings.parse(StringReader(dataset))

        assertNull("ratio", table["3"])
        assertNull("specials season", table["4"])
        assertNull("uneven shift", table["7"])
        assertNull("several segments", table["8"])
        assertNull("no target", table["10"])
        assertNull("unreadable range", table["11"])
    }

    @Test
    fun `the compact table survives the cache`() {
        val table = AnibridgeMappings.parse(StringReader(dataset))
        assertEquals(table, AnibridgeMappings.decode(AnibridgeMappings.encode(table)))
    }

    @Test(expected = java.io.IOException::class)
    fun `a truncated file is an error, not a partial table`() {
        AnibridgeMappings.parse(StringReader(dataset.dropLast(40)))
    }

    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    @Volatile private var failing = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = TwoLevelProviderCache(null)
    @Volatile private var now = 1_000_000L

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return if (failing) MockResponse().setResponseCode(503) else MockResponse().setBody(dataset)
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

    private fun mappings() = AnibridgeMappings(OkHttpClient(), cache, server.url("/mappings.min.json").toString(), scope) { now }

    // runBlocking, not runTest: the table loads on real threads and callers wait on real time.
    @Test
    fun `the table is downloaded once, then read from the cache`() = runBlocking {
        val first = mappings()
        assertEquals(AnimeTmdbIds(showId = 30991, showSeason = 1), first.tmdbIdsForMal("1", 5_000))
        assertEquals(AnimeTmdbIds(movieId = 129), first.tmdbIdsForMal("199", 5_000))
        assertTrue(requests.single().getHeader("User-Agent")!!.startsWith("DarkFlixTV"))

        // A new instance (next app start) finds the reduced table in the cache.
        assertEquals(AnimeTmdbIds(movieId = 129), mappings().tmdbIdsForMal("199", 5_000))
        assertEquals(1, requests.size)
    }

    @Test
    fun `a failed download is not retried for a while`() = runBlocking {
        failing = true
        val m = mappings()
        assertNull(m.tmdbIdsForMal("1", 5_000))
        assertNull(m.tmdbIdsForMal("1", 5_000))
        assertEquals(1, requests.size)

        failing = false
        now += AnibridgeMappings.RETRY_AFTER_MILLIS + 1
        assertEquals(AnimeTmdbIds(showId = 30991, showSeason = 1), m.tmdbIdsForMal("1", 5_000))
        assertEquals(2, requests.size)
    }

    @Test
    fun `malformed ids ask nothing, unknown ones read the table`() = runBlocking {
        val m = mappings()
        assertNull(m.tmdbIdsForMal("", 5_000))
        assertNull(m.tmdbIdsForMal("12a", 5_000))
        assertTrue(requests.isEmpty())
        assertNull(m.tmdbIdsForMal("424242", 5_000))
        assertFalse(requests.isEmpty())
    }
}
