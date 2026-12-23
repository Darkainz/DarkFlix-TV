package com.darkflix.tv.ui.home

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.FakeProvider
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.media
import com.darkflix.tv.ui.testLibrary
import com.darkflix.tv.ui.testManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val heat = media("a", "Heat")
    private val alien = media("a", "Alien")

    private fun provider() = FakeProvider("a").apply {
        catalogResult = { section ->
            when (section) {
                CatalogSection.TRENDING -> ProviderResult.Success(listOf(heat, alien))
                CatalogSection.MOVIES -> ProviderResult.Failure(ProviderError.Network())
                else -> ProviderResult.Success(emptyList())
            }
        }
    }

    @Test
    fun `rows load independently with content, error and empty states`() = runTest {
        val vm = HomeViewModel(testManager(provider()), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        val rows = vm.uiState.value.catalogRows.associate { it.section to it.state }
        assertEquals(UiState.Content(listOf(heat, alien)), rows[CatalogSection.TRENDING])
        assertTrue(rows[CatalogSection.MOVIES] is UiState.Error)
        assertEquals(UiState.Empty, rows[CatalogSection.SERIES])
        assertEquals(HomeViewModel.HOME_SECTIONS, vm.uiState.value.catalogRows.map { it.section })
        assertFalse(vm.uiState.value.isEverythingEmpty)
    }

    @Test
    fun `retry reloads only the failed row`() = runTest {
        val fake = provider()
        val vm = HomeViewModel(testManager(fake), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        fake.catalogResult = { ProviderResult.Success(listOf(alien)) }
        vm.retry(CatalogSection.MOVIES)
        runCurrent()

        val rows = vm.uiState.value.catalogRows.associate { it.section to it.state }
        assertEquals(UiState.Content(listOf(alien)), rows[CatalogSection.MOVIES])
        assertEquals(UiState.Content(listOf(heat, alien)), rows[CatalogSection.TRENDING])
    }

    @Test
    fun `no catalog source and empty library gives the configure-sources state`() = runTest {
        val searchOnly = FakeProvider("s", capabilities = setOf(ProviderCapability.SEARCH))
        val vm = HomeViewModel(testManager(searchOnly), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        assertTrue(vm.uiState.value.isEverythingEmpty)
        assertFalse(vm.uiState.value.hasCatalogSources)
    }

    @Test
    fun `hero follows the focused item after the debounce`() = runTest {
        val vm = HomeViewModel(testManager(provider()), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        assertEquals(heat, vm.uiState.value.hero?.media)

        vm.onItemFocused(alien)
        advanceTimeBy(HomeViewModel.HERO_DEBOUNCE_MILLIS - 50)
        assertEquals(heat, vm.uiState.value.hero?.media)
        advanceTimeBy(100)
        assertEquals(alien, vm.uiState.value.hero?.media)
    }

    @Test
    fun `hero does not rotate until the screen allows it`() = runTest {
        val vm = HomeViewModel(testManager(provider()), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS * 3)
        assertEquals(heat, vm.uiState.value.hero?.media)
    }

    @Test
    fun `hero rotates through the featured titles and wraps around`() = runTest {
        val vm = HomeViewModel(testManager(provider()), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        vm.setHeroRotationActive(true)
        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS - 100)
        assertEquals(heat, vm.uiState.value.hero?.media)
        advanceTimeBy(100 + HomeViewModel.HERO_DEBOUNCE_MILLIS + 1)
        assertEquals(alien, vm.uiState.value.hero?.media)
        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS)
        assertEquals(heat, vm.uiState.value.hero?.media)
        vm.setHeroRotationActive(false) // the loop never idles: stop it so runTest can finish
    }

    @Test
    fun `navigating in the banner restarts the rotation delay`() = runTest {
        val vm = HomeViewModel(testManager(provider()), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        vm.setHeroRotationActive(true)
        repeat(4) {
            advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS - 1_000)
            vm.onHeroInteraction()
        }
        advanceTimeBy(HomeViewModel.HERO_DEBOUNCE_MILLIS + 1)
        assertEquals(heat, vm.uiState.value.hero?.media)

        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS)
        assertEquals(alien, vm.uiState.value.hero?.media)
        vm.setHeroRotationActive(false)
    }

    @Test
    fun `rotation stops when the screen turns it off`() = runTest {
        val vm = HomeViewModel(testManager(provider()), testLibrary(), MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        vm.setHeroRotationActive(true)
        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS - 100)
        vm.setHeroRotationActive(false)
        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS * 3)
        assertEquals(heat, vm.uiState.value.hero?.media)
    }

    @Test
    fun `rotation keeps the resume progress of the titles being watched`() = runTest {
        val library = testLibrary()
        val show = media("a", "Show", type = MediaType.SERIES)
        library.saveProgress(show, null, com.darkflix.tv.ui.episode(2), positionMs = 60_000, durationMs = 1_200_000)
        val vm = HomeViewModel(testManager(provider()), library, MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        vm.setHeroRotationActive(true)
        // Show → Heat → Alien → back to Show, which must still offer "Reprendre".
        advanceTimeBy(HomeViewModel.HERO_ROTATION_MILLIS * 3 + HomeViewModel.HERO_DEBOUNCE_MILLIS + 1)
        assertEquals(show.id, vm.uiState.value.hero?.media?.id)
        assertTrue(vm.uiState.value.hero!!.playAction.isResume)
        vm.setHeroRotationActive(false)
    }

    @Test
    fun `continue watching and favorites come from the library`() = runTest {
        val library = testLibrary()
        val show = media("a", "Show", type = MediaType.SERIES)
        library.saveProgress(show, null, com.darkflix.tv.ui.episode(2), positionMs = 60_000, durationMs = 1_200_000)
        library.toggleFavorite(heat)
        val vm = HomeViewModel(testManager(provider()), library, MutableStateFlow(0))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        val continuing = vm.uiState.value.continueWatching as UiState.Content
        assertEquals(listOf(show.id), continuing.data.map { it.media.id })
        assertEquals(UiState.Content(listOf(heat)), vm.uiState.value.favorites)
        // The default hero is the title being watched, with a resume action.
        assertEquals(show.id, vm.uiState.value.hero?.media?.id)
        assertTrue(vm.uiState.value.hero!!.playAction.isResume)
    }
}
