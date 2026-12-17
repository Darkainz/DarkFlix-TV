package com.darkflix.tv.providers.animesama

import com.darkflix.tv.data.catalog.AnimeSamaCatalogSource
import com.darkflix.tv.data.catalog.AnimeSamaDetails
import com.darkflix.tv.data.catalog.AnimeSamaEpisode
import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import com.darkflix.tv.data.catalog.AnimeSamaPlayback
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.catalog.AnimeSamaSeason
import com.darkflix.tv.data.catalog.ResolvedPlayback
import com.darkflix.tv.data.metadata.KitsuMetadata
import com.darkflix.tv.data.metadata.MetadataProvider
import com.darkflix.tv.data.search.AnimeSearchCache
import com.darkflix.tv.data.search.AnimeSearchRepository
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.PlayerAvailability
import com.darkflix.tv.domain.model.PlayerMode
import com.darkflix.tv.domain.model.PlayerOption
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException

class AnimeSamaProviderTest {
    private val base = "https://anime-sama.tv/catalogue/demo/"
    private val s1Vostfr = "${base}saison1/vostfr/"
    private val s2Vostfr = "${base}saison2/vostfr/"
    private val s2Vf = "${base}saison2/vf/"
    private val filmVostfr = "${base}film/vostfr/"

    private val site = FakeSite(
        details = AnimeSamaDetails(
            slug = "demo",
            title = "Demo",
            synopsis = "Un synopsis.",
            posterUrl = "https://anime-sama.tv/p.jpg",
            seasons = listOf(
                AnimeSamaSeason("Saison 1", s1Vostfr, "VOSTFR", "Série", 1),
                AnimeSamaSeason("Saison 2", s2Vostfr, "VOSTFR", "Série", 2),
                AnimeSamaSeason("Film", filmVostfr, "VOSTFR", "Film", null),
            ),
            availableLanguages = listOf("VOSTFR", "VF"),
            languageSeasonUrls = linkedMapOf("VOSTFR" to s1Vostfr, "VF" to "${base}saison1/vf/"),
            hasCatalogEpisodes = true,
        ),
        languageSeasons = mapOf(
            "${base}saison1/vf/" to listOf(
                AnimeSamaSeason("Saison 1", "${base}saison1/vf/", "VF", "Série", 1),
                AnimeSamaSeason("Saison 2", s2Vf, "VF", "Série", 2),
            ),
        ),
    )
    private val playback = FakePlayback()
    private val provider = provider(site, playback)

    private val ref = ProviderRef("anime-sama", "demo", base)
    private val media = Media(
        id = "tmdb:tv:1",
        title = "Demo",
        type = MediaType.ANIME,
        sources = listOf(ref),
    )

    @Test
    fun infoIsPreserved() {
        assertEquals("anime-sama", provider.info.id)
        assertTrue(provider.info.enabledByDefault)
    }

    @Test
    fun detailsBuildSeasonsOwnedByAnimeSamaWithFirstSeasonEpisodes() = runTest {
        val result = provider.details(ref) as ProviderResult.Success
        val seasons = result.value.seasons
        assertEquals(3, seasons.size)
        assertTrue(seasons.all { it.providerId == "anime-sama" && it.sourceUrl != null })
        assertEquals("anime-sama:demo:saison1-vostfr", seasons[0].id)
        assertEquals(listOf("anime-sama:demo:saison1-vostfr:e1", "anime-sama:demo:saison1-vostfr:e2"), seasons[0].episodes.map { it.id })
        assertTrue(seasons[1].episodes.isEmpty())
        assertEquals(listOf("VOSTFR", "VF"), result.value.availableLanguages)
        assertEquals(site.details.languageSeasonUrls, result.value.languageSeasonUrls)
    }

    @Test
    fun detailsAreCached() = runTest {
        provider.details(ref)
        provider.details(ref)
        assertEquals(1, site.detailCalls)
    }

