package com.darkflix.tv.data.search

import com.darkflix.tv.data.catalog.AnimeSamaCatalogSearchSource
import com.darkflix.tv.data.catalog.AnimeSamaDetails
import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.catalog.AnimeSamaSeason
import com.darkflix.tv.data.catalog.AnimeSamaSlugMatch
import com.darkflix.tv.data.catalog.EmptyResponseException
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class AnimeSearchRepositoryTest {
    @Test
    fun usesActualAnimeSamaUrlAndOnlyOpensVerifiedAvailability() = runTest {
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
        assertEquals(listOf("A.O.T"), catalog.queries)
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
    fun searchesBothProvidersEvenWhenKitsuHasNoMatchingTitle() = runTest {
        val kitsu = FakeMetadataProvider(
            mapOf("unknown anime" to listOf(anime("other", "A Different Series", "TV", emptyList()))),
        )
        val catalog = FakeCatalogSource()

        val result = repository(kitsu, catalog).search("Unknown Anime").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        assertEquals("Aucun titre correspondant trouvé sur Kitsu.", result.message)
        assertEquals(listOf("Unknown Anime"), catalog.queries)
    }

    @Test
    fun surfacesKitsuNetworkErrorsInsteadOfReportingNoResults() = runTest {
        val kitsu = FakeMetadataProvider(emptyMap(), failure = IOException("offline"))
        val catalog = FakeCatalogSource()

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertTrue(result.message.orEmpty().contains("Kitsu"))
        assertEquals(AnimeSearchFailureKind.NETWORK, result.failure?.kind)
    }

    @Test
    fun surfacesAnimeSamaNetworkErrorsWithoutMarkingCandidatesUnavailable() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(searchFailure = IOException("offline"))

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertEquals(AnimeCatalogAvailability.CHECK_FAILED, result.candidates.single().availability)
        assertEquals(AnimeSearchFailureKind.NETWORK, result.failure?.kind)
        assertTrue(result.message.orEmpty().contains("Anime-Sama"))
    }

    @Test
    fun aCatalogueTimeoutBecomesATypedTimeoutFailure() = runTest {
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(anime("blue-lock", "Blue Lock", "TV", emptyList()))))
        val catalog = FakeCatalogSource(searchFailure = InterruptedIOException("timeout"))

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertEquals(AnimeSearchFailureKind.TIMEOUT, result.failure?.kind)
        assertTrue(result.failure?.message.orEmpty().isNotBlank())
    }

    @Test
    fun aCatalogueHttpErrorKeepsItsStatusInTheFailure() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry("blue-lock", "Blue Lock", "https://anime-sama.tv/catalogue/blue-lock/", null),
            ),
            detailFailure = AnimeSamaHttpException(503),
        )

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertEquals(AnimeSearchFailureKind.HTTP, result.failure?.kind)
        assertEquals(503, result.failure?.httpStatus)
        assertTrue(result.failure?.message.orEmpty().contains("503"))
    }

    @Test
    fun aMissingCataloguePageIsNotAFailure() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            entries = listOf(
                AnimeSamaSearchEntry("blue-lock", "Blue Lock", "https://anime-sama.tv/catalogue/blue-lock/", null),
            ),
            detailFailure = AnimeSamaHttpException(404),
        )

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        assertNull(result.failure)
        assertEquals(AnimeCatalogAvailability.NOT_FOUND, result.candidates.single().availability)
    }

    @Test
    fun searchesKitsuAndAnimeSamaConcurrently() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)), requestDelayMs = 1_000)
        val catalog = FakeCatalogSource(searchDelayMs = 1_000)
        val search = async { repository(kitsu, catalog).search("Blue Lock").toList() }

        runCurrent()

        assertEquals(listOf("Blue Lock"), kitsu.queries)
        assertEquals(listOf("Blue Lock"), catalog.queries)
        search.await()
    }

    @Test
    fun retriesAnimeSamaUsingHyphenatedKitsuTitleWhenTextSearchMisses() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val entry = AnimeSamaSearchEntry(
            slug = "blue-lock",
            title = "Blue Lock",
            detailUrl = "https://anime-sama.tv/catalogue/blue-lock/",
            posterUrl = null,
        )
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            responses = mapOf("blue lock" to emptyList(), "blue-lock" to listOf(entry)),
        )

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(listOf("Blue Lock", "blue-lock"), catalog.queries)
        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
        assertEquals("https://anime-sama.tv/catalogue/blue-lock/", result.candidates.single().catalogEntry?.detailUrl)
        assertEquals("jujutsu-kaisen", animeSamaSearchQuery("Jujutsu Kaisen"))
    }

    @Test
    fun anEmptySiteAnswerIsRecoveredByTheHyphenatedRetry() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val entry = AnimeSamaSearchEntry("blue-lock", "Blue Lock", "https://anime-sama.tv/catalogue/blue-lock/", null)
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            responses = mapOf("blue-lock" to listOf(entry)),
            failingQueries = setOf("blue lock"),
            failure = EmptyResponseException(),
        )

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        assertNull(result.failure)
        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
    }

    @Test
    fun triesHyphenatedCatalogUrlBeforeSearchEndpointAndUsesVerifiedEpisodes() = runTest {
        val metadata = anime("beast-tamer", "Beast Tamer", "TV", emptyList())
        val entry = AnimeSamaSearchEntry(
            slug = "beast-tamer",
            title = "Beast Tamer",
            detailUrl = "https://anime-sama.tv/catalogue/beast-tamer/",
            posterUrl = null,
        )
        val details = AnimeSamaDetails(
            slug = entry.slug,
            title = entry.title,
            synopsis = null,
            posterUrl = null,
            seasons = emptyList(),
            hasCatalogEpisodes = true,
        )
        val kitsu = FakeMetadataProvider(mapOf("beast tamer" to listOf(metadata)))
        val catalog = FakeCatalogSource(
            directMatches = mapOf("beast-tamer" to AnimeSamaSlugMatch(entry, details)),
            searchFailure = IOException("search endpoint returned an empty response"),
        )

        val result = repository(kitsu, catalog).search("Beast tamer").toList().last()

        assertEquals(listOf("beast-tamer"), catalog.slugQueries)
        // The site search is asked too (the page found may be only one of the franchise's pages); its failure
        // leaves the page confirmed by its address.
        assertTrue(catalog.queries.isNotEmpty())
        assertEquals(0, catalog.detailRequests.get())
        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
        assertEquals("as:beast-tamer", result.candidates.single().anime.id)
    }

    @Test
    fun aFranchisePageFoundBySlugDoesNotHideItsSequelPages() = runTest {
        val naruto = anime("11", "Naruto", "TV", emptyList())
        val shippuden = anime("1555", "Naruto: Shippuuden", "TV", listOf("Naruto: Shippuden"))
        val narutoEntry = AnimeSamaSearchEntry("naruto", "Naruto", "https://anime-sama.tv/catalogue/naruto/", null)
        val shippudenEntry = AnimeSamaSearchEntry(
            "naruto-shippuden",
            "Naruto Shippuden",
            "https://anime-sama.tv/catalogue/naruto-shippuden/",
            null,
        )
        val details = AnimeSamaDetails("naruto", "Naruto", null, null, emptyList(), hasCatalogEpisodes = true)
        val kitsu = FakeMetadataProvider(mapOf("naruto" to listOf(naruto, shippuden)))
        val catalog = FakeCatalogSource(
            entries = listOf(narutoEntry, shippudenEntry),
            directMatches = mapOf("naruto" to AnimeSamaSlugMatch(narutoEntry, details)),
        )

        val result = repository(kitsu, catalog).search("Naruto").toList().last()

        assertEquals(setOf("naruto", "naruto-shippuden"), result.candidates.mapNotNull { it.catalogEntry?.slug }.toSet())
        assertEquals(2, result.candidates.size)
        assertTrue(result.candidates.all { it.availability == AnimeCatalogAvailability.AVAILABLE })
    }

    @Test
    fun aNeighbourPageWithoutEpisodesDoesNotReplaceAConfirmedOne() = runTest {
        val naruto = anime("11", "Naruto", "TV", emptyList())
        val good = AnimeSamaSearchEntry("naruto", "Naruto", "https://anime-sama.tv/catalogue/naruto/", null)
        val neighbour = AnimeSamaSearchEntry(
            "naruto-sd-rock-lee",
            "Naruto SD Rock Lee",
            "https://anime-sama.tv/catalogue/naruto-sd-rock-lee/",
            null,
        )
        val kitsu = FakeMetadataProvider(mapOf("naruto" to listOf(naruto)))
        val catalog = FakeCatalogSource(
            entries = listOf(good, neighbour),
            details = mapOf(
                "naruto-sd-rock-lee" to AnimeSamaDetails(
                    neighbour.slug, neighbour.title, null, null, emptyList(), hasCatalogEpisodes = false,
                ),
            ),
        )

        val result = repository(kitsu, catalog).search("Naruto").toList().last()

        val candidate = result.candidates.single()
        assertEquals(AnimeCatalogAvailability.AVAILABLE, candidate.availability)
        assertEquals("naruto", candidate.catalogEntry?.slug)
    }

    @Test
    fun aLessSimilarNeighbourPageDoesNotTakeTheTitleOfTheBestPage() = runTest {
        val bullet = anime("12", "Black Bullet", "TV", emptyList())
        val best = AnimeSamaSearchEntry("black-bullet", "Black Bullet", "https://anime-sama.tv/catalogue/black-bullet/", null)
        val neighbour = AnimeSamaSearchEntry("black-butler", "Black Butler", "https://anime-sama.tv/catalogue/black-butler/", null)
        val kitsu = FakeMetadataProvider(mapOf("black bullet" to listOf(bullet)))
        val catalog = FakeCatalogSource(entries = listOf(neighbour, best))

        val result = repository(kitsu, catalog).search("Black Bullet").toList().last()

        val candidate = result.candidates.single()
        assertEquals(AnimeCatalogAvailability.AVAILABLE, candidate.availability)
        assertEquals("black-bullet", candidate.catalogEntry?.slug)
    }

    private fun frierenDetails(vararg numbers: Int) = AnimeSamaDetails(
        slug = "frieren",
        title = "Frieren",
        synopsis = null,
        posterUrl = null,
        seasons = numbers.map { number ->
            AnimeSamaSeason("Saison $number", "https://anime-sama.tv/catalogue/frieren/saison$number/vostfr/", "VOSTFR", "Série", number)
        },
        hasCatalogEpisodes = true,
    )

    private val frierenEntry = AnimeSamaSearchEntry("frieren", "Frieren", "https://anime-sama.tv/catalogue/frieren/", null)
    private val frierenFirst = anime("1", "Sousou no Frieren", "TV", listOf("Frieren: Beyond Journey's End"))
    private val frierenSecond = anime("2", "Sousou no Frieren 2nd Season", "TV", listOf("Frieren: Beyond Journey's End Season 2"))

    @Test
    fun aSequelTitleOfKitsuIsLinkedToThePageThatHoldsItsSeason() = runTest {
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(frierenSecond, frierenFirst)))
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1, 2)))

        val result = repository(kitsu, catalog).search("frieren").toList().last()

        assertEquals(setOf("1", "2"), result.candidates.mapNotNull { it.anime.externalIds.kitsuId }.toSet())
        result.candidates.forEach { candidate ->
            assertEquals(AnimeCatalogAvailability.AVAILABLE, candidate.availability)
            assertEquals("frieren", candidate.catalogEntry?.slug)
        }
    }

    @Test
    fun aSequelTitleIsNotLinkedToAPageWithoutThatSeason() = runTest {
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(frierenFirst, frierenSecond)))
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1)))

        val result = repository(kitsu, catalog).search("frieren").toList().last()

        val byId = result.candidates.associateBy { it.anime.externalIds.kitsuId }
        assertEquals(AnimeCatalogAvailability.AVAILABLE, byId.getValue("1").availability)
        assertTrue(byId.getValue("2").availability != AnimeCatalogAvailability.AVAILABLE)
        assertNull(byId.getValue("2").catalogEntry)
    }

    @Test
    fun specialsAndSecondPartsAreNotTakenForASeasonOfThePage() = runTest {
        val special = anime("3", "Sousou no Frieren Special", "special", listOf("Frieren Season 2 Special"))
        val part = anime("4", "Sousou no Frieren 2nd Season Part 2", "TV", listOf("Frieren Season 2 Part 2"))
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(frierenFirst, special, part)))
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1, 2)))

        val result = repository(kitsu, catalog).search("frieren").toList().last()

        val byId = result.candidates.associateBy { it.anime.externalIds.kitsuId }
        assertEquals(AnimeCatalogAvailability.AVAILABLE, byId.getValue("1").availability)
        assertNull(byId.getValue("3").catalogEntry)
        assertNull(byId.getValue("4").catalogEntry)
    }

    @Test
    fun aSequelTitleTypedAloneStillFindsItsSeasonPage() = runTest {
        val kitsu = FakeMetadataProvider(mapOf("sousou no frieren 2nd season" to listOf(frierenSecond)))
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1, 2)))

        val result = repository(kitsu, catalog).search("Sousou no Frieren 2nd Season").toList().last()

        val candidate = result.candidates.single()
        assertEquals(AnimeCatalogAvailability.AVAILABLE, candidate.availability)
        assertEquals("frieren", candidate.catalogEntry?.slug)
    }

    @Test
    fun theMainSeriesOutranksFilmsWhoseOtherTitlesContainTheTypedWord() {
        val series = anime("1555", "Naruto: Shippuuden", "TV", emptyList())
        val film = anime("405", "Naruto the Movie", "movie", listOf("Gekijouban Naruto"))

        val ranked = com.darkflix.tv.data.metadata.rankKitsuMetadata("naruto", listOf(film, series))

        assertEquals("1555", ranked.first().metadata.kitsuId)
    }

    @Test
    fun aSlugConfirmedBySiteSurvivesKitsuHavingNoMatch() = runTest {
        val entry = AnimeSamaSearchEntry("beast-tamer", "Beast Tamer", "https://anime-sama.tv/catalogue/beast-tamer/", null)
        val details = AnimeSamaDetails(entry.slug, entry.title, "Un synopsis.", null, emptyList(), hasCatalogEpisodes = true)
        val kitsu = FakeMetadataProvider(emptyMap())
        val catalog = FakeCatalogSource(directMatches = mapOf("beast-tamer" to AnimeSamaSlugMatch(entry, details)))

        val result = repository(kitsu, catalog).search("Beast Tamer").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        val candidate = result.candidates.single()
        assertEquals(AnimeCatalogAvailability.AVAILABLE, candidate.availability)
        assertEquals("Un synopsis.", candidate.anime.synopsis)
        assertEquals("beast-tamer", candidate.anime.refFor("anime-sama")?.itemId)
    }

    @Test
    fun aSlugLookupOutageFallsBackToTheSiteSearch() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val entry = AnimeSamaSearchEntry("blue-lock", "Blue Lock", "https://anime-sama.tv/catalogue/blue-lock/", null)
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(entries = listOf(entry), slugFailure = AnimeSamaHttpException(503))

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
        assertEquals(listOf("Blue Lock"), catalog.queries)
    }

    @Test
    fun anUnreachableSiteIsReportedWithoutAskingItAgainForEveryQuery() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(slugFailure = java.net.UnknownHostException("anime-sama.tv"))

        val result = repository(kitsu, catalog).search("Blue Lock").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertEquals(AnimeSearchFailureKind.NETWORK, result.failure?.kind)
        assertTrue(result.failure?.message.orEmpty().contains("introuvable"))
        assertEquals(AnimeCatalogAvailability.CHECK_FAILED, result.candidates.single().availability)
        assertTrue(catalog.queries.isEmpty())
    }

    @Test
    fun aFailedSearchIsNotRepeatedWithTheHyphenatedQueryWhenTheConnectionIsDown() = runTest {
        val metadata = anime("blue-lock", "Blue Lock", "TV", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("blue lock" to listOf(metadata)))
        val catalog = FakeCatalogSource(searchFailure = IOException("offline"))

        repository(kitsu, catalog).search("Blue Lock").toList()

        assertEquals(listOf("Blue Lock"), catalog.queries)
    }

    @Test
    fun fallsBackToDeepSearchWhenHyphenatedCatalogUrlIsNotConfirmed() = runTest {
        val metadata = anime("beast-tamer", "Beast Tamer", "TV", emptyList())
        val entry = AnimeSamaSearchEntry("beast-tamer", "Beast Tamer", "https://anime-sama.tv/catalogue/beast-tamer/", null)
        val kitsu = FakeMetadataProvider(mapOf("beast tamer" to listOf(metadata)))
        val catalog = FakeCatalogSource(entries = listOf(entry))

        val result = repository(kitsu, catalog).search("Beast tamer").toList().last()

        assertEquals(listOf("beast-tamer"), catalog.slugQueries)
        assertEquals(listOf("Beast tamer"), catalog.queries)
        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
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
        // The text search and its hyphenated retry, both remembered as empty.
        assertEquals(2, catalog.queries.size)
        cache.now += 11 * 60 * 1000L
        repository(kitsu, catalog, cache).search("Blue Lock").toList()
        assertEquals(4, catalog.queries.size)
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
        assertEquals(listOf("Old Anime", "New Anime"), catalog.queries)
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
        private val responses: Map<String, List<AnimeSamaSearchEntry>> = emptyMap(),
        private val searchDelayMs: Long = 0,
        private val directMatches: Map<String, AnimeSamaSlugMatch> = emptyMap(),
        private val detailFailure: IOException? = null,
        private val failingQueries: Set<String> = emptySet(),
        private val failure: IOException = IOException("offline"),
        private val slugFailure: IOException? = null,
    ) : AnimeSamaCatalogSearchSource {
        val queries = mutableListOf<String>()
        val slugQueries = mutableListOf<String>()
        val detailRequests = AtomicInteger()

        override suspend fun findBySlug(slug: String): AnimeSamaSlugMatch? {
            slugQueries += slug
            slugFailure?.let { throw it }
            return directMatches[slug]
        }

        override suspend fun search(query: String): List<AnimeSamaSearchEntry> {
            queries += query
            if (searchDelayMs > 0) delay(searchDelayMs)
            searchFailure?.let { throw it }
            val key = query.trim().lowercase().replace(Regex("\\s+"), " ")
            if (key in failingQueries) throw failure
            return responses[key] ?: entries
        }

        override suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails? {
            detailRequests.incrementAndGet()
            detailFailure?.let { throw it }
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
