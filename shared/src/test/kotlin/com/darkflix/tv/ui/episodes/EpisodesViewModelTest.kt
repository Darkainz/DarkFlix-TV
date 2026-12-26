package com.darkflix.tv.ui.episodes

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.FakeProvider
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.episode
import com.darkflix.tv.ui.media
import com.darkflix.tv.ui.season
import com.darkflix.tv.ui.testLibrary
import com.darkflix.tv.ui.testManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EpisodesViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val specials = season(0)
    private val s1 = season(1)
    private val s2 = season(2)
    private val show = media("a", "Show", type = MediaType.SERIES, seasons = listOf(specials, s1, s2))

    private fun provider() = FakeProvider("a").apply {
        episodesResult = { season -> ProviderResult.Success((1..3).map { episode(it, season.number) }) }
    }

    @Test
    fun `opens the first regular season and focuses the next episode to watch`() = runTest {
        val library = testLibrary()
        library.remember(show)
        library.saveProgress(show, s1, episode(1), positionMs = 1_480_000, durationMs = 1_500_000)
        val vm = EpisodesViewModel(show.id, null, testManager(provider()), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(s1.id, state.selectedSeasonId)
        assertEquals(listOf(1, 2, 3), (state.selectedEpisodes as UiState.Content).data.map { it.number })
        assertEquals("s1e2", state.nextEpisodeId)
    }

    @Test
    fun `initial season comes from the route and seasons load on demand once`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider()
        val vm = EpisodesViewModel(show.id, s2.id, testManager(fake), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(s2.id, vm.uiState.value.selectedSeasonId)
        assertEquals(1, fake.episodesCalls)

        vm.selectSeason(s1.id)
        advanceUntilIdle()
        vm.selectSeason(s2.id)
        advanceUntilIdle()

        assertEquals(2, fake.episodesCalls)
        // Loaded episodes are written back so the source picker can find them by id.
        val remembered = library.media(show.id)!!
        assertEquals(3, remembered.seasons.first { it.id == s1.id }.episodes.size)
        assertEquals(3, remembered.seasons.first { it.id == s2.id }.episodes.size)
    }

    @Test
    fun `a failing season shows an error that retry clears`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = FakeProvider("a").apply { episodesResult = { ProviderResult.Failure(ProviderError.Timeout()) } }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(UiState.Error("La source ne répond pas."), vm.uiState.value.selectedEpisodes)

        fake.episodesResult = { ProviderResult.Success(listOf(episode(1))) }
        vm.retrySeason()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.selectedEpisodes is UiState.Content)
    }

    @Test
    fun `title restored without seasons asks the providers for them`() = runTest {
        val library = testLibrary()
        val shallow = show.copy(seasons = emptyList())
        library.remember(shallow)
        val fake = provider().apply { detailsResult = { ProviderResult.Success(show) } }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(listOf(specials.id, s1.id, s2.id), vm.uiState.value.seasons.map { it.id })
        assertEquals(s1.id, vm.uiState.value.selectedSeasonId)
    }

    @Test
    fun `labels`() {
        assertEquals("Saison 2", seasonLabel(s2.copy(title = "")))
        assertEquals("Épisodes spéciaux", seasonLabel(specials.copy(title = "")))
        assertEquals("Épisode 4", episodeTitle(episode(4)))
        assertEquals("4. Le retour", episodeTitle(episode(4).copy(title = "Le retour")))
    }
}
