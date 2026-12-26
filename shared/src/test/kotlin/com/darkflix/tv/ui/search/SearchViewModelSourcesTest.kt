package com.darkflix.tv.ui.search

import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.FakeProvider
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.media
import com.darkflix.tv.ui.testLibrary
import com.darkflix.tv.ui.testManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelSourcesTest {
    @get:Rule val main = MainDispatcherRule()

    /** Search provider that records which queries were cancelled, and can be held open per query. */
    private class HoldingProvider(id: String, private val heldQuery: String) : MediaProvider {
        override val info = ProviderInfo(
            id = id,
            displayName = id.uppercase(),
            capabilities = setOf(ProviderCapability.SEARCH),
            supportedTypes = MediaType.entries.toSet(),
        )
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val heldStarted = CompletableDeferred<Unit>()

        override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
            started += query
            if (query == heldQuery) {
                heldStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled += query
                }
            }
            return ProviderResult.Success(listOf(media(info.id, "Result for $query")))
        }
    }

    private fun typed(provider: String, id: String, type: MediaType, tmdbId: String, isFilm: Boolean) = Media(
        id = id,
        title = "Same",
        type = type,
        releaseYear = 2020,
        externalIds = ExternalIds(tmdbId = tmdbId),
        sources = listOf(ProviderRef(provider, id)),
        isFilm = isFilm,
    )

    @Test
    fun `a new query cancels the in-flight search and the old one never shows up`() = runTest {
        val provider = HoldingProvider("a", heldQuery = "old title")
        val vm = SearchViewModel(testManager(provider), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("old title")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS + 10)
        runCurrent()
        assertTrue(provider.heldStarted.isCompleted)
        assertTrue(vm.uiState.value.phase is SearchPhase.Searching)

        vm.onQueryChange("new title")
        advanceUntilIdle()

        assertEquals(listOf("old title"), provider.cancelled)
        assertEquals(listOf("old title", "new title"), provider.started)
        assertEquals(SearchPhase.Done, vm.uiState.value.phase)
        assertEquals(listOf("Result for new title"), vm.uiState.value.results.map { it.media.title })
    }

    @Test
    fun `changing the filter also cancels the previous search`() = runTest {
        val provider = HoldingProvider("a", heldQuery = "held")
        val vm = SearchViewModel(testManager(provider), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("held")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS + 10)
        runCurrent()
        vm.onFilterChange(SearchFilter.MOVIES)
        advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS + 10)
        runCurrent()

        assertEquals(listOf("held"), provider.cancelled)
        assertEquals(listOf("held", "held"), provider.started)
    }

    @Test
    fun `an authentication failure is a separate note naming the source and other results stay visible`() = runTest {
        val tmdb = FakeProvider("tmdb", displayName = "TMDB").apply {
            searchResult = { _, _ -> ProviderResult.Failure(ProviderError.Unauthorized()) }
        }
        val kitsu = FakeProvider("kitsu", displayName = "Kitsu").apply {
            searchResult = { _, _ -> ProviderResult.Success(listOf(media("kitsu", "Blue Lock", MediaType.ANIME))) }
        }
        val archive = FakeProvider("archive", displayName = "Archive").apply {
            searchResult = { _, _ -> ProviderResult.Failure(ProviderError.Network()) }
        }
        val vm = SearchViewModel(testManager(tmdb, kitsu, archive), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("blue lock")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(listOf("Blue Lock"), state.results.map { it.media.title })
        assertEquals(
            listOf("TMDB : jeton refusé ou invalide — vérifiez la configuration dans Réglages."),
            state.authNotes,
        )
        assertEquals(listOf("Archive : Connexion impossible."), state.failureNotes)
    }

    @Test
    fun `unauthorized note wording follows the error and never carries more than its message`() {
        assertEquals(
            "Jellyfin : clé d’API refusée ou invalide — vérifiez la configuration dans Réglages.",
            unauthorizedNote("Jellyfin", ProviderError.Unauthorized("Clé d’API refusée ou invalide.")),
        )
        assertEquals(
            "TMDB : jeton refusé ou invalide — vérifiez la configuration dans Réglages.",
            unauthorizedNote("TMDB", ProviderError.Unauthorized()),
        )
    }

    @Test
    fun `no authentication note when every source answers`() = runTest {
        val ok = FakeProvider("a", displayName = "Alpha").apply {
            searchResult = { _, _ -> ProviderResult.Success(listOf(media("a", "Heat"))) }
        }
        val vm = SearchViewModel(testManager(ok), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("heat")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.authNotes.isEmpty())
        assertFalse(vm.uiState.value.isEmpty)
    }

    @Test
    fun `a movie and a series sharing a tmdb number stay apart while duplicates of one type merge`() = runTest {
        val tmdb = FakeProvider("tmdb", displayName = "TMDB").apply {
            searchResult = { _, _ ->
                ProviderResult.Success(
                    listOf(
                        typed("tmdb", "tmdb:movie:77", MediaType.MOVIE, "77", isFilm = true),
                        typed("tmdb", "tmdb:tv:77", MediaType.SERIES, "77", isFilm = false),
                    ),
                )
            }
        }
        val other = FakeProvider("other", displayName = "Autre").apply {
            searchResult = { _, _ ->
                ProviderResult.Success(listOf(typed("other", "other:film", MediaType.MOVIE, "77", isFilm = true)))
            }
        }
        val vm = SearchViewModel(testManager(tmdb, other), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("same")
        advanceUntilIdle()

        val results = vm.uiState.value.results
        assertEquals(2, results.size)
        assertEquals(setOf("tmdb:movie:77", "tmdb:tv:77"), results.map { it.media.id }.toSet())
        val movie = results.first { it.media.id == "tmdb:movie:77" }
        assertEquals(setOf("TMDB", "Autre"), movie.sourceNames.toSet())
    }
}
