package com.darkflix.tv.data.search

import com.darkflix.tv.data.catalog.AnimeSamaCatalogSearchSource
import com.darkflix.tv.data.catalog.AnimeSamaDetails
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.metadata.KitsuEpisodeMetadata
import com.darkflix.tv.data.metadata.KitsuMetadata
import com.darkflix.tv.data.metadata.MetadataProvider
import com.darkflix.tv.data.metadata.normalizeAnimeTitle
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class AnimeSearchRepositoryTest {
    @Test
    fun searchesKitsuFirstAndOnlyNavigatesToVerifiedAnimeSamaUrl() = runTest {
        val metadata = anime("aot", "Attack on Titan", "TV", listOf("Shingeki no Kyojin"))
        val kitsu = FakeMetadataProvider(mapOf("attack on titan" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry(
                    slug = "confirmed-catalog-slug",
                    title = "Attack on Titan",
                    detailUrl = "https://anime-sama.tv/catalogue/confirmed-catalog-slug/",
                    posterUrl = null,
                ),
            ),
        )
        val states = repository(kitsu, catalog).search("A.O.T").toList()

        assertEquals(listOf("Attack on Titan"), kitsu.queries)
        assertEquals(listOf("Attack on Titan"), catalog.queries)
        assertEquals(AnimeSearchPhase.COMPLETE, states.last().phase)
        val verified = states.last().candidates.single()
        assertEquals(AnimeCatalogAvailability.AVAILABLE, verified.availability)
        assertEquals("as:confirmed-catalog-slug", verified.anime.id)
        assertEquals(
            "https://anime-sama.tv/catalogue/confirmed-catalog-slug/",
            verified.catalogEntry?.detailUrl,
        )
        assertTrue(states.any { state ->
            state.candidates.any { it.availability == AnimeCatalogAvailability.VERIFYING }
        })
    }

    @Test
    fun doesNotSearchAnimeSamaWhenKitsuHasNoMatchingTitle() = runTest {
        val kitsu = FakeMetadataProvider(
            mapOf("unknown anime" to listOf(anime("other", "A Different Series", "TV", emptyList()))),
        )
        val catalog = FakeCatalogSource()

        val result = repository(kitsu, catalog).search("Unknown Anime").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        assertEquals("Aucun titre correspondant trouvé sur Kitsu.", result.message)
        assertEquals(0, catalog.queries.size)
    }

    @Test
    fun surfacesKitsuNetworkErrorsInsteadOfReportingNoResults() = runTest {
        val kitsu = FakeMetadataProvider(emptyMap(), failure = IOException("offline"))
        val catalog = FakeCatalogSource()

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertTrue(result.message.orEmpty().contains("Kitsu"))
        assertEquals(0, catalog.queries.size)
    }

    @Test
    fun surfacesAnimeSamaNetworkErrorsWithoutMarkingCandidatesUnavailable() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(searchFailure = IOException("offline"))

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertEquals(AnimeCatalogAvailability.CHECK_FAILED, result.candidates.single().availability)
    }

    @Test
    fun cachesKitsuResultsAndVerifiedAvailabilityAcrossRepositoryInstances() = runTest {
        val cache = MemorySearchCache()
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry(
                    slug = "blue-lock-catalog",
                    title = "Blue Lock",
                    detailUrl = "https://anime-sama.tv/catalogue/blue-lock-catalog/",
                    posterUrl = null,
                ),
            ),
        )
        repository(kitsu, catalog, cache).search("Blue Lock").toList()

        val cachedResult = repository(kitsu, catalog, cache).search("Blue Lock").toList().last()

        assertEquals(1, kitsu.queries.size)
        assertEquals(1, catalog.queries.size)
        assertEquals(AnimeCatalogAvailability.AVAILABLE, cachedResult.candidates.single().availability)
    }

    @Test
    fun expiresNegativeKitsuAndAnimeSamaCacheEntries() = runTest {
        val cache = MemorySearchCache()
        val emptyKitsu = FakeMetadataProvider(mapOf("unknown anime" to emptyList()))
        val emptyCatalog = FakeCatalogSource()

        repository(emptyKitsu, emptyCatalog, cache).search("Unknown Anime").toList()
        repository(emptyKitsu, emptyCatalog, cache).search("Unknown Anime").toList()
        assertEquals(1, emptyKitsu.queries.size)
        cache.now += 3 * 60 * 1000L
        repository(emptyKitsu, emptyCatalog, cache).search("Unknown Anime").toList()
        assertEquals(2, emptyKitsu.queries.size)

        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource()
        repository(kitsu, catalog, cache).search("Blue Lock").toList()
        repository(kitsu, catalog, cache).search("Blue Lock").toList()
        assertEquals(1, catalog.queries.size)
        cache.now += 11 * 60 * 1000L
        repository(kitsu, catalog, cache).search("Blue Lock").toList()
        assertEquals(2, catalog.queries.size)
    }

    @Test
    fun deduplicatesConcurrentSearchesForTheSameNormalizedQuery() = runTest {
        val metadata = anime("one-piece", "One Piece", "TV", emptyList())
        val kitsu = FakeMetadataProvider(
            mapOf("one piece" to listOf(metadata)),
            requestDelayMs = 50,
        )
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry(
                    slug = "one-piece-confirmed",
                    title = "One Piece",
                    detailUrl = "https://anime-sama.tv/catalogue/one-piece-confirmed/",
                    posterUrl = null,
                ),
            ),
        )
        val repository = repository(kitsu, catalog)

        val first = async { repository.search("One Piece").toList() }
        val second = async { repository.search("one-piece").toList() }
        runCurrent()
        val results = awaitAll(first, second)

        assertEquals(1, kitsu.queries.size)
        assertEquals(1, catalog.queries.size)
        assertTrue(results.all { it.last().phase == AnimeSearchPhase.COMPLETE })
    }

    @Test
    fun verifiesOnlyTheBoundedCatalogShortlist() = runTest {
        val metadata = anime("aot", "Attack on Titan", "TV", emptyList())
        val entries = (1..5).map { season ->
            AnimeSamaSearchEntry(
                slug = "attack-on-titan-season-$season",
                title = "Attack on Titan Season $season",
                detailUrl = "https://anime-sama.tv/catalogue/attack-on-titan-season-$season/",
                posterUrl = null,
            )
        }
        val kitsu = FakeMetadataProvider(mapOf("attack on titan" to listOf(metadata)))
        val catalog = FakeCatalogSource(entries = entries)

        val result = repository(kitsu, catalog).search("Attack on Titan").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        assertEquals(3, catalog.detailRequests.get())
    }

    @Test
    fun cancellationOfAnObsoleteSearchAllowsTheLatestQueryToFinish() = runTest {
        val kitsu = FakeMetadataProvider(
            responses = mapOf(
                "new anime" to listOf(anime("new", "New Anime", "TV", emptyList())),
            ),
            blockedQuery = "old anime",
        )
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry(
                    slug = "new-anime-confirmed",
                    title = "New Anime",
                    detailUrl = "https://anime-sama.tv/catalogue/new-anime-confirmed/",
                    posterUrl = null,
                ),
            ),
        )
        val repository = repository(kitsu, catalog)
        val obsolete = async { repository.search("Old Anime").toList() }
        runCurrent()
        obsolete.cancel()
        obsolete.join()

        val latest = repository.search("New Anime").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, latest.phase)
        assertEquals("new", latest.candidates.single().anime.kitsuId)
        assertEquals(listOf("New Anime"), catalog.queries)
    }

    @Test
    fun duplicateSearchContinuesIfItsFirstSubscriberIsCancelled() = runTest {
        val metadata = anime("new", "New Anime", "TV", emptyList())
        val kitsu = FakeMetadataProvider(
            responses = mapOf("new anime" to listOf(metadata)),
            blockedQuery = "New Anime",
        )
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry(
                    slug = "new-anime-confirmed",
                    title = "New Anime",
                    detailUrl = "https://anime-sama.tv/catalogue/new-anime-confirmed/",
                    posterUrl = null,
                ),
            ),
        )
        val repository = repository(kitsu, catalog)
        val owner = async { repository.search("New Anime").toList() }
        runCurrent()
        val follower = async { repository.search("New Anime").toList() }
        runCurrent()
        kitsu.blockedQuery = null
        owner.cancel()
        owner.join()

        val latest = follower.await().last()

        assertEquals(AnimeSearchPhase.COMPLETE, latest.phase)
        assertEquals(2, kitsu.queries.size)
        assertEquals(1, catalog.queries.size)
    }

    @Test
    fun franchiseEntryBelongsToTheTvSeriesNotToAFilmWithTheSameScore() = runTest {
        val series = anime("12", "One Piece", "TV", emptyList()).copy(releaseYear = 1999)
        val film = anime("421", "One Piece Movie 1", "movie", listOf("One Piece")).copy(releaseYear = 2000)
        val kitsu = FakeMetadataProvider(mapOf("one piece" to listOf(film, series)))
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry(
                    slug = "one-piece",
                    title = "One Piece",
                    detailUrl = "https://anime-sama.tv/catalogue/one-piece/",
                    posterUrl = null,
                ),
            ),
        )

        val candidates = repository(kitsu, catalog).search("one piece").toList().last().candidates

        val available = candidates.filter { it.availability == AnimeCatalogAvailability.AVAILABLE }
        assertEquals(listOf("12"), available.map { it.anime.kitsuId })
    }

    private fun repository(
        kitsu: FakeMetadataProvider,
        catalog: FakeCatalogSource,
        cache: MemorySearchCache = MemorySearchCache(),
    ) = AnimeSearchRepository(
        metadataProvider = kitsu,
        catalogProvider = catalog,
        cache = cache,
        nowMillis = { cache.now },
    )

    private fun anime(
        id: String,
        title: String,
        subtype: String,
        alternatives: List<String>,
    ) = KitsuMetadata(
        kitsuId = id,
        title = title,
        alternativeTitles = alternatives,
        synopsis = null,
        genres = emptyList(),
        subtype = subtype,
    )

    private class FakeMetadataProvider(
        private val responses: Map<String, List<KitsuMetadata>>,
        private val failure: Exception? = null,
        private val requestDelayMs: Long = 0,
        var blockedQuery: String? = null,
    ) : MetadataProvider {
        val queries = mutableListOf<String>()

        override val sourceName: String = "test-kitsu"

        override suspend fun search(title: String): KitsuMetadata? =
            searchAll(title).firstOrNull()

        override suspend fun searchAll(title: String): List<KitsuMetadata> {
            synchronized(queries) { queries += title }
            if (title.equals(blockedQuery, ignoreCase = true)) awaitCancellation()
            if (requestDelayMs > 0) delay(requestDelayMs)
            failure?.let { throw it }
            return responses[normalizeAnimeTitle(title)].orEmpty()
        }

        override suspend fun episodes(kitsuId: String): List<KitsuEpisodeMetadata> = emptyList()
    }

    private class FakeCatalogSource(
        private val entries: List<AnimeSamaSearchEntry> = emptyList(),
        private val details: Map<String, AnimeSamaDetails> = emptyMap(),
        private val searchFailure: IOException? = null,
    ) : AnimeSamaCatalogSearchSource {
        val queries = mutableListOf<String>()
        val detailRequests = AtomicInteger()

        override suspend fun search(query: String): List<AnimeSamaSearchEntry> {
            queries += query
            searchFailure?.let { throw it }
            return entries
        }

        override suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails? {
            detailRequests.incrementAndGet()
            return details[entry.slug] ?: AnimeSamaDetails(
                slug = entry.slug,
                title = entry.title,
                synopsis = null,
                posterUrl = entry.posterUrl,
                seasons = emptyList(),
                hasCatalogEpisodes = true,
            )
        }
    }

    private class MemorySearchCache : AnimeSearchCache {
        private val values = mutableMapOf<String, Pair<String, Long>>()
        var now: Long = 1_000L

        override suspend fun get(key: String, now: Long): String? =
            values[key]?.takeIf { it.second > now }?.first

        override suspend fun put(key: String, payload: String, expiresAt: Long) {
            values[key] = payload to expiresAt
        }

        override suspend fun remove(key: String) {
            values.remove(key)
        }
    }
}
