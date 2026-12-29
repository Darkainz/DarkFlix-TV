package com.darkflix.tv.providers.bingebang

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.domain.model.TmdbEpisodeRange
import com.darkflix.tv.playback.EmbedLanguage
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderRegistry
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BingeBangProviderTest {

    @Test
    fun `exposes accurate provider metadata, capabilities and optional config fields`() {
        val provider = createProvider()
        assertEquals("bingebang", provider.info.id)
        assertEquals("BingeBang", provider.info.displayName)
        assertEquals(setOf(ProviderCapability.STREAMS), provider.info.capabilities)
        assertTrue(provider.info.enabledByDefault)
        assertNotNull(provider.info.descriptionKey)
        assertTrue(provider.info.configFields.isNotEmpty())
        assertTrue(provider.info.configFields.all { it.optional && it.labelKey != null && it.hintKey != null })
        assertEquals(
            setOf(
                MediaType.MOVIE,
                MediaType.SERIES,
                MediaType.ANIME,
                MediaType.CARTOON,
                MediaType.DOCUMENTARY,
            ),
            provider.info.supportedTypes,
        )
    }

    @Test
    fun `registry includes bingebang with unique provider ids`() {
        val providers = ProviderRegistry.create(
            ProviderContext(
                httpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                cache = EmptyCache(),
                settings = InMemoryProviderSettings(),
            ),
        )
        val ids = providers.map { it.info.id }
        assertTrue("bingebang" in ids)
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun `unsupported operations return Unsupported`() = runTest {
        val provider = createProvider()
        assertEquals(ProviderResult.Unsupported, provider.search("inception"))
        assertEquals(ProviderResult.Unsupported, provider.catalog(CatalogSection.TRENDING))
        assertEquals(ProviderResult.Unsupported, provider.details(ProviderRef("bingebang", "27205")))
        assertEquals(
            ProviderResult.Unsupported,
            provider.episodes(ProviderRef("bingebang", "1396"), Season("s1", 1, "S1", emptyList())),
        )
    }

    @Test
    fun `builds movie embed URL from TMDB external id and satisfies WebView policy`() = runTest {
        val provider = createProvider()
        val media = Media(
            id = "tmdb:movie:27205",
            title = "Inception",
            type = MediaType.MOVIE,
            externalIds = ExternalIds(tmdbId = "27205", imdbId = "tt1375666"),
        )

        val result = provider.streams(StreamRequest(media, ref = null))
        assertTrue(result is ProviderResult.Success)
        val source = (result as ProviderResult.Success).value.single()
        assertEquals("bingebang", source.providerId)
        assertEquals("movie-27205", source.id)
        assertEquals(StreamKind.WEB_EMBED, source.kind)
        assertTrue(source.isPlayable)
        assertNull(source.qualityLabel)
        assertNull(source.language)
        assertEquals(setOf("bingeapi.st"), source.navigationAllowedHosts)
        assertEquals(
            "https://bingeapi.st/embed/movie/27205?autoplay=1&theme=dark&title=0&episodes=0&next=0&autonext=0&pause_overlay=0&resume=0&right_click=0&sub_os=1",
            source.url,
        )
        assertTrue(StreamMedia.isAllowedEmbedSource(source.url, source.navigationAllowedHosts))
        assertEquals(setOf("bingeapi.st"), StreamMedia.embedNavigationHosts(source.url, source.navigationAllowedHosts))
        assertTrue(EmbedLanguage.supports(source.url))
        assertTrue(EmbedLanguage.apply(source.url, "fr").endsWith("&sub_os=1&sub_lang=fr"))
    }

    @Test
    fun `falls back to IMDb id when TMDB id is missing`() = runTest {
        val provider = createProvider()
        val media = Media(
            id = "imdb:tt0111161",
            title = "The Shawshank Redemption",
            type = MediaType.MOVIE,
            externalIds = ExternalIds(imdbId = "tt0111161"),
        )

        val result = provider.streams(StreamRequest(media, ref = null))
        val source = (result as ProviderResult.Success).value.single()
        assertEquals("movie-tt0111161", source.id)
        assertTrue(source.url.startsWith("https://bingeapi.st/embed/movie/tt0111161?"))
    }

    @Test
    fun `extracts TMDB id from canonical id or provider ref`() = runTest {
        val provider = createProvider()
        val fromCanonical = Media(id = "tmdb:movie:603", title = "The Matrix", type = MediaType.MOVIE)
        val fromRef = Media(
            id = "custom:matrix",
            title = "The Matrix",
            type = MediaType.MOVIE,
            sources = listOf(ProviderRef("tmdb", "movie:603")),
        )

        val s1 = (provider.streams(StreamRequest(fromCanonical, ref = null)) as ProviderResult.Success).value.single()
        val s2 = (provider.streams(StreamRequest(fromRef, ref = null)) as ProviderResult.Success).value.single()
        assertEquals("movie-603", s1.id)
        assertEquals("movie-603", s2.id)
    }

    @Test
    fun `builds TV embed URL using sourceSeasonNumber and tmdbEpisodeRanges`() = runTest {
        val provider = createProvider()
        val media = Media(
            id = "tmdb:tv:1396",
            title = "Breaking Bad",
            type = MediaType.SERIES,
            externalIds = ExternalIds(tmdbId = "1396"),
        )
        val season = Season(id = "s2", number = 1, title = "Saison 2", episodes = emptyList(), sourceSeasonNumber = 2)
        val episode = Episode(id = "e5", number = 5, title = "Épisode 5")

        val result = provider.streams(StreamRequest(media, ref = null, season = season, episode = episode))
        val source = (result as ProviderResult.Success).value.single()
        assertEquals("tv-1396-s2-e5", source.id)
        assertTrue(source.url.startsWith("https://bingeapi.st/embed/tv/1396/2/5?"))

        val anime = Media(
            id = "tmdb:tv:37854",
            title = "One Piece",
            type = MediaType.ANIME,
            externalIds = ExternalIds(tmdbId = "37854"),
        )
        val mappedSeason = Season(
            id = "s1",
            number = 1,
            title = "Saga",
            episodes = emptyList(),
            tmdbEpisodeRanges = listOf(TmdbEpisodeRange(firstEpisode = 62, lastEpisode = 77, tmdbSeason = 2, episodeOffset = -61)),
        )
        val mappedEpisode = Episode(id = "e65", number = 65, title = "Episode 65")
        val mappedSource = (
            provider.streams(StreamRequest(anime, ref = null, season = mappedSeason, episode = mappedEpisode))
                as ProviderResult.Success
            ).value.single()
        assertEquals("tv-37854-s2-e4", mappedSource.id)
        assertTrue(mappedSource.url.startsWith("https://bingeapi.st/embed/tv/37854/2/4?"))
    }

    @Test
    fun `supports anime, cartoons and documentaries when identifiers exist`() = runTest {
        val provider = createProvider()
        val anime = Media(
            id = "tmdb:tv:1429",
            title = "Attack on Titan",
            type = MediaType.ANIME,
            externalIds = ExternalIds(tmdbId = "1429"),
        )
        val docFilm = Media(
            id = "tmdb:movie:999",
            title = "Doc",
            type = MediaType.DOCUMENTARY,
            isFilm = true,
            externalIds = ExternalIds(tmdbId = "999"),
        )
        val cartoonFilmSeason = Media(
            id = "tmdb:tv:777",
            title = "Cartoon Special",
            type = MediaType.CARTOON,
            externalIds = ExternalIds(tmdbId = "777"),
        )

        val animeSource = (
            provider.streams(
                StreamRequest(
                    anime,
                    ref = null,
                    season = Season("s1", 1, "S1", emptyList()),
                    episode = Episode("e1", 1, "E1"),
                ),
            ) as ProviderResult.Success
            ).value.single()
        assertTrue(animeSource.url.startsWith("https://bingeapi.st/embed/tv/1429/1/1?"))

        val docSource = (provider.streams(StreamRequest(docFilm, ref = null)) as ProviderResult.Success).value.single()
        assertTrue(docSource.url.startsWith("https://bingeapi.st/embed/movie/999?"))

        val filmSeasonSource = (
            provider.streams(
                StreamRequest(
                    cartoonFilmSeason,
                    ref = null,
                    season = Season("f1", 1, "Film", emptyList(), contentType = "Film"),
                    episode = Episode("e1", 1, "Film"),
                ),
            ) as ProviderResult.Success
            ).value.single()
        assertTrue(filmSeasonSource.url.startsWith("https://bingeapi.st/embed/movie/777?"))
    }

    @Test
    fun `returns empty list when TV request lacks season or episode`() = runTest {
        val provider = createProvider()
        val series = Media(
            id = "tmdb:tv:1396",
            title = "Breaking Bad",
            type = MediaType.SERIES,
            externalIds = ExternalIds(tmdbId = "1396"),
        )

        val result = provider.streams(StreamRequest(series, ref = null))
        assertTrue(result is ProviderResult.Success)
        assertTrue((result as ProviderResult.Success).value.isEmpty())
    }

    @Test
    fun `rejects season 0 specials and invalid coordinates`() = runTest {
        val provider = createProvider()
        val series = Media(
            id = "tmdb:tv:1396",
            title = "Breaking Bad",
            type = MediaType.SERIES,
            externalIds = ExternalIds(tmdbId = "1396"),
        )

        val special = provider.streams(
            StreamRequest(
                series,
                ref = null,
                season = Season("s0", 0, "Specials", emptyList()),
                episode = Episode("e1", 1, "Special"),
            ),
        )
        assertTrue((special as ProviderResult.Failure).error is ProviderError.NotFound)

        val badEpisode = provider.streams(
            StreamRequest(
                series,
                ref = null,
                season = Season("s1", 1, "S1", emptyList()),
                episode = Episode("e0", 0, "Zero"),
            ),
        )
        assertTrue((badEpisode as ProviderResult.Failure).error is ProviderError.NotFound)

        val negativeSeason = provider.streams(
            StreamRequest(
                series,
                ref = null,
                season = Season("s-1", -1, "Bad", emptyList()),
                episode = Episode("e1", 1, "E1"),
            ),
        )
        assertTrue((negativeSeason as ProviderResult.Failure).error is ProviderError.NotFound)
    }

    @Test
    fun `returns NotFound when TMDB and IMDb identifiers are absent or malformed`() = runTest {
        val provider = createProvider()
        val missing = Media(id = "kitsu:42765", title = "Anime", type = MediaType.ANIME)
        val malformed = Media(
            id = "custom:1",
            title = "Bad",
            type = MediaType.MOVIE,
            externalIds = ExternalIds(tmdbId = "0", imdbId = "https://evil.test/tt123456"),
        )

        assertTrue((provider.streams(StreamRequest(missing, ref = null)) as ProviderResult.Failure).error is ProviderError.NotFound)
        assertTrue((provider.streams(StreamRequest(malformed, ref = null)) as ProviderResult.Failure).error is ProviderError.NotFound)
    }

    @Test
    fun `supports validated custom embed base URL, EmbedLanguage sub_lang and server priority list`() = runTest {
        val settings = InMemoryProviderSettings(
            config = mutableMapOf(
                "bingebang.embedBaseUrl" to "https://mirror.bingeapi.example/",
                "bingebang.servers" to " 87, 88, 80 ",
            ),
        )
        val provider = createProvider(settings)
        val media = Media(id = "tmdb:movie:27205", title = "Inception", type = MediaType.MOVIE)

        val source = (provider.streams(StreamRequest(media, ref = null)) as ProviderResult.Success).value.single()
        assertEquals(setOf("mirror.bingeapi.example"), source.navigationAllowedHosts)
        assertTrue(source.url.startsWith("https://mirror.bingeapi.example/embed/movie/27205?"))
        assertTrue(source.url.endsWith("&servers=87,88,80"))
        assertTrue(StreamMedia.isAllowedEmbedSource(source.url, source.navigationAllowedHosts))
        assertTrue(EmbedLanguage.supports(source.url))
        assertTrue(EmbedLanguage.apply(source.url, "fr").endsWith("&sub_lang=fr"))
    }

    @Test
    fun `rejects invalid embed base URLs and server lists including zero`() = runTest {
        val invalidUrls = listOf(
            "http://bingeapi.st",
            "https://user:pass@bingeapi.st",
            "https://bingeapi.st:8443",
            "https://bingeapi.st/extra",
            "https://bingeapi.st?x=1",
            "https://bingeapi.st#frag",
            "not-a-url",
        )
        val media = Media(id = "tmdb:movie:27205", title = "Inception", type = MediaType.MOVIE)
        invalidUrls.forEach { badUrl ->
            val settings = InMemoryProviderSettings(config = mutableMapOf("bingebang.embedBaseUrl" to badUrl))
            val result = createProvider(settings).streams(StreamRequest(media, ref = null))
            assertTrue("Expected NotConfigured for $badUrl", (result as ProviderResult.Failure).error is ProviderError.NotConfigured)
        }

        val badServers = listOf("0", "0,87", "87,0", "87,abc", "87&autoplay=0", ",", "-1")
        badServers.forEach { bad ->
            val settings = InMemoryProviderSettings(config = mutableMapOf("bingebang.servers" to bad))
            val result = createProvider(settings).streams(StreamRequest(media, ref = null))
            assertTrue("Expected NotConfigured for servers=$bad", (result as ProviderResult.Failure).error is ProviderError.NotConfigured)
        }
    }

    @Test
    fun `integrates cleanly with ProviderManager alongside other providers`() = runTest {
        val settings = InMemoryProviderSettings()
        val otherProvider = object : MediaProvider {
            override val info = ProviderInfo(
                id = "other",
                displayName = "Other",
                capabilities = setOf(ProviderCapability.STREAMS),
                supportedTypes = setOf(MediaType.MOVIE),
            )

            override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> =
                ProviderResult.Success(
                    listOf(StreamSource("other", "1", "Other HLS", "https://example.test/a.m3u8", StreamKind.HLS)),
                )
        }
        val manager = ProviderManager(
            providers = listOf(otherProvider, createProvider(settings)),
            settings = settings,
            cache = TwoLevelProviderCache(store = null),
        )
        val media = Media(id = "tmdb:movie:27205", title = "Inception", type = MediaType.MOVIE)

        val enabledProgress = manager.streams(media).last()
        assertTrue(enabledProgress.done)
        assertEquals(setOf("other", "bingebang"), enabledProgress.sources.map { it.providerId }.toSet())
        assertTrue(enabledProgress.failures.isEmpty())

        manager.setEnabled("bingebang", false)
        assertFalse(manager.isEnabled("bingebang"))
        val disabledProgress = manager.streams(media).last()
        assertEquals(setOf("other"), disabledProgress.sources.map { it.providerId }.toSet())
    }

    private fun createProvider(settings: InMemoryProviderSettings = InMemoryProviderSettings()): BingeBangProvider =
        BingeBangProvider(
            ProviderContext(
                httpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                cache = EmptyCache(),
                settings = settings,
            ),
        )

    private class EmptyCache : ProviderCache {
        override suspend fun get(key: String): String? = null
        override suspend fun put(key: String, value: String, ttlMillis: Long) = Unit
        override suspend fun remove(key: String) = Unit
        override suspend fun clear() = Unit
    }
}
