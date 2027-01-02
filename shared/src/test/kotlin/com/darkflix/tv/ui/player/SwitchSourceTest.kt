package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.SettingsFile
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.download.DownloadPayload
import com.darkflix.tv.download.DownloadSource
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.PanelStatus
import com.darkflix.tv.playback.PlaybackErrors
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.behindCheck
import com.darkflix.tv.playback.episode
import com.darkflix.tv.playback.season
import com.darkflix.tv.playback.series
import com.darkflix.tv.playback.source
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.TwoLevelProviderCache
import com.darkflix.tv.ui.MainDispatcherRule
import com.darkflix.tv.ui.testLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** The viewer's own switch of source in the player, and what the player may then do by itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchSourceTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private class NoSettings : SettingsFile {
        override fun getString(key: String, default: String?) = default
        override fun getBoolean(key: String, default: Boolean) = default
        override fun getInt(key: String, default: Int) = default
        override fun getFloat(key: String, default: Float) = default
        override fun keys() = emptySet<String>()
        override fun edit(changes: SettingsFile.Editor.() -> Unit) = Unit
    }

    private class RecordingMemory : SourceMemory {
        val failures = mutableListOf<String>()
        val successes = mutableListOf<String>()
        override fun score(source: StreamSource) = 0
        override fun recordSuccess(source: StreamSource) {
            successes += source.id
        }
        override fun recordFailure(source: StreamSource) {
            failures += source.id
        }
    }

    private class FakeController(
        key: String,
        sessions: PlaybackSessionStore,
        manager: ProviderManager,
        scope: CoroutineScope,
        memory: SourceMemory,
        online: () -> Boolean,
        library: LibraryRepository,
    ) : PlaybackController(
        key, sessions, manager, library, PlayerPreferences(NoSettings()), scope, null, { 0L },
        memory, online, online,
    ) {
        val loaded = mutableListOf<Pair<StreamSource, Long>>()
        val seeks = mutableListOf<Long>()
        var position: Long? = null
        private var duration = 0L

        override val nativePositionMs: Long? get() = position
        override val nativeDurationMs: Long? get() = duration
        override val nativePlaying: Boolean? get() = position != null
        override val nativePlayWhenReady: Boolean? get() = position?.let { true }
        override val nativeEnded = false
        override val nativeIdle = false
        override fun playNative() = Unit
        override fun pauseNative() = Unit
        override fun seekNative(positionMs: Long) {
            seeks += positionMs
            position = positionMs
        }

        override fun setNativeMuted(muted: Boolean) = Unit
        override fun setNativeSpeed(speed: Float) = Unit

        override fun supportsSource(source: StreamSource) = source.kind != StreamKind.DASH

        override fun startNative(source: StreamSource, positionMs: Long, playNow: Boolean, anyQuality: Boolean) {
            loaded += source to positionMs
            position = positionMs
            duration = 0L
        }

        override fun releaseNative() {
            position = null
        }

        /** The player says how long its video is, and whether it is over. */
        fun ready(durationMs: Long, ended: Boolean = false) {
            duration = durationMs
            onNativeState(buffering = false, idle = false, ended = ended, ready = true, durationMs = durationMs)
        }

        /** The stream cannot be read: the player tries another one by itself when it may. */
        fun fail() = onNativeFailure(PlaybackErrors.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null)
    }

    private val first = source("a", "one")
    private val second = source("a", "two")
    private val movie = Media(id = "test:movie", title = "Film", type = MediaType.MOVIE)
    private val sessions = PlaybackSessionStore()
    private val memory = RecordingMemory()
    private val library = testLibrary()
    private var online = true
    private lateinit var key: String

    private fun play(
        request: PlaybackRequest,
        vararg providers: MediaProvider,
        body: TestScope.(FakeController) -> Unit,
    ) = runTest(main.dispatcher) {
        val manager = ProviderManager(
            providers = providers.toList(),
            settings = InMemoryProviderSettings(),
            cache = TwoLevelProviderCache(store = null),
            // The lookups by title run on the test's clock too, not on real threads.
            backgroundScope = backgroundScope,
            workContext = EmptyCoroutineContext,
        )
        key = sessions.put(request)
        val controller = FakeController(key, sessions, manager, backgroundScope, memory, { online }, library)
        controller.attach()
        runCurrent()
        try {
            body(controller)
        } finally {
            // The ticker never ends by itself.
            controller.detach()
        }
    }

    private fun request(current: StreamSource, alternatives: List<StreamSource>, auto: Boolean = false) =
        PlaybackRequest(movie, null, null, current, alternatives = alternatives, auto = auto)

    private fun play(
        current: StreamSource = first,
        failResolve: Set<String> = emptySet(),
        body: TestScope.(FakeController) -> Unit,
    ) = play(request(current, listOf(second), auto = true), FakeStreamProvider("a", failResolve = failResolve), body = body)

    private fun FakeController.playing() = state.value.request?.source?.id

    private fun page(provider: String, id: String) = source(provider, id, kind = StreamKind.WEB_EMBED)

    /** The page shown fails, and the player does what it may do about it. */
    private fun TestScope.failPage(controller: FakeController) {
        controller.reportEmbedFailure("Le lecteur web ne répond pas.")
        runCurrent()
    }

    /** Lets the providers answer. The player's ticker never ends, so time cannot be run until idle. */
    private fun TestScope.settle() {
        advanceTimeBy(60_000)
        runCurrent()
    }

    // ------------------------------------------------------------ the session

    @Test
    fun `the session of the open player outlives any number of newer ones`() = play { controller ->
        repeat(200) { sessions.put(request(first, emptyList())) }

        assertEquals("one", sessions.get(key)?.source?.id)
    }

    // ------------------------------------------------------------ the viewer's switch

    @Test
    fun `the chosen source takes over where the video is, and the one left stays listed`() = play { controller ->
        controller.position = 42_000L

        controller.switchSource(second)
        assertEquals("a/two", controller.state.value.switchingSource)
        runCurrent()

        val (loaded, positionMs) = controller.loaded.last()
        assertEquals(second.url + "?resolved", loaded.url)
        assertEquals(42_000L, positionMs)
        val request = sessions.get(key)!!
        assertEquals("two", request.source.id)
        assertEquals(listOf("one"), request.alternatives.map { it.id })
        assertEquals(false, request.auto)
        assertNull(controller.state.value.switchingSource)
        assertEquals("one", controller.state.value.previousSource?.id)
    }

    @Test
    fun `a source that cannot be prepared leaves the video playing`() = play(failResolve = setOf("two")) { controller ->
        controller.switchSource(second)
        runCurrent()

        assertEquals(1, controller.loaded.size)
        assertEquals("one", controller.state.value.request?.source?.id)
        assertEquals("Lien expiré.", controller.state.value.notice)
        assertNull(controller.state.value.switchingSource)
        assertNull(controller.state.value.previousSource)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `going back to a source already played asks for its link again`() =
        play(current = first.copy(url = "https://a.example/expired", resolverKey = null, unresolved = first)) { controller ->
            controller.switchSource(second)
            runCurrent()

            controller.switchSource(sessions.get(key)!!.alternatives.single())
            runCurrent()

            assertEquals(first.url + "?resolved", controller.loaded.last().first.url)
        }

    @Test
    fun `switch back returns to the previous source at the same position`() = play { controller ->
        controller.position = 42_000L
        controller.switchSource(second)
        runCurrent()
        controller.position = 50_000L

        controller.switchBack()
        runCurrent()

        assertEquals("one", controller.playing())
        assertEquals(50_000L, controller.loaded.last().second)
        assertEquals("two", controller.state.value.previousSource?.id)
    }

    @Test
    fun `a source behind a check is never picked by the player`() = play(
        request(first, emptyList()),
        FakeStreamProvider("a", streamsFor = { listOf(first, source("a", "manual", quality = "1080p").behindCheck()) }),
    ) { controller ->
        controller.loadSources()
        settle()

        assertEquals(emptyList<String>(), controller.state.value.request!!.alternatives.map { it.id })
        assertEquals("one", controller.state.value.sourceGroups.single().auto?.id)
        controller.fail()
        runCurrent()
        assertEquals("one", controller.playing())
    }

    @Test
    fun `a source the viewer has verified can be returned to`() {
        val listed = source("a", "manual").behindCheck()
        val verified = listed.copy(url = "https://a.example/verified.mp4", resolverKey = null, manualVerification = null)
        play(request(verified, listOf(second)), FakeStreamProvider("a", streamsFor = { listOf(listed, second) })) { controller ->
            controller.loadSources()
            settle()
            controller.switchSource(second)
            runCurrent()
            assertEquals("two", controller.playing())
            // The search lists it as it was: the link the viewer obtained is the one offered.
            val entry = controller.state.value.sourceGroups.single().entries.single { it.source.id == "manual" }
            assertNull(entry.unavailable)

            controller.switchBack()
            runCurrent()

            assertEquals(verified.url, controller.loaded.last().first.url)
            assertNull(controller.state.value.notice)
        }
    }

    @Test
    fun `a new player that fails keeps the way back`() = play(
        request(first, listOf(source("b", "x"), source("c", "z"))),
        FakeStreamProvider("a"), FakeStreamProvider("b"), FakeStreamProvider("c"),
    ) { controller ->
        controller.position = 42_000L
        controller.switchSource(source("b", "x"))
        runCurrent()

        controller.fail()
        runCurrent()
        // Nothing else from that provider: the error stays.
        assertEquals("x", controller.playing())
        assertTrue(controller.state.value.error != null)
        assertEquals("one", controller.state.value.previousSource?.id)

        // Another player that fails too is not a place to go back to.
        controller.switchSource(source("c", "z"))
        runCurrent()
        assertEquals("one", controller.state.value.previousSource?.id)

        controller.switchBack()
        runCurrent()
        assertEquals("one", controller.playing())
        assertEquals(42_000L, controller.loaded.last().second)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `a streaming source picked during offline playback is streamed, and the download stays offline`() {
        val kept = DownloadPayload(
            media = movie,
            source = DownloadSource("a", "kept", "kept", "https://a.example/kept.m3u8", StreamKind.HLS),
        ).toPlaybackRequest()
        play(kept.copy(alternatives = listOf(second)), FakeStreamProvider("a")) { controller ->
            controller.switchSource(second)
            runCurrent()
            assertEquals(false, controller.state.value.request?.offline)

            controller.switchBack()
            runCurrent()
            assertEquals("kept", controller.playing())
            assertEquals(true, controller.state.value.request?.offline)
        }
    }

    // ------------------------------------------------------------ switching provider automatically

    @Test
    fun `switching provider automatically picks its best player`() = play(
        request(first, listOf(source("b", "low", quality = "480p"), source("b", "best", quality = "1080p")), auto = true),
        FakeStreamProvider("a"), FakeStreamProvider("b"),
    ) { controller ->
        controller.position = 42_000L

        controller.switchProviderAuto("b")
        runCurrent()

        assertEquals("best", controller.playing())
        assertEquals(42_000L, controller.loaded.last().second)
        assertEquals(false, controller.state.value.request?.auto)
        assertEquals("one", controller.state.value.previousSource?.id)
        assertNull(controller.state.value.switchingSource)
    }

    @Test
    fun `switching provider automatically tries at most three`() {
        val others = (1..5).map { source("b", "b$it") }
        play(
            request(first, others),
            FakeStreamProvider("a"), FakeStreamProvider("b", failResolve = others.map { it.id }.toSet()),
        ) { controller ->
            controller.switchProviderAuto("b")
            runCurrent()

            assertEquals(listOf("b1", "b2", "b3"), memory.failures)
            assertEquals(1, controller.loaded.size)
            assertEquals("one", controller.playing())
            assertEquals(AppStrings.get(Texts.player_provider_none, "B"), controller.state.value.notice)
            assertNull(controller.state.value.switchingSource)
            assertNull(controller.state.value.previousSource)
            assertNull(controller.state.value.error)
        }
    }

    @Test
    fun `offline, switching provider stops at once and remembers nothing`() {
        val others = (1..3).map { source("b", "b$it") }
        play(
            request(first, others),
            FakeStreamProvider("a"), FakeStreamProvider("b", failResolve = others.map { it.id }.toSet()),
        ) { controller ->
            online = false
            controller.switchProviderAuto("b")
            runCurrent()

            assertTrue(memory.failures.isEmpty())
            assertEquals(AppStrings.get(Texts.no_internet), controller.state.value.notice)
            assertEquals("one", controller.playing())
        }
    }

    // ------------------------------------------------------------ what the player does by itself

    @Test
    fun `a manual choice never falls back to another provider`() {
        val others = listOf(page("b", "b1")) + (2..5).map { page("a", "a$it") }
        play(
            request(page("a", "a1"), others),
            FakeStreamProvider("a"), FakeStreamProvider("b"),
        ) { controller ->
            val seen = mutableListOf<String?>()
            repeat(5) {
                failPage(controller)
                seen += controller.playing()
            }

            // Three tries within the provider, then the error stays.
            assertEquals(listOf("a2", "a3", "a4", "a4", "a4"), seen)
            val error = controller.state.value.error!!
            assertEquals(false, error.busy)
            assertEquals(true, error.canTryNextSource)

            // The viewer may still ask for the next one, and is told where it comes from.
            controller.nextSource()
            runCurrent()
            assertEquals("b1", controller.playing())
            assertEquals(AppStrings.get(Texts.player_provider_switched, "B"), controller.state.value.notice)
        }
    }

    @Test
    fun `lecture auto changes provider, says which one, and stops after six tries`() {
        val others = (2..5).map { page("a", "a$it") } + (1..5).map { page("b", "b$it") }
        play(
            request(page("a", "a1"), others, auto = true),
            FakeStreamProvider("a"), FakeStreamProvider("b"),
        ) { controller ->
            repeat(3) { failPage(controller) }
            assertEquals("a4", controller.playing())

            failPage(controller)
            assertEquals("b1", controller.playing())
            assertEquals(AppStrings.get(Texts.player_provider_switched, "B"), controller.state.value.notice)

            repeat(4) { failPage(controller) }
            assertEquals("b3", controller.playing())
            assertTrue(controller.state.value.error != null)
        }
    }

    // ------------------------------------------------------------ while a choice is being prepared

    /** A provider whose links take a while. */
    private class SlowLinks(
        private val inner: FakeStreamProvider,
        private val delayMs: Long = 2_000,
    ) : MediaProvider by inner, ResolvableStreams {
        override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
            delay(delayMs)
            return inner.resolve(source)
        }
    }

    @Test
    fun `a choice still being prepared wins over the player's own fallback`() = play(
        request(page("a", "a1"), listOf(page("a", "a2"), source("b", "x"))),
        FakeStreamProvider("a"), SlowLinks(FakeStreamProvider("b")),
    ) { controller ->
        controller.switchSource(source("b", "x"))
        runCurrent()

        failPage(controller)

        assertEquals("a1", controller.playing())
        assertEquals(false, controller.state.value.error?.busy)

        settle()
        assertEquals("x", controller.playing())
        assertNull(controller.state.value.error)
    }

    @Test
    fun `a choice still being prepared is dropped when the episode changes`() {
        val episodes = listOf(episode(1), episode(2))
        val a = FakeStreamProvider("a", episodes = episodes, streamsFor = { listOf(source("a", "a-e2")) })
        val show = series("a", "b", seasons = listOf(season(1, episodes)))
        play(
            PlaybackRequest(show, season(1, episodes), episodes[0], source("a", "a-e1")),
            a, SlowLinks(FakeStreamProvider("b")),
        ) { controller ->
            controller.switchSource(source("b", "x"))
            runCurrent()

            controller.changeEpisode(EpisodeDirection.NEXT)
            settle()

            assertEquals("a-e2", controller.playing())
            assertNull(controller.state.value.switchingSource)
            assertNull(controller.state.value.previousSource)
        }
    }

    /** The next episode is being looked for, on slow links, and the viewer picks another player meanwhile. */
    private fun pickDuringEpisodeSearch(expected: String = "x", pick: (FakeController) -> Unit) {
        val episodes = listOf(episode(1), episode(2))
        val a = FakeStreamProvider("a", episodes = episodes, streamsFor = { listOf(source("a", "a-e2")) })
        val show = series("a", "b", seasons = listOf(season(1, episodes)))
        play(
            PlaybackRequest(
                show, season(1, episodes), episodes[0], source("a", "a-e1"),
                alternatives = listOf(source("b", "x")),
            ),
            SlowLinks(a), FakeStreamProvider("b"),
        ) { controller ->
            controller.changeEpisode(EpisodeDirection.NEXT)
            runCurrent()
            assertEquals(true, controller.state.value.episodeBusy)

            pick(controller)
            settle()

            assertEquals(expected, controller.playing())
            assertEquals(1, controller.state.value.request?.episode?.number)
            assertEquals(false, controller.state.value.episodeBusy)
        }
    }

    @Test
    fun `a source picked during an episode search wins over it`() =
        pickDuringEpisodeSearch { it.switchSource(source("b", "x")) }

    @Test
    fun `automatic picked during an episode search wins over it`() =
        pickDuringEpisodeSearch { it.switchProviderAuto("b") }

    @Test
    fun `staying on the source playing gives up the episode search`() =
        pickDuringEpisodeSearch(expected = "a-e1") { it.stayOnSource() }

    @Test
    fun `trying the source playing again gives up the episode search`() =
        pickDuringEpisodeSearch(expected = "a-e1") { it.retry() }

    /** "Lecture auto" on a source that shows nothing, and a choice that takes longer than it is given. */
    private fun slowStartAndSlowChoice(failResolve: Set<String> = emptySet(), body: TestScope.(FakeController) -> Unit) = play(
        request(first, listOf(second, source("b", "x")), auto = true),
        FakeStreamProvider("a"), SlowLinks(FakeStreamProvider("b", failResolve = failResolve), delayMs = 30_000),
    ) { controller ->
        controller.switchSource(source("b", "x"))
        runCurrent()
        advanceTimeBy(20_000)
        runCurrent()

        // Past its time to start, but kept while the choice is being prepared.
        assertEquals("one", controller.playing())
        assertTrue(controller.position != null)
        assertTrue(memory.failures.isEmpty())
        assertNull(controller.state.value.error)
        body(controller)
    }

    @Test
    fun `the source playing is not given up while a choice is being prepared`() = slowStartAndSlowChoice { controller ->
        advanceTimeBy(11_000)
        runCurrent()

        assertEquals("x", controller.playing())
        assertNull(controller.state.value.error)
    }

    @Test
    fun `it is given up once the choice cannot be prepared`() = slowStartAndSlowChoice(setOf("x")) { controller ->
        advanceTimeBy(11_000)
        runCurrent()

        assertEquals("two", controller.playing())
        assertNull(controller.state.value.error)
    }

    @Test
    fun `the player looks for another source again when the choice it gave way to fails`() = play(
        request(first, listOf(second, source("b", "x")), auto = true),
        FakeStreamProvider("a"), SlowLinks(FakeStreamProvider("b", failResolve = setOf("x"))),
    ) { controller ->
        controller.switchSource(source("b", "x"))
        runCurrent()
        controller.fail()
        runCurrent()
        assertEquals("one", controller.playing())

        advanceTimeBy(3_000)
        runCurrent()

        assertEquals("two", controller.playing())
        assertNull(controller.state.value.error)
    }

    @Test
    fun `a fallback dropped for the viewer's choice does not try its dead sources again`() = play(
        request(page("a", "a0"), listOf(page("a", "a1"), page("a", "a2"), page("a", "a3"), source("b", "x")), auto = true),
        FakeStreamProvider("a", failResolve = setOf("a2")),
        SlowLinks(FakeStreamProvider("b", failResolve = setOf("x"))),
    ) { controller ->
        failPage(controller)
        assertEquals("a1", controller.playing())
        controller.switchSource(source("b", "x"))
        runCurrent()
        // a2 cannot be prepared, and a3, which can, gives way to the choice.
        failPage(controller)
        assertEquals("a1", controller.playing())

        advanceTimeBy(3_000)
        runCurrent()

        assertEquals("a3", controller.playing())
        assertNull(controller.state.value.error)
    }

    /** A choice of b's player is being prepared while a's first one plays. */
    private fun choicePending(body: TestScope.(FakeController) -> Unit) = play(
        request(first, listOf(second, source("b", "x"))),
        FakeStreamProvider("a"), SlowLinks(FakeStreamProvider("b")),
    ) { controller ->
        controller.switchSource(source("b", "x"))
        runCurrent()
        body(controller)
    }

    /** Once the slow link would have come, [expected] plays and nothing is being prepared. */
    private fun TestScope.assertChoiceDropped(controller: FakeController, expected: String) {
        assertNull(controller.state.value.switchingSource)
        settle()
        assertEquals(expected, controller.playing())
        assertNull(controller.state.value.switchingSource)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `picking again the source being prepared does not start it over`() = choicePending { controller ->
        advanceTimeBy(1_500)
        controller.switchSource(source("b", "x"))
        advanceTimeBy(600)
        runCurrent()

        assertEquals("x", controller.playing())
    }

    @Test
    fun `picking the source already playing drops the choice being prepared`() = choicePending { controller ->
        controller.switchSource(first)

        assertChoiceDropped(controller, "one")
    }

    /** What a panel does when the "Automatique" that would play what already plays is picked. */
    @Test
    fun `staying on the source playing drops the choice being prepared`() = choicePending { controller ->
        controller.stayOnSource()

        assertChoiceDropped(controller, "one")
    }

    @Test
    fun `trying again drops the choice being prepared`() = choicePending { controller ->
        controller.retry()

        assertChoiceDropped(controller, "one")
    }

    @Test
    fun `asking for the next source drops the choice being prepared`() = choicePending { controller ->
        controller.nextSource()

        assertChoiceDropped(controller, "two")
    }

    @Test
    fun `trying again drops a provider's automatic pick being prepared`() = play(
        request(first, listOf(source("b", "x"))),
        FakeStreamProvider("a"), SlowLinks(FakeStreamProvider("b")),
    ) { controller ->
        controller.switchProviderAuto("b")
        runCurrent()

        controller.retry()

        assertChoiceDropped(controller, "one")
    }

    // ------------------------------------------------------------ the search from the player

    @Test
    fun `the player searches once per episode and keeps what it finds`() {
        val a = FakeStreamProvider("a", streamsFor = { listOf(first, second) })
        val b = FakeStreamProvider("b", streamsFor = { listOf(source("b", "x"), source("b", "mpd", kind = StreamKind.DASH)) })
        play(request(first, emptyList()), a, b) { controller ->
            controller.loadSources()
            assertEquals(true, controller.state.value.searchingSources)
            controller.loadSources()
            settle()
            controller.loadSources()
            runCurrent()

            assertEquals(1, a.streamRequests.size)
            assertEquals(false, controller.state.value.searchingSources)
            val groups = controller.state.value.sourceGroups
            assertEquals(listOf("a", "b"), groups.map { it.providerId })
            assertEquals(listOf("one", "two"), groups[0].entries.map { it.source.id })
            assertEquals(listOf(true, false), groups[0].entries.map { it.current })
            assertEquals(listOf("x", "mpd"), groups[1].entries.map { it.source.id })
            assertEquals(AppStrings.get(Texts.source_unsupported_here), groups[1].entries[1].unavailable)
            // What the device cannot play is shown, never tried. Which provider answers first is not fixed.
            assertEquals(listOf("two", "x"), sessions.get(key)!!.alternatives.map { it.id }.sorted())
            assertEquals(listOf("two", "x"), controller.state.value.request!!.alternatives.map { it.id }.sorted())
            assertEquals(1, controller.loaded.size)
        }
    }

    @Test
    fun `a provider that failed is searched again`() {
        var calls = 0
        val b = FakeStreamProvider("b", streamsFor = { if (calls++ == 0) error("boom") else listOf(source("b", "x")) })
        play(request(first, emptyList()), FakeStreamProvider("a"), b) { controller ->
            controller.loadSources()
            settle()
            assertEquals(PanelStatus.FAILED, controller.state.value.sourceGroups.single { it.providerId == "b" }.status)

            controller.loadSources()
            settle()

            assertEquals(2, calls)
            assertEquals(PanelStatus.READY, controller.state.value.sourceGroups.single { it.providerId == "b" }.status)
        }
    }

    @Test
    fun `a late search result is ignored after an episode change`() {
        val episodes = listOf(episode(1), episode(2))
        val a = FakeStreamProvider("a", episodes = episodes, streamsFor = { listOf(source("a", "a-e${it.episode?.number}")) })
        val b = FakeStreamProvider("b", streamDelay = 5_000, streamsFor = { listOf(source("b", "b-e${it.episode?.number}")) })
        val show = series("a", "b", seasons = listOf(season(1, episodes)))
        val current = source("a", "a-e1")
        play(PlaybackRequest(show, season(1, episodes), episodes[0], current), a, b) { controller ->
            controller.loadSources()
            runCurrent()

            controller.changeEpisode(EpisodeDirection.NEXT)
            runCurrent()
            assertEquals("a-e2", controller.playing())
            assertEquals(false, controller.state.value.searchingSources)
            assertNull(controller.state.value.previousSource)
            settle()

            val listed = controller.state.value.sourceGroups.flatMap { it.entries }.map { it.source.id }
            assertEquals(listOf("a-e2"), listed)
            assertTrue(sessions.get(key)!!.alternatives.none { it.id == "b-e1" })

            controller.loadSources()
            settle()
            assertEquals(
                listOf("a-e2", "b-e2"),
                controller.state.value.sourceGroups.flatMap { it.entries }.map { it.source.id },
            )
        }
    }

    @Test
    fun `the next episode found at another provider says so`() {
        val episodes = listOf(episode(1), episode(2))
        val a = FakeStreamProvider("a", episodes = episodes, streamsFor = { listOf(source("a", "a-e2")) })
        val show = series("a", "b", seasons = listOf(season(1, episodes)))
        play(PlaybackRequest(show, season(1, episodes), episodes[0], source("b", "b-e1")), a, FakeStreamProvider("b")) { controller ->
            controller.changeEpisode(EpisodeDirection.NEXT)
            runCurrent()

            assertEquals("a-e2", controller.playing())
            assertEquals(AppStrings.get(Texts.player_provider_switched, "A"), controller.state.value.notice)
        }
    }

    @Test
    fun `the next episode moves on only when the chosen provider cannot give it, and says so`() {
        val episodes = listOf(episode(1), episode(2))
        val a = FakeStreamProvider(
            "a", episodes = episodes, streamsFor = { listOf(source("a", "a-e2")) }, failResolve = setOf("a-e2"),
        )
        val b = FakeStreamProvider("b", streamDelay = 5_000, streamsFor = { listOf(source("b", "b-e2")) })
        val show = series("a", "b", seasons = listOf(season(1, episodes)))
        play(PlaybackRequest(show, season(1, episodes), episodes[0], source("a", "a-e1")), a, b) { controller ->
            controller.changeEpisode(EpisodeDirection.NEXT)
            advanceTimeBy(6_000)
            runCurrent()

            assertEquals("b-e2", controller.playing())
            assertEquals(AppStrings.get(Texts.player_provider_switched, "B"), controller.state.value.notice)
        }
    }

    @Test
    fun `the next episode is never a player this device cannot play`() {
        val episodes = listOf(episode(1), episode(2))
        val a = FakeStreamProvider(
            "a", episodes = episodes, streamsFor = { listOf(source("a", "mpd", kind = StreamKind.DASH)) },
        )
        val b = FakeStreamProvider("b", streamsFor = { listOf(source("b", "b-e2")) })
        val show = series("a", "b", seasons = listOf(season(1, episodes)))
        play(PlaybackRequest(show, season(1, episodes), episodes[0], source("a", "a-e1")), a, b) { controller ->
            controller.changeEpisode(EpisodeDirection.NEXT)
            settle()

            assertEquals("b-e2", controller.playing())
        }
    }

    // ------------------------------------------------------------ resuming in another video

    private fun TestScope.watchThenSwitch(controller: FakeController, positionMs: Long) {
        controller.ready(3_600_000L)
        controller.position = positionMs
        advanceTimeBy(600)
        controller.switchSource(second)
        runCurrent()
    }

    @Test
    fun `a video of the same length goes on without a word`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)

        controller.ready(3_630_000L)

        assertTrue(controller.seeks.isEmpty())
        assertNull(controller.state.value.notice)
    }

    @Test
    fun `a video of another length is reported`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)

        controller.ready(2_700_000L)

        assertTrue(controller.seeks.isEmpty())
        assertEquals(AppStrings.get(Texts.player_other_length), controller.state.value.notice)
    }

    @Test
    fun `a video too short starts over when the one left never said its length`() = play { controller ->
        controller.position = 1_800_000L
        controller.switchSource(second)
        runCurrent()

        controller.ready(600_000L, ended = true)

        assertEquals(listOf(0L), controller.seeks)
        assertEquals(false, controller.state.value.isEnded)
        assertEquals(AppStrings.get(Texts.player_beyond_end), controller.state.value.notice)
    }

    @Test
    fun `a video too short starts over, is not finished, and the way back keeps the place`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)

        // Started past its end, the player says at once that it is over.
        controller.ready(600_000L, ended = true)

        assertEquals(listOf(0L), controller.seeks)
        assertEquals(false, controller.state.value.isEnded)
        assertEquals(AppStrings.get(Texts.player_beyond_end), controller.state.value.notice)

        controller.switchBack()
        runCurrent()
        assertEquals("one", controller.playing())
        assertEquals(1_800_000L, controller.loaded.last().second)
    }

    // ------------------------------------------------------------ a video that is not taken for the title

    private fun TestScope.saved(): WatchProgress? {
        var progress: WatchProgress? = null
        backgroundScope.launch { progress = library.progress(movie.id, null, null) }
        runCurrent()
        return progress
    }

    /** The app is left: the position is saved, if there is one to save. */
    private fun TestScope.saveNow(controller: FakeController) {
        controller.onStop()
        controller.onStart()
        runCurrent()
    }

    private fun TestScope.watch(controller: FakeController, positionMs: Long, forMs: Long = 600) {
        controller.position = positionMs
        advanceTimeBy(forMs)
        runCurrent()
    }

    @Test
    fun `a placeholder never overwrites the place reached, nor finishes the title`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)
        controller.ready(30_000L)

        watch(controller, 20_000L, forMs = 90_000)
        saveNow(controller)
        controller.ready(30_000L, ended = true)
        runCurrent()

        assertEquals(1_800_000L, saved()?.positionMs)
        assertEquals(false, saved()?.completed)
        // It is a dead source, not one that works.
        assertEquals(listOf("two"), memory.failures)
        assertTrue("two" !in memory.successes)
    }

    @Test
    fun `a placeholder reached near the start does not finish the title either`() = play { controller ->
        watchThenSwitch(controller, 10_000L)

        controller.ready(30_000L, ended = true)
        runCurrent()

        assertEquals(10_000L, saved()?.positionMs)
        assertEquals(false, saved()?.completed)
    }

    @Test
    fun `another source picked after a placeholder carries on from the place reached`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)
        controller.ready(30_000L)
        watch(controller, 20_000L)

        controller.switchSource(sessions.get(key)!!.alternatives.single())
        runCurrent()

        assertEquals(1_800_000L, controller.loaded.last().second)
    }

    @Test
    fun `a shorter video is taken for the title once it has been watched for a minute`() = play { controller ->
        watchThenSwitch(controller, 3_000_000L)
        controller.ready(2_700_000L)

        watch(controller, 20_000L, forMs = 30_000)
        saveNow(controller)
        assertEquals(3_000_000L, saved()?.positionMs)

        watch(controller, 70_000L, forMs = 31_000)
        saveNow(controller)
        assertEquals(70_000L, saved()?.positionMs)
    }

    @Test
    fun `a shorter video is taken for the title once the viewer seeks in it`() = play { controller ->
        watchThenSwitch(controller, 3_000_000L)
        controller.ready(2_700_000L)
        watch(controller, 5_000L)

        controller.seekTo(600_000L)
        advanceTimeBy(600)
        saveNow(controller)

        assertEquals(600_000L, saved()?.positionMs)
    }

    @Test
    fun `seeking in a video far too short changes nothing`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)
        controller.ready(600_000L)
        watch(controller, 5_000L)

        controller.seekTo(300_000L)
        watch(controller, 300_000L, forMs = 90_000)
        saveNow(controller)

        assertEquals(1_800_000L, saved()?.positionMs)
    }

    @Test
    fun `a placeholder reached by the player itself offers the way back to the place left`() = play { controller ->
        controller.ready(3_600_000L)
        watch(controller, 1_800_000L)
        controller.fail()
        runCurrent()
        assertEquals("two", controller.playing())

        controller.ready(30_000L)
        assertEquals("one", controller.state.value.previousSource?.id)

        controller.switchBack()
        runCurrent()
        assertEquals("one", controller.playing())
        assertEquals(1_800_000L, controller.loaded.last().second)
    }

    @Test
    fun `no next episode is counted down at the end of a placeholder`() {
        val episodes = listOf(episode(1), episode(2))
        val show = series("a", seasons = listOf(season(1, episodes)))
        play(
            PlaybackRequest(show, season(1, episodes), episodes[0], first, alternatives = listOf(second)),
            FakeStreamProvider("a"),
        ) { controller ->
            watchThenSwitch(controller, 1_800_000L)

            controller.ready(30_000L)
            controller.ready(30_000L, ended = true)
            runCurrent()

            assertEquals(true, controller.state.value.hasNext)
            assertNull(controller.state.value.countdownSeconds)
        }
    }

    // ------------------------------------------------------------ the end of a video too short

    @Test
    fun `a placeholder that ends shows what can be done instead, not an end screen`() = play { controller ->
        watchThenSwitch(controller, 1_800_000L)
        controller.ready(30_000L)

        controller.ready(30_000L, ended = true)
        runCurrent()

        val state = controller.state.value
        assertEquals(false, state.isEnded)
        assertEquals(true, state.error?.tooShort)
        assertEquals(AppStrings.get(Texts.player_too_short), state.error?.message)
        assertEquals("one", state.previousSource?.id)

        controller.switchBack()
        runCurrent()
        assertEquals("one", controller.playing())
        assertEquals(1_800_000L, controller.loaded.last().second)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `trying a video that was too short again plays it from its start`() = play { controller ->
        watchThenSwitch(controller, 10_000L)
        controller.ready(30_000L)
        watch(controller, 30_000L)
        controller.ready(30_000L, ended = true)
        runCurrent()

        controller.retry()
        runCurrent()

        assertEquals("two", controller.playing())
        assertEquals(0L, controller.loaded.last().second)
        assertNull(controller.state.value.error)
        assertEquals(10_000L, saved()?.positionMs)
    }

    @Test
    fun `an end reported again leaves the next source being prepared`() = play(
        request(first, listOf(second, page("b", "b1")), auto = true).copy(media = movie.copy(runtimeMinutes = 100)),
        FakeStreamProvider("a"),
        SlowLinks(FakeStreamProvider("b")),
    ) { controller ->
        controller.fail()
        runCurrent()
        controller.ready(30_000L, ended = true)
        controller.nextSource()
        runCurrent()

        // The player of Windows reports again when anything else about it changes.
        controller.ready(30_000L, ended = true)

        assertEquals(true, controller.state.value.error?.busy)
        assertEquals(false, controller.state.value.isEnded)
    }

    // ------------------------------------------------------------ how long the title should be

    private fun playFilm(runtimeMinutes: Int, body: TestScope.(FakeController) -> Unit) = play(
        request(first, listOf(second), auto = true).copy(media = movie.copy(runtimeMinutes = runtimeMinutes)),
        FakeStreamProvider("a"),
        body = body,
    )

    @Test
    fun `a video about as long as the runtime is the title, however long the one before`() = playFilm(23) { controller ->
        // A file of two parts, then the right one.
        controller.ready(2_880_000L)
        watch(controller, 600_000L)
        controller.switchSource(second)
        runCurrent()

        controller.ready(1_380_000L)
        watch(controller, 700_000L)
        saveNow(controller)

        assertTrue(memory.failures.isEmpty())
        assertEquals(700_000L, saved()?.positionMs)

        controller.ready(1_380_000L, ended = true)
        runCurrent()
        assertEquals(true, saved()?.completed)
    }

    @Test
    fun `without a runtime, a much shorter video played for minutes is the title after all`() = play { controller ->
        controller.ready(2_880_000L)
        watch(controller, 600_000L)
        controller.switchSource(second)
        runCurrent()
        controller.ready(1_380_000L)

        watch(controller, 660_000L, forMs = 301_000)
        saveNow(controller)
        assertEquals(660_000L, saved()?.positionMs)

        controller.ready(1_380_000L, ended = true)
        runCurrent()
        assertEquals(true, saved()?.completed)
    }

    @Test
    fun `with nothing watched, the runtime tells a placeholder from the title`() = playFilm(100) { controller ->
        // The first source dies before saying how long it is.
        controller.fail()
        runCurrent()
        assertEquals("two", controller.playing())

        controller.ready(30_000L, ended = true)
        runCurrent()

        assertNull(saved())
        assertEquals(listOf("one", "two"), memory.failures)
        assertEquals(true, controller.state.value.error?.tooShort)
    }

    @Test
    fun `a placeholder does not vouch for the one that follows it`() = playFilm(100) { controller ->
        // The first source turns out to be a clip too.
        controller.ready(30_000L)
        watch(controller, 20_000L)
        controller.switchSource(second)
        runCurrent()

        controller.ready(30_000L, ended = true)
        runCurrent()

        assertEquals(true, controller.state.value.error?.tooShort)
    }

    @Test
    fun `a page much shorter is taken for the title after minutes of play, not for where it resumed`() = play(
        request(page("a", "a1"), listOf(page("a", "a2"))),
        FakeStreamProvider("a"),
    ) { controller ->
        fun report(positionMs: Long, durationMs: Long) {
            controller.reportEmbedPosition(controller.state.value.request, EmbedPlayback(positionMs, durationMs, true))
        }
        report(600_000L, 2_880_000L)
        controller.switchSource(page("a", "a2"))
        runCurrent()

        // The page resumes far in: that says nothing of what has been watched.
        report(660_000L, 1_380_000L)
        report(661_000L, 1_380_000L)
        saveNow(controller)
        assertEquals(600_000L, saved()?.positionMs)

        for (second in 662L..961L) report(second * 1_000L, 1_380_000L)
        saveNow(controller)
        assertEquals(961_000L, saved()?.positionMs)
    }
}
