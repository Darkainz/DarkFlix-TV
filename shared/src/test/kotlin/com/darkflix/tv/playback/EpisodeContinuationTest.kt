package com.darkflix.tv.playback

import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeContinuationTest {

    private val episodes = listOf(episode(3), episode(1), episode(2))

    @Test
    fun `adjacent episode follows episode numbers`() {
        assertEquals(2, EpisodeNavigation.adjacent(episodes, episode(1), EpisodeDirection.NEXT)?.number)
        assertEquals(2, EpisodeNavigation.adjacent(episodes, episode(3), EpisodeDirection.PREVIOUS)?.number)
        assertNull(EpisodeNavigation.adjacent(episodes, episode(3), EpisodeDirection.NEXT))
        assertNull(EpisodeNavigation.adjacent(episodes, episode(1), EpisodeDirection.PREVIOUS))
        assertNull(EpisodeNavigation.adjacent(episodes, episode(9), EpisodeDirection.NEXT))
    }

    @Test
    fun `decision waits for the current provider, then prefers its language`() {
        val current = source("a", "cur", language = "VF")
        val other = source("b", "b1", language = "VF")
        assertEquals(
            ContinuationDecision.Wait,
            EpisodeNavigation.decide(listOf(other), pendingProviders = setOf("a"), done = false, current = current),
        )
        val sameVf = source("a", "a-vf", language = "VF")
        val sameVost = source("a", "a-vost", language = "VOSTFR")
        assertEquals(
            ContinuationDecision.Pick(sameVf),
            EpisodeNavigation.decide(listOf(other, sameVost, sameVf), pendingProviders = setOf("b"), done = false, current = current),
        )
        // The current provider has no VF any more: another provider's VF beats its VOSTFR.
        assertEquals(
            ContinuationDecision.Pick(other),
            EpisodeNavigation.decide(listOf(sameVost, other), pendingProviders = emptySet(), done = true, current = current),
        )
        assertEquals(
            ContinuationDecision.NoneAvailable,
            EpisodeNavigation.decide(emptyList(), pendingProviders = emptySet(), done = true, current = current),
        )
    }

    @Test
    fun `next episode loads missing episodes, keeps provider and language, resolves and resumes`() = runTest {
        val providerA = FakeStreamProvider(
            id = "a",
            episodes = episodes,
            streamsFor = { request ->
                listOf(
                    source("a", "vost-${request.episode?.number}", language = "VOSTFR"),
                    source("a", "vf-${request.episode?.number}", language = "VF"),
                )
            },
        )
        val providerB = FakeStreamProvider(
            id = "b",
            streamDelay = 1_000,
            streamsFor = { request -> listOf(source("b", "b-${request.episode?.number}", language = "VF")) },
        )
        val current = PlaybackRequest(
            media = series("a", "b", seasons = listOf(season(1))),
            season = season(1),
            episode = episode(1),
            source = source("a", "vf-1", language = "VF"),
        )
        val continuation = EpisodeContinuation(managerOf(providerA, providerB), resumePositionMs = { _, _, ep -> ep.number * 1_000L })

        val result = continuation.resolve(current, EpisodeDirection.NEXT)

        assertTrue(result is ContinuationResult.Ready)
        val request = (result as ContinuationResult.Ready).request
        assertEquals(2, request.episode?.number)
        assertEquals("vf-2", request.source.id)
        assertTrue(request.source.url.endsWith("?resolved"))
        assertEquals(2_000L, request.startPositionMs)
        assertEquals(3, request.season?.episodes?.size)
        assertEquals(1, providerA.episodesCalls)
        // Picked as soon as provider "a" answered: the slow provider's sources are not waited for.
        assertEquals(listOf("vost-2"), request.alternatives.map { it.id })
    }

    @Test
    fun `an episode behind a check is neither tried nor kept as an alternative`() = runTest {
        // As many as the tries allowed: each one tried would leave the playable source out.
        val manual = (1..5).map { source("a", "manual-$it", language = "VF").behindCheck() }
        val provider = FakeStreamProvider("a", streamsFor = { manual + source("a", "regular", language = "VOSTFR") })
        for (auto in listOf(true, false)) {
            val current = PlaybackRequest(
                media = series("a"),
                season = season(1, episodes = episodes),
                episode = episode(1),
                source = source("a", "x", language = "VF"),
                auto = auto,
            )

            val result = EpisodeContinuation(managerOf(provider)).resolve(current, EpisodeDirection.NEXT)

            assertTrue("auto=$auto result=$result", result is ContinuationResult.Ready)
            val request = (result as ContinuationResult.Ready).request
            assertEquals("regular", request.source.id)
            assertEquals(emptyList<StreamSource>(), request.alternatives)
        }
    }

    @Test
    fun `falls back to the next candidate when resolving fails`() = runTest {
        val provider = FakeStreamProvider(
            id = "a",
            streamsFor = { listOf(source("a", "first", language = "VF"), source("a", "second", language = "VF")) },
            failResolve = setOf("first"),
        )
        val current = PlaybackRequest(
            media = series("a"),
            season = season(1, episodes = episodes),
            episode = episode(2),
            source = source("a", "x", language = "VF"),
        )

        val result = EpisodeContinuation(managerOf(provider)).resolve(current, EpisodeDirection.PREVIOUS)

        assertEquals("second", (result as ContinuationResult.Ready).request.source.id)
        assertEquals(1, result.request.episode?.number)
    }

    /** The episode after the first, chosen by the viewer on a VF player of provider "a". */
    private suspend fun nextAfterChoice(vararg providers: MediaProvider): ContinuationResult {
        val current = PlaybackRequest(
            media = series("a", "b"),
            season = season(1, episodes = episodes),
            episode = episode(1),
            source = source("a", "x", language = "VF"),
        )
        return EpisodeContinuation(managerOf(*providers)).resolve(current, EpisodeDirection.NEXT)
    }

    private fun ContinuationResult.sourceId() = (this as ContinuationResult.Ready).request.source.id

    @Test
    fun `after a choice, every player of the chosen provider is tried before another provider`() = runTest {
        val a = FakeStreamProvider(
            id = "a",
            streamsFor = { (1..5).map { source("a", "a$it", language = "VF") } },
            failResolve = setOf("a1", "a2", "a3", "a4"),
        )
        val b = FakeStreamProvider(id = "b", streamsFor = { listOf(source("b", "b1", language = "VF")) })

        assertEquals("a5", nextAfterChoice(a, b).sourceId())
    }

    @Test
    fun `after a choice, five players of the chosen provider are tried at most`() = runTest {
        val a = FakeStreamProvider(
            id = "a",
            streamsFor = { (1..8).map { source("a", "a$it", language = "VF") } },
            failResolve = setOf("a1", "a2", "a3", "a4", "a5"),
        )
        val b = FakeStreamProvider(id = "b", streamsFor = { listOf(source("b", "b1", language = "VF")) })

        assertEquals("b1", nextAfterChoice(a, b).sourceId())
    }

    /** A provider whose links take a while. */
    private class SlowLinks(private val inner: FakeStreamProvider) : MediaProvider by inner, ResolvableStreams {
        override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
            delay(25_000)
            return inner.resolve(source)
        }
    }

    @Test
    fun `after a choice, slow links of the chosen provider are not waited for without end`() = runTest {
        val a = FakeStreamProvider(
            id = "a",
            streamsFor = { (1..5).map { source("a", "a$it", language = "VF") } },
            failResolve = setOf("a1", "a2", "a3"),
        )
        val b = FakeStreamProvider(id = "b", streamsFor = { listOf(source("b", "b1", language = "VF")) })

        assertEquals("b1", nextAfterChoice(SlowLinks(a), b).sourceId())
        assertTrue(currentTime <= 61_000)
    }

    @Test
    fun `after a choice, the chosen provider is kept even in another language`() = runTest {
        val a = FakeStreamProvider(id = "a", streamsFor = { listOf(source("a", "a-vost", language = "VOSTFR")) })
        val b = FakeStreamProvider(id = "b", streamsFor = { listOf(source("b", "b-vf", language = "VF")) })

        assertEquals("a-vost", nextAfterChoice(a, b).sourceId())
    }

    @Test
    fun `after a choice, a slow provider is waited for once the chosen one cannot give the episode`() = runTest {
        val a = FakeStreamProvider(
            id = "a",
            streamsFor = { listOf(source("a", "a1", language = "VF"), source("a", "a2", language = "VF")) },
            failResolve = setOf("a1", "a2"),
        )
        val b = FakeStreamProvider(
            id = "b", streamDelay = 5_000, streamsFor = { listOf(source("b", "b1", language = "VF")) },
        )

        val result = nextAfterChoice(a, b)

        assertEquals("b1", result.sourceId())
        assertEquals(listOf("a1", "a2"), (result as ContinuationResult.Ready).request.alternatives.map { it.id })
    }

    @Test
    fun `reports no episode at the end of the season and unavailable without sources`() = runTest {
        val provider = FakeStreamProvider(id = "a")
        val atEnd = PlaybackRequest(
            media = series("a"),
            season = season(1, episodes = episodes),
            episode = episode(3),
            source = source("a", "x"),
        )
        val continuation = EpisodeContinuation(managerOf(provider))
        assertEquals(ContinuationResult.NoEpisode, continuation.resolve(atEnd, EpisodeDirection.NEXT))
        assertTrue(continuation.resolve(atEnd, EpisodeDirection.PREVIOUS) is ContinuationResult.Unavailable)

        val movie = atEnd.copy(season = null, episode = null)
        assertEquals(ContinuationResult.NoEpisode, continuation.resolve(movie, EpisodeDirection.NEXT))
    }

    @Test
    fun `source fallback walks the untried alternatives`() = runTest {
        val provider = FakeStreamProvider(id = "a", failResolve = setOf("b"))
        val manager = managerOf(provider)
        val request = PlaybackRequest(
            media = series("a"),
            season = null,
            episode = null,
            source = source("a", "main"),
            alternatives = listOf(source("a", "main"), source("a", "b"), source("a", "c", kind = StreamKind.WEB_EMBED)),
        )
        assertTrue(SourceFallback.hasNext(request, emptySet()))

        val found = SourceFallback.next(request, emptySet(), manager::resolve)

        assertTrue(found is FallbackResult.Found)
        found as FallbackResult.Found
        assertEquals("c", found.source.id)
        assertEquals(setOf("a/main", "a/b", "a/c"), found.tried)
        assertTrue(!SourceFallback.hasNext(request, found.tried))

        val switched = SourceFallback.switchTo(request, found.source, startPositionMs = 42_000)
        assertEquals("c", switched.source.id)
        assertEquals(listOf("main", "b"), switched.alternatives.map { it.id })
        assertEquals(42_000, switched.startPositionMs)

        val exhausted = SourceFallback.next(request, found.tried, manager::resolve)
        assertTrue(exhausted is FallbackResult.Exhausted)
    }
}