    @Test
    fun episodesOfALaterSeasonAreLoadedOnDemand() = runTest {
        val details = (provider.details(ref) as ProviderResult.Success).value
        val result = provider.episodes(ref, details.seasons[1]) as ProviderResult.Success
        assertEquals(listOf("anime-sama:demo:saison2-vostfr:e1", "anime-sama:demo:saison2-vostfr:e2"), result.value.map { it.id })
        assertEquals(listOf("lien:1", "lien:2"), result.value.map { it.sourceReference })
    }

    @Test
    fun streamsMatchTheForeignSeasonByNumber() = runTest {
        val tmdbSeason = Season("tmdb-s2", 2, "Saison 2", emptyList(), providerId = "tmdb")
        val episode = Episode("tmdb-s2:e5", 5, "Épisode 5")
        val result = provider.streams(StreamRequest(media, ref, tmdbSeason, episode)) as ProviderResult.Success

        assertTrue(playback.listed.contains(s2Vostfr to 5))
        assertTrue(playback.listed.contains(s2Vf to 5))
        assertEquals(setOf("VOSTFR", "VF"), result.value.mapNotNull { it.language }.toSet())
        assertTrue(result.value.all { it.kind == StreamKind.WEB_EMBED && it.resolverKey != null })
        val key = ResolverKey.decode(result.value.first { it.language == "VOSTFR" }.resolverKey!!)!!
        assertEquals(ResolverKey(s2Vostfr, 5, "100"), key)
    }

    @Test
    fun theVfVersionOfASeasonIsFoundEvenWhenTheVfSeasonListOmitsIt() = runTest {
        // On the real site the VF page lists its current season with the link of the VOSTFR page, so the season
        // list of the VF version holds the other seasons only: season 1 is then found from its address.
        val vfSite = FakeSite(
            details = site.details,
            languageSeasons = mapOf(
                "${base}saison1/vf/" to listOf(AnimeSamaSeason("Saison 2", s2Vf, "VF", "Série", 2)),
            ),
        )
        val vfPlayback = FakePlayback()
        val own = Season("x", 1, "Saison 1", emptyList(), providerId = "anime-sama", sourceUrl = s1Vostfr, language = "VOSTFR")

        val result = provider(vfSite, vfPlayback).streams(StreamRequest(media, ref, own, Episode("e", 1, "E1")))
            as ProviderResult.Success

        assertTrue(vfPlayback.listed.contains("${base}saison1/vf/" to 1))
        assertEquals(setOf("VOSTFR", "VF"), result.value.mapNotNull { it.language }.toSet())
    }

    @Test
    fun streamsUseAnimeSamaSeasonDirectly() = runTest {
        val own = Season("x", 1, "Saison 1", emptyList(), providerId = "anime-sama", sourceUrl = s1Vostfr, language = "VOSTFR")
        provider.streams(StreamRequest(media, ref, own, Episode("e", 2, "Épisode 2")))
        assertEquals(s1Vostfr to 2, playback.listed.first())
    }

    @Test
    fun streamsReturnNothingWhenNoSeasonMatches() = runTest {
        val tmdbSeason = Season("tmdb-s9", 9, "Saison 9", emptyList(), providerId = "tmdb")
        val result = provider.streams(StreamRequest(media, ref, tmdbSeason, Episode("e", 1, "E1")))
        assertEquals(ProviderResult.Success(emptyList<StreamSource>()), result)
        assertTrue(playback.listed.isEmpty())
    }

    @Test
    fun streamsWithoutRefReturnNothing() = runTest {
        val result = provider.streams(StreamRequest(media, null))
        assertEquals(ProviderResult.Success(emptyList<StreamSource>()), result)
    }

    @Test
    fun filmRequestUsesTheFilmSeason() = runTest {
        val movie = media.copy(isFilm = true)
        provider.streams(StreamRequest(movie, ref))
        assertEquals(filmVostfr to 1, playback.listed.first())
    }

