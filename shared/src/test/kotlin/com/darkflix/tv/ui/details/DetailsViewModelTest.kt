package com.darkflix.tv.ui.details

import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.download.FakeDownloadDao
import com.darkflix.tv.download.FakeDownloadEngine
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

    @Test
    fun `downloading a film queues it at the chosen quality and reports duplicates or failure`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val provider = FakeProvider("a").apply {
            streamsResult = {
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "1080", quality = "1080p"),
                        com.darkflix.tv.playback.source("a", "480", quality = "480p"),
                    ),
                )
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val vm = DetailsViewModel(heat.id, testManager(provider), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        assertNull(vm.uiState.value.download)
        assertNull(vm.uiState.value.downloadMessage)

        vm.download(DownloadQuality.P480)
        advanceUntilIdle()

        assertEquals(heat.id, vm.uiState.value.download?.id)
        assertEquals(DownloadStatus.QUEUED, vm.uiState.value.download?.status)
        assertEquals("480p", vm.uiState.value.download?.qualityLabel)
        assertEquals(AppStrings.get(Texts.download_queued), vm.uiState.value.downloadMessage)
        assertEquals(listOf("https://a.example/480.m3u8"), engine.enqueued.map { it.url })

        vm.download(DownloadQuality.P1080)
        advanceUntilIdle()

        assertEquals(DownloadStatus.QUEUED, vm.uiState.value.download?.status)
        assertEquals("480p", vm.uiState.value.download?.qualityLabel)
        assertEquals(AppStrings.get(Texts.download_already_present), vm.uiState.value.downloadMessage)
        assertEquals(1, engine.enqueued.size)

        // A title without any downloadable stream explains why nothing was queued.
        val silent = media("a", "Silent")
        library.remember(silent)
        provider.streamsResult = { ProviderResult.Success(emptyList()) }
        val other = DetailsViewModel(silent.id, testManager(provider), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { other.uiState.collect {} }
        advanceUntilIdle()
        other.download(DownloadQuality.BEST)
        advanceUntilIdle()
        assertNull(other.uiState.value.download)
        assertEquals(AppStrings.get(Texts.download_no_source), other.uiState.value.downloadMessage)
    }

    @Test
    fun `series cannot be downloaded from the details screen`() = runTest {
        val library = testLibrary()
        val s1 = season(1, episodes = listOf(episode(1)))
        val show = media("a", "Show", type = MediaType.SERIES, seasons = listOf(s1))
        library.remember(show)
        val provider = FakeProvider("a").apply {
            streamsResult = { ProviderResult.Success(listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p"))) }
        }
        val engine = FakeDownloadEngine()
        val downloads = DownloadRepository(FakeDownloadDao()).also { it.attachEngine(engine) }
        val vm = DetailsViewModel(show.id, testManager(provider), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.download(DownloadQuality.P720)
        advanceUntilIdle()

        assertNull(vm.uiState.value.download)
        assertNull(vm.uiState.value.downloadMessage)
        assertTrue(engine.enqueued.isEmpty())
        assertTrue(provider.streamRequests.isEmpty())
    }

    @Test
    fun `a film confirmed for download is still queued after leaving its page`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val provider = com.darkflix.tv.playback.FakeStreamProvider(
            "a",
            streamDelay = 5_000,
            streamsFor = { listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p")) },
        )
        val engine = FakeDownloadEngine()
        val downloads = DownloadRepository(FakeDownloadDao()).also { it.attachEngine(engine) }
        val vm = DetailsViewModel(heat.id, com.darkflix.tv.playback.managerOf(provider), library, downloads, workScope = backgroundScope)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.download(DownloadQuality.BEST)
        testScheduler.advanceTimeBy(1_000)
        vm.viewModelScope.cancel()
        testScheduler.advanceTimeBy(10_000)
        testScheduler.runCurrent()

        assertEquals(1, engine.enqueued.size)
    }

    @Test
    fun `the quality dialog probes real resolutions and confirming reuses that probe`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val provider = FakeProvider("a").apply {
            streamsResult = {
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "one", quality = "HD"),
                        com.darkflix.tv.playback.source("a", "two", quality = "SD"),
                        com.darkflix.tv.playback.source("a", "three", quality = "720p"),
                    ),
                )
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val manifestProbe = com.darkflix.tv.download.StreamProbe { src, _ ->
            when {
                src.url.contains("/one") -> com.darkflix.tv.download.StreamProbeResult(height = 1080)
                src.url.contains("/two") -> com.darkflix.tv.download.StreamProbeResult(height = 480)
                src.url.contains("/three") -> com.darkflix.tv.download.StreamProbeResult(height = 720)
                else -> com.darkflix.tv.download.StreamProbeResult()
            }
        }
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }, streamProbe = manifestProbe)
            .also { it.attachEngine(engine) }
        val notices = com.darkflix.tv.core.NoticeCenter()
        val vm = DetailsViewModel(heat.id, testManager(provider), library, downloads, notices)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.prepareDownload()
        advanceUntilIdle()

        val dialog = vm.uiState.value.downloadDialog
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720), DownloadQuality(480)),
            dialog?.options,
        )
        assertEquals(false, dialog?.preparing)
        // Nothing was queued or announced just by opening the dialog.
        assertTrue(engine.enqueued.isEmpty())
        assertNull(notices.current.value)

        vm.confirmDownload(DownloadQuality(480))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull(state.downloadDialog)
        assertEquals("480p", state.download?.qualityLabel)
        assertEquals("https://a.example/two.m3u8", engine.enqueued.single().url)
        // Only the probe asked the provider; confirming reused it.
        assertEquals(1, provider.streamRequests.size)
        // A real start notice is shown for about five seconds.
        assertEquals(AppStrings.get(Texts.download_started), notices.current.value?.message)
        assertEquals(5_000L, notices.current.value?.durationMillis)
    }

    @Test
    fun `the dialog requires an explicit language, then lists only its resolutions and remembers the pick`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val provider = FakeProvider("a").apply {
            streamsResult = {
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "vostfr", quality = "1080p").copy(language = "VOSTFR"),
                        com.darkflix.tv.playback.source("a", "vf1080", quality = "1080p").copy(language = "VF"),
                        com.darkflix.tv.playback.source("a", "vf720", quality = "720p").copy(language = "VF"),
                    ),
                )
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val manifestProbe = com.darkflix.tv.download.StreamProbe { src, _ ->
            when {
                src.url.contains("/vostfr") -> com.darkflix.tv.download.StreamProbeResult(heights = listOf(1080, 720, 480, 360))
                src.url.contains("/vf1080") -> com.darkflix.tv.download.StreamProbeResult(height = 1080)
                src.url.contains("/vf720") -> com.darkflix.tv.download.StreamProbeResult(height = 720)
                else -> com.darkflix.tv.download.StreamProbeResult()
            }
        }
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }, streamProbe = manifestProbe)
            .also { it.attachEngine(engine) }
        val preference = DownloadLanguagePreference()
        val vm = DetailsViewModel(
            heat.id,
            testManager(provider),
            library,
            downloads,
            downloadLanguage = preference,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.prepareDownload()
        advanceUntilIdle()

        // No language is picked automatically and no resolution is offered yet.
        val waiting = vm.uiState.value.downloadDialog!!
        assertEquals(listOf("VOSTFR", "VF"), waiting.languages)
        assertNull(waiting.selectedLanguage)
        assertTrue(waiting.needsLanguage)
        assertTrue(waiting.options.isEmpty())

        // Confirming without a language queues nothing.
        vm.confirmDownload(DownloadQuality.P720)
        advanceUntilIdle()
        assertTrue(engine.enqueued.isEmpty())
        assertTrue(vm.uiState.value.downloadDialog?.needsLanguage == true)

        vm.selectDownloadLanguage("vf")
        val chosen = vm.uiState.value.downloadDialog!!
        assertEquals("VF", chosen.selectedLanguage)
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720)), chosen.options)
        assertFalse(chosen.needsLanguage)

        vm.confirmDownload(DownloadQuality.P720)
        advanceUntilIdle()

        assertEquals("VF", preference.language)
        assertEquals("720p", vm.uiState.value.download?.qualityLabel)
        assertEquals("VF", vm.uiState.value.download?.language)
        assertEquals("https://a.example/vf720.m3u8", engine.enqueued.single().url)
        assertEquals(720, engine.enqueued.single().height)
    }

    @Test
    fun `a probe without any downloadable stream closes the dialog and explains why`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val provider = FakeProvider("a").apply {
            streamsResult = { ProviderResult.Success(emptyList()) }
        }
        val notices = com.darkflix.tv.core.NoticeCenter()
        val vm = DetailsViewModel(
            heat.id,
            testManager(provider),
            library,
            DownloadRepository(FakeDownloadDao()).also { it.attachEngine(FakeDownloadEngine()) },
            notices,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.prepareDownload()
        advanceUntilIdle()

        assertNull(vm.uiState.value.downloadDialog)
        assertEquals(AppStrings.get(Texts.download_no_source), vm.uiState.value.downloadMessage)
        assertNull(notices.current.value)

        // Dismissing clears the message of a pending dialog.
        vm.dismissDownloadDialog()
        assertNull(vm.uiState.value.downloadDialog)
    }

    @Test
    fun `closing the dialog forgets the probe and nothing is queued`() = runTest {
        val library = testLibrary()
        val heat = media("a", "Heat")
        library.remember(heat)
        val provider = FakeProvider("a").apply {
            streamsResult = { ProviderResult.Success(listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p"))) }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val downloads = DownloadRepository(FakeDownloadDao()).also { it.attachEngine(engine) }
        val vm = DetailsViewModel(heat.id, testManager(provider), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.prepareDownload()
        advanceUntilIdle()
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(720)), vm.uiState.value.downloadDialog?.options)

        vm.dismissDownloadDialog()
        assertNull(vm.uiState.value.downloadDialog)
        assertNull(vm.uiState.value.downloadMessage)
        assertTrue(engine.enqueued.isEmpty())
    }
}
