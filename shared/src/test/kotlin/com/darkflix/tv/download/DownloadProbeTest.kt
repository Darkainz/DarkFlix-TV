package com.darkflix.tv.download

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.SkipKind
import com.darkflix.tv.playback.SkipTime
import com.darkflix.tv.playback.episode
import com.darkflix.tv.playback.managerOf
import com.darkflix.tv.playback.season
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadProbeTest {
    private val dao = FakeDownloadDao()
    private val engine = FakeDownloadEngine()

    private fun repository(
        probe: StreamProbe = StreamProbe.None,
        skipTimes: SkipTimesSource = SkipTimesSource.None,
    ) = DownloadRepository(dao, clock = { 1_000L }, streamProbe = probe, skipTimesSource = skipTimes)
        .also { it.attachEngine(engine) }

    private val film = Media(
        id = "a:Heat",
        title = "Heat",
        type = MediaType.MOVIE,
        backdropUrl = "https://img.example/heat.jpg",
        sources = listOf(ProviderRef("a", "Heat"), ProviderRef("b", "Heat")),
    )

    /** Source that is already playable without a resolver step. */
    private fun direct(provider: String, id: String, quality: String?, kind: StreamKind = StreamKind.HLS) =
        source(provider, id, quality = quality, kind = kind).copy(resolverKey = null)

    @Test
    fun `probe queries every provider and ranks real manifest heights best first`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "auto", quality = "HD"),
                    direct("a", "low", quality = "360p"),
                )
            },
        )
        val b = FakeStreamProvider(
            "b",
            streamsFor = {
                listOf(
                    direct("b", "prog", quality = "1080p", kind = StreamKind.PROGRESSIVE),
                    direct("b", "mid", quality = "720p"),
                )
            },
        )
        val inspected = mutableListOf<String>()
        val probe = StreamProbe { src, _ ->
            inspected += src.url
            when {
                src.url.contains("/auto") -> StreamProbeResult(height = 1080, bitrateBps = 5_000_000)
                src.url.contains("/low") -> StreamProbeResult(height = 360, bitrateBps = 800_000)
                src.url.contains("/mid") -> StreamProbeResult(height = 720, bitrateBps = 2_500_000)
                else -> StreamProbeResult()
            }
        }
        val fetched = repository(probe).probe(film, null, null, managerOf(a, b))

        // Every enabled streaming provider was asked exactly once.
        assertEquals(1, a.streamRequests.size)
        assertEquals(1, b.streamRequests.size)
        // HLS/DASH manifests were read; the progressive file was not downloaded just to be probed.
        assertEquals(setOf("https://a.example/auto.m3u8", "https://a.example/low.m3u8", "https://b.example/mid.m3u8"), inspected.toSet())
        // Best first: 1080 (a) before 1080 (b label), 720, 360; ties keep provider order.
        assertEquals(listOf(1080, 1080, 720, 360), fetched.candidates.map { it.height })
        assertEquals(
            listOf("https://a.example/auto.m3u8", "https://b.example/prog.m3u8", "https://b.example/mid.m3u8", "https://a.example/low.m3u8"),
            fetched.candidates.map { it.source.url },
        )
        // The provider label ("HD") is replaced by the real probed height.
        assertEquals("1080p", fetched.candidates.first().qualityLabel)
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720), DownloadQuality(360)),
            fetched.options,
        )
        assertEquals("https://b.example/mid.m3u8", fetched.select(DownloadQuality(720))?.source?.url)
        assertEquals("https://a.example/auto.m3u8", fetched.select(DownloadQuality.BEST)?.source?.url)
        assertTrue(engine.enqueued.isEmpty())
    }

    @Test
    fun `probe reports a language as soon as its source is found before reading its manifest`() = runTest {
        val release = CompletableDeferred<Unit>()
        val manifestProbe = StreamProbe { _, _ ->
            release.await()
            StreamProbeResult(height = 1080)
        }
        val a = FakeStreamProvider(
            "a",
            streamsFor = { listOf(direct("a", "vf", quality = "HD").copy(language = "VF")) },
        )
        val partials = mutableListOf<DownloadProbe>()
        val repo = repository(manifestProbe)
        val manager = managerOf(a)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))
        val call = async { repo.probe(title, null, null, manager) { partials += it } }
        runCurrent()

        // The language is already selectable while its resolution is still being read.
        val partial = partials.last()
        assertEquals(listOf("VF"), partial.languages)
        assertTrue(partial.hasPending("VF"))
        assertTrue(partial.candidates.single().pending)
        assertTrue(partial.optionsFor("VF").isEmpty())

        release.complete(Unit)
        val fetched = call.await()

        assertTrue(fetched.candidates.none { it.pending })
        assertTrue(!fetched.hasPending("VF"))
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(1080)), fetched.optionsFor("VF"))
        assertEquals(listOf(1080), fetched.candidates.map { it.height })
    }

    @Test
    fun `anime probe picks Vidmoly right away and ignores other readers and slow providers`() = runTest {
        val animeSama = ReaderProvider(
            "anime-sama",
            listOf(
                source("anime-sama", "reader1", language = "VOSTFR", kind = StreamKind.WEB_EMBED, label = "Lecteur 1 · SendVid"),
                source("anime-sama", "vidmoly-vostfr", language = "VOSTFR", kind = StreamKind.WEB_EMBED, label = "Lecteur 2 · Vidmoly"),
                source("anime-sama", "reader3", language = "VF", kind = StreamKind.WEB_EMBED, label = "Lecteur 1 · SendVid"),
                source("anime-sama", "vidmoly-vf", language = "VF", kind = StreamKind.WEB_EMBED, label = "Lecteur 2 · Vidmoly"),
            ),
        )
        val slow = ReaderProvider(
            "slow",
            listOf(source("slow", "late", kind = StreamKind.WEB_EMBED, label = "Late")),
            streamDelay = 4_000,
        )
        val partials = mutableListOf<DownloadProbe>()
        val repo = repository(StreamProbe { _, _ -> StreamProbeResult(height = 1080) })
        val anime = Media(
            id = "kitsu:1",
            title = "Anime",
            type = MediaType.ANIME,
            sources = listOf(ProviderRef("anime-sama", "Anime"), ProviderRef("slow", "Anime")),
        )

        val fetched = repo.probe(anime, null, null, managerOf(animeSama, slow)) { partials += it }

        // No waiting for the 4-second provider: Vidmoly was enough.
        assertTrue(testScheduler.currentTime < 4_000)
        // Only Vidmoly readers were resolved; the other readers were never touched.
        assertEquals(listOf("vidmoly-vf", "vidmoly-vostfr"), animeSama.resolvedIds.sorted())
        assertTrue(slow.resolvedIds.isEmpty())
        // Languages showed up before their resolution was known.
        assertTrue(
            partials.any { probe ->
                probe.languages == listOf("VOSTFR", "VF") && probe.candidates.all { it.pending }
            },
        )
        assertEquals(listOf(1080, 1080), fetched.candidates.map { it.height })
        assertEquals(listOf("VOSTFR", "VF"), fetched.languages)
        assertTrue(fetched.candidates.all { !it.pending })
    }

    @Test
    fun `anime probe still tries another reader when Vidmoly fails`() = runTest {
        val animeSama = ReaderProvider(
            "anime-sama",
            listOf(
                source("anime-sama", "vidmoly", language = "VOSTFR", kind = StreamKind.WEB_EMBED, label = "Lecteur 1 · Vidmoly"),
                source("anime-sama", "backup", language = "VOSTFR", kind = StreamKind.WEB_EMBED, label = "Lecteur 2 · SendVid"),
            ),
            failIds = setOf("vidmoly"),
        )
        val repo = repository(StreamProbe { _, _ -> StreamProbeResult(height = 720) })
        val anime = Media(
            id = "kitsu:2",
            title = "Anime",
            type = MediaType.ANIME,
            sources = listOf(ProviderRef("anime-sama", "Anime")),
        )

        val fetched = repo.probe(anime, null, null, managerOf(animeSama))

        assertEquals(listOf("vidmoly", "backup"), animeSama.resolvedIds)
        assertEquals(720, fetched.candidates.single().height)
        assertEquals("VOSTFR", fetched.candidates.single().language)
    }

    @Test
    fun `film probe stops waiting for slow providers once a source is resolved and probed`() = runTest {
        val fast = FakeStreamProvider(
            "a",
            streamsFor = { listOf(direct("a", "fast", quality = "HD")) },
        )
        val slow = FakeStreamProvider(
            "b",
            streamDelay = 4_000,
            streamsFor = { listOf(direct("b", "slow", quality = "1080p")) },
        )
        val repo = DownloadRepository(
            dao,
            clock = { 1_000L },
            streamProbe = StreamProbe { _, _ -> StreamProbeResult(height = 720) },
            probeGraceMillis = 100,
        ).also { it.attachEngine(engine) }

        val fetched = repo.probe(film, null, null, managerOf(fast, slow))

        assertTrue(testScheduler.currentTime < 4_000)
        assertEquals(listOf("https://a.example/fast.m3u8"), fetched.candidates.map { it.source.url })
        assertEquals(720, fetched.candidates.single().height)
    }

    @Test
    fun `probe resolves web embeds to native streams before ranking`() = runTest {
        val embed = source("a", "embed", kind = StreamKind.WEB_EMBED, quality = null)
        val resolvedHls = source("a", "embed-hls", quality = null).copy(resolverKey = null)
        val provider = EmbedProvider(listOf(embed), resolvedHls)
        val probe = StreamProbe { _, _ -> StreamProbeResult(height = 1080, bitrateBps = 4_000_000) }
        val manager = managerOf(provider)

        val fetched = repository(probe).probe(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, manager)

        assertEquals(1, provider.streamCalls)
        assertEquals(1, provider.resolveCalls)
        assertEquals(StreamKind.HLS, fetched.candidates.single().source.kind)
        assertEquals("https://a.example/embed-hls.m3u8", fetched.candidates.single().source.url)
        assertEquals(1080, fetched.candidates.single().height)
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(1080)), fetched.options)
    }

    @Test
    fun `confirming a probed quality queues the held stream without asking providers again`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "auto", quality = "HD"),
                    direct("a", "low", quality = "480p"),
                )
            },
        )
        val probe = StreamProbe { src, _ -> StreamProbeResult(height = if (src.url.contains("/auto")) 1080 else 480) }
        val repo = repository(probe)
        val manager = managerOf(a)
        val fetched = repo.probe(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, manager)
        assertEquals(1, a.streamRequests.size)

        val result = repo.enqueue(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, DownloadQuality(480), manager, probe = fetched)

        assertEquals(EnqueueResult.Queued(film.id), result)
        // No new provider call nor manifest read: the probe held the resolved stream.
        assertEquals(1, a.streamRequests.size)
        assertEquals("https://a.example/low.m3u8", engine.enqueued.single().url)
        // The engine learns the chosen height so it can keep only that HLS variant.
        assertEquals(480, engine.enqueued.single().height)
        assertEquals("480p", repo.item(film.id)?.qualityLabel)
        // Re-queued tasks (app restart, retry) carry the same height back.
        assertEquals(480, repo.activeTasks().single().height)
        repo.updateFromEngine(film.id, DownloadStatus.COMPLETED, 10L, 10L, null)
        assertEquals("https://a.example/low.m3u8", repo.playbackRequest(film.id, 0L)?.source?.url)
    }

    @Test
    fun `a probe made for another piece is ignored and providers are asked again`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "hls", quality = "720p")) })
        val repo = repository()
        val manager = managerOf(a)
        val show = Media(id = "a:Show", title = "Show", type = MediaType.SERIES, sources = listOf(ProviderRef("a", "Show")))
        val s1 = season(1, episodes = listOf(episode(1), episode(2)))

        val firstProbe = repo.probe(show, s1, s1.episodes[0], manager)
        assertEquals(1, a.streamRequests.size)

        // The probe of episode 1 cannot be reused for episode 2.
        val result = repo.enqueue(show, s1, s1.episodes[1], DownloadQuality.P720, manager, probe = firstProbe)
        assertTrue(result is EnqueueResult.Queued)
        assertEquals(2, a.streamRequests.size)
        assertEquals("s1e2", a.streamRequests.last().episode?.id)
    }

    @Test
    fun `mixed known and unknown languages expose an explicit Inconnue choice for untagged sources`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "vf", quality = "1080p").copy(language = "VFF"),
                    direct("a", "untagged", quality = "720p").copy(language = null),
                )
            },
        )
        val repo = repository(StreamProbe { src, _ ->
            StreamProbeResult(height = if (src.url.contains("/vf")) 1080 else 720)
        })
        val fetched = repo.probe(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, managerOf(a))

        assertEquals(listOf("VF", AppStrings.get(Texts.download_language_unknown)), fetched.languages)
        assertEquals(listOf(1080), fetched.optionsFor("VF").mapNotNull { it.height })
        // VFF shares the canonical VF group, while the Inconnue group holds only the untagged source.
        assertEquals("https://a.example/vf.m3u8", fetched.select(DownloadQuality(1080), language = "VFF")?.source?.url)
        val unknownChoice = fetched.select(DownloadQuality(720), language = AppStrings.get(Texts.download_language_unknown))
        assertEquals("https://a.example/untagged.m3u8", unknownChoice?.source?.url)

        val result = repo.enqueue(
            film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null,
            DownloadQuality(720), managerOf(a), probe = fetched,
            language = AppStrings.get(Texts.download_language_unknown),
        )
        assertEquals(EnqueueResult.Queued(film.id), result)
        assertEquals("https://a.example/untagged.m3u8", engine.enqueued.single().url)
    }

    @Test
    fun `unprobed HD label stays unknown quality and never invents 720p`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "hd", quality = "HD")) })
        val fetched = repository(StreamProbe { _, _ -> StreamProbeResult() })
            .probe(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, managerOf(a))

        assertTrue(fetched.languages.isEmpty())
        assertEquals(listOf(DownloadQuality.UNKNOWN), fetched.options)
        assertEquals("HD", fetched.select(DownloadQuality.UNKNOWN)?.qualityLabel)
    }

    @Test
    fun `manifest audio and subtitle tracks identify VOSTFR on an untagged source`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "ja", quality = "Auto")) })
        val fetched = repository(StreamProbe { _, _ ->
            StreamProbeResult(heights = listOf(1080), audioLanguages = listOf("ja"), subtitleLanguages = listOf("fr"))
        }).probe(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, managerOf(a))

        assertEquals(listOf("VOSTFR"), fetched.languages)
        assertEquals("VOSTFR", fetched.candidates.single().language)
    }

    @Test
    fun `film probe window allows a provider answering after 2 seconds`() = runTest {
        val fast = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "fast", quality = "720p")) })
        val slower = FakeStreamProvider("b", streamDelay = 2_000, streamsFor = { listOf(direct("b", "slow", quality = "1080p")) })
        val repo = repository(StreamProbe { src, _ ->
            StreamProbeResult(height = if (src.url.contains("/fast")) 720 else 1080)
        })

        val fetched = repo.probe(film.copy(sources = listOf(ProviderRef("a", "Heat"), ProviderRef("b", "Heat"))), null, null, managerOf(fast, slower))

        assertEquals(setOf("https://a.example/fast.m3u8", "https://b.example/slow.m3u8"), fetched.candidates.map { it.source.url }.toSet())
        assertEquals(2_000L, testScheduler.currentTime)
    }

    @Test
    fun `probe without any downloadable stream is empty and explains the failure`() = runTest {
        val embedOnly = EmbedProvider(listOf(source("a", "embed", kind = StreamKind.WEB_EMBED)), resolved = null)
        val repo = repository()
        val manager = managerOf(embedOnly)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))

        val fetched = repo.probe(title, null, null, manager)
        assertTrue(fetched.isEmpty)
        assertTrue(fetched.options.isEmpty())
        assertNull(fetched.select(DownloadQuality.BEST))

        val result = repo.enqueue(title, null, null, DownloadQuality.BEST, manager)
        assertEquals(EnqueueResult.Failed(AppStrings.get(Texts.download_no_source)), result)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `document download stores the real probed resolution`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "auto", quality = "HD")) })
        val probe = StreamProbe { _, _ -> StreamProbeResult(height = 1080) }
        val repo = repository(probe)
        val manager = managerOf(a)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))
        val fetched = repo.probe(title, null, null, manager)

        repo.enqueue(title, null, null, DownloadQuality.BEST, manager, probe = fetched)

        // The stored label is the height read from the manifest, not the vague "HD" label.
        assertEquals("1080p", repo.item(film.id)?.qualityLabel)
    }

    @Test
    fun `probe lists every height advertised by a manifest and enqueues the chosen one`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = { listOf(direct("a", "master", quality = "HD")) },
        )
        val probe = StreamProbe { _, _ ->
            StreamProbeResult(heights = listOf(1080, 720, 480, 360), bitrateBps = 5_000_000)
        }
        val repo = repository(probe)
        val manager = managerOf(a)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))

        val fetched = repo.probe(title, null, null, manager)

        assertEquals(listOf(1080, 720, 480, 360), fetched.candidates.single().availableHeights)
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720), DownloadQuality(480), DownloadQuality(360)),
            fetched.options,
        )
        val chosen = fetched.select(DownloadQuality(480))!!
        assertEquals(480, chosen.height)
        assertEquals(listOf(480), chosen.availableHeights)

        repo.enqueue(title, null, null, DownloadQuality(480), manager, probe = fetched)

        val task = engine.enqueued.single()
        assertEquals(480, task.height)
        assertEquals("480p", repo.item(film.id)?.qualityLabel)
        assertEquals(480, repo.activeTasks().single().height)
    }

    @Test
    fun `probe groups candidates by language and offers only that language's resolutions`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "vostfr-master", quality = "HD").copy(language = "VOSTFR"),
                    direct("a", "vf-1080", quality = "1080p").copy(language = "VF"),
                    direct("a", "vf-720", quality = "720p").copy(language = "VF"),
                )
            },
        )
        val probe = StreamProbe { src, _ ->
            when {
                src.url.contains("vostfr-master") -> StreamProbeResult(heights = listOf(1080, 720, 480, 360))
                src.url.contains("vf-1080") -> StreamProbeResult(height = 1080)
                else -> StreamProbeResult(height = 720)
            }
        }
        val repo = repository(probe)
        val manager = managerOf(a)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))

        val fetched = repo.probe(title, null, null, manager)

        assertEquals(listOf("VOSTFR", "VF"), fetched.languages)
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720), DownloadQuality(480), DownloadQuality(360)),
            fetched.optionsFor("VOSTFR"),
        )
        assertEquals(
            listOf(DownloadQuality.BEST, DownloadQuality(1080), DownloadQuality(720)),
            fetched.optionsFor("VF"),
        )
        // Language picks are case-insensitive and a missing language has no choices.
        assertEquals("VF", fetched.candidatesFor("vf").first().language)
        assertTrue(fetched.optionsFor("VO").isEmpty())
        assertNull(fetched.select(DownloadQuality.BEST, language = "VO"))

        // An explicit language keeps only its own candidates.
        val result = repo.enqueue(title, null, null, DownloadQuality(720), manager, probe = fetched, language = "vf")
        assertEquals(EnqueueResult.Queued(film.id), result)
        assertEquals("https://a.example/vf-720.m3u8", engine.enqueued.single().url)
        assertEquals("720p", repo.item(film.id)?.qualityLabel)
        assertEquals("VF", repo.item(film.id)?.language)
    }

    @Test
    fun `a size is estimated from the bitrate and the duration, and only from both`() {
        val source = DownloadSource("a", "r", "r", "https://a.example/m.m3u8", StreamKind.HLS)
        val candidate = DownloadCandidate(source, height = 1080, heights = listOf(1080, 720), bitrates = mapOf(1080 to 8_000_000L))
        val probe = DownloadProbe("m", null, null, listOf(candidate), durationSeconds = 100)

        assertEquals(100_000_000L, probe.estimatedBytes(DownloadQuality(1080)))
        assertEquals(100_000_000L, probe.estimatedBytes(DownloadQuality.BEST))
        assertNull(probe.estimatedBytes(DownloadQuality(720)))
        assertNull(probe.estimatedBytes(DownloadQuality.UNKNOWN))
        assertNull(probe.copy(durationSeconds = null).estimatedBytes(DownloadQuality.BEST))
    }

    @Test
    fun `a VOSTFR estimate leaves out the French audio the download drops`() = runTest {
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = {
                listOf(
                    direct("a", "vost", quality = null, kind = StreamKind.DASH).copy(language = "VOSTFR"),
                    direct("a", "vf", quality = null, kind = StreamKind.DASH).copy(language = "VF"),
                )
            }),
        )
        val probe = StreamProbe { _, _ ->
            StreamProbeResult(heights = listOf(1080), bitrates = mapOf(1080 to 5_000_000L), frenchAudioBps = 128_000L)
        }

        val result = repository(probe).probe(film, null, null, manager)

        assertEquals(4_872_000L, result.select(DownloadQuality.P1080, "VOSTFR")!!.bitrates[1080])
        assertEquals(5_000_000L, result.select(DownloadQuality.P1080, "VF")!!.bitrates[1080])
    }

    @Test
    fun `each HLS height keeps the bitrate of the variant a download would take`() {
        val result = ManifestParsing.hls(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=6000,AVERAGE-BANDWIDTH=5000,RESOLUTION=1920x1080
            a.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4000,RESOLUTION=1920x1080
            b.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000,RESOLUTION=1280x720
            c.m3u8
            #EXT-X-STREAM-INF:RESOLUTION=640x360
            d.m3u8
            """.trimIndent(),
        )
        assertEquals(mapOf(1080 to 5000L, 720 to 2000L), result.bitrates)
    }

    @Test
    fun `dialog state waits for an explicit language and preselects only a saved preference`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "vostfr", quality = "1080p").copy(language = "VOSTFR"),
                    direct("a", "vf", quality = "720p").copy(language = "VF"),
                )
            },
        )
        val repo = repository()
        val manager = managerOf(a)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))
        val fetched = repo.probe(title, null, null, manager)

        val fresh = DownloadQualityUiState.fromProbe(fetched, preferredLanguage = null)
        assertEquals(listOf("VOSTFR", "VF"), fresh.languages)
        assertNull(fresh.selectedLanguage)
        assertTrue(fresh.needsLanguage)
        assertTrue(fresh.options.isEmpty())

        val saved = DownloadQualityUiState.fromProbe(fetched, preferredLanguage = "vf")
        assertEquals("VF", saved.selectedLanguage)
        assertEquals(listOf(DownloadQuality.BEST, DownloadQuality(720)), saved.options)
        assertTrue(!saved.needsLanguage)

        // A saved language that this title does not offer does not pick another one automatically.
        val other = DownloadQualityUiState.fromProbe(fetched, preferredLanguage = "VO")
        assertNull(other.selectedLanguage)
        assertTrue(other.needsLanguage)
        assertTrue(other.options.isEmpty())
    }

    @Test
    fun `dialog state shows a pending language before its resolution is ready`() {
        val pending = DownloadProbe(
            mediaId = film.id,
            seasonId = null,
            episodeId = null,
            candidates = listOf(
                DownloadCandidate(
                    source = DownloadSource(
                        providerId = "a",
                        id = "vf",
                        label = "VF",
                        url = "https://a.example/vf.m3u8",
                        kind = StreamKind.HLS,
                        language = "VF",
                    ),
                    pending = true,
                ),
            ),
        )

        val fresh = DownloadQualityUiState.fromProbe(pending, preferredLanguage = null)
        assertEquals(listOf("VF"), fresh.languages)
        assertTrue(fresh.needsLanguage)
        assertTrue(fresh.options.isEmpty())
        assertTrue(!fresh.probingQuality)

        val preselected = DownloadQualityUiState.fromProbe(pending, preferredLanguage = "VF")
        assertEquals("VF", preselected.selectedLanguage)
        assertTrue(preselected.probingQuality)
        assertTrue(preselected.options.isEmpty())

        val picked = fresh.copy(selectedLanguage = "VF").merged(pending, preferredLanguage = null)
        assertEquals("VF", picked.selectedLanguage)
        assertTrue(picked.probingQuality)
        assertTrue(picked.options.isEmpty())
    }

    @Test
    fun `enqueue fails clearly when the chosen language is no longer offered`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = { listOf(direct("a", "vf", quality = "1080p").copy(language = "VF")) },
        )
        val repo = repository()
        val manager = managerOf(a)
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))

        val result = repo.enqueue(title, null, null, DownloadQuality.BEST, manager, language = "VOSTFR")

        assertEquals(EnqueueResult.Failed(AppStrings.get(Texts.download_language_unavailable)), result)
        assertTrue(dao.rows.isEmpty())
        assertTrue(engine.enqueued.isEmpty())
    }

    @Test
    fun `downloads expose the snapshot kind, hero backdrop and progress percent`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "hls", quality = "720p")) })
        val repo = repository()
        val title = film.copy(sources = listOf(ProviderRef("a", "Heat")))
        repo.enqueue(title, null, null, DownloadQuality.P720, managerOf(a))

        val queued = repo.item(film.id)!!
        assertEquals(MediaType.MOVIE, queued.mediaType)
        assertEquals("https://img.example/heat.jpg", queued.backdropUrl)
        assertEquals(0, queued.percent)

        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 255L, 1_000L, null)
        assertEquals(25, repo.item(film.id)?.percent)
        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 999L, 1_000L, null)
        assertEquals(99, repo.item(film.id)?.percent)
        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 3_000L, 1_000L, null)
        assertEquals(100, repo.item(film.id)?.percent)
        // Completed is always 100, even if the engine never reported a total size.
        repo.updateFromEngine(film.id, DownloadStatus.COMPLETED, 10L, -1L, null)
        assertEquals(100, repo.item(film.id)?.percent)
        // Without a total size, an active download cannot show a percentage yet.
        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 10L, -1L, null)
        assertEquals(0, repo.item(film.id)?.percent)
        // HLS streams have no total size: the engine percentage drives the badge and progress bar.
        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 250_000L, -1L, null, percentDownloaded = 42)
        val hls = repo.item(film.id)!!
        assertEquals(42, hls.percent)
        assertEquals(0.42f, hls.fraction, 0.001f)
        // Even if the engine reports 100 while not complete, the badge waits for COMPLETED.
        repo.updateFromEngine(film.id, DownloadStatus.DOWNLOADING, 250_000L, -1L, null, percentDownloaded = 100)
        assertEquals(99, repo.item(film.id)?.percent)
    }

    @Test
    fun `anime episode downloads save AniSkip times and hand them to the offline player`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "hls", quality = "1080p")) })
        val calls = mutableListOf<Pair<String, Int>>()
        val skip = listOf(
            SkipTime(90_000L, 180_000L, SkipKind.INTRO),
            SkipTime(1_300_000L, 1_390_000L, SkipKind.OUTRO),
        )
        val repo = repository(skipTimes = SkipTimesSource { malId, number -> calls += malId to number; skip })
        val anime = Media(
            id = "kitsu:1",
            title = "Anime",
            type = MediaType.ANIME,
            externalIds = ExternalIds(malId = "21"),
            sources = listOf(ProviderRef("a", "Anime")),
        )
        val s1 = season(1, episodes = listOf(episode(3)))
        val manager = managerOf(a)

        val queued = repo.enqueue(anime, s1, s1.episodes[0], DownloadQuality.P1080, manager) as EnqueueResult.Queued
        assertEquals(listOf("21" to 3), calls)

        // Not complete yet: nothing to play.
        assertNull(repo.playbackRequest(queued.id, 0L))

        repo.updateFromEngine(queued.id, DownloadStatus.COMPLETED, 10L, 10L, null)
        val request = repo.playbackRequest(queued.id, 0L)!!
        assertEquals(skip, request.skipTimes)
        // Saved in the row itself: a second read from the stored payload gives them back too.
        assertEquals(skip, repo.item(queued.id)?.let { repo.playbackRequest(it.id, 0L)?.skipTimes })
    }

    @Test
    fun `skip times are only requested for anime episodes with a MyAnimeList id`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "hls", quality = "720p")) })
        val calls = mutableListOf<Pair<String, Int>>()
        val repo = repository(skipTimes = SkipTimesSource { malId, number -> calls += malId to number; emptyList() })
        val manager = managerOf(a)
        val s1 = season(1, episodes = listOf(episode(1), episode(2)))

        val series = Media(id = "tmdb:tv:1", title = "Show", type = MediaType.SERIES, sources = listOf(ProviderRef("a", "Show")))
        repo.enqueue(series, s1, s1.episodes[0], DownloadQuality.P720, manager)
        val animeWithoutMal = Media(id = "kitsu:2", title = "Anime", type = MediaType.ANIME, sources = listOf(ProviderRef("a", "Anime")))
        repo.enqueue(animeWithoutMal, s1, s1.episodes[0], DownloadQuality.P720, manager)
        repo.enqueue(series, null, null, DownloadQuality.P720, manager)

        assertTrue(calls.isEmpty())
    }

    @Test
    fun `download ids and item percent handle films and episodes`() {
        assertEquals("a:Heat", DownloadRepository.downloadId("a:Heat", null, null))
        assertEquals("a:Show|s1|e1", DownloadRepository.downloadId("a:Show", "s1", "e1"))
        val item = com.darkflix.tv.download.DownloadItem(
            id = "x", mediaId = "m", seasonId = null, episodeId = null, seasonNumber = null, episodeNumber = null,
            title = "T", episodeTitle = null, posterUrl = null, qualityLabel = null, status = DownloadStatus.DOWNLOADING,
            bytesDownloaded = 1L, totalBytes = 3L, errorMessage = null, createdAt = 0L, updatedAt = 0L,
        )
        assertEquals(33, item.percent)
        assertEquals(100, item.copy(status = DownloadStatus.COMPLETED, bytesDownloaded = 0L, totalBytes = -1L).percent)
        assertEquals(0, item.copy(totalBytes = -1L).percent)
        assertEquals(100, item.copy(bytesDownloaded = 9L).percent)
    }

    private val show = Media(
        id = "kitsu:frieren",
        title = "Frieren",
        type = MediaType.ANIME,
        sources = listOf(ProviderRef("anime-sama", "Frieren")),
    )

    private fun reader(id: String, language: String, label: String) =
        source("anime-sama", id, language = language, kind = StreamKind.WEB_EMBED, label = label)

    @Test
    fun `a language still being checked when the window closes is not reported as absent`() = runTest {
        val provider = ReaderProvider(
            "anime-sama",
            listOf(reader("vostfr", "VOSTFR", "Vidmoly"), reader("vf", "VF", "Vidmoly")),
            resolveDelays = mapOf("vostfr" to 5_000L),
        )
        val repo = DownloadRepository(dao, clock = { 1_000L }, animeProbeDeadlineMillis = 1_000L)
            .also { it.attachEngine(engine) }
        val manager = managerOf(provider)

        val fetched = repo.probe(show, null, null, manager)

        assertEquals(listOf("VOSTFR", "VF"), fetched.languages)
        // Asking for it checks it again, to its end.
        val result = repo.enqueue(show, null, null, DownloadQuality.BEST, manager, fetched, "VOSTFR")
        assertEquals(EnqueueResult.Queued(show.id), result)
        assertEquals("https://anime-sama.example/vostfr-hls.m3u8", engine.enqueued.single().url)
    }

    @Test
    fun `a language not checked yet when the window closes is not reported as absent`() = runTest {
        val provider = ReaderProvider(
            "anime-sama",
            listOf(reader("vostfr", "VOSTFR", "SendVid"), reader("vf", "VF", "Vidmoly")),
            resolveDelays = mapOf("vf" to 5_000L),
        )
        val repo = DownloadRepository(dao, clock = { 1_000L }, animeProbeDeadlineMillis = 1_000L)

        val fetched = repo.probe(show, null, null, managerOf(provider))

        assertEquals(listOf("VOSTFR", "VF"), fetched.languages)
    }

    @Test
    fun `enqueue without a probe keeps the chosen quality`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "master", quality = null)) })
        val repo = repository(StreamProbe { _, _ -> StreamProbeResult(height = 1080, heights = listOf(1080, 720, 480)) })

        repo.enqueue(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, DownloadQuality.P720, managerOf(a))

        assertEquals(720, engine.enqueued.single().height)
        assertEquals("720p", dao.rows.single().qualityLabel)
    }

    @Test
    fun `an unreadable manifest is still narrowed to the chosen quality`() = runTest {
        val a = FakeStreamProvider("a", streamsFor = { listOf(direct("a", "master", quality = null)) })

        repository().enqueue(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, DownloadQuality.P720, managerOf(a))

        assertEquals(720, engine.enqueued.single().height)
    }

    @Test
    fun `enqueue without a probe captures an anime reader that resolves to an embed page`() = runTest {
        val provider = ReaderProvider("anime-sama", listOf(reader("vidmoly", "VOSTFR", "Vidmoly")), pageIds = setOf("vidmoly"))
        val bridge = EmbedCaptureBridge {
            listOf(direct("anime-sama", "captured", quality = "720p"))
        }
        val repo = DownloadRepository(dao, clock = { 1_000L }, embedCaptureBridge = bridge).also { it.attachEngine(engine) }

        val result = repo.enqueue(
            show, null, null, DownloadQuality.BEST, managerOf(provider), language = "VOSTFR",
        )

        assertEquals(EnqueueResult.Queued(show.id), result)
        assertEquals("https://anime-sama.example/captured.m3u8", engine.enqueued.single().url)
    }

    @Test
    fun `untagged embeds of providers that answer at once are still captured`() = runTest {
        val a = FakeStreamProvider(
            "a",
            streamsFor = { listOf(source("a", "embed", kind = StreamKind.WEB_EMBED).copy(resolverKey = null)) },
        )
        val bridge = EmbedCaptureBridge { listOf(direct("a", "captured", quality = "720p")) }
        val repo = DownloadRepository(dao, clock = { 1_000L }, embedCaptureBridge = bridge)

        val fetched = repo.probe(film.copy(sources = listOf(ProviderRef("a", "Heat"))), null, null, managerOf(a))

        assertEquals(listOf("https://a.example/captured.m3u8"), fetched.candidates.map { it.source.url })
    }

    /** Provider returning WEB_EMBED readers and resolving them to HLS streams, unless in [failIds]. */
    private class ReaderProvider(
        id: String,
        private val readers: List<StreamSource>,
        private val failIds: Set<String> = emptySet(),
        private val streamDelay: Long = 0,
        private val resolveDelays: Map<String, Long> = emptyMap(),
        /** Readers whose resolver only finds the web page of another player. */
        private val pageIds: Set<String> = emptySet(),
    ) : MediaProvider, ResolvableStreams {
        val resolvedIds = mutableListOf<String>()

        override val info = ProviderInfo(
            id = id,
            displayName = id.uppercase(),
            capabilities = ProviderCapability.entries.toSet(),
            supportedTypes = MediaType.entries.toSet(),
        )

        override suspend fun details(ref: ProviderRef): ProviderResult<Media> = ProviderResult.Failure(ProviderError.NotFound())

        override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> = ProviderResult.Success(emptyList())

        override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
            if (streamDelay > 0) kotlinx.coroutines.delay(streamDelay)
            return ProviderResult.Success(readers)
        }

        override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
            resolvedIds += source.id
            resolveDelays[source.id]?.let { kotlinx.coroutines.delay(it) }
            if (source.id in failIds) return ProviderResult.Failure(ProviderError.Network("Lien expiré"))
            if (source.id in pageIds) return ProviderResult.Success(source.copy(resolverKey = null))
            return ProviderResult.Success(
                source.copy(
                    url = source.url.replace(".m3u8", "-hls.m3u8"),
                    kind = StreamKind.HLS,
                    resolverKey = null,
                ),
            )
        }
    }

    /** Provider whose embeds resolve (or fail to resolve) to a native stream. */
    private class EmbedProvider(
        private val streams: List<StreamSource>,
        private val resolved: StreamSource?,
    ) : MediaProvider, ResolvableStreams {
        var streamCalls = 0
        var resolveCalls = 0

        override val info = ProviderInfo(
            id = "a",
            displayName = "A",
            capabilities = ProviderCapability.entries.toSet(),
            supportedTypes = MediaType.entries.toSet(),
        )

        override suspend fun details(ref: ProviderRef): ProviderResult<Media> = ProviderResult.Failure(ProviderError.NotFound())

        override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> = ProviderResult.Success(emptyList())

        override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
            streamCalls++
            return ProviderResult.Success(streams)
        }

        override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
            resolveCalls++
            return resolved?.let { ProviderResult.Success(it) } ?: ProviderResult.Failure(ProviderError.Network("Lien expiré"))
        }
    }

    @Test
    fun `film probe captures WEB_EMBED without resolverKey into native variants without dropping mirrors`() = runTest {
        fun nativeStream(id: String, url: String) = StreamSource(
            providerId = "captured",
            id = id,
            label = id,
            url = url,
            kind = StreamKind.HLS,
            resolverKey = null,
        )
        val bridge = EmbedCaptureBridge { route ->
            when (route.id) {
                "embed-vf" -> listOf(
                    nativeStream("cap-vf-1", "https://cdn.example/vf1.m3u8"),
                    nativeStream("cap-vf-2", "https://cdn.example/vf2.m3u8"),
                )
                "embed-vostfr" -> listOf(nativeStream("cap-vostfr", "https://cdn.example/vostfr.m3u8"))
                else -> emptyList()
            }
        }
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "direct", quality = "1080p").copy(language = "VF"),
                    source("a", "embed-vf", language = "VF", kind = StreamKind.WEB_EMBED).copy(resolverKey = null),
                    source("a", "embed-vostfr", language = "VOSTFR", kind = StreamKind.WEB_EMBED).copy(resolverKey = null),
                )
            },
        )
        val streamProbe = StreamProbe { src, _ ->
            when (src.url) {
                "https://cdn.example/vf1.m3u8" -> StreamProbeResult(heights = listOf(1080, 720), audioLanguages = listOf("fr"))
                "https://cdn.example/vf2.m3u8" -> StreamProbeResult(heights = listOf(480), audioLanguages = listOf("fr"))
                "https://cdn.example/vostfr.m3u8" -> StreamProbeResult(
                    heights = listOf(1080),
                    audioLanguages = listOf("ja"),
                    subtitleLanguages = listOf("fr"),
                )
                else -> StreamProbeResult(height = 1080)
            }
        }
        val repo = DownloadRepository(
            dao,
            clock = { 1_000L },
            streamProbe = streamProbe,
            embedCaptureBridge = bridge,
        ).also { it.attachEngine(engine) }

        val fetched = repo.probe(film, null, null, managerOf(a))

        // The menu pool keeps the direct stream AND every captured mirror (VF 1080/720 and VF 480 backup).
        assertTrue(fetched.candidates.none { it.pending })
        assertTrue(fetched.candidates.none { it.source.kind == StreamKind.WEB_EMBED })
        assertEquals(
            setOf(
                "https://a.example/direct.m3u8",
                "https://cdn.example/vf1.m3u8",
                "https://cdn.example/vf2.m3u8",
                "https://cdn.example/vostfr.m3u8",
            ),
            fetched.candidates.map { it.source.url }.toSet(),
        )
        assertTrue(fetched.languages.contains("VF"))
        assertTrue(fetched.languages.contains("VOSTFR"))
        assertEquals(listOf(1080, 720), fetched.candidates.first { it.source.url.contains("vf1") }.availableHeights)
        assertEquals(listOf(480), fetched.candidates.first { it.source.url.contains("vf2") }.availableHeights)
    }

    @Test
    fun `probe timeout cancels a hanging embed capture and keeps already resolved streams`() = runTest {
        val bridgeCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val bridge = EmbedCaptureBridge {
            try {
                kotlinx.coroutines.delay(60_000)
                emptyList()
            } finally {
                bridgeCancelled.set(true)
            }
        }
        val a = FakeStreamProvider(
            "a",
            streamsFor = {
                listOf(
                    direct("a", "fast", quality = "720p"),
                    source("a", "hanging-embed", language = "VF", kind = StreamKind.WEB_EMBED).copy(resolverKey = null),
                )
            },
        )
        val repo = DownloadRepository(
            dao,
            clock = { 1_000L },
            streamProbe = StreamProbe { _, _ -> StreamProbeResult(height = 720) },
            probeGraceMillis = 500,
            embedCaptureBridge = bridge,
        ).also { it.attachEngine(engine) }

        val fetched = repo.probe(film, null, null, managerOf(a))

        assertTrue(testScheduler.currentTime < 4_000)
        assertEquals(listOf("https://a.example/fast.m3u8"), fetched.candidates.map { it.source.url })
        assertTrue(bridgeCancelled.get())
    }

    @Test
    fun `anime Vidmoly shortcut never waits on or starts the embed bridge`() = runTest {
        val bridgeCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val bridge = EmbedCaptureBridge {
            bridgeCalls.incrementAndGet()
            emptyList()
        }
        val a = ReaderProvider(
            "anime-sama",
            listOf(
                source("anime-sama", "vidmoly-vostfr", language = "VOSTFR", kind = StreamKind.WEB_EMBED, label = "Lecteur 2 · Vidmoly"),
                source("anime-sama", "extra-embed", language = "VF", kind = StreamKind.WEB_EMBED, label = "Web Embed").copy(resolverKey = null),
            ),
        )
        val repo = DownloadRepository(
            dao,
            clock = { 1_000L },
            streamProbe = StreamProbe { _, _ -> StreamProbeResult(height = 1080) },
            embedCaptureBridge = bridge,
        ).also { it.attachEngine(engine) }
        val anime = Media(
            id = "kitsu:9",
            title = "Anime",
            type = MediaType.ANIME,
            sources = listOf(ProviderRef("anime-sama", "Anime")),
        )

        val fetched = repo.probe(anime, null, null, managerOf(a))

        assertTrue(!fetched.isEmpty)
        assertEquals(0, bridgeCalls.get())
    }

    @Test
    fun `early untagged embeds never starve a tagged VF embed arriving slightly later`() = runTest {
        val capturedIds = java.util.concurrent.CopyOnWriteArrayList<String>()
        val bridge = EmbedCaptureBridge { route ->
            capturedIds += route.id
            if (route.id == "embed-vf") {
                listOf(
                    StreamSource(
                        providerId = "cap",
                        id = "vf-hls",
                        label = "VF HLS",
                        url = "https://cdn.example/vf.m3u8",
                        kind = StreamKind.HLS,
                        resolverKey = null,
                    ),
                )
            } else {
                emptyList()
            }
        }
        val untagged = (1..6).map { index ->
            source("a", "untagged-$index", language = null, kind = StreamKind.WEB_EMBED).copy(resolverKey = null)
        }
        val taggedVf = source("b", "embed-vf", language = "VF", kind = StreamKind.WEB_EMBED).copy(resolverKey = null)
        val fast = FakeStreamProvider("a", streamsFor = { untagged })
        val slower = FakeStreamProvider("b", streamDelay = 300, streamsFor = { listOf(taggedVf) })
        val repo = DownloadRepository(
            dao,
            clock = { 1_000L },
            streamProbe = StreamProbe { _, _ -> StreamProbeResult(height = 1080) },
            probeGraceMillis = 5_000,
            embedCaptureBridge = bridge,
        ).also { it.attachEngine(engine) }

        val fetched = repo.probe(film, null, null, managerOf(fast, slower))

        assertTrue("VF tagged route must be captured, captured=$capturedIds" , "embed-vf" in capturedIds)
        assertTrue("VF" in fetched.languages)
        assertTrue(
            "at most MAX_UNKNOWN_EMBED_LAUNCHES untagged routes captured, captured=$capturedIds",
            capturedIds.count { it.startsWith("untagged-") } <= 2,
        )
    }
}
