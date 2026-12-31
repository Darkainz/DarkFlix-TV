package com.darkflix.tv.data.search

import com.darkflix.tv.data.catalog.AnimeSamaCatalogSearchSource
import com.darkflix.tv.data.catalog.AnimeSamaDetails
import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.catalog.AnimeSamaSeason
import com.darkflix.tv.data.catalog.AnimeSamaSlugMatch
import com.darkflix.tv.data.catalog.EmptyResponseException
import com.darkflix.tv.data.catalog.parseAnimeSamaSearchResults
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

    private val frierenMini = anime("5", "Sousou no Frieren: Marumaru no Mahou", "ONA", listOf("Sousou no Frieren End Mini Anime"))
    private val frierenFilm = anime("6", "Sousou no Frieren Movie", "movie", emptyList())
    private val frierenThird = anime("7", "Sousou no Frieren 3rd Season", "TV", listOf("Frieren: Beyond Journey's End Season 3"))
    private val frierenPart = anime("4", "Sousou no Frieren 2nd Season Part 2", "TV", listOf("Frieren Season 2 Part 2"))

    private fun AnimeSearchState.outcome() =
        candidates.associate { it.anime.externalIds.kitsuId to (it.availability to it.catalogEntry?.slug) }

    @Test
    fun theSameSearchRepeatedGivesTheSameAnswerAndTheSeriesPageStaysWithTheSeries() = runTest {
        val cache = MemorySearchCache()
        val all = listOf(frierenFirst, frierenSecond, frierenThird, frierenPart, frierenMini, frierenFilm)
        val kitsu = FakeMetadataProvider(mapOf("frieren" to all))
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1, 2)))

        val answers = (1..4).map { repository(kitsu, catalog, cache).search("frieren").toList().last() }

        assertEquals(
            setOf("1", "2"),
            answers.first().candidates.filter { it.availability == AnimeCatalogAvailability.AVAILABLE }
                .map { it.anime.externalIds.kitsuId }.toSet(),
        )
        answers.drop(1).forEach { assertEquals(answers.first().outcome(), it.outcome()) }
        assertEquals(answers.first().message, answers.last().message)
        assertEquals(1, catalog.queries.size)
        assertEquals(1, catalog.detailRequests.get())
    }

    @Test
    fun aRepeatedSearchAsksTheSiteWithTheSameWording() = runTest {
        val cache = MemorySearchCache()
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(frierenFirst, frierenThird)))
        val catalog = FakeCatalogSource(
            responses = mapOf("sousou-no-frieren" to listOf(frierenEntry)),
            details = mapOf("frieren" to frierenDetails(1)),
        )

        val first = repository(kitsu, catalog, cache).search("frieren").toList().last()
        val second = repository(kitsu, catalog, cache).search("frieren").toList().last()

        assertEquals(first.outcome(), second.outcome())
        assertEquals(listOf("frieren", "sousou-no-frieren"), catalog.queries)
    }

    @Test
    fun aLaterSeasonFirstSeenByAnotherSearchJoinsTheAlreadyConfirmedPage() = runTest {
        val cache = MemorySearchCache()
        val kitsu = FakeMetadataProvider(
            mapOf("sousou no frieren" to listOf(frierenFirst), "frieren" to listOf(frierenFirst, frierenSecond)),
        )
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1, 2)))

        repository(kitsu, catalog, cache).search("Sousou no Frieren").toList()
        val result = repository(kitsu, catalog, cache).search("frieren").toList().last()

        val expected = AnimeCatalogAvailability.AVAILABLE to "frieren"
        assertEquals(mapOf("1" to expected, "2" to expected), result.outcome())
    }

    @Test
    fun aConfirmedSeriesPageIsNeverGivenToAFilm() = runTest {
        val cache = MemorySearchCache()
        // A film whose title is exactly the page heading resembles the page more than the series does.
        val film = anime("8", "Frieren", "movie", emptyList())
        val kitsu = FakeMetadataProvider(
            mapOf("sousou no frieren" to listOf(frierenFirst), "frieren" to listOf(frierenFirst, film)),
        )
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1)))

        repository(kitsu, catalog, cache).search("Sousou no Frieren").toList()
        val result = repository(kitsu, catalog, cache).search("frieren").toList().last()

        assertNull(result.candidates.single { it.anime.externalIds.kitsuId == "8" }.catalogEntry)
    }

    @Test
    fun aMappingSavedByThePreviousVersionIsNotReused() = runTest {
        val cache = MemorySearchCache()
        // What a repeated search used to save: the series page attached to the mini anime, for seven days.
        cache.put(
            "anime-sama:mapping:v2:5",
            """{"kitsuId":"5","canonicalTitle":"Mini","alternativeTitles":[],"entry":{"slug":"frieren",""" +
                """"title":"Frieren","detailUrl":"https://anime-sama.tv/catalogue/frieren/","posterUrl":null},""" +
                """"availability":"AVAILABLE","verifiedAt":1}""",
            cache.now + 1_000_000,
        )
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(frierenFirst, frierenMini)))
        val catalog = FakeCatalogSource(entries = listOf(frierenEntry), details = mapOf("frieren" to frierenDetails(1)))

        val result = repository(kitsu, catalog, cache).search("frieren").toList().last()

        assertNull(result.candidates.single { it.anime.externalIds.kitsuId == "5" }.catalogEntry)
    }

    /** A real search result, trimmed: the heading is French, the names Kitsu knows are under it. */
    private val apothecarySearchHtml = """
        <a href="https://anime-sama.tv/catalogue/les-carnets-de-lapothicaire" class="asn-search-result">
          <div class="asn-search-result-content">
            <h3 class="asn-search-result-title">Les Carnets de l&#039;Apothicaire </h3>
            <p class="asn-search-result-subtitle">The Apothecary Diaries, Kusuriya no Hitorigoto, Kusuriya no Hitorigoto 2nd Season, Apothecary&#039;s Soliloquy</p>
          </div>
        </a>
    """.trimIndent()

    private val apothecaryEntry = parseAnimeSamaSearchResults(apothecarySearchHtml, "https://anime-sama.tv").single()

    private val apothecaryTitles = listOf(
        anime("47083", "Kusuriya no Hitorigoto", "TV", listOf("The Apothecary Diaries")),
        anime("48649", "Kusuriya no Hitorigoto 2nd Season", "TV", listOf("The Apothecary Diaries Season 2")),
        anime("50021", "Kusuriya no Hitorigoto 3rd Season", "TV", listOf("The Apothecary Diaries Season 3")),
        anime("50896", "Kusuriya no Hitorigoto 3rd Season Part 2", "TV", listOf("The Apothecary Diaries Season 3 Part 2")),
        anime("48183", "Maomao no Hitorigoto", "ONA", listOf("Kusuriya no Hitorigoto Mini Anime")),
        anime("50842", "Kusuriya no Hitorigoto: Bouhi no Hihou", "movie", listOf("The Apothecary Diaries Movie")),
    )

    private fun apothecaryDetails(vararg numbers: Int) = frierenDetails(*numbers)
        .copy(slug = apothecaryEntry.slug, title = apothecaryEntry.title)

    @Test
    fun aFrenchPageIsFoundByTheRomajiAndEnglishNamesUnderItsHeading() = runTest {
        listOf("Kusuriya no Hitorigoto", "The Apothecary Diaries").forEach { query ->
            val cache = MemorySearchCache()
            val kitsu = FakeMetadataProvider(mapOf(normalizeAnimeTitle(query) to apothecaryTitles))
            val catalog = FakeCatalogSource(
                entries = listOf(apothecaryEntry),
                details = mapOf(apothecaryEntry.slug to apothecaryDetails(1, 2, 3)),
            )

            val first = repository(kitsu, catalog, cache).search(query).toList().last()
            val second = repository(kitsu, catalog, cache).search(query).toList().last()

            assertEquals(
                query,
                setOf("47083", "48649", "50021"),
                first.candidates.filter { it.availability == AnimeCatalogAvailability.AVAILABLE }
                    .map { it.anime.externalIds.kitsuId }.toSet(),
            )
            assertEquals(query, first.outcome(), second.outcome())
        }
    }

    @Test
    fun anOtherNameThatOnlyStartsLikeATitleDoesNotMatchIt() = runTest {
        val entry = apothecaryEntry.copy(alternativeTitles = listOf("Kusuriya no Hitorigoto Gaiden"))
        val kitsu = FakeMetadataProvider(mapOf("kusuriya no hitorigoto" to apothecaryTitles.take(1)))
        val catalog = FakeCatalogSource(entries = listOf(entry))

        val result = repository(kitsu, catalog).search("Kusuriya no Hitorigoto").toList().last()

        assertEquals(AnimeCatalogAvailability.NOT_VERIFIED, result.candidates.single().availability)
        assertEquals(0, catalog.detailRequests.get())
    }

    @Test
    fun aSecondSeasonNameDoesNotTakeThePageFromTheFirstSeason() = runTest {
        // The heading only resembles the first season (88); the other name is exactly the second one.
        val entry = frierenEntry.copy(alternativeTitles = listOf("Sousou no Frieren 2nd Season"))
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(frierenFirst, frierenSecond)))
        val catalog = FakeCatalogSource(entries = listOf(entry), details = mapOf("frieren" to frierenDetails(1)))

        val result = repository(kitsu, catalog).search("frieren").toList().last()

        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.outcome().getValue("1").first)
        assertNull(result.outcome().getValue("2").second)
    }

    @Test
    fun aSecondSeasonAloneIsStillFoundByItsNameUnderAFrenchHeading() = runTest {
        val query = "Kusuriya no Hitorigoto 2nd Season"
        val kitsu = FakeMetadataProvider(mapOf(normalizeAnimeTitle(query) to listOf(apothecaryTitles[1])))
        val catalog = FakeCatalogSource(
            entries = listOf(apothecaryEntry),
            details = mapOf(apothecaryEntry.slug to apothecaryDetails(1, 2)),
        )

        val result = repository(kitsu, catalog).search(query).toList().last()

        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
    }

    @Test
    fun aPageFoundBySlugKeepsTheOtherNamesOfTheSearchResult() = runTest {
        val directEntry = apothecaryEntry.copy(alternativeTitles = emptyList())
        val kitsu = FakeMetadataProvider(mapOf("kusuriya no hitorigoto" to apothecaryTitles.take(1)))
        val catalog = FakeCatalogSource(
            entries = listOf(apothecaryEntry),
            directMatches = mapOf("kusuriya-no-hitorigoto" to AnimeSamaSlugMatch(directEntry, apothecaryDetails(1))),
        )

        val result = repository(kitsu, catalog).search("Kusuriya no Hitorigoto").toList().last()

        assertEquals("47083", result.candidates.single().anime.externalIds.kitsuId)
        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
    }

    @Test
    fun aSiteSearchSavedWithoutTheOtherNamesIsNotReused() = runTest {
        val cache = MemorySearchCache()
        cache.put("anime-sama:search:v2:kusuriya no hitorigoto", "[]", cache.now + 1_000_000)
        val kitsu = FakeMetadataProvider(mapOf("kusuriya no hitorigoto" to apothecaryTitles.take(1)))
        val catalog = FakeCatalogSource(entries = listOf(apothecaryEntry))

        repository(kitsu, catalog, cache).search("Kusuriya no Hitorigoto").toList()

        assertEquals(listOf("Kusuriya no Hitorigoto"), catalog.queries)
    }

    @Test
    fun aFrenchTitleKitsuDoesNotKnowFindsThePageWithThatExactHeading() = runTest {
        val kitsu = FakeMetadataProvider(emptyMap())
        val catalog = FakeCatalogSource(entries = listOf(apothecaryEntry))

        val result = repository(kitsu, catalog).search("les carnets de l’apothicaire").toList().last()

        assertEquals(AnimeSearchPhase.COMPLETE, result.phase)
        val candidate = result.candidates.single()
        assertEquals(AnimeCatalogAvailability.AVAILABLE, candidate.availability)
        assertEquals("les-carnets-de-lapothicaire", candidate.catalogEntry?.slug)
    }

    @Test
    fun withoutAKitsuMatchOnlyAnExactHeadingIsAccepted() = runTest {
        // The site answers both of these with the page; neither is its title.
        listOf("carnets apothicaire", "Les Carnets").forEach { query ->
            val catalog = FakeCatalogSource(entries = listOf(apothecaryEntry))

            val result = repository(FakeMetadataProvider(emptyMap()), catalog).search(query).toList().last()

            assertTrue(query, result.candidates.isEmpty())
            assertEquals(query, "Aucun titre correspondant trouvé sur Kitsu.", result.message)
            assertEquals(query, 0, catalog.detailRequests.get())
        }
    }

    @Test
    fun anExactHeadingWithoutEpisodesIsNotAResult() = runTest {
        val catalog = FakeCatalogSource(
            entries = listOf(apothecaryEntry),
            details = mapOf(apothecaryEntry.slug to apothecaryDetails().copy(hasCatalogEpisodes = false)),
        )

        val result = repository(FakeMetadataProvider(emptyMap()), catalog)
            .search("Les Carnets de l'apothicaire").toList().last()

        assertTrue(result.candidates.isEmpty())
        assertNull(result.failure)
    }

    @Test
    fun anExactHeadingWhosePageCannotBeReadIsReportedAsAFailure() = runTest {
        val catalog = FakeCatalogSource(entries = listOf(apothecaryEntry), detailFailure = AnimeSamaHttpException(503))

        val result = repository(FakeMetadataProvider(emptyMap()), catalog)
            .search("Les Carnets de l'apothicaire").toList().last()

        assertEquals(AnimeSearchPhase.ERROR, result.phase)
        assertEquals(503, result.failure?.httpStatus)
    }

    @Test
    fun aPageConfirmedByItsExactHeadingIsNotReadAgainForARepeatedSearch() = runTest {
        val cache = MemorySearchCache()
        val catalog = FakeCatalogSource(entries = listOf(apothecaryEntry))
        suspend fun search() = repository(FakeMetadataProvider(emptyMap()), catalog, cache)
            .search("Les Carnets de l'apothicaire").toList().last()

        val answers = (1..5).map { search() }

        answers.forEach { assertEquals("les-carnets-de-lapothicaire", it.candidates.single().catalogEntry?.slug) }
        assertEquals(1, catalog.detailRequests.get())

        cache.now += 31L * 60L * 1000L
        search()

        assertEquals(2, catalog.detailRequests.get())
    }

    @Test
    fun anExactHeadingWithoutEpisodesIsOnlyCheckedAgainAfterTenMinutes() = runTest {
        val cache = MemorySearchCache()
        val catalog = FakeCatalogSource(
            entries = listOf(apothecaryEntry),
            details = mapOf(apothecaryEntry.slug to apothecaryDetails().copy(hasCatalogEpisodes = false)),
        )
        suspend fun search() = repository(FakeMetadataProvider(emptyMap()), catalog, cache)
            .search("Les Carnets de l'apothicaire").toList().last()

        search()
        assertTrue(search().candidates.isEmpty())
        assertEquals(1, catalog.detailRequests.get())

        cache.now += 11L * 60L * 1000L
        search()

        assertEquals(2, catalog.detailRequests.get())
    }

    private fun pageEntry(slug: String, title: String, vararg otherNames: String) = AnimeSamaSearchEntry(
        slug, title, "https://anime-sama.tv/catalogue/$slug/", null, otherNames.toList(),
    )

    private fun pageDetails(entry: AnimeSamaSearchEntry, vararg numbers: Int) =
        frierenDetails(*numbers).copy(slug = entry.slug, title = entry.title)

    private suspend fun searchOnePage(
        query: String,
        entry: AnimeSamaSearchEntry,
        vararg titles: KitsuMetadata,
    ): AnimeSearchState {
        val kitsu = FakeMetadataProvider(mapOf(normalizeAnimeTitle(query) to titles.toList()))
        val catalog = FakeCatalogSource(entries = listOf(entry), details = mapOf(entry.slug to pageDetails(entry, 1)))
        return repository(kitsu, catalog).search(query).toList().last()
    }

    @Test
    fun anUnnumberedSequelNameDoesNotTakeThePageFromTheFirstSeason() = runTest {
        // Query, page heading, first season, sequel: the page lists the sequel under its heading.
        listOf(
            listOf("Overlord II", "Overlord", "Overlord", "Overlord II"),
            listOf("Mob Psycho 100 II", "Mob Psycho", "Mob Psycho 100", "Mob Psycho 100 II"),
            listOf("Overlord The Final Season", "Overlord", "Overlord", "Overlord: The Final Season"),
        ).forEach { (query, heading, first, sequel) ->
            val result = searchOnePage(
                query,
                pageEntry("page", heading, first, sequel),
                anime("1", first, "TV", emptyList()),
                anime("2", sequel, "TV", emptyList()),
            )

            assertEquals(query, AnimeCatalogAvailability.AVAILABLE to "page", result.outcome().getValue("1"))
            assertNull(query, result.outcome().getValue("2").second)
        }
    }

    @Test
    fun anUnnumberedSequelIsNotFoundThroughTheOtherNamesAlone() = runTest {
        // Its season cannot be read: it would be played with the episodes of the first one.
        val result = searchOnePage(
            "Overlord II",
            pageEntry("page", "Le Suzerain", "Overlord II"),
            anime("2", "Overlord II", "TV", emptyList()),
        )

        assertEquals(AnimeCatalogAvailability.NOT_VERIFIED, result.candidates.single().availability)
    }

    @Test
    fun aPageNamedOnlyByItsOtherNamesGoesToTheOldestSeries() = runTest {
        val first = anime("1", "Kaguya-sama: Love is War", "TV", emptyList()).copy(releaseYear = 2019)
        val later = anime("2", "Kaguya-sama: Love is War - Ultra Romantic", "TV", emptyList()).copy(releaseYear = 2022)

        val result = searchOnePage(later.title, pageEntry("page", "La Guerre Amoureuse", first.title, later.title), first, later)

        assertEquals(AnimeCatalogAvailability.AVAILABLE to "page", result.outcome().getValue("1"))
        assertNull(result.outcome().getValue("2").second)
    }

    @Test
    fun anOtherNameHoldingACommaIsStillRecognised() = runTest {
        val title = "Love, Chunibyo & Other Delusions"
        val entry = pageEntry("page", "Le Syndrome", "Chuunibyou demo Koi ga Shitai!", "Love", "Chunibyo & Other Delusions")

        val result = searchOnePage(title, entry, anime("1", title, "TV", emptyList()))

        assertEquals(AnimeCatalogAvailability.AVAILABLE, result.candidates.single().availability)
    }

    @Test
    fun thePageNamingATitleIsVerifiedBeforeAPageThatOnlyResemblesIt() = runTest {
        val own = pageEntry("own", "Les Petits Sorts", "Marumaru")
        val spinOff = pageEntry("spin-off", "Marumaru Gakuen")
        val kitsu = FakeMetadataProvider(mapOf("marumaru" to listOf(anime("1", "Marumaru", "ONA", emptyList()))))
        val catalog = FakeCatalogSource(
            entries = listOf(spinOff, own),
            details = mapOf("own" to pageDetails(own, 1), "spin-off" to pageDetails(spinOff, 1)),
        )

        val result = repository(kitsu, catalog).search("marumaru").toList().last()

        assertEquals("own", result.candidates.single().catalogEntry?.slug)
    }

    @Test
    fun aFirstSeasonThatIsNotATvSeriesKeepsItsPageWhenItsSlugIsSearchedAgain() = runTest {
        val cache = MemorySearchCache()
        val first = anime("1", "Frieren", "ONA", emptyList())
        val kitsu = FakeMetadataProvider(mapOf("frieren" to listOf(first, anime("2", "Frieren 2nd Season", "TV", emptyList()))))
        val catalog = FakeCatalogSource(
            entries = listOf(frierenEntry),
            directMatches = mapOf("frieren" to AnimeSamaSlugMatch(frierenEntry, frierenDetails(1, 2))),
        )

        val before = repository(kitsu, catalog, cache).search("Frieren").toList().last()
        val after = repository(kitsu, catalog, cache).search("Frieren").toList().last()

        val expected = AnimeCatalogAvailability.AVAILABLE to "frieren"
        assertEquals(mapOf("1" to expected, "2" to expected), before.outcome())
        assertEquals(before.outcome(), after.outcome())
    }

    @Test
    fun aFilmFoundBySlugDoesNotTakeTheConfirmedSeriesPage() = runTest {
        val cache = MemorySearchCache()
        val film = anime("8", "Frieren", "movie", emptyList())
        val kitsu = FakeMetadataProvider(
            mapOf("sousou no frieren" to listOf(frierenFirst), "frieren" to listOf(frierenFirst, film)),
        )
        val catalog = FakeCatalogSource(
            entries = listOf(frierenEntry),
            details = mapOf("frieren" to frierenDetails(1)),
            directMatches = mapOf("frieren" to AnimeSamaSlugMatch(frierenEntry, frierenDetails(1))),
        )

        repository(kitsu, catalog, cache).search("Sousou no Frieren").toList()
        val result = repository(kitsu, catalog, cache).search("frieren").toList().last()

        assertNull(result.candidates.single { it.anime.externalIds.kitsuId == "8" }.catalogEntry)
    }

    @Test
    fun aPageOfASettledTitleDoesNotStopTheSiteBeingAskedForAnotherSeries() = runTest {
        val narutoEntry = pageEntry("naruto", "Naruto")
        val borutoEntry = pageEntry("boruto", "Boruto")
        val naruto = anime("1", "Naruto", "TV", listOf("Naruto Shinobi"))
        val boruto = anime("2", "Boruto: Naruto Next Generations", "TV", listOf("Boruto Shinobi"))
        // The typed words find the settled page only, or nothing at all.
        listOf(listOf(narutoEntry), emptyList()).forEach { answer ->
            val cache = MemorySearchCache()
            val kitsu = FakeMetadataProvider(mapOf("naruto" to listOf(naruto), "shinobi" to listOf(naruto, boruto)))
            val catalog = FakeCatalogSource(
                responses = mapOf(
                    "naruto" to listOf(narutoEntry),
                    "shinobi" to answer,
                    "boruto-shinobi" to listOf(borutoEntry),
                ),
                details = mapOf("naruto" to pageDetails(narutoEntry, 1), "boruto" to pageDetails(borutoEntry, 1)),
            )

            repository(kitsu, catalog, cache).search("Naruto").toList()
            val result = repository(kitsu, catalog, cache).search("shinobi").toList().last()

            assertEquals(
                mapOf(
                    "1" to (AnimeCatalogAvailability.AVAILABLE to "naruto"),
                    "2" to (AnimeCatalogAvailability.AVAILABLE to "boruto"),
                ),
                result.outcome(),
            )
            assertEquals(listOf("Naruto", "shinobi", "boruto-shinobi"), catalog.queries)
        }
    }

    @Test
    fun theSlugGuessDropsApostrophesAsTheSiteDoes() {
        assertEquals("les-carnets-de-lapothicaire", animeSamaSearchQuery("Les Carnets de l'Apothicaire"))
        assertEquals("les-carnets-de-lapothicaire", animeSamaSearchQuery("Les Carnets de l’Apothicaire"))
        assertEquals("jojos-bizarre-adventure", animeSamaSearchQuery("JoJo's Bizarre Adventure"))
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
