package com.darkflix.tv.ui.downloads

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.download.FakeDownloadDao
import com.darkflix.tv.download.FakeDownloadEngine
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.managerOf
import com.darkflix.tv.playback.source
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.episode
import com.darkflix.tv.ui.season
import com.darkflix.tv.ui.testLibrary
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DownloadsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val heat = Media(
        id = "a:Heat",
        title = "Heat",
        type = MediaType.MOVIE,
        sources = listOf(ProviderRef("a", "Heat")),
    )

    private fun direct(id: String, quality: String) = source("a", id, quality = quality).copy(resolverKey = null)

    @Test
    fun `speeds are measured between samples and cleared once downloading stops`() = runTest {
        val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L })
            .also { it.attachEngine(FakeDownloadEngine()) }
        val provider = FakeStreamProvider("a", streamsFor = { listOf(direct("hls", "720p")) })
        repo.enqueue(heat, null, null, DownloadQuality.BEST, managerOf(provider))

        var now = 10_000L
        val vm = DownloadsViewModel(repo, testLibrary(), clock = { now }, sampleIntervalMillis = 1_000L)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        val queued = (vm.uiState.value.downloads as UiState.Content).data.single()
        assertEquals(heat.id, queued.id)
        assertEquals(DownloadStatus.QUEUED, queued.status)
        assertTrue(vm.uiState.value.speeds.isEmpty())

        // First tick only records the starting point: no speed yet.
        repo.updateFromEngine(heat.id, DownloadStatus.DOWNLOADING, 1_000L, 10_000L, null)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(vm.uiState.value.speeds.isEmpty())

        // Two seconds later, 4 MB more were written: 2 MB per second.
        now = 12_000L
        repo.updateFromEngine(heat.id, DownloadStatus.DOWNLOADING, 4_001_000L, 10_000_000L, null)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2_000_000L, vm.uiState.value.speeds[heat.id])
        assertEquals(40, (vm.uiState.value.downloads as UiState.Content).data.single().percent)

        // Pausing removes the speed of the row.
        repo.updateFromEngine(heat.id, DownloadStatus.PAUSED, 4_001_000L, 10_000_000L, null)
        runCurrent()
        assertTrue(vm.uiState.value.speeds.isEmpty())
    }

    @Test
    fun `active and downloaded sections keep their titles apart and expose language and quality badges`() = runTest {
        val engine = FakeDownloadEngine()
        val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val black = Media(
            id = "a:Black Clover",
            title = "Black Clover",
            type = MediaType.ANIME,
            sources = listOf(ProviderRef("a", "Black")),
        )
        val blue = Media(
            id = "a:Blue Lock",
            title = "Blue Lock",
            type = MediaType.ANIME,
            sources = listOf(ProviderRef("a", "Blue")),
        )
        val provider = FakeStreamProvider(
            "a",
            streamsFor = { request ->
                when (request.media.id) {
                    blue.id -> listOf(source("a", "blue", language = "VOSTFR", quality = "1080p").copy(resolverKey = null))
                    else -> listOf(source("a", "black", language = "VF", quality = "720p").copy(resolverKey = null))
                }
            },
        )
        val manager = managerOf(provider)
        repo.enqueue(black, null, null, DownloadQuality.BEST, manager)
        repo.enqueue(blue, null, null, DownloadQuality.BEST, manager)
        repo.updateFromEngine(black.id, DownloadStatus.COMPLETED, 1_100L, 1_100L, null)
        repo.updateFromEngine(blue.id, DownloadStatus.DOWNLOADING, 400L, 1_000L, null)

        val vm = DownloadsViewModel(repo, testLibrary(), sampleIntervalMillis = 1_000_000L)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()

        val state = vm.uiState.value
        assertEquals(listOf("Blue Lock"), state.activeTitles.map { it.title })
        assertEquals(listOf("Black Clover"), state.downloadedTitles.map { it.title })
        // Both titles stay available to the title detail.
        assertEquals(setOf("Black Clover", "Blue Lock"), state.titles.map { it.title }.toSet())
        val active = state.activeTitles.single()
        assertEquals(false, active.allCompleted)
        assertEquals(listOf("VOSTFR"), active.languages)
        assertEquals(listOf("1080p"), active.qualities)
        val stored = state.downloadedTitles.single()
        assertTrue(stored.allCompleted)
        assertEquals(listOf("VF"), stored.languages)
        assertEquals(listOf("720p"), stored.qualities)

        // The active section card pauses the whole title in one call.
        vm.pauseTitle(active)
        assertEquals(listOf(blue.id), engine.paused)
        // Leave every row paused so the speed ticker does not keep the test dispatcher busy.
        repo.updateFromEngine(blue.id, DownloadStatus.PAUSED, 400L, 1_000L, null)
        runCurrent()
    }

    @Test
    fun `downloaded episode plays offline and resumes at its saved position`() = runTest {
        val library = testLibrary()
        val e1 = episode(1)
        val s1 = season(1, episodes = listOf(e1))
        val show = Media(
            id = "a:Show",
            title = "Show",
            type = MediaType.SERIES,
            seasons = listOf(s1),
            sources = listOf(ProviderRef("a", "Show")),
        )
        library.remember(show)
        library.saveProgress(show, s1, e1, positionMs = 90_000, durationMs = 1_500_000)
        val engine = FakeDownloadEngine()
        val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val provider = FakeStreamProvider("a", streamsFor = { listOf(direct("hls", "720p")) })
        repo.enqueue(show, s1, e1, DownloadQuality.P720, managerOf(provider))
        val id = repo.activeTasks().single().id
        repo.updateFromEngine(id, DownloadStatus.COMPLETED, 100L, 100L, null)

        val vm = DownloadsViewModel(repo, library, sampleIntervalMillis = 1_000_000L)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        val item = (vm.uiState.value.downloads as UiState.Content).data.single()

        var played: PlaybackRequest? = null
        vm.playDownload(item) { played = it }
        runCurrent()

        val request = played!!
        assertEquals(show.id, request.media.id)
        assertEquals(s1.id, request.season?.id)
        assertEquals(e1.id, request.episode?.id)
        assertEquals(90_000L, request.startPositionMs)
        assertEquals("https://a.example/hls.m3u8", request.source.url)
        assertEquals(true, request.offline)
    }

    @Test
    fun `pause, resume, retry, play and remove drive the repository`() = runTest {
        val engine = FakeDownloadEngine()
        val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val library = testLibrary()
        library.remember(heat)
        library.saveProgress(heat, null, null, positionMs = 600_000, durationMs = 6_000_000)
        val provider = FakeStreamProvider("a", streamsFor = { listOf(direct("hls", "1080p")) })
        repo.enqueue(heat, null, null, DownloadQuality.BEST, managerOf(provider))
        repo.updateFromEngine(heat.id, DownloadStatus.DOWNLOADING, 100L, 1_000L, null)

        val vm = DownloadsViewModel(repo, library, sampleIntervalMillis = 1_000_000L)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        val downloading = (vm.uiState.value.downloads as UiState.Content).data.single()
        assertEquals(10, downloading.percent)
        assertEquals("1080p", downloading.qualityLabel)
        vm.pauseDownload(downloading)
        vm.resumeDownload(downloading)
        assertEquals(listOf(heat.id), engine.paused)
        assertEquals(listOf(heat.id), engine.resumed)

        // A finished download plays offline, resuming where the film was left.
        repo.updateFromEngine(heat.id, DownloadStatus.COMPLETED, 1_000L, 1_000L, null)
        runCurrent()
        val completed = (vm.uiState.value.downloads as UiState.Content).data.single()
        assertEquals(100, completed.percent)
        assertEquals("1000 o", DownloadFormatting.formatBytes(completed.totalBytes, french = true))
        var played: PlaybackRequest? = null
        vm.playDownload(completed) { played = it }
        runCurrent()
        assertEquals(heat.id, played?.media?.id)
        assertEquals(600_000L, played?.startPositionMs)
        assertEquals("https://a.example/hls.m3u8", played?.source?.url)

        // Retry re-queues a failed download, remove clears the row.
        repo.updateFromEngine(heat.id, DownloadStatus.FAILED, 100L, 1_000L, "Erreur réseau")
        runCurrent()
        val failed = (vm.uiState.value.downloads as UiState.Content).data.single()
        vm.retryDownload(failed)
        runCurrent()
        assertEquals(2, engine.enqueued.size)
        assertEquals(DownloadStatus.QUEUED, (vm.uiState.value.downloads as UiState.Content).data.single().status)

        vm.removeDownload(failed)
        runCurrent()
        assertEquals(listOf(heat.id), engine.removed)
        assertEquals(UiState.Empty, vm.uiState.value.downloads)
    }

    @Test
    fun `rows carry their watch progress and the storage figures`() = runTest {
        val library = testLibrary()
        library.remember(heat)
        val engine = FakeDownloadEngine()
        val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val provider = FakeStreamProvider("a", streamsFor = { listOf(direct("hls", "720p")) })
        repo.enqueue(heat, null, null, DownloadQuality.BEST, managerOf(provider))
        repo.updateFromEngine(heat.id, DownloadStatus.COMPLETED, 1_000L, 1_000L, null)
        engine.freeBytes = 5_000L

        val vm = DownloadsViewModel(repo, library, sampleIntervalMillis = 1_000_000L)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        assertEquals(1_000L, vm.uiState.value.usedBytes)
        assertEquals(5_000L, vm.uiState.value.freeBytes)

        library.saveProgress(heat, null, null, positionMs = 600_000, durationMs = 6_000_000)
        runCurrent()
        assertEquals(600_000L, vm.uiState.value.progress[heat.id]?.single()?.positionMs)
    }

    @Test
    fun `free space is read again once a removed download has left the device`() = runTest {
        val engine = FakeDownloadEngine()
        val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }
        val provider = FakeStreamProvider("a", streamsFor = { listOf(direct("hls", "720p")) })
        repo.enqueue(heat, null, null, DownloadQuality.BEST, managerOf(provider))
        repo.updateFromEngine(heat.id, DownloadStatus.COMPLETED, 1_000L, 1_000L, null)
        engine.freeBytes = 5_000L

        val vm = DownloadsViewModel(repo, testLibrary(), sampleIntervalMillis = 1_000_000L)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        runCurrent()
        vm.removeTitle(vm.uiState.value.titles.single())
        runCurrent()
        assertEquals(5_000L, vm.uiState.value.freeBytes)

        // The engine deletes the bytes after the row is gone.
        engine.freeBytes = 6_000L
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(6_000L, vm.uiState.value.freeBytes)
    }
}
