package com.darkflix.tv.ui.search

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.FakeLibraryDao
import com.darkflix.tv.ui.FakeProvider
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.media
import com.darkflix.tv.ui.testLibrary
import com.darkflix.tv.ui.testManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SearchViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val fast = FakeProvider("a", displayName = "Alpha").apply {
        searchResult = { _, _ -> ProviderResult.Success(listOf(media("a", "Heat"))) }
    }
    private val slow = FakeProvider("b", displayName = "Beta").apply {
        searchDelay = 1_000
        searchResult = { _, _ -> ProviderResult.Success(listOf(media("b", "Heat"), media("b", "Heat Wave"))) }
    }

    @Test
    fun `query shorter than two characters stays idle and asks no provider`() = runTest {
        val vm = SearchViewModel(testManager(fast), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("h")
        advanceUntilIdle()

        assertEquals(SearchPhase.Idle, vm.uiState.value.phase)
        assertTrue(fast.searchedTypes.isEmpty())
    }

    @Test
    fun `results are debounced then arrive progressively with source names`() = runTest {
        val vm = SearchViewModel(testManager(fast, slow), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("he")
        vm.onQueryChange("heat")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS - 10)
        assertEquals(SearchPhase.Idle, vm.uiState.value.phase)

        advanceTimeBy(20)
        runCurrent()
        assertEquals(SearchPhase.Searching(total = 2, pending = 1), vm.uiState.value.phase)
        assertEquals(listOf("Heat"), vm.uiState.value.results.map { it.media.title })
        assertEquals(1, fast.searchedTypes.size) // debounced: "he" was never sent

        advanceUntilIdle()
        val done = vm.uiState.value
        assertEquals(SearchPhase.Done, done.phase)
        assertEquals(listOf("Heat", "Heat Wave"), done.results.map { it.media.title })
        assertEquals(listOf("Alpha", "Beta"), done.results.first().sourceNames.sorted())
    }

    @Test
    fun `type filter is passed to the providers`() = runTest {
        val vm = SearchViewModel(testManager(fast), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onFilterChange(SearchFilter.DOCUMENTARIES)
        vm.onQueryChange("planet")
        advanceUntilIdle()

        assertEquals(setOf(MediaType.DOCUMENTARY), fast.searchedTypes.last())
    }

    @Test
    fun `a failing source is reported without hiding the others`() = runTest {
        val broken = FakeProvider("b", displayName = "Beta").apply {
            searchResult = { _, _ -> ProviderResult.Failure(ProviderError.Network()) }
        }
        val vm = SearchViewModel(testManager(fast, broken), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onQueryChange("heat")
        advanceUntilIdle()

        assertEquals(listOf("Heat"), vm.uiState.value.results.map { it.media.title })
        assertEquals(listOf("Beta : Connexion impossible."), vm.uiState.value.failureNotes)
    }

    @Test
    fun `opening a result records the query and registers the title`() = runTest {
        val dao = FakeLibraryDao()
        val library = testLibrary(dao)
        val vm = SearchViewModel(testManager(fast), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        val heat = media("a", "Heat")
        var navigated = false

        vm.onQueryChange("heat")
        advanceUntilIdle()
        vm.open(heat) { navigated = true }
        advanceUntilIdle()

        assertTrue(navigated)
        assertEquals(heat, library.media(heat.id))
        assertEquals(listOf("heat"), library.recentSearches().first())
        assertEquals(listOf("heat"), vm.uiState.value.recentSearches)
    }

    @Test
    fun `searching label counts sources and answers`() {
        assertEquals("Recherche sur 3 sources…", searchingLabel(SearchPhase.Searching(total = 3, pending = 3), 0))
        assertEquals(
            "Recherche sur 3 sources… (1/3 ont répondu, 4 résultats)",
            searchingLabel(SearchPhase.Searching(total = 3, pending = 2), 4),
        )
    }
}
