package com.darkflix.tv.provider

import com.darkflix.tv.core.ContentLanguage
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.asCoroutineDispatcher

class ProviderManagerTest {

    private class FakeProvider(
        id: String,
        priority: Int = 0,
        enabledByDefault: Boolean = true,
        capabilities: Set<ProviderCapability> = ProviderCapability.entries.toSet(),
        configFields: List<ProviderConfigField> = emptyList(),
        private val searchDelay: Long = 0,
        private val timeoutMillis: Long? = null,
        private val searchResults: List<Media> = emptyList(),
        private val searchResultsFor: ((String) -> List<Media>)? = null,
        private val throwOnSearch: Boolean = false,
        private val detailsResult: Media? = null,
        private val streamList: List<StreamSource> = emptyList(),
        private val catalogDelay: Long = 0,
        private val catalogList: List<Media> = emptyList(),
        standsInFor: String? = null,
    ) : MediaProvider {
        var searchCalls = 0
        var catalogCalls = 0
        val searchQueries = mutableListOf<String>()
        var streamRef: ProviderRef? = null
        override val info = ProviderInfo(
            id = id,
            displayName = id,
            capabilities = capabilities,
            supportedTypes = MediaType.entries.toSet(),
            metadataPriority = priority,
            enabledByDefault = enabledByDefault,
            configFields = configFields,
            timeoutMillis = timeoutMillis,
            standsInFor = standsInFor,
        )

        override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
            searchCalls++
            searchQueries += query
            if (throwOnSearch) error("boom")
            delay(searchDelay)
            return ProviderResult.Success(searchResultsFor?.invoke(query) ?: searchResults)
        }

        override suspend fun catalog(section: CatalogSection, page: Int): ProviderResult<List<Media>> {
            catalogCalls++
            delay(catalogDelay)
            return ProviderResult.Success(catalogList)
        }

        override suspend fun details(ref: ProviderRef): ProviderResult<Media> =
            detailsResult?.let { ProviderResult.Success(it) } ?: ProviderResult.Failure(ProviderError.NotFound())

