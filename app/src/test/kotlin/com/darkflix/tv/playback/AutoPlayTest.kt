package com.darkflix.tv.playback

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.player.SourcesViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class RecordingMemory(private val scores: Map<String, Int> = emptyMap()) : SourceMemory {
    val successes = mutableListOf<String>()
    val failures = mutableListOf<String>()

    override fun score(source: StreamSource): Int = scores[source.id] ?: 0
    override fun recordSuccess(source: StreamSource) {
        successes += source.id
    }

    override fun recordFailure(source: StreamSource) {
        failures += source.id
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AutoPlayTest {
    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val movie = Media(
        id = "tmdb:movie:7",
        title = "Film",
        type = MediaType.MOVIE,
        sources = listOf(ProviderRef("a", "item-a")),
    )

    @Test
    fun `a source that failed before goes after the others, one that played goes first among equals`() {
        val failed = source("a", "failed", language = "fr", quality = "1080p")
        val unknown = source("a", "unknown", language = "fr", quality = "1080p")
        val played = source("a", "played", language = "fr", quality = "1080p")
        val memory = RecordingMemory(mapOf("failed" to -2, "played" to 1))

        val ranked = SourceRanking.rank(listOf(failed, unknown, played), "fr", memory::score)

        assertEquals(listOf("played", "unknown", "failed"), ranked.map { it.id })
    }

    @Test
    fun `memory never puts an unavailable source before a playable one`() {
        val embed = source("a", "embed", kind = StreamKind.WEB_EMBED)
        val failedNative = source("a", "failed-native")
        val unavailable = source("a", "unavailable").copy(url = "", unavailabilityReason = "Jeton manquant.")
        val memory = RecordingMemory(mapOf("unavailable" to 3, "failed-native" to -3))

        val ranked = SourceRanking.rank(listOf(unavailable, embed, failedNative), null, memory::score)

        assertEquals("unavailable", ranked.last().id)
        // A recent failure goes after every other playable source, even a web embed.
        assertEquals(listOf("embed", "failed-native", "unavailable"), ranked.map { it.id })
    }

    @Test
    fun `an original version with no French comes after French web players for a French viewer`() {
        val original = source("a", "original", language = "VO")
        val dubbedEmbed = source("a", "dubbed", language = "VF", kind = StreamKind.WEB_EMBED)

        assertEquals(listOf("dubbed", "original"), SourceRanking.rank(listOf(original, dubbedEmbed), "fr").map { it.id })
        assertEquals(listOf("original", "dubbed"), SourceRanking.rank(listOf(original, dubbedEmbed), "en").map { it.id })
        assertEquals("VO", PlaybackFormatting.languageLabel("VO"))
    }

    @Test
    fun `the next episode does not drop a French viewer on an original version`() {
        val current = source("a", "previous", language = "VOSTFR")
        val original = source("a", "original", language = "VO")
        val dubbedEmbed = source("a", "dubbed", language = "VF", kind = StreamKind.WEB_EMBED)

        val decision = EpisodeNavigation.decide(listOf(original, dubbedEmbed), emptySet(), done = true, current = current)

        assertEquals("dubbed", (decision as ContinuationDecision.Pick).source.id)
    }

    @Test
    fun `lecture auto skips a source that does not resolve and opens an auto session on the next one`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider(
                "a",
                failResolve = setOf("bad"),
                streamsFor = { listOf(source("a", "bad"), source("a", "good"), source("a", "other")) },
            ),
        )
        val sessions = PlaybackSessionStore()
        val memory = RecordingMemory()
        val viewModel = SourcesViewModel(movie.id, null, null, manager, library, sessions, preferredLanguage = { null }, memory = memory)
        advanceUntilIdle()

        viewModel.playAuto()
        advanceUntilIdle()

        val key = viewModel.state.value.playSessionKey
        assertNotNull(key)
        val request = sessions.get(key!!)!!
        assertEquals("good", request.source.id)
        assertTrue(request.auto)
        assertEquals(listOf("other"), request.alternatives.map { it.id })
        assertEquals(listOf("bad"), memory.failures)
        assertNull(viewModel.state.value.resolveError)
        assertNull(viewModel.state.value.resolvingKey)
    }

    @Test
    fun `lecture auto drops web sources whose host says the file is gone, without blaming the host`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider(
                "a",
                streamsFor = {
                    listOf("gone", "alive", "gone-too", "spare").map {
                        // A page known before it is resolved, as Movix gives them.
                        source("a", it, kind = StreamKind.WEB_EMBED).copy(resolverKey = null)
                    }
                },
            ),
        )
        val sessions = PlaybackSessionStore()
        val memory = RecordingMemory()
        val viewModel = SourcesViewModel(
            movie.id, null, null, manager, library, sessions,
            preferredLanguage = { null },
            memory = memory,
            isDeadLink = { it.id.startsWith("gone") },
        )
        advanceUntilIdle()

        viewModel.playAuto()
        advanceUntilIdle()

        val request = sessions.get(viewModel.state.value.playSessionKey!!)!!
        assertEquals("alive", request.source.id)
        assertEquals(listOf("spare"), request.alternatives.map { it.id })
        assertTrue(memory.failures.isEmpty())
    }

    @Test
    fun `lecture auto keeps no gone page among the next sources, even one slow to answer`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider(
                "a",
                streamsFor = {
                    listOf("alive", "gone-slow", "spare").map {
                        source("a", it, kind = StreamKind.WEB_EMBED).copy(resolverKey = null)
                    }
                },
            ),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(
            movie.id, null, null, manager, library, sessions,
            preferredLanguage = { null },
            isDeadLink = {
                if (it.id == "gone-slow") delay(2_000)
                it.id.startsWith("gone")
            },
        )
        advanceUntilIdle()

        viewModel.playAuto()
        advanceUntilIdle()

        val request = sessions.get(viewModel.state.value.playSessionKey!!)!!
        assertEquals("alive", request.source.id)
        assertEquals(listOf("spare"), request.alternatives.map { it.id })
    }

    @Test
    fun `lecture auto does not ask the page of a source known only once resolved`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider("a", streamsFor = { listOf(source("a", "catalogue", kind = StreamKind.WEB_EMBED)) }),
        )
        val sessions = PlaybackSessionStore()
        val asked = mutableListOf<String>()
        val viewModel = SourcesViewModel(
            movie.id, null, null, manager, library, sessions,
            preferredLanguage = { null },
            isDeadLink = { asked += it.id; true },
        )
        advanceUntilIdle()

        viewModel.playAuto()
        advanceUntilIdle()

        assertTrue(asked.isEmpty())
        assertEquals("catalogue", sessions.get(viewModel.state.value.playSessionKey!!)!!.source.id)
    }

    @Test
    fun `lecture auto reports an error when no source resolves`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(
            FakeStreamProvider("a", failResolve = setOf("one", "two"), streamsFor = { listOf(source("a", "one"), source("a", "two")) }),
        )
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(movie.id, null, null, manager, library, sessions, preferredLanguage = { null })
        advanceUntilIdle()

        viewModel.playAuto()
        advanceUntilIdle()

        assertNull(viewModel.state.value.playSessionKey)
        assertNull(viewModel.state.value.resolvingKey)
        assertNotNull(viewModel.state.value.resolveError)
    }

    @Test
    fun `a manual choice is not an auto session`() = runTest(dispatcher) {
        val library = LibraryRepository(FakeLibraryDao())
        library.remember(movie)
        val manager = managerOf(FakeStreamProvider("a", streamsFor = { listOf(source("a", "one"), source("a", "two")) }))
        val sessions = PlaybackSessionStore()
        val viewModel = SourcesViewModel(movie.id, null, null, manager, library, sessions, preferredLanguage = { null })
        advanceUntilIdle()

        viewModel.select(viewModel.state.value.allSources.first())
        advanceUntilIdle()

        assertTrue(!sessions.get(viewModel.state.value.playSessionKey!!)!!.auto)
    }
}
