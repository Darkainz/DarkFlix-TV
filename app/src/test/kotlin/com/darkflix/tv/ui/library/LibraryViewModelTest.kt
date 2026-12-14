package com.darkflix.tv.ui.library

import com.darkflix.tv.LibraryTab
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.media
import com.darkflix.tv.ui.testLibrary
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `tabs expose favorites, progress and recently viewed`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        val alien = media("a", "Alien")
        library.toggleFavorite(heat)
        library.markViewed(alien)
        library.saveProgress(alien, null, null, positionMs = 60_000, durationMs = 6_000_000)
        val vm = LibraryViewModel(LibraryTab.HISTORY, library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(LibraryTab.HISTORY, state.tab)
        assertEquals(UiState.Content(listOf(heat)), state.favorites)
        assertEquals(UiState.Content(listOf(alien)), state.recentlyViewed)
        assertEquals(listOf(alien.id), (state.continueWatching as UiState.Content).data.map { it.media.id })
        assertEquals(listOf(alien.id), (state.history as UiState.Content).data.map { it.media.id })

        vm.selectTab(LibraryTab.FAVORITES)
        assertEquals(LibraryTab.FAVORITES, vm.uiState.value.tab)
    }

    @Test
    fun `remove favorite is idempotent and clear history empties both progress tabs`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.toggleFavorite(heat)
        library.saveProgress(heat, null, null, positionMs = 60_000, durationMs = 6_000_000)
        val vm = LibraryViewModel(LibraryTab.FAVORITES, library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.removeFavorite(heat)
        vm.removeFavorite(heat)
        advanceUntilIdle()
        assertEquals(UiState.Empty, vm.uiState.value.favorites)

        vm.clearHistory()
        advanceUntilIdle()
        assertEquals(UiState.Empty, vm.uiState.value.history)
        assertEquals(UiState.Empty, vm.uiState.value.continueWatching)
    }
}
