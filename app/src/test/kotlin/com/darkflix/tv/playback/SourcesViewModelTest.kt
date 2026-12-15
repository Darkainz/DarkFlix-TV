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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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

/** In-memory [LibraryDao] covering what the source picker uses. */
internal class FakeLibraryDao : LibraryDao {
    private val snapshots = mutableMapOf<String, String>()
    private val progressRows = MutableStateFlow<Map<String, WatchProgressEntity>>(emptyMap())
    val viewed = mutableListOf<String>()

    override suspend fun upsertSnapshot(item: MediaSnapshotEntity) {
        snapshots[item.mediaId] = item.payload
    }

    override suspend fun snapshot(mediaId: String): String? = snapshots[mediaId]
    override suspend fun snapshots(mediaIds: List<String>): List<String> = mediaIds.mapNotNull(snapshots::get)
    override fun favoritePayloads(): Flow<List<String>> = flowOf(emptyList())
    override fun favoriteIds(): Flow<List<String>> = flowOf(emptyList())
    override suspend fun setFavorite(item: FavoriteEntity) = Unit
    override suspend fun removeFavorite(mediaId: String) = Unit
    override suspend fun isFavorite(mediaId: String): Boolean = false

    override suspend fun markViewed(item: RecentlyViewedEntity) {
        viewed += item.mediaId
    }

    override fun recentlyViewedPayloads(limit: Int): Flow<List<String>> = flowOf(emptyList())
    override suspend fun clearRecentlyViewed() = Unit

    override suspend fun upsertProgress(item: WatchProgressEntity) {
        progressRows.value = progressRows.value + (item.key to item)
    }

    override suspend fun progress(key: String): WatchProgressEntity? = progressRows.value[key]
    override fun progressForMedia(mediaId: String): Flow<List<WatchProgressEntity>> = flowOf(emptyList())
    override fun latestProgressPerMedia(limit: Int): Flow<List<WatchProgressEntity>> = flowOf(emptyList())
    override suspend fun clearProgressForMedia(mediaId: String) = Unit
    override suspend fun clearProgress() = Unit
    override suspend fun recordSearch(item: SearchHistoryEntity) = Unit
    override fun recentSearches(limit: Int): Flow<List<String>> = flowOf(emptyList())
    override suspend fun clearSearchHistory() = Unit
}
