package com.darkflix.tv.ui.details

import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.FakeLibraryDao
import com.darkflix.tv.ui.FakeProvider
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.components.PlayTarget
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DetailsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `unknown id gives an error state`() = runTest {
        val vm = DetailsViewModel("missing", testManager(FakeProvider("a")), testLibrary())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(UiState.Error(DetailsViewModel.MISSING_MESSAGE), vm.uiState.value.media)
        assertNull(vm.uiState.value.playAction)
    }

    @Test
    fun `title is marked viewed even when the providers fail`() = runTest {
        val dao = FakeLibraryDao()
        val library = testLibrary(dao)
        val heat = media("a", "Heat")
        library.remember(heat)
        val failing = FakeProvider("a").apply { detailsResult = { ProviderResult.Failure(ProviderError.Network()) } }
        val vm = DetailsViewModel(heat.id, testManager(failing), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        assertTrue(heat.id in dao.viewedIds)
        assertEquals(UiState.Content(heat), vm.uiState.value.media)
        assertEquals("Informations incomplètes : Connexion impossible.", vm.uiState.value.metadataNote)
        assertFalse(vm.uiState.value.refreshing)
    }

    @Test
    fun `provider details replace the snapshot and are remembered`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val rich = heat.copy(synopsis = "Un braqueur et un flic.", cast = listOf(CastMember("Al Pacino", "Vincent Hanna")))
        val provider = FakeProvider("a", displayName = "Alpha").apply { detailsResult = { ProviderResult.Success(rich) } }
        val vm = DetailsViewModel(heat.id, testManager(provider), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        val shown = (vm.uiState.value.media as UiState.Content).data
        assertEquals("Un braqueur et un flic.", shown.synopsis)
        assertEquals(heat.id, shown.id)
        assertEquals("Un braqueur et un flic.", library.media(heat.id)?.synopsis)
        assertEquals(listOf("Alpha"), vm.uiState.value.sourceNames)
        assertEquals(PlayTarget.Sources(heat.id), vm.uiState.value.playAction?.target)
        assertEquals("Lecture", vm.uiState.value.playAction?.label)
    }

    @Test
    fun `series resumes the episode in progress`() = runTest {
        val library = testLibrary()
        val s1 = season(1, episodes = listOf(episode(1), episode(2), episode(3)))
        val show = media("a", "Show", type = MediaType.SERIES, seasons = listOf(s1))
        library.remember(show)
        library.saveProgress(show, s1, s1.episodes[2], positionMs = 120_000, durationMs = 1_500_000)
        val vm = DetailsViewModel(show.id, testManager(FakeProvider("a")), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        val action = vm.uiState.value.playAction!!
        assertEquals("Reprendre S1 E3", action.label)
        assertEquals(PlayTarget.Sources(show.id, s1.id, "s1e3"), action.target)
    }

    @Test
    fun `toggle favorite is reflected in the state`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val vm = DetailsViewModel(heat.id, testManager(FakeProvider("a")), library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isFavorite)

        vm.toggleFavorite()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isFavorite)

        vm.toggleFavorite()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isFavorite)
    }
}