    @Test
    fun resolveClassifiesHlsAndSetsEmbedHeaders() = runTest {
        playback.resolved = ResolvedPlayback("https://cdn.example.com/v/index.m3u8?t=1", embedUrl = "https://embed.example.com/e/abc")
        val resolved = (provider.resolve(source()) as ProviderResult.Success).value
        assertEquals(StreamKind.HLS, resolved.kind)
        assertEquals("https://embed.example.com/", resolved.headers["Referer"])
        assertEquals("https://embed.example.com", resolved.headers["Origin"])
        assertNull(resolved.resolverKey)
    }

    @Test
    fun resolveClassifiesProgressiveWithoutHeadersForDirectUrls() = runTest {
        playback.resolved = ResolvedPlayback("https://cdn.example.com/v/ep1.mp4", embedUrl = null)
        val resolved = (provider.resolve(source()) as ProviderResult.Success).value
        assertEquals(StreamKind.PROGRESSIVE, resolved.kind)
        assertTrue(resolved.headers.isEmpty())
    }

    @Test
    fun resolveKeepsEmbedPagesAsWebEmbed() = runTest {
        playback.resolved = ResolvedPlayback("https://embed.example.com/e/abc", embedUrl = null)
        val resolved = (provider.resolve(source()) as ProviderResult.Success).value
        assertEquals(StreamKind.WEB_EMBED, resolved.kind)
    }

    @Test
    fun resolveFailsOnUnknownOrForeignKeys() = runTest {
        assertTrue(provider.resolve(source().copy(resolverKey = "garbage")) is ProviderResult.Failure)
        playback.resolved = null
        assertTrue(provider.resolve(source()) is ProviderResult.Failure)
    }

    @Test
    fun searchReturnsOnlyAvailableCandidates() = runTest {
        val kitsu = KitsuMetadata("42", "Demo", emptyList(), null, emptyList(), subtype = "TV")
        val searchSite = FakeSite(
            details = site.details,
            entries = listOf(AnimeSamaSearchEntry("demo", "Demo", base, null)),
        )
        val searching = provider(searchSite, playback, metadata = FakeMetadata(listOf(kitsu)))
        val result = searching.search("Demo", setOf(MediaType.ANIME)) as ProviderResult.Success
        val found = result.value.single()
        assertEquals("kitsu:42", found.id)
        assertEquals(MediaType.ANIME, found.type)
        assertEquals(ProviderRef("anime-sama", "demo", base), found.sources.single())
        assertEquals("42", found.externalIds.kitsuId)
    }

    @Test
    fun aFailedCatalogueConnectionBecomesATypedProviderErrorWithAFrenchMessage() = runTest {
        val kitsu = KitsuMetadata("42", "Demo", emptyList(), null, emptyList(), subtype = "TV")
        suspend fun searchWith(failure: IOException): ProviderError {
            val failing = FakeSite(site.details, searchFailure = failure)
            val result = provider(failing, playback, metadata = FakeMetadata(listOf(kitsu)))
                .search("Demo", setOf(MediaType.ANIME))
            return (result as ProviderResult.Failure).error
        }

        val network = searchWith(IOException("offline"))
        assertTrue(network is ProviderError.Network)
        assertTrue(network.message.contains("Connexion impossible"))

        val timeout = searchWith(InterruptedIOException("timeout"))
        assertTrue(timeout is ProviderError.Timeout)
        assertTrue(timeout.message.contains("trop de temps"))

        val http = searchWith(AnimeSamaHttpException(503))
        assertEquals(503, (http as ProviderError.Http).code)
        assertTrue(http.message.contains("503"))
    }

    @Test
    fun aFailedDetailsRequestIsTypedToo() = runTest {
        val failing = FakeSite(site.details, detailFailure = AnimeSamaHttpException(429))
        val result = provider(failing, playback)
            .details(ProviderRef("anime-sama", "demo", base)) as ProviderResult.Failure

        assertEquals(429, (result.error as ProviderError.Http).code)
        assertTrue(result.error.message.contains("Trop de requêtes"))
    }

