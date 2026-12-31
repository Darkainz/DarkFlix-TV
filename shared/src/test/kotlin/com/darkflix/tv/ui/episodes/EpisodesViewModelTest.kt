package com.darkflix.tv.ui.episodes

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.download.FakeDownloadDao
import com.darkflix.tv.download.FakeDownloadEngine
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
import kotlinx.coroutines.flow.first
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
    fun `downloading a season queues every loaded episode at the chosen quality`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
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
        var now = 1_000L
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { now++ }).also { it.attachEngine(engine) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.downloadSeason(DownloadQuality.P480)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(listOf("s1e1", "s1e2", "s1e3"), state.downloads.map { it.episodeId })
        assertTrue(state.downloads.all { it.status == DownloadStatus.QUEUED && it.qualityLabel == "480p" && it.seasonNumber == 1 })
        assertEquals(listOf("s1e1", "s1e2", "s1e3"), engine.enqueued.map { it.id.substringAfterLast('|') })
        assertTrue(engine.enqueued.all { it.url == "https://a.example/480.m3u8" })
        assertEquals(AppStrings.get(Texts.download_queued), state.downloadMessage)
        assertEquals(DownloadStatus.QUEUED, state.downloadFor("s1e2")?.status)

        // Second pass: everything is already queued.
        vm.downloadSeason(DownloadQuality.P480)
        advanceUntilIdle()
        assertEquals(AppStrings.get(Texts.download_already_present), vm.uiState.value.downloadMessage)
        assertEquals(3, engine.enqueued.size)
    }

    @Test
    fun `selection mode queues only the picked episodes and closes`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = { ProviderResult.Success(listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p"))) }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        // Toggling outside selection mode does nothing; downloading an empty pick is a no-op.
        vm.toggleSelection("s1e1")
        assertTrue(vm.uiState.value.selectedEpisodeIds.isEmpty())
        vm.downloadSelected(DownloadQuality.P720)
        advanceUntilIdle()
        assertTrue(engine.enqueued.isEmpty())

        vm.setSelectionMode(true)
        assertTrue(vm.uiState.value.selectionMode)
        vm.toggleSelection("s1e1")
        vm.toggleSelection("s1e2")
        vm.toggleSelection("s1e3")
        vm.toggleSelection("s1e2")
        assertEquals(setOf("s1e1", "s1e3"), vm.uiState.value.selectedEpisodeIds)
        assertEquals(2, vm.uiState.value.selectedCount)

        vm.downloadSelected(DownloadQuality.P720)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(!state.selectionMode)
        assertTrue(state.selectedEpisodeIds.isEmpty())
        assertEquals(listOf("s1e1", "s1e3"), engine.enqueued.map { it.id.substringAfterLast('|') })
        assertEquals(listOf("s1e1", "s1e3"), state.downloads.map { it.episodeId })
        assertEquals(AppStrings.get(Texts.download_queued), state.downloadMessage)
    }

    @Test
    fun `select all toggles every loaded episode of the season in selection mode`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider()
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, DownloadRepository.unavailable())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.toggleSelectAll()
        assertTrue(vm.uiState.value.selectedEpisodeIds.isEmpty())

        vm.setSelectionMode(true)
        vm.toggleSelectAll()
        assertEquals(setOf("s1e1", "s1e2", "s1e3"), vm.uiState.value.selectedEpisodeIds)
        assertEquals(3, vm.uiState.value.selectedCount)

        vm.toggleSelectAll()
        assertTrue(vm.uiState.value.selectedEpisodeIds.isEmpty())
        assertTrue(vm.uiState.value.selectionMode)
    }

    @Test
    fun `leaving selection mode clears the picked episodes and switching season resets it`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider()
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, DownloadRepository.unavailable())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e1")
        vm.setSelectionMode(false)
        assertTrue(!vm.uiState.value.selectionMode)
        assertTrue(vm.uiState.value.selectedEpisodeIds.isEmpty())

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e1")
        vm.selectSeason(s2.id)
        advanceUntilIdle()
        assertTrue(!vm.uiState.value.selectionMode)
        assertTrue(vm.uiState.value.selectedEpisodeIds.isEmpty())
    }

    @Test
    fun `a season whose episodes all fail to resolve shows the failure message`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider()
        val downloads = DownloadRepository(FakeDownloadDao())
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.downloadSeason(DownloadQuality.BEST)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.downloads.isEmpty())
        assertEquals(AppStrings.get(Texts.download_no_source), vm.uiState.value.downloadMessage)
    }

    @Test
    fun `probing a season lists real resolutions and confirming queues everything with a start notice`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = {
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "one", quality = "HD"),
                        com.darkflix.tv.playback.source("a", "two", quality = "SD"),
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
                else -> com.darkflix.tv.download.StreamProbeResult()
            }
        }
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }, streamProbe = manifestProbe)
            .also { it.attachEngine(engine) }
        val notices = com.darkflix.tv.core.NoticeCenter()
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads, notices = notices)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.requestSeasonDownload()
        advanceUntilIdle()

        // Every episode is probed so language mismatches show up; the dialog lists the real heights found.
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(480)),
            vm.uiState.value.downloadDialog?.options,
        )
        assertEquals(3, fake.streamRequests.size)
        assertTrue(engine.enqueued.isEmpty())
        assertTrue(notices.current.value == null)

        vm.confirmDownload(DownloadQuality(480))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.downloadDialog == null)
        assertEquals(listOf("s1e1", "s1e2", "s1e3"), state.downloads.map { it.episodeId })
        assertTrue(state.downloads.all { it.qualityLabel == "480p" && it.status == DownloadStatus.QUEUED })
        assertTrue(engine.enqueued.all { it.url == "https://a.example/two.m3u8" })
        // Every episode reuses the probe made when the dialog opened: nothing is asked again.
        assertEquals(3, fake.streamRequests.size)
        assertEquals(AppStrings.get(Texts.download_queued), state.downloadMessage)
        assertEquals(AppStrings.get(Texts.download_started_many, 3), notices.current.value?.message)
        assertEquals(5_000L, notices.current.value?.durationMillis)
    }

    @Test
    fun `a season shows its estimated total only when every episode size is known`() = runTest {
        for (knownDurations in listOf(true, false)) {
            val library = testLibrary()
            library.remember(show)
            val fake = provider().apply {
                episodesResult = { season ->
                    ProviderResult.Success(
                        (1..3).map { number ->
                            episode(number, season.number).copy(durationMinutes = 10.takeIf { knownDurations || number < 3 })
                        },
                    )
                }
                streamsResult = { ProviderResult.Success(listOf(com.darkflix.tv.playback.source("a", "one", quality = "HD"))) }
                resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
            }
            val manifestProbe = com.darkflix.tv.download.StreamProbe { _, _ ->
                com.darkflix.tv.download.StreamProbeResult(height = 1080, bitrates = mapOf(1080 to 8_000_000L))
            }
            val engine = FakeDownloadEngine().apply { freeBytes = 5_000_000_000L }
            val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }, streamProbe = manifestProbe)
                .also { it.attachEngine(engine) }
            val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
            advanceUntilIdle()

            vm.requestSeasonDownload()
            advanceUntilIdle()

            val dialog = vm.uiState.value.downloadDialog!!
            // Three episodes of ten minutes at 8 Mbit/s.
            assertEquals(if (knownDurations) 1_800_000_000L else null, dialog.estimates[DownloadQuality(1080)])
            assertEquals(5_000_000_000L, dialog.freeBytes)
        }
    }

    @Test
    fun `probing a season waits for an explicit language and remembers it for the next download`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = {
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "vostfr", quality = "1080p").copy(language = "VOSTFR"),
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
                src.url.contains("/vf720") -> com.darkflix.tv.download.StreamProbeResult(height = 720)
                else -> com.darkflix.tv.download.StreamProbeResult()
            }
        }
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }, streamProbe = manifestProbe)
            .also { it.attachEngine(engine) }
        val preference = DownloadLanguagePreference()
        val vm = EpisodesViewModel(
            show.id,
            null,
            testManager(fake),
            library,
            downloads,
            downloadLanguage = preference,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.requestSeasonDownload()
        advanceUntilIdle()

        val waiting = vm.uiState.value.downloadDialog!!
        assertEquals(listOf("VOSTFR", "VF"), waiting.languages)
        assertTrue(waiting.needsLanguage)
        assertTrue(waiting.options.isEmpty())

        // Nothing is queued while the language is still missing.
        vm.confirmDownload(DownloadQuality.P720)
        advanceUntilIdle()
        assertTrue(engine.enqueued.isEmpty())

        vm.selectDownloadLanguage("vf")
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(720)), vm.uiState.value.downloadDialog?.options)
        vm.confirmDownload(DownloadQuality.P720)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.downloadDialog == null)
        assertEquals("VF", preference.language)
        assertEquals(listOf("s1e1", "s1e2", "s1e3"), state.downloads.map { it.episodeId })
        assertTrue(state.downloads.all { it.language == "VF" && it.qualityLabel == "720p" })
        assertTrue(engine.enqueued.all { it.url == "https://a.example/vf720.m3u8" && it.height == 720 })

        // Next time the remembered language is preselected on an eligible title.
        vm.requestSeasonDownload()
        advanceUntilIdle()
        val preselected = vm.uiState.value.downloadDialog!!
        assertEquals("VF", preselected.selectedLanguage)
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(720)), preselected.options)
    }

    @Test
    fun `probing a selection queues only the picked episodes and leaves selection mode on confirm`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = { ProviderResult.Success(listOf(com.darkflix.tv.playback.source("a", "best", quality = "1080p"))) }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val notices = com.darkflix.tv.core.NoticeCenter()
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads, notices = notices)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e1")
        vm.toggleSelection("s1e3")
        vm.requestSelectedDownload()
        advanceUntilIdle()
        // Still picking while the dialog is open.
        assertTrue(vm.uiState.value.selectionMode)
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(1080)), vm.uiState.value.downloadDialog?.options)

        vm.confirmDownload(DownloadQuality.BEST)
        advanceUntilIdle()

        assertTrue(!vm.uiState.value.selectionMode)
        assertTrue(vm.uiState.value.selectedEpisodeIds.isEmpty())
        assertEquals(listOf("s1e1", "s1e3"), engine.enqueued.map { it.id.substringAfterLast('|') })
        assertEquals(AppStrings.get(Texts.download_started_many, 2), notices.current.value?.message)
    }

    @Test
    fun `probing picked episodes with mismatched languages asks a language for the untranslated ones`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = { request ->
                if (request.episode?.number == 2) {
                    ProviderResult.Success(
                        listOf(com.darkflix.tv.playback.source("a", "ep2-vf", language = "VF", quality = "720p")),
                    )
                } else {
                    ProviderResult.Success(
                        listOf(
                            com.darkflix.tv.playback.source("a", "ep1-vostfr", language = "VOSTFR", quality = "1080p"),
                            com.darkflix.tv.playback.source("a", "ep1-vf", language = "VF", quality = "720p"),
                        ),
                    )
                }
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val engine = FakeDownloadEngine()
        val manifestProbe = com.darkflix.tv.download.StreamProbe { src, _ ->
            if (src.url.contains("vostfr")) {
                com.darkflix.tv.download.StreamProbeResult(height = 1080)
            } else {
                com.darkflix.tv.download.StreamProbeResult(height = 720)
            }
        }
        val downloads = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }, streamProbe = manifestProbe)
            .also { it.attachEngine(engine) }
        val preference = DownloadLanguagePreference()
        val vm = EpisodesViewModel(
            show.id,
            null,
            testManager(fake),
            library,
            downloads,
            downloadLanguage = preference,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e1")
        vm.toggleSelection("s1e2")
        vm.requestSelectedDownload()
        advanceUntilIdle()

        val asked = vm.uiState.value.downloadDialog!!
        assertEquals(listOf("VOSTFR", "VF"), asked.languages)
        assertTrue(asked.needsLanguage)
        // The chosen language is not on episode 2: ask which language to give it.
        vm.selectDownloadLanguage("VOSTFR")
        val missing = vm.uiState.value.downloadDialog!!
        assertEquals("VOSTFR", missing.selectedLanguage)
        assertEquals(listOf(2), missing.missingLanguageEpisodes)
        assertEquals(listOf("VF"), missing.missingLanguageOptions)
        assertTrue(missing.askingMissingLanguage)
        assertTrue(missing.options.isEmpty())

        vm.confirmDownload(DownloadQuality.BEST)
        advanceUntilIdle()
        assertTrue(engine.enqueued.isEmpty())

        vm.selectDownloadLanguage("VF")
        val ready = vm.uiState.value.downloadDialog!!
        assertTrue(!ready.askingMissingLanguage)
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720)),
            ready.options,
        )
        assertTrue(!ready.probingQuality)

        vm.confirmDownload(DownloadQuality(1080))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.downloadDialog == null)
        assertTrue(!state.selectionMode)
        assertEquals(listOf("s1e1", "s1e2"), state.downloads.map { it.episodeId })
        assertEquals(listOf("VOSTFR", "VF"), state.downloads.map { it.language })
        assertEquals(listOf("1080p", "720p"), state.downloads.map { it.qualityLabel })
        assertEquals(listOf(1080, 720), engine.enqueued.map { it.height })
        assertEquals("VOSTFR", preference.language)
        // Both probes were made when the dialog opened and reused on confirm.
        assertEquals(2, fake.streamRequests.size)
    }

    @Test
    fun `probing with no downloadable source closes the dialog and explains why`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider()
        val notices = com.darkflix.tv.core.NoticeCenter()
        val downloads = DownloadRepository(FakeDownloadDao()).also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads, notices = notices)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.requestSeasonDownload()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.downloadDialog == null)
        assertEquals(AppStrings.get(Texts.download_no_source), vm.uiState.value.downloadMessage)
        assertTrue(notices.current.value == null)

        // A season without episodes does nothing, and confirming without a probe is a no-op.
        vm.dismissDownloadDialog()
        vm.confirmDownload(DownloadQuality.BEST)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.downloads.isEmpty())
    }

    @Test
    fun `every season episode failing to resolve reports the failure and no start notice`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider()
        val notices = com.darkflix.tv.core.NoticeCenter()
        val downloads = DownloadRepository(FakeDownloadDao()).also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads, notices = notices)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e2")
        vm.requestSelectedDownload()
        advanceUntilIdle()
        assertEquals(AppStrings.get(Texts.download_no_source), vm.uiState.value.downloadMessage)
        assertTrue(notices.current.value == null)
    }

    @Test
    fun `an episode whose language is still being checked is not asked for another one`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = { request ->
                val number = request.episode?.number
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "vostfr$number", language = "VOSTFR"),
                        com.darkflix.tv.playback.source("a", "vf$number", language = "VF"),
                    ),
                )
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val manifestProbe = com.darkflix.tv.download.StreamProbe { src, _ ->
            if (src.url.contains("vostfr2")) kotlinx.coroutines.delay(5_000)
            com.darkflix.tv.download.StreamProbeResult(height = 720)
        }
        val downloads = DownloadRepository(FakeDownloadDao(), streamProbe = manifestProbe, probeGraceMillis = 1_000)
            .also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e1")
        vm.toggleSelection("s1e2")
        vm.requestSelectedDownload()
        advanceUntilIdle()
        vm.selectDownloadLanguage("VOSTFR")

        val dialog = vm.uiState.value.downloadDialog!!
        assertEquals(emptyList<Int>(), dialog.missingLanguageEpisodes)
        vm.confirmDownload(DownloadQuality.BEST)
        advanceUntilIdle()
        assertEquals(listOf("VOSTFR", "VOSTFR"), vm.uiState.value.downloads.map { it.language })
    }

    @Test
    fun `a language still pending at the season budget stays offered`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = {
                ProviderResult.Success(
                    listOf(
                        com.darkflix.tv.playback.source("a", "vostfr", language = "VOSTFR"),
                        com.darkflix.tv.playback.source("a", "vf", language = "VF"),
                    ),
                )
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val manifestProbe = com.darkflix.tv.download.StreamProbe { src, _ ->
            if (src.url.contains("vostfr")) kotlinx.coroutines.delay(60_000)
            com.darkflix.tv.download.StreamProbeResult(height = 720)
        }
        val downloads = DownloadRepository(FakeDownloadDao(), streamProbe = manifestProbe, probeGraceMillis = 90_000)
            .also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSelectionMode(true)
        vm.toggleSelection("s1e1")
        vm.requestSelectedDownload()
        advanceUntilIdle()

        assertEquals(listOf("VOSTFR", "VF"), vm.uiState.value.downloadDialog!!.languages)
    }

    @Test
    fun `removing a title stops the season still being queued`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = com.darkflix.tv.playback.FakeStreamProvider(
            "a",
            streamDelay = 1_000,
            episodes = (1..3).map { episode(it, 1) },
            streamsFor = { listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p")) },
        )
        val dao = FakeDownloadDao()
        val downloads = DownloadRepository(dao).also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, com.darkflix.tv.playback.managerOf(fake), library, downloads)
        val tab = com.darkflix.tv.ui.downloads.DownloadsViewModel(downloads, library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.downloadSeason(DownloadQuality.BEST)
        testScheduler.advanceTimeBy(1_500)
        testScheduler.runCurrent()
        assertEquals(1, dao.rows.size)
        val title = com.darkflix.tv.ui.downloads.DownloadsViewModel.groupDownloads(downloads.downloads.first()).single()
        tab.removeTitle(title)
        advanceUntilIdle()

        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `deleting the downloaded episodes leaves the rest of the season being queued`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = com.darkflix.tv.playback.FakeStreamProvider(
            "a",
            streamDelay = 1_000,
            episodes = (1..3).map { episode(it, 1) },
            streamsFor = { listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p")) },
        )
        val dao = FakeDownloadDao()
        val downloads = DownloadRepository(dao).also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, com.darkflix.tv.playback.managerOf(fake), library, downloads)
        val tab = com.darkflix.tv.ui.downloads.DownloadsViewModel(downloads, library)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.downloadSeason(DownloadQuality.BEST)
        testScheduler.advanceTimeBy(1_500)
        testScheduler.runCurrent()
        downloads.updateFromEngine(dao.rows.single().id, com.darkflix.tv.download.DownloadStatus.COMPLETED, 1L, 1L, null)
        testScheduler.advanceTimeBy(1_000)
        testScheduler.runCurrent()
        assertEquals(2, dao.rows.size)
        // "Supprimer" on the card of the downloaded section, which lists the completed episode only.
        val kept = downloads.downloads.first().filter { it.isCompleted }
        tab.removeTitle(com.darkflix.tv.ui.downloads.DownloadsViewModel.groupDownloads(kept).single())
        advanceUntilIdle()

        assertEquals(listOf(2, 3), downloads.downloads.first().map { it.episodeNumber }.sortedBy { it })
    }

    @Test
    fun `a partly failed season says how many failed and why`() = runTest {
        val library = testLibrary()
        library.remember(show)
        val fake = provider().apply {
            streamsResult = { request ->
                ProviderResult.Success(
                    if (request.episode?.number == 2) emptyList()
                    else listOf(com.darkflix.tv.playback.source("a", "720", quality = "720p")),
                )
            }
            resolveResult = { ProviderResult.Success(it.copy(resolverKey = null)) }
        }
        val notices = com.darkflix.tv.core.NoticeCenter()
        val downloads = DownloadRepository(FakeDownloadDao()).also { it.attachEngine(FakeDownloadEngine()) }
        val vm = EpisodesViewModel(show.id, null, testManager(fake), library, downloads, notices = notices)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.downloadSeason(DownloadQuality.BEST)
        advanceUntilIdle()

        val reason = AppStrings.get(Texts.download_no_source)
        val message = vm.uiState.value.downloadMessage.orEmpty()
        assertTrue(message, reason in message && "1" in message && "2" in message)
        assertEquals(message, notices.current.value?.message)
    }

    @Test
    fun `labels`() {
        assertEquals("Saison 2", seasonLabel(s2.copy(title = "")))
        assertEquals("Épisodes spéciaux", seasonLabel(specials.copy(title = "")))
        assertEquals("Épisode 4", episodeTitle(episode(4)))
        assertEquals("4. Le retour", episodeTitle(episode(4).copy(title = "Le retour")))
    }
}