        override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
            streamRef = request.ref
            return ProviderResult.Success(streamList)
        }
    }

    private fun movie(provider: String, title: String, year: Int? = 2020) = Media(
        id = "$provider:$title",
        title = title,
        type = MediaType.MOVIE,
        releaseYear = year,
        sources = listOf(ProviderRef(provider, title)),
    )

    private fun manager(
        vararg providers: MediaProvider,
        timeout: Long = 1_000,
        background: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        settings: ProviderSettingsStore = InMemoryProviderSettings(),
    ) = ProviderManager(
        providers = providers.toList(),
        settings = settings,
        cache = TwoLevelProviderCache(store = null),
        workContext = EmptyCoroutineContext,
        timeoutMillis = timeout,
        backgroundScope = background,
    )

    private fun cachedManager(
        providers: List<MediaProvider>,
        settings: InMemoryProviderSettings,
        cache: TwoLevelProviderCache,
    ) = ProviderManager(
        providers = providers,
        settings = settings,
        cache = cache,
        workContext = EmptyCoroutineContext,
        timeoutMillis = 1_000,
    )

    private val tokenField = listOf(ProviderConfigField("readAccessToken", "Jeton", secret = true))

    private fun primaryAndStandIn(): Pair<FakeProvider, FakeProvider> {
        val primary = FakeProvider(
            "tmdb",
            priority = 100,
            configFields = tokenField,
            searchResults = listOf(movie("tmdb", "Heat")),
            catalogList = listOf(movie("tmdb", "Heat")),
        )
        val standIn = FakeProvider(
            "cinemeta",
            priority = 60,
            standsInFor = "tmdb",
            searchResults = listOf(movie("cinemeta", "Alien")),
            catalogList = listOf(movie("cinemeta", "Alien")),
            detailsResult = movie("cinemeta", "Alien"),
        )
        return primary to standIn
    }

    @Test
    fun `a stand-in steps aside while the provider it replaces has its token`() = runTest {
        val (primary, standIn) = primaryAndStandIn()
        val settings = InMemoryProviderSettings(config = mutableMapOf("tmdb.readAccessToken" to "token"))
        val manager = manager(primary, standIn, settings = settings)

        assertEquals(listOf("Heat"), manager.catalog(CatalogSection.TRENDING).items.map { it.title })
        assertEquals(listOf("Heat"), manager.search("heat").toList().last().results.map { it.title })
        assertEquals(0, standIn.searchCalls)
        // Titles it already gave (a watchlist entry, say) still open with its details.
        val own = movie("cinemeta", "Alien")
        assertTrue(manager.details(own, enrich = false) is ProviderResult.Success)
    }

    @Test
    fun `a stand-in serves rows and search when the provider it replaces has no token`() = runTest {
        val (primary, standIn) = primaryAndStandIn()
        val manager = manager(primary, standIn, settings = InMemoryProviderSettings())

        // The real TMDB answers nothing without a token; this fake still does, so only presence is checked.
        assertTrue("Alien" in manager.catalog(CatalogSection.TRENDING).items.map { it.title })
        assertTrue("Alien" in manager.search("heat").toList().last().results.map { it.title })
        assertEquals(1, standIn.searchCalls)
    }

    @Test
    fun `a stand-in serves rows when the provider it replaces is disabled despite a token`() = runTest {
        val (primary, standIn) = primaryAndStandIn()
        val settings = InMemoryProviderSettings(
            enabled = mutableMapOf("tmdb" to false),
            config = mutableMapOf("tmdb.readAccessToken" to "token"),
        )

        val titles = manager(primary, standIn, settings = settings).catalog(CatalogSection.TRENDING).items.map { it.title }

        // A disabled source is never asked: only the stand-in fills the row.
        assertEquals(listOf("Alien"), titles)
    }

    @Test
    fun `a blank token does not count as configured`() = runTest {
        val (primary, standIn) = primaryAndStandIn()
        val settings = InMemoryProviderSettings(config = mutableMapOf("tmdb.readAccessToken" to "  "))

        val titles = manager(primary, standIn, settings = settings).catalog(CatalogSection.TRENDING).items.map { it.title }

        assertEquals(setOf("Heat", "Alien"), titles.toSet())
    }

    @Test
    fun `search emits progressively and merges identical titles`() = runTest {
        val fast = FakeProvider("a", searchResults = listOf(movie("a", "Heat")))
        val slow = FakeProvider("b", searchDelay = 100, searchResults = listOf(movie("b", "heat"), movie("b", "Heat Wave")))

        val emissions = manager(fast, slow).search("heat").toList()

        assertFalse(emissions.first().done)
        assertEquals(setOf("a", "b"), emissions.first().pendingProviders)
        val last = emissions.last()
        assertTrue(last.done)
        assertEquals(listOf("Heat", "Heat Wave"), last.results.map { it.title })
        assertEquals(2, last.results.first().sources.size)
    }

    @Test
    fun `a slow provider times out without hiding the others`() = runTest {
        val ok = FakeProvider("ok", searchResults = listOf(movie("ok", "Alien")))
        val stuck = FakeProvider("stuck", searchDelay = 10_000, searchResults = listOf(movie("stuck", "Aliens")))

        val last = manager(ok, stuck, timeout = 500).search("alien").last()

        assertEquals(listOf("Alien"), last.results.map { it.title })
        assertTrue(last.failures["stuck"] is ProviderError.Timeout)
    }

    @Test
    fun `a slow source does not hold a catalog row back past the grace period`() = runTest {
        val fast = FakeProvider("fast", catalogList = listOf(movie("fast", "Heat")))
        val stuck = FakeProvider("stuck", catalogDelay = 60_000, catalogList = listOf(movie("stuck", "Alien")))

        val result = manager(fast, stuck, timeout = 120_000).catalog(CatalogSection.TRENDING)

        assertEquals(listOf("Heat"), result.items.map { it.title })
        assertTrue(result.failures["stuck"] is ProviderError.Timeout)
        assertTrue("took ${testScheduler.currentTime}ms", testScheduler.currentTime <= ProviderManager.CATALOG_GRACE_MILLIS)
    }

    @Test
    fun `a source that answers within the grace period is part of the catalog row`() = runTest {
        val fast = FakeProvider("fast", catalogList = listOf(movie("fast", "Heat")))
        val late = FakeProvider("late", catalogDelay = 1_000, catalogList = listOf(movie("late", "Alien")))

        val result = manager(fast, late, timeout = 120_000).catalog(CatalogSection.TRENDING)

        assertEquals(setOf("Heat", "Alien"), result.items.map { it.title }.toSet())
        assertTrue(result.failures.isEmpty())
    }

    @Test
    fun `an incomplete catalog row is still served from cache the next time`() = runTest {
        val fast = FakeProvider("fast", catalogList = listOf(movie("fast", "Heat")))
        val stuck = FakeProvider("stuck", catalogDelay = 60_000, catalogList = listOf(movie("stuck", "Alien")))
        val manager = manager(fast, stuck, timeout = 120_000)

        manager.catalog(CatalogSection.TRENDING)
        val startedAt = testScheduler.currentTime
        val second = manager.catalog(CatalogSection.TRENDING)

        assertTrue(second.fromCache)
        assertEquals(startedAt, testScheduler.currentTime)
    }

    @Test
    fun `title matching never delays details beyond its grace period`() = runTest {
        val own = movie("a", "Heat")
        val owner = FakeProvider("a", capabilities = setOf(ProviderCapability.METADATA), detailsResult = own)
        val matcher = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.METADATA, ProviderCapability.SEARCH),
            searchDelay = 60_000,
            searchResults = listOf(movie("b", "Heat")),
        )

        val result = manager(owner, matcher, timeout = 120_000).details(own, enrich = true)

        assertTrue(result is ProviderResult.Success)
        assertEquals("Heat", (result as ProviderResult.Success).value.title)
        assertTrue("took ${testScheduler.currentTime}ms", testScheduler.currentTime <= ProviderManager.ENRICH_GRACE_MILLIS)
    }

    @Test
    fun `a provider can ask for a longer timeout than the default`() = runTest {
        val slowButAllowed = object : MediaProvider {
            override val info = ProviderInfo(
                id = "slow",
                displayName = "slow",
                capabilities = setOf(ProviderCapability.SEARCH),
                supportedTypes = MediaType.entries.toSet(),
                timeoutMillis = 5_000,
            )
            override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
                delay(2_000)
                return ProviderResult.Success(listOf(movie("slow", "Alien")))
            }
        }

        val last = manager(slowButAllowed, timeout = 500).search("alien").last()

        assertEquals(listOf("Alien"), last.results.map { it.title })
        assertTrue(last.failures.isEmpty())
    }

    @Test
    fun `a provider that throws is contained`() = runTest {
        val ok = FakeProvider("ok", searchResults = listOf(movie("ok", "Up")))
        val broken = FakeProvider("broken", throwOnSearch = true)

        val last = manager(ok, broken).search("up").last()

        assertEquals(1, last.results.size)
        assertTrue(last.failures["broken"] is ProviderError.Unknown)
    }

    @Test
    fun `disabled providers are not queried`() = runTest {
        val off = FakeProvider("off", enabledByDefault = false, searchResults = listOf(movie("off", "Up")))

        val last = manager(off).search("up").last()

        assertEquals(0, off.searchCalls)
        assertTrue(last.noProviders)
    }

    @Test
    fun `search and catalog are cached per content language`() = runTest {
        val provider = FakeProvider(
            "a",
            searchResults = listOf(movie("a", "Heat")),
            catalogList = listOf(movie("a", "Alien")),
        )
        var language = ContentLanguage.FRENCH
        val manager = ProviderManager(
            providers = listOf(provider),
            settings = InMemoryProviderSettings(),
            cache = TwoLevelProviderCache(store = null),
            workContext = EmptyCoroutineContext,
            language = { language },
            timeoutMillis = 1_000,
        )

        manager.search("heat").last()
        manager.catalog(CatalogSection.TRENDING)
        manager.search("heat").last()
        manager.catalog(CatalogSection.TRENDING)
        assertEquals(1, provider.searchCalls)
        assertEquals(1, provider.catalogCalls)

        language = ContentLanguage.ENGLISH
        manager.search("heat").last()
        assertFalse(manager.catalog(CatalogSection.TRENDING).fromCache)
        assertEquals("English results are not served from the French cache", 2, provider.searchCalls)
        assertEquals(2, provider.catalogCalls)

        language = ContentLanguage.FRENCH
        assertTrue(manager.catalog(CatalogSection.TRENDING).fromCache)
        manager.search("heat").last()
        assertEquals(2, provider.searchCalls)
    }

    @Test
    fun `a complete search is served from cache the second time`() = runTest {
        val provider = FakeProvider("a", searchResults = listOf(movie("a", "Heat")))
        val manager = manager(provider)

        manager.search("heat").last()
        val second = manager.search("HEAT ").toList()

        assertEquals(1, provider.searchCalls)
        assertEquals(1, second.size)
        assertEquals("Heat", second.single().results.single().title)
    }

    @Test
    fun `too short queries return nothing without calling providers`() = runTest {
        val provider = FakeProvider("a")
        val last = manager(provider).search("h").last()
        assertTrue(last.done)
        assertEquals(0, provider.searchCalls)
    }

    @Test
    fun `details merges provider data and keeps the navigation id`() = runTest {
        val original = movie("a", "Heat").copy(id = "stable-id")
        val detailed = original.copy(id = "other", synopsis = "Braquage.", cast = listOf(CastMember("Al Pacino")))
        val provider = FakeProvider("a", detailsResult = detailed)

        val result = manager(provider).details(original, enrich = false)

        val media = (result as ProviderResult.Success).value
        assertEquals("stable-id", media.id)
        assertEquals("Braquage.", media.synopsis)
        assertEquals("Al Pacino", media.cast.single().name)
    }

    @Test
    fun `streams are aggregated from every streaming provider`() = runTest {
        fun source(provider: String) = StreamSource(provider, "$provider-1", provider, "https://x/$provider.m3u8", StreamKind.HLS)
        val a = FakeProvider("a", streamList = listOf(source("a")))
        val b = FakeProvider("b", streamList = listOf(source("b")))

        val last = manager(a, b).streams(movie("a", "Heat")).last()

        assertTrue(last.done)
        assertEquals(setOf("a", "b"), last.sources.map { it.providerId }.toSet())
    }

    @Test
    fun `a streaming source that searches by title finds an item it was not attached to`() = runTest {
        val own = movie("a", "Heat")
        val owner = FakeProvider("a")
        // Slower than the details page waits: only the stream search gives it enough time.
        val finder = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            searchDelay = 10_000,
            searchResults = listOf(movie("b", "Heat")),
        )

        manager(owner, finder, timeout = 120_000).streams(own).last()

        assertEquals(ProviderRef("b", "Heat"), finder.streamRef)
    }

    @Test
    fun `concurrent stream requests share one title lookup`() = runTest {
        val own = movie("a", "Heat")
        val finder = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            searchDelay = 100,
            searchResults = listOf(movie("b", "Heat")),
        )
        val providerManager = manager(FakeProvider("a"), finder, background = backgroundScope)

        coroutineScope {
            listOf(
                async { providerManager.streams(own).last() },
                async { providerManager.streams(own).last() },
            ).awaitAll()
        }

        assertEquals(1, finder.searchCalls)
    }

    @Test
    fun `a streaming source is asked for the other names of an item its title does not find`() = runTest {
        val own = Media(
            id = "a:l-attaque-des-titans",
            title = "L'Attaque des Titans",
            alternativeTitles = listOf("進撃の巨人", "Shingeki no Kyojin", "Attack on Titan", "AoT"),
            type = MediaType.ANIME,
            releaseYear = 2013,
            sources = listOf(ProviderRef("a", "aot")),
        )
        val found = own.copy(id = "b:aot", title = "Attack on Titan", sources = listOf(ProviderRef("b", "shingeki-no-kyojin")))
        val finder = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            // Like Kitsu: the French title leads nowhere, the original name does.
            searchResultsFor = { query -> if (query == "Shingeki no Kyojin") listOf(found) else emptyList() },
        )

        manager(FakeProvider("a"), finder).streams(own).last()

        assertEquals(listOf("L'Attaque des Titans", "Shingeki no Kyojin"), finder.searchQueries)
        assertEquals(ProviderRef("b", "shingeki-no-kyojin"), finder.streamRef)
    }

    @Test
    fun `a slow source is looked up while the details are open and not searched again for the sources`() = runTest {
        val own = movie("a", "Heat")
        val owner = FakeProvider("a", capabilities = setOf(ProviderCapability.METADATA), detailsResult = own)
        val slow = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            timeoutMillis = 60_000,
            searchDelay = 20_000,
            searchResults = listOf(movie("b", "Heat")),
        )
        val manager = manager(owner, slow, timeout = 120_000, background = backgroundScope)

        manager.details(own, enrich = false)
        testScheduler.runCurrent()
        assertEquals("the lookup starts with the details", 1, slow.searchCalls)

        testScheduler.advanceTimeBy(25_000) // the user is choosing an episode
        manager.streams(own).last()

        assertEquals("the sources reuse the lookup", 1, slow.searchCalls)
        assertEquals(ProviderRef("b", "Heat"), slow.streamRef)
    }

    @Test
    fun `a source that does not ask for a longer timeout is not looked up in advance`() = runTest {
        val own = movie("a", "Heat")
        val owner = FakeProvider("a", capabilities = setOf(ProviderCapability.METADATA), detailsResult = own)
        val quick = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            searchResults = listOf(movie("b", "Heat")),
        )

        manager(owner, quick, background = backgroundScope).details(own, enrich = false)
        testScheduler.runCurrent()

        assertEquals(0, quick.searchCalls)
    }

    @Test
    fun `a streaming source already attached to the item is not searched again`() = runTest {
        val own = movie("a", "Heat").let { it.copy(sources = it.sources + ProviderRef("b", "heat-1995")) }
        val finder = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.STREAMS),
            searchResults = listOf(movie("b", "Heat")),
        )

        manager(FakeProvider("a"), finder).streams(own).last()

        assertEquals(0, finder.searchCalls)
        assertEquals(ProviderRef("b", "heat-1995"), finder.streamRef)
    }

    @Test
    fun `a streaming source that cannot search is not asked to find the item`() = runTest {
        val streamsOnly = FakeProvider(
            "b",
            capabilities = setOf(ProviderCapability.STREAMS),
            searchResults = listOf(movie("b", "Heat")),
        )

        manager(FakeProvider("a"), streamsOnly).streams(movie("a", "Heat")).last()

        assertEquals(0, streamsOnly.searchCalls)
        assertEquals(null, streamsOnly.streamRef)
    }

    @Test
    fun `resolve returns the source unchanged when it needs no resolution`() = runTest {
        val source = StreamSource("a", "1", "Direct", "https://x/a.mp4", StreamKind.PROGRESSIVE)
        val result = manager(FakeProvider("a")).resolve(source)
        assertEquals(source, (result as ProviderResult.Success).value)
    }

    @Test
    fun `manual verification is required before a source can resolve, and its link then stands on its own`() = runTest {
        val source = StreamSource(
            providerId = "verified",
            id = "swiftflux-1",
            label = "SwiftFlux",
            url = "https://movix.example",
            kind = StreamKind.PROGRESSIVE,
            resolverKey = "swiftflux|movie|603|0|0|1",
            manualVerification = ManualSourceVerification(
                portalUrl = "https://movix.example",
                siteKeyModuleUrl = "https://movix.example/assets/turnstileKeys-test.js",
                action = "swiftflow",
            ),
        )
        var resolveCalls = 0
        var verifiedToken: String? = null
        val provider = object : MediaProvider, ResolvableStreams, HumanVerifiedStreams {
            override val info = ProviderInfo(
                id = "verified",
                displayName = "Verified",
                capabilities = setOf(ProviderCapability.STREAMS),
                supportedTypes = setOf(MediaType.MOVIE),
            )

            override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
                resolveCalls++
                return ProviderResult.Success(source)
            }

            override suspend fun resolveAfterVerification(
                source: StreamSource,
                verificationToken: String,
            ): ProviderResult<StreamSource> {
                verifiedToken = verificationToken
                return ProviderResult.Success(source.copy(url = "https://cdn.example/movie.mp4"))
            }
        }
        val providerManager = manager(provider)

        val automatic = providerManager.resolve(source)
        assertTrue(automatic is ProviderResult.Failure)
        assertTrue((automatic as ProviderResult.Failure).error is ProviderError.Unauthorized)
        assertEquals(0, resolveCalls)

        val missingToken = providerManager.resolveAfterVerification(source, "")
        assertTrue(missingToken is ProviderResult.Failure)
        assertEquals(0, resolveCalls)

        val verified = providerManager.resolveAfterVerification(source, "viewer-token")
        assertTrue(verified is ProviderResult.Success)
        assertEquals("viewer-token", verifiedToken)
        // Asking the provider again would need another check: the link obtained is the source from now on.
        val playable = (verified as ProviderResult.Success).value
        assertEquals("https://cdn.example/movie.mp4", playable.url)
        assertNull(playable.unresolved)
        assertNull(playable.manualVerification)
        assertEquals(playable, (providerManager.resolve(playable) as ProviderResult.Success).value)
    }

    @Test
    fun `changing provider config does not reuse aggregate cache`() = runTest {
        val provider = FakeProvider(
            "jellyfin",
            configFields = listOf(ProviderConfigField("serverUrl", "Serveur")),
            searchResults = listOf(movie("jellyfin", "Before")),
        )
        val settings = InMemoryProviderSettings(config = mutableMapOf("jellyfin.serverUrl" to "http://10.0.0.2"))
        val cache = TwoLevelProviderCache(store = null)
        val providerManager = cachedManager(listOf(provider), settings, cache)

        assertEquals("Before", providerManager.search("before").last().results.single().title)
        settings.setConfigValue("jellyfin", "serverUrl", "http://10.0.0.3")
        provider.searchCalls = 0
        providerManager.search("before").last()

        assertEquals(1, provider.searchCalls)
    }

    // ---------------------------------------------------------------- synopsis of a listed title

    private val englishSynopsis = "A young boy joins the army after the giants destroy the wall of his home town."
    private val frenchSynopsis = "Un jeune garçon rejoint l’armée après que les géants ont détruit le mur de sa ville."

    private fun listed(provider: String, synopsis: String, language: String?) =
        movie(provider, "Heat").copy(synopsis = synopsis, synopsisLanguage = language)

    @Test
    fun `a listed title gets the app language synopsis of a source it does not come from`() = runTest {
        val own = FakeProvider("kitsu")
        val other = FakeProvider("tmdb", priority = 100, searchResults = listOf(listed("tmdb", frenchSynopsis, "fr")))
        val media = listed("kitsu", englishSynopsis, null)

        val result = manager(own, other).withLocalSynopsis(media)

        assertEquals(media.copy(synopsis = frenchSynopsis, synopsisLanguage = "fr"), result)
        assertEquals(0, own.searchCalls)
    }

    @Test
    fun `a synopsis already in the app language is not looked up`() = runTest {
        val other = FakeProvider("tmdb")
        val media = listed("kitsu", frenchSynopsis, null)

        assertEquals(media, manager(other).withLocalSynopsis(media))
        assertEquals(0, other.searchCalls)
    }

    @Test
    fun `another language or a slow source never replaces the synopsis`() = runTest {
        val english = FakeProvider("cinemeta", searchResults = listOf(listed("cinemeta", "Another English text.", "en")))
        val slow = FakeProvider("animesama", timeoutMillis = 45_000, searchResults = listOf(listed("animesama", frenchSynopsis, "fr")))
        val media = listed("kitsu", englishSynopsis, "en")

        assertEquals(media, manager(english, slow).withLocalSynopsis(media))
        assertEquals(0, slow.searchCalls)
    }

    @Test
    fun `answers are worked on in the work context, not on the caller's thread`() = runTest {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "work") }
        var thread = ""
        val provider = FakeProvider("a", searchResultsFor = { thread = Thread.currentThread().name; emptyList() })
        try {
            ProviderManager(
                providers = listOf(provider),
                settings = InMemoryProviderSettings(),
                cache = TwoLevelProviderCache(store = null),
                workContext = executor.asCoroutineDispatcher(),
            ).search("heat").last()
        } finally {
            executor.shutdown()
        }

        assertTrue(thread, thread.startsWith("work"))
    }
}
