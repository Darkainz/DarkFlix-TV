package com.darkflix.tv.playback

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.local.FavoriteEntity
import com.darkflix.tv.data.local.LibraryDao
import com.darkflix.tv.data.local.MediaSnapshotEntity
import com.darkflix.tv.data.local.RecentlyViewedEntity
import com.darkflix.tv.data.local.SearchHistoryEntity
import com.darkflix.tv.data.local.WatchProgressEntity
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.ui.player.SourcesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourcesViewModelTest {
    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val movie = Media(
        id = "tmdb:movie:7",
        title = "Film",
        type = MediaType.MOVIE,
        sources = listOf(ProviderRef("a", "item-a"), ProviderRef("b", "item-b")),
    )

    @Test
    fun `groups sources by provider, offers resume and opens a session with alternatives`() = runTest(dispatcher) {
        val dao = FakeLibraryDao()
        val library = LibraryRepository(dao)
        library.remember(movie)
        library.saveProgress(movie, null, null, positionMs = 754_000L, durationMs = 6_000_000L)
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = { listOf(source("a", "a-720", language = "fr", quality = "720p")) }),
            FakeStreamProvider(
                "b",
                streamDelay = 100,
                streamsFor = {
                    listOf(
                        source("b", "b-embed", language = "fr", kind = StreamKind.WEB_EMBED),
                        source("b", "b-1080", language = "fr", quality = "1080p"),
                    )
                },
            ),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(movie.id, null, null, manager, library, sessions, preferredLanguage = { "fr" })

        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(listOf("b", "a"), state.groups.map { it.providerId })
        assertEquals(listOf("b-1080", "b-embed"), state.groups.first().sources.map { it.id })
        assertEquals(754_000L, state.progress?.resumePositionMs)
        assertTrue(!state.searching && !state.isEmpty)

        viewModel.select(state.allSources.first())
        advanceUntilIdle()
        val key = viewModel.state.value.playSessionKey
        assertNotNull(key)
        val request = sessions.get(key!!)
        assertNotNull(request)
        request!!
        assertEquals("b-1080", request.source.id)
        assertTrue(request.source.url.endsWith("?resolved"))
        assertEquals(listOf("b-embed", "a-720"), request.alternatives.map { it.id })
        assertEquals(754_000L, request.startPositionMs)

        viewModel.onPlayHandled()
        assertNull(viewModel.state.value.playSessionKey)
    }

    @Test
    fun `restart starts at zero and a failed resolution is reported`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        library.saveProgress(movie, null, null, positionMs = 600_000L, durationMs = 6_000_000L)
        val manager = managerOf(
            FakeStreamProvider("a", failResolve = setOf("bad"), streamsFor = { listOf(source("a", "bad"), source("a", "good")) }),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(movie.id, null, null, manager, library, sessions, preferredLanguage = { null })
        advanceUntilIdle()

        viewModel.select(viewModel.state.value.allSources.first { it.id == "bad" })
        advanceUntilIdle()
        assertEquals("bad : Lien expiré.", viewModel.state.value.resolveError)
        assertNull(viewModel.state.value.playSessionKey)

        viewModel.setResume(false)
        viewModel.select(viewModel.state.value.allSources.first { it.id == "good" })
        advanceUntilIdle()
        val request = sessions.get(viewModel.state.value.playSessionKey!!)!!
        assertEquals(0L, request.startPositionMs)
    }

    @Test
    fun `unavailable source stays visible but cannot be selected or offered as fallback`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val unavailable = source("a", "route-missing").copy(
            url = "",
            unavailabilityReason = "Configurez un jeton TMDB.",
        )
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = { listOf(unavailable) }),
            FakeStreamProvider("b", streamsFor = { listOf(source("b", "available")) }),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(movie.id, null, null, manager, library, sessions, preferredLanguage = { null })
        advanceUntilIdle()

        assertEquals(listOf("available", "route-missing"), viewModel.state.value.allSources.map { it.id })
        viewModel.select(unavailable)
        advanceUntilIdle()
        assertNull(viewModel.state.value.playSessionKey)

        viewModel.select(viewModel.state.value.allSources.first { it.id == "available" })
        advanceUntilIdle()
        val request = sessions.get(viewModel.state.value.playSessionKey!!)!!
        assertEquals(emptyList<String>(), request.alternatives.map { it.id })
    }

    @Test
    fun `automatic pick of a provider stays within it and tries three players at most`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider(
                "a",
                failResolve = setOf("a-1080", "b1", "b2", "b3"),
                streamsFor = {
                    listOf(
                        source("a", "a-1080", language = "fr", quality = "1080p"),
                        source("a", "a-720", language = "fr", quality = "720p"),
                        source("a", "a-4k", language = "fr", quality = "4K"),
                    )
                },
            ),
            FakeStreamProvider(
                "b",
                failResolve = setOf("b1", "b2", "b3"),
                streamsFor = { listOf(source("b", "b1"), source("b", "b2"), source("b", "b3"), source("b", "b4")) },
            ),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(
            movie.id, null, null, manager, library, sessions, preferredLanguage = { "fr" }, maxHeight = { 1080 },
        )
        advanceUntilIdle()
        val group = viewModel.state.value.groups.first { it.providerId == "a" }
        assertEquals("a-1080", group.auto?.id)
        assertEquals(PickReason.QUALITY, group.reason)

        // All three of "b" that are tried fail: the fourth is not, and no other provider takes over.
        viewModel.selectProviderAuto("b")
        advanceUntilIdle()
        assertNull(viewModel.state.value.playSessionKey)
        assertNull(viewModel.state.value.resolvingKey)
        assertNotNull(viewModel.state.value.resolveError)

        viewModel.selectProviderAuto("a")
        advanceUntilIdle()
        val request = sessions.get(viewModel.state.value.playSessionKey!!)!!
        assertEquals("a-720", request.source.id)
        // The viewer chose a provider: the player does not leave it by itself.
        assertEquals(false, request.auto)
        assertTrue(request.alternatives.none { it.id == "a-1080" })
    }

    @Test
    fun `a source this device cannot play is never picked automatically`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider(
                "a",
                streamsFor = {
                    listOf(
                        source("a", "dash", language = "fr", quality = "1080p", kind = StreamKind.DASH),
                        source("a", "hls", language = "fr", quality = "720p"),
                    )
                },
            ),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(
            movie.id, null, null, manager, library, sessions, preferredLanguage = { "fr" },
            supports = { it.kind != StreamKind.DASH },
        )
        advanceUntilIdle()
        assertEquals("hls", viewModel.state.value.groups.single().auto?.id)

        viewModel.playAuto()
        advanceUntilIdle()
        assertEquals("hls", sessions.get(viewModel.state.value.playSessionKey!!)!!.source.id)
        viewModel.onPlayHandled()

        viewModel.selectProviderAuto("a")
        advanceUntilIdle()
        assertEquals("hls", sessions.get(viewModel.state.value.playSessionKey!!)!!.source.id)
    }

    private fun TestScope.picker(vararg providers: FakeStreamProvider, sessions: PlaybackSessionStore = PlaybackSessionStore()): SourcesViewModel {
        val library = LibraryRepository(FakeLibraryDao())
        launch { library.remember(movie) }
        runCurrent()
        return SourcesViewModel(movie.id, null, null, managerOf(*providers), library, sessions, preferredLanguage = { "fr" })
    }

    @Test
    fun `manual verification opens on selection but is excluded from automatic playback and alternatives`() = runTest(dispatcher) {
        val manual = source("a", "manual", quality = "1080p").behindCheck()
        val regular = source("a", "regular", quality = "720p").copy(resolverKey = null)
        val sessions = PlaybackSessionStore()
        val viewModel = picker(FakeStreamProvider("a", streamsFor = { listOf(manual, regular) }), sessions = sessions)
        advanceUntilIdle()

        assertEquals("regular", viewModel.state.value.groups.single().auto?.id)
        viewModel.select(manual)
        // Looking up what the check needs takes a moment, and can be cancelled like any preparation.
        assertEquals(manual.key, viewModel.state.value.resolvingKey)
        advanceUntilIdle()
        val asked = viewModel.state.value.verificationSource
        assertEquals("manual", asked?.id)
        assertEquals("https://portal.example/key.js", asked?.manualVerification?.siteKeyModuleUrl)
        assertNull(viewModel.state.value.resolvingKey)
        assertNull(viewModel.state.value.playSessionKey)
        viewModel.cancelVerification()

        viewModel.playAuto()
        advanceUntilIdle()
        val request = sessions.get(viewModel.state.value.playSessionKey!!)!!
        assertEquals("regular", request.source.id)
        assertTrue(request.alternatives.none { it.manualVerification != null })
    }

    @Test
    fun `a check that cannot be prepared is reported, and a refused one is offered again`() = runTest(dispatcher) {
        val closed = source("a", "closed").behindCheck()
        val open = source("a", "open").behindCheck()
        val sessions = PlaybackSessionStore()
        val viewModel = picker(
            FakeStreamProvider("a", failResolve = setOf("closed"), streamsFor = { listOf(closed, open) }),
            sessions = sessions,
        )
        advanceUntilIdle()

        viewModel.select(closed)
        advanceUntilIdle()
        assertNull(viewModel.state.value.verificationSource)
        assertNull(viewModel.state.value.resolvingKey)
        assertTrue(viewModel.state.value.resolveError.orEmpty().contains("Portail injoignable."))

        viewModel.select(open)
        advanceUntilIdle()
        viewModel.resolveAfterVerification("refused")
        advanceUntilIdle()
        assertEquals("open", viewModel.state.value.verificationSource?.id)
        assertTrue(viewModel.state.value.resolveError.orEmpty().contains("Refusé."))

        viewModel.retryVerification()
        assertNull(viewModel.state.value.verificationSource)
        advanceUntilIdle()
        assertEquals("open", viewModel.state.value.verificationSource?.id)
        assertNull(viewModel.state.value.resolveError)

        viewModel.resolveAfterVerification("token")
        advanceUntilIdle()
        assertTrue(sessions.get(viewModel.state.value.playSessionKey!!)!!.source.url.endsWith("?verified"))
    }

    @Test
    fun `automatic playback waits for a source that needs no check`() = runTest(dispatcher) {
        val sessions = PlaybackSessionStore()
        val viewModel = picker(
            FakeStreamProvider("a", streamsFor = { listOf(source("a", "manual").behindCheck()) }),
            // Longer than what the search is given once something can be played.
            FakeStreamProvider("b", streamDelay = 10_000, streamsFor = { listOf(source("b", "late")) }),
            sessions = sessions,
        )
        runCurrent()
        assertEquals(1, viewModel.state.value.allSources.size)

        viewModel.playAuto()
        advanceUntilIdle()

        assertNull(viewModel.state.value.resolveError)
        assertEquals("late", sessions.get(viewModel.state.value.playSessionKey!!)!!.source.id)
    }

    @Test
    fun `no provider and unknown title are reported`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val empty = SourcesViewModel(movie.id, null, null, managerOf(), library, PlaybackSessionStore(), preferredLanguage = { null })
        val unknown = SourcesViewModel("tmdb:movie:404", null, null, managerOf(), library, PlaybackSessionStore(), preferredLanguage = { null })
        advanceUntilIdle()

        assertTrue(empty.state.value.isEmpty)
        assertNotNull(unknown.state.value.targetError)
    }
}
