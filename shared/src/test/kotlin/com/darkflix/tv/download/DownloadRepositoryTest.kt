package com.darkflix.tv.download

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.managerOf
import com.darkflix.tv.playback.source
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRepositoryTest {
    private val dao = FakeDownloadDao()
    private val engine = FakeDownloadEngine()
    private var now = 1_000L

    private fun repository() = DownloadRepository(dao, clock = { now++ }).also { it.attachEngine(engine) }

    private val film = Media(
        id = "a:Heat",
        title = "Heat",
        type = MediaType.MOVIE,
        sources = listOf(ProviderRef("a", "Heat")),
    )

    private val s1 = Season(
        id = "season-1",
        number = 1,
        title = "Saison 1",
        episodes = listOf(
            Episode(id = "s1e1", number = 1, title = "Épisode 1", seasonNumber = 1),
            Episode(id = "s1e2", number = 2, title = "Épisode 2", seasonNumber = 1),
        ),
        providerId = "a",
    )
    private val s2 = Season(id = "season-2", number = 2, title = "Saison 2", episodes = emptyList(), providerId = "a")
    private val show = Media(
        id = "a:Show",
        title = "Show",
        type = MediaType.SERIES,
        seasons = listOf(s1, s2),
        sources = listOf(ProviderRef("a", "Show")),
    )

    private fun provider(streams: List<StreamSource>) = FakeStreamProvider("a", streamsFor = { streams })

    @Test
    fun `film enqueue resolves the source and stores everything needed offline`() = runTest {
        val subtitles = listOf(SubtitleTrack("https://a.example/fr.vtt", "fr", "Français"))
        val direct = source("a", "1080", quality = "1080p", kind = StreamKind.DASH)
            .copy(headers = mapOf("Referer" to "https://a.example"), subtitles = subtitles)
        val fake = provider(listOf(direct))
        val repo = repository()

        val result = repo.enqueue(film, null, null, DownloadQuality.P1080, managerOf(fake))

        assertEquals(EnqueueResult.Queued(film.id), result)
        val item = repo.item(film.id)!!
        assertEquals(film.id, item.mediaId)
        assertEquals("Heat", item.title)
        assertNull(item.seasonId)
        assertNull(item.episodeId)
        assertNull(item.episodeTitle)
        assertEquals("1080p", item.qualityLabel)
        assertEquals(DownloadStatus.QUEUED, item.status)
        assertEquals(0L, item.bytesDownloaded)
        assertEquals(-1L, item.totalBytes)
        assertTrue(item.isActive)
        assertEquals(listOf(film.id), repo.downloads.first().map { it.id })

        val task = engine.enqueued.single()
        assertEquals(film.id, task.id)
        assertEquals("https://a.example/1080.m3u8?resolved", task.url)
        assertEquals(StreamKind.DASH, task.kind)
        assertEquals(mapOf("Referer" to "https://a.example"), task.headers)
        assertEquals(listOf("https://a.example/fr.vtt"), task.subtitles)

        // The row is all the player needs: resolved URL, headers and subtitles, no provider call.
        repo.updateFromEngine(film.id, DownloadStatus.COMPLETED, 100L, 100L, null)
        val request = repo.playbackRequest(film.id, startPositionMs = 42_000L)!!
        assertEquals(film.id, request.media.id)
        assertEquals("https://a.example/1080.m3u8?resolved", request.source.url)
        assertEquals(StreamKind.DASH, request.source.kind)
        assertEquals(mapOf("Referer" to "https://a.example"), request.source.headers)
        assertEquals(subtitles, request.source.subtitles)
        assertNull(request.source.resolverKey)
        assertNull(request.source.unresolved)
        assertTrue(request.alternatives.isEmpty())
        assertEquals(42_000L, request.startPositionMs)
        assertTrue(!request.auto)
    }

    @Test
    fun `episode payload keeps only the selected season with its episodes`() = runTest {
        val fake = provider(listOf(source("a", "hls", quality = "720p")))
        val repo = repository()

        val queued = repo.enqueue(show, s1, s1.episodes[0], DownloadQuality.P720, managerOf(fake))
        val id = (queued as EnqueueResult.Queued).id
        assertEquals(DownloadRepository.downloadId(show.id, s1.id, s1.episodes[0].id), id)

        // Not complete yet: no offline playback session.
        assertNull(repo.playbackRequest(id, 0L))

        val item = repo.item(id)!!
        assertEquals(s1.id, item.seasonId)
        assertEquals(s1.episodes[0].id, item.episodeId)
        assertEquals(1, item.seasonNumber)
        assertEquals(1, item.episodeNumber)
        assertEquals("Épisode 1", item.episodeTitle)
        assertEquals("Show", item.title)

        repo.updateFromEngine(id, DownloadStatus.COMPLETED, 10L, 10L, null)
        val request = repo.playbackRequest(id, 12_000L)!!
        assertEquals(show.id, request.media.id)
        // One row per episode: none of them carries the season's list, which every progress update decodes.
        assertTrue(request.media.seasons.isEmpty())
        assertTrue(request.season!!.episodes.isEmpty())
        assertTrue(dao.rows.none { "s1e2" in it.payload })
        assertEquals(s1.id, request.season?.id)
        assertEquals("s1e1", request.episode?.id)
        assertEquals(12_000L, request.startPositionMs)
        assertEquals("https://a.example/hls.m3u8?resolved", request.source.url)
    }

    @Test
    fun `episode missing from its season is still stored`() = runTest {
        val orphan = Episode(id = "s2e9", number = 9, title = "Bonus", seasonNumber = 2)
        val fake = provider(listOf(source("a", "hls", quality = "480p")))
        val repo = repository()

        val queued = repo.enqueue(show, s2, orphan, DownloadQuality.P480, managerOf(fake)) as EnqueueResult.Queued
        repo.updateFromEngine(queued.id, DownloadStatus.COMPLETED, 1L, 1L, null)

        val request = repo.playbackRequest(queued.id, 0L)!!
        assertEquals(s2.id, request.season?.id)
        assertEquals(orphan.id, request.episode?.id)
        assertEquals(2, request.season?.number)
    }

    @Test
    fun `requested quality picks the closest available height`() = runTest {
        val fake = provider(
            listOf(
                source("a", "1080", quality = "1080p"),
                source("a", "720", quality = "720p"),
                source("a", "360", quality = "360p"),
            ),
        )
        val repo = repository()

        repo.enqueue(film, null, null, DownloadQuality.P480, managerOf(fake))

        assertEquals("https://a.example/360.m3u8?resolved", engine.enqueued.single().url)
        assertEquals("360p", repo.item(film.id)?.qualityLabel)
    }

    @Test
    fun `enqueueing a title already present is a no-op until it failed`() = runTest {
        val fake = provider(listOf(source("a", "720", quality = "720p")))
        val repo = repository()
        val manager = managerOf(fake)

        assertEquals(EnqueueResult.Queued(film.id), repo.enqueue(film, null, null, DownloadQuality.P720, manager))
        assertEquals(1, engine.enqueued.size)

        assertEquals(EnqueueResult.AlreadyPresent(DownloadStatus.QUEUED), repo.enqueue(film, null, null, DownloadQuality.P720, manager))
        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 5L, 10L, null)
        assertEquals(EnqueueResult.AlreadyPresent(DownloadStatus.DOWNLOADING), repo.enqueue(film, null, null, DownloadQuality.P720, manager))
        repo.updateFromEngine(film.id, DownloadStatus.COMPLETED, 10L, 10L, null)
        assertEquals(EnqueueResult.AlreadyPresent(DownloadStatus.COMPLETED), repo.enqueue(film, null, null, DownloadQuality.P720, manager))
        assertEquals(1, engine.enqueued.size)

        repo.updateFromEngine(film.id, DownloadStatus.FAILED, 0L, -1L, "Coupure réseau")
        val createdAt = repo.item(film.id)!!.createdAt
        val again = repo.enqueue(film, null, null, DownloadQuality.P720, manager)

        assertEquals(EnqueueResult.Queued(film.id), again)
        assertEquals(2, engine.enqueued.size)
        assertEquals(createdAt, repo.item(film.id)!!.createdAt)
        assertEquals(DownloadStatus.QUEUED, repo.item(film.id)!!.status)
        assertNull(repo.item(film.id)!!.errorMessage)
    }

    @Test
    fun `no downloadable source fails without storing a row`() = runTest {
        val repo = repository()
        val empty = repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(provider(emptyList())))
        assertEquals(EnqueueResult.Failed(AppStrings.get(Texts.download_no_source)), empty)

        val embedOnly = source("a", "embed", kind = StreamKind.WEB_EMBED)
        val unresolved = repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(provider(listOf(embedOnly))))
        assertEquals(EnqueueResult.Failed(AppStrings.get(Texts.download_no_source)), unresolved)

        assertEquals(emptyList<String>(), dao.rows.map { it.id })
        assertTrue(engine.enqueued.isEmpty())
    }

    @Test
    fun `a web embed resolved to a native stream can be downloaded`() = runTest {
        val embed = source("a", "embed", kind = StreamKind.WEB_EMBED, quality = null)
        val resolvedHls = source("a", "embed-hls", quality = "1080p")
        val fake = ResolvingProvider(
            streamsFor = { listOf(embed) },
            resolver = { ProviderResult.Success(resolvedHls.copy(resolverKey = null)) },
        )
        val repo = repository()

        val result = repo.enqueue(film, null, null, DownloadQuality.P1080, managerOf(fake))

        assertEquals(EnqueueResult.Queued(film.id), result)
        assertEquals("https://a.example/embed-hls.m3u8", engine.enqueued.single().url)
        assertEquals(StreamKind.HLS, engine.enqueued.single().kind)
        assertEquals("1080p", repo.item(film.id)?.qualityLabel)
    }

    @Test
    fun `a web embed whose resolution fails is reported as no source`() = runTest {
        val embed = source("a", "embed", kind = StreamKind.WEB_EMBED)
        val fake = ResolvingProvider(
            streamsFor = { listOf(embed) },
            resolver = { ProviderResult.Failure(ProviderError.Network("Lien expiré")) },
        )
        val repo = repository()

        val result = repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(fake))

        assertEquals(EnqueueResult.Failed(AppStrings.get(Texts.download_no_source)), result)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `retry reuses the stored source without asking the provider again and remove clears everything`() = runTest {
        val fake = provider(listOf(source("a", "720", quality = "720p")))
        val repo = repository()
        val manager = managerOf(fake)
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued

        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 3L, 10L, "Erreur réseau")
        assertEquals(DownloadStatus.FAILED, repo.item(queued.id)!!.status)
        assertEquals(3L, repo.item(queued.id)!!.bytesDownloaded)

        repo.retry(queued.id)

        assertEquals(DownloadStatus.QUEUED, repo.item(queued.id)!!.status)
        assertEquals(0L, repo.item(queued.id)!!.bytesDownloaded)
        assertEquals(-1L, repo.item(queued.id)!!.totalBytes)
        assertNull(repo.item(queued.id)!!.errorMessage)
        assertEquals(2, engine.enqueued.size)
        assertEquals(engine.enqueued[0], engine.enqueued[1])
        assertEquals(1, fake.streamRequests.size)

        repo.remove(queued.id)

        assertEquals(listOf(queued.id), engine.removed)
        assertNull(repo.item(queued.id))
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `retry ignores a completed download and an unknown id`() = runTest {
        val repo = repository()
        val queued = repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(provider(listOf(source("a", "x", quality = "720p"))))) as EnqueueResult.Queued
        repo.updateFromEngine(queued.id, DownloadStatus.COMPLETED, 10L, 10L, null)

        repo.retry(queued.id)
        repo.retry("missing")

        assertEquals(DownloadStatus.COMPLETED, repo.item(queued.id)!!.status)
        assertEquals(1, engine.enqueued.size)
    }

    @Test
    fun `active tasks rebuild the engine queue after a restart`() = runTest {
        val fake = provider(listOf(source("a", "hls", quality = "720p")))
        val repo = repository()
        val manager = managerOf(fake)
        val one = repo.enqueue(show, s1, s1.episodes[0], DownloadQuality.P720, manager) as EnqueueResult.Queued
        val two = repo.enqueue(show, s1, s1.episodes[1], DownloadQuality.P720, manager) as EnqueueResult.Queued
        val filmQueued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued

        repo.updateFromEngine(one.id, DownloadStatus.DOWNLOADING, 5L, 10L, null)
        repo.updateFromEngine(two.id, DownloadStatus.COMPLETED, 10L, 10L, null)
        repo.updateFromEngine(filmQueued.id, DownloadStatus.FAILED, 0L, -1L, "Erreur")
        dao.upsert(
            com.darkflix.tv.data.local.DownloadEntity(
                id = "corrupt",
                mediaId = "x",
                seasonId = null,
                episodeId = null,
                seasonNumber = null,
                episodeNumber = null,
                title = "Corrupt",
                episodeTitle = null,
                posterUrl = null,
                qualityLabel = null,
                status = DownloadStatus.PAUSED.name,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                errorMessage = null,
                payload = "not json",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )

        val tasks = repo.activeTasks()

        assertEquals(listOf(one.id), tasks.map { it.id })
        assertEquals("https://a.example/hls.m3u8?resolved", tasks.single().url)
        assertEquals(StreamKind.HLS, tasks.single().kind)
    }

    @Test
    fun `paused downloads stay active and failed engine callbacks clamp progress`() = runTest {
        val fake = provider(listOf(source("a", "hls", quality = "720p")))
        val repo = repository()
        val queued = repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(fake)) as EnqueueResult.Queued

        repo.updateFromEngine(queued.id, DownloadStatus.PAUSED, -5L, 1_000L, null)

        val item = repo.item(queued.id)!!
        assertEquals(DownloadStatus.PAUSED, item.status)
        assertEquals(0L, item.bytesDownloaded)
        assertEquals(1_000L, item.totalBytes)
        assertEquals(1, repo.activeTasks().size)
        assertTrue(item.isActive)
        assertNotNull(item.updatedAt)
    }

    @Test
    fun `engine removal and downloadsForMedia follow the rows of a title`() = runTest {
        val fake = provider(listOf(source("a", "hls", quality = "720p")))
        val repo = repository()
        val manager = managerOf(fake)
        val e1 = repo.enqueue(show, s1, s1.episodes[0], DownloadQuality.P720, manager) as EnqueueResult.Queued
        val e2 = repo.enqueue(show, s1, s1.episodes[1], DownloadQuality.P720, manager) as EnqueueResult.Queued
        repo.enqueue(film, null, null, DownloadQuality.P720, manager)

        assertEquals(listOf(e1.id, e2.id), repo.downloadsForMedia(show.id).first().map { it.id })
        assertEquals(listOf(film.id), repo.downloadsForMedia(film.id).first().map { it.id })

        repo.onEngineRemoved(e1.id)

        assertNull(repo.item(e1.id))
        assertEquals(listOf(e2.id), repo.downloadsForMedia(show.id).first().map { it.id })
    }

    @Test
    fun `unavailable repository reports no downloads and queues nothing`() = runTest {
        val repo = DownloadRepository.unavailable()
        assertTrue(repo.downloads.first().isEmpty())
        assertNull(repo.item("anything"))
        val result = repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(provider(listOf(source("a", "x", quality = "720p")))))
        // No storage: the row cannot be read back.
        assertEquals(EnqueueResult.Queued(film.id), result)
        assertNull(repo.item(film.id))
    }

    @Test
    fun `retry resolves a fresh source at the stored language and quality and prefers another reader`() = runTest {
        var streams = listOf(source("a", "r1", language = "VF", quality = "480p"))
        val fake = FakeStreamProvider("a", streamsFor = { streams })
        val manager = managerOf(fake)
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(show, s1, s1.episodes[0], DownloadQuality.P480, manager) as EnqueueResult.Queued
        assertEquals("https://a.example/r1.m3u8?resolved", engine.enqueued.single().url)

        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "Erreur serveur (500)")
        streams = listOf(
            source("a", "r1", language = "VF", quality = "480p"),
            source("a", "r2", language = "VF", quality = "480p"),
        )
        repo.retry(queued.id)

        val item = repo.item(queued.id)!!
        assertEquals(DownloadStatus.QUEUED, item.status)
        assertEquals("VF", item.language)
        val task = engine.enqueued.last()
        assertEquals("VF", task.language)
        assertEquals("https://a.example/r2.m3u8?resolved", task.url)
        assertEquals(480, task.height)

        // The fresh source is stored in the payload for offline playback.
        repo.updateFromEngine(queued.id, DownloadStatus.COMPLETED, 10L, 10L, null)
        assertEquals("https://a.example/r2.m3u8?resolved", repo.playbackRequest(queued.id, 0L)!!.source.url)
    }

    @Test
    fun `retry resolves the same reader again to get a new signed link`() = runTest {
        var generation = 0
        val embed = source("a", "embed", language = "VOSTFR", kind = StreamKind.WEB_EMBED)
        val fake = ResolvingProvider(
            streamsFor = { listOf(embed) },
            resolver = {
                generation++
                ProviderResult.Success(
                    source("a", "hls-$generation", language = "VOSTFR", quality = "720p")
                        .copy(url = "https://a.example/live-$generation.m3u8", resolverKey = null),
                )
            },
        )
        val manager = managerOf(fake)
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued
        assertEquals("https://a.example/live-1.m3u8", engine.enqueued.single().url)

        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "Erreur serveur (500)")
        repo.retry(queued.id)

        assertEquals("https://a.example/live-2.m3u8", engine.enqueued.last().url)
        repo.updateFromEngine(queued.id, DownloadStatus.COMPLETED, 1L, 1L, null)
        assertEquals("https://a.example/live-2.m3u8", repo.playbackRequest(queued.id, 0L)!!.source.url)
    }

    @Test
    fun `retry falls back to the stored source when providers find nothing`() = runTest {
        var streams = listOf(source("a", "r1", language = "VF", quality = "720p"))
        val fake = FakeStreamProvider("a", streamsFor = { streams })
        val manager = managerOf(fake)
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued
        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "Erreur")

        streams = emptyList()
        repo.retry(queued.id)

        assertEquals(DownloadStatus.QUEUED, repo.item(queued.id)!!.status)
        assertEquals(engine.enqueued[0], engine.enqueued[1])
    }

    @Test
    fun `retry replaces a failing anime Vidmoly reader with another reader of the same language`() = runTest {
        val anime = Media(
            id = "kitsu:anime:1",
            title = "Anime",
            type = MediaType.ANIME,
            sources = listOf(ProviderRef("anime-sama", "item")),
        )
        val vidmoly = StreamSource(
            providerId = "anime-sama",
            id = "anime-sama:VF:reader-vidmoly",
            label = "Lecteur 1 – Vidmoly",
            url = "https://anime-sama.fr/catalogue/show/vf/saison1",
            kind = StreamKind.WEB_EMBED,
            language = "VF",
            resolverKey = "key-vidmoly",
        )
        val other = vidmoly.copy(id = "anime-sama:VF:reader-2", label = "Lecteur 2 – SendVid", resolverKey = "key-2")
        var generation = 0
        val fake = ResolvingProvider(
            providerId = "anime-sama",
            streamsFor = { listOf(vidmoly, other) },
            resolver = { src ->
                generation++
                ProviderResult.Success(
                    src.copy(
                        url = "https://host.example/${src.id}/$generation.m3u8",
                        kind = StreamKind.HLS,
                        qualityLabel = "1080p",
                        resolverKey = null,
                    ),
                )
            },
        )
        val manager = managerOf(fake)
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(anime, null, null, DownloadQuality.BEST, manager) as EnqueueResult.Queued
        val first = engine.enqueued.single().url
        assertTrue(first.contains("reader-vidmoly"))

        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "Le serveur de la source est indisponible (HTTP 500).")
        repo.retry(queued.id)

        val second = engine.enqueued.last().url
        assertTrue(second.contains("reader-2"))
        assertTrue(second != first)

        // A later failure on the second reader goes back to a fresh link of the first one.
        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "HTTP 500")
        repo.retry(queued.id)
        val third = engine.enqueued.last().url
        assertTrue(third.contains("reader-vidmoly"))
        assertTrue(third != first)
    }

    @Test
    fun `retry does not go back to any reader or host that already failed while another is left`() = runTest {
        fun reader(id: String, host: String) =
            source("a", id, language = "VF", quality = "720p").copy(url = "https://$host/$id.m3u8", resolverKey = null)
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = {
                listOf(reader("r1", "one.example"), reader("r2", "two.example"), reader("r3", "one.example"), reader("r4", "four.example"))
            }),
        )
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued
        suspend fun failAndRetry(): String {
            repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "HTTP 500")
            repo.retry(queued.id)
            return engine.enqueued.last().url
        }

        assertEquals("https://one.example/r1.m3u8", engine.enqueued.single().url)
        assertEquals("https://two.example/r2.m3u8", failAndRetry())
        // r1 failed already, and r3 is on its host.
        assertEquals("https://four.example/r4.m3u8", failAndRetry())
        // Only r3 has not failed.
        assertEquals("https://one.example/r3.m3u8", failAndRetry())
        // Nothing else is left: a failed one is taken again rather than giving up.
        assertTrue(failAndRetry() != "https://one.example/r3.m3u8")

        // Failures are forgotten after a while.
        now += 60 * 60 * 1000L
        assertEquals("https://two.example/r2.m3u8", failAndRetry())
        assertEquals("https://four.example/r4.m3u8", failAndRetry())
    }

    @Test
    fun `retry keeps the requested height while a failed reader still offers it, for every episode`() = runTest {
        fun reader(id: String, host: String, quality: String) =
            source("a", id, language = "VF", quality = quality).copy(url = "https://$host/$id.m3u8", resolverKey = null)
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = {
                listOf(reader("hd", "one.example", "1080p"), reader("sd", "two.example", "480p"))
            }),
        )
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val ids = s1.episodes.map {
            (repo.enqueue(show, s1, it, DownloadQuality.P1080, manager) as EnqueueResult.Queued).id
        }

        ids.forEach { id ->
            repo.updateFromEngine(id, DownloadStatus.FAILED, 0L, -1L, "HTTP 500")
            repo.retry(id)
            assertEquals("https://one.example/hd.m3u8", engine.enqueued.last().url)
            assertEquals(1080, engine.enqueued.last().height)
        }
    }

    @Test
    fun `a new link drops the bytes of the old one, the same link keeps them`() = runTest {
        var url = "https://a.example/first.m3u8"
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = { listOf(source("a", "r", quality = "720p").copy(url = url, resolverKey = null)) }),
        )
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued
        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 3L, 10L, AppStrings.get(Texts.download_failed_network))

        repo.retry(queued.id)
        assertTrue(engine.discarded.isEmpty())

        url = "https://a.example/second.m3u8"
        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 3L, 10L, "x")
        repo.retry(queued.id)
        assertEquals(listOf(queued.id), engine.discarded)

        // Asking for the failed title again is the same replacement.
        url = "https://a.example/third.m3u8"
        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 3L, 10L, "x")
        repo.enqueue(film, null, null, DownloadQuality.P720, manager)
        assertEquals(listOf(queued.id, queued.id), engine.discarded)
    }

    @Test
    fun `retrying an unchanged playlist link fetches it again unless only the network or the disk failed`() = runTest {
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = { listOf(source("a", "r", quality = "720p").copy(resolverKey = null)) }),
        )
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued
        suspend fun failThenRetry(message: String) {
            repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 3L, 10L, message)
            repo.retry(queued.id)
        }

        failThenRetry(AppStrings.get(Texts.download_failed_network))
        failThenRetry(AppStrings.get(Texts.download_no_space))
        assertTrue(engine.discarded.isEmpty())

        // The cached playlist names signed segment addresses that no longer answer.
        failThenRetry(AppStrings.get(Texts.download_failed_expired))
        assertEquals(listOf(queued.id), engine.discarded)
    }

    @Test
    fun `retry does not bring back a download removed while it was looking for a link`() = runTest {
        var removeDuringProbe: (suspend () -> Unit)? = null
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = {
                removeDuringProbe?.let { runBlocking { it() } }
                listOf(source("a", "720", quality = "720p"))
            }),
        )
        val repo = DownloadRepository(dao, clock = { now++ }, providerManager = manager).also { it.attachEngine(engine) }
        val queued = repo.enqueue(film, null, null, DownloadQuality.P720, manager) as EnqueueResult.Queued
        repo.updateFromEngine(queued.id, DownloadStatus.FAILED, 0L, -1L, "x")

        removeDuringProbe = { repo.remove(queued.id) }
        repo.retry(queued.id)

        assertNull(repo.item(queued.id))
        assertEquals(1, engine.enqueued.size)
    }

    @Test
    fun `nothing is queued without free space`() = runTest {
        val fake = provider(listOf(source("a", "720", quality = "720p")))
        val manager = managerOf(fake)
        val repo = repository()
        engine.freeBytes = 10L * 1024 * 1024

        val result = repo.enqueue(film, null, null, DownloadQuality.P720, manager)

        assertEquals(EnqueueResult.Failed(AppStrings.get(Texts.download_no_space)), result)
        assertTrue(dao.rows.isEmpty())
        assertTrue(engine.enqueued.isEmpty())

        engine.freeBytes = Long.MAX_VALUE
        repo.enqueue(film, null, null, DownloadQuality.P720, manager)
        repo.updateFromEngine(film.id, DownloadStatus.FAILED, 3L, 10L, "x")
        engine.freeBytes = 0L
        repo.retry(film.id)

        assertEquals(DownloadStatus.FAILED, repo.item(film.id)!!.status)
        assertEquals(AppStrings.get(Texts.download_no_space), repo.item(film.id)!!.errorMessage)
        assertEquals(1, engine.enqueued.size)
    }

    /** Provider whose embeds resolve to a different stream; records stream requests. */
    private class ResolvingProvider(
        private val streamsFor: (StreamRequest) -> List<StreamSource>,
        private val resolver: (StreamSource) -> ProviderResult<StreamSource>,
        private val providerId: String = "a",
    ) : MediaProvider, ResolvableStreams {
        var streamCalls = 0

        override val info = ProviderInfo(
            id = providerId,
            displayName = providerId.uppercase(),
            capabilities = ProviderCapability.entries.toSet(),
            supportedTypes = MediaType.entries.toSet(),
        )

        override suspend fun details(ref: ProviderRef): ProviderResult<Media> = ProviderResult.Failure(ProviderError.NotFound())

        override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> = ProviderResult.Success(emptyList())

        override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
            streamCalls++
            return ProviderResult.Success(streamsFor(request))
        }

        override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> = resolver(source)
    }
}