    @Test
    fun aMissingPageStaysNotFoundAndNotAnHttpError() = runTest {
        val failing = FakeSite(site.details, detailFailure = AnimeSamaHttpException(404))
        val result = provider(failing, playback)
            .details(ProviderRef("anime-sama", "demo", base)) as ProviderResult.Failure

        assertTrue(result.error is ProviderError.NotFound)
    }

    @Test
    fun searchIgnoresNonAnimeTypes() = runTest {
        assertEquals(ProviderResult.Success(emptyList<Media>()), provider.search("Demo", setOf(MediaType.MOVIE)))
    }

    private fun source() = StreamSource(
        providerId = "anime-sama",
        id = "s",
        label = "Lecteur 1",
        url = s1Vostfr,
        kind = StreamKind.WEB_EMBED,
        resolverKey = ResolverKey(s1Vostfr, 1, "100").encode(),
    )

    private fun provider(
        site: FakeSite,
        playback: FakePlayback,
        metadata: MetadataProvider = FakeMetadata(emptyList()),
    ): AnimeSamaProvider {
        val context = ProviderContext(
            httpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true },
            cache = TwoLevelProviderCache(store = null),
            settings = InMemoryProviderSettings(),
        )
        val memory = mutableMapOf<String, String>()
        val deps = AnimeSamaDependencies(
            site = site,
            playback = playback,
            metadata = metadata,
            thumbnails = EpisodeThumbnailSource { _, _, _ -> emptyMap() },
            searchRepository = AnimeSearchRepository(
                metadataProvider = metadata,
                catalogProvider = site,
                cache = object : AnimeSearchCache {
                    override suspend fun get(key: String, now: Long) = memory[key]
                    override suspend fun put(key: String, payload: String, expiresAt: Long) { memory[key] = payload }
                    override suspend fun remove(key: String) { memory.remove(key) }
                },
            ),
        )
        return AnimeSamaProvider(context, deps)
    }

    private class FakeMetadata(private val results: List<KitsuMetadata>) : MetadataProvider {
        override val sourceName = "fake"
        override suspend fun search(title: String): KitsuMetadata? = results.firstOrNull()
        override suspend fun searchAll(title: String): List<KitsuMetadata> = results
    }

    private class FakeSite(
        val details: AnimeSamaDetails,
        private val languageSeasons: Map<String, List<AnimeSamaSeason>> = emptyMap(),
        private val entries: List<AnimeSamaSearchEntry> = emptyList(),
        private val searchFailure: IOException? = null,
        private val detailFailure: IOException? = null,
    ) : AnimeSamaCatalogSource {
        var detailCalls = 0

        override suspend fun search(query: String): List<AnimeSamaSearchEntry> {
            searchFailure?.let { throw it }
            return entries
        }

        override suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails {
            detailCalls++
            detailFailure?.let { throw it }
            return details
        }

        override suspend fun getEpisodes(seasonUrl: String) =
            listOf(AnimeSamaEpisode(1, "lien:1"), AnimeSamaEpisode(2, "lien:2"))

        override suspend fun getSeasonsForLanguage(languageUrl: String) =
            languageSeasons[languageUrl].orEmpty()
    }

    private class FakePlayback : AnimeSamaPlayback {
        val listed = mutableListOf<Pair<String, Int>>()
        var resolved: ResolvedPlayback? = ResolvedPlayback("https://cdn.example.com/a.mp4", null)

        override suspend fun listReaders(seasonUrl: String, episodeNumber: Int): List<PlayerOption> {
            listed += seasonUrl to episodeNumber
            val language = if (seasonUrl.endsWith("/vf/")) "VF" else "VOSTFR"
            return listOf(
                PlayerOption(
                    id = "reader-1-100",
                    label = "Lecteur 1 — sibnet",
                    availability = PlayerAvailability.AVAILABLE,
                    mode = PlayerMode.EMBEDDED_WEB,
                    statusNote = "",
                    sourceName = "sibnet",
                    referenceId = "100",
                    language = language,
                ),
            )
        }

        override suspend fun resolvePlaybackDetailed(seasonUrl: String, episodeNumber: Int, referenceId: String) = resolved
    }
}
