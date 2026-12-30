package com.darkflix.tv.ui.player

import android.content.SharedPreferences
import com.darkflix.tv.core.SharedPreferencesFile
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaSession
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.FakeLibraryDao
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.VideoEnhancement
import com.darkflix.tv.playback.VideoPictureMode
import com.darkflix.tv.playback.episode
import com.darkflix.tv.playback.managerOf
import com.darkflix.tv.playback.season
import com.darkflix.tv.playback.series
import com.darkflix.tv.playback.source
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

/**
 * Lifecycle of the in-place episode change: the navigation replaces the player entry, which creates a
 * NEW [PlayerViewModel] for the same session and clears the old one. Exactly one of them may play and
 * save progress for the new episode.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelHandoverTest {
    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val episodes = listOf(episode(1), episode(2), episode(3))
    private val media = series("a", seasons = listOf(season(1)))
    private val provider = FakeStreamProvider(
        id = "a",
        episodes = episodes,
        streamsFor = { request -> listOf(source("a", "vf-${request.episode?.number}", language = "VF")) },
    )
    private val sessions = PlaybackSessionStore()
    private val library = LibraryRepository(FakeLibraryDao())
    private val engine = FakeEngine()

    /** Stands for one navigation entry's store; every view model must end up cleared (its ticker never ends). */
    private val stores = mutableListOf<ViewModelStore>()

    private fun entryStore() = ViewModelStore().also { stores += it }

    /** Ends a test: runTest would otherwise run a still-alive ticker forever. */
    private fun clearAll() = stores.forEach(ViewModelStore::clear)
    private val sessionKey = sessions.put(
        PlaybackRequest(media, season(1, episodes), episode(1), source("a", "vf-1", language = "VF")),
    )

    private fun newViewModel(
        store: ViewModelStore,
        key: String = sessionKey,
        preferences: PlayerPreferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences("audio_language" to null, "subtitle_language" to null)),
        ),
        onEpisodeChanged: ((String, String?) -> Unit)?,
    ) = PlayerViewModel(
        engine = engine,
        sessionKey = key,
        sessions = sessions,
        providerManager = managerOf(provider),
        library = library,
        // No preferred languages: Media3's language normalisation needs android.text.TextUtils.
        preferences = preferences,
        httpClient = OkHttpClient(),
        applicationScope = CoroutineScope(dispatcher),
        onEpisodeChanged = onEpisodeChanged,
        sourceMemory = memory,
        isOnline = { online },
    ).also { store.put("player", it) }

    private val memory = object : SourceMemory {
        val failures = mutableListOf<String>()
        override fun score(source: StreamSource): Int = 0
        override fun recordSuccess(source: StreamSource) = Unit
        override fun recordFailure(source: StreamSource) {
            failures += source.id
        }
    }
    private var online = true

    /** A session on "vf-1" with one alternative, "alt". */
    private fun autoSession(auto: Boolean = true, kind: StreamKind = StreamKind.HLS) = sessions.put(
        PlaybackRequest(
            media,
            season(1, episodes),
            episode(1),
            source("a", "vf-1", language = "VF", kind = kind),
            alternatives = listOf(source("a", "alt", language = "VF")),
            auto = auto,
        ),
    )

    private fun playing(vm: PlayerViewModel) = vm.state.value.request?.source?.id

    @Test
    fun `only the playback of a download reads the download cache`() = runTest(dispatcher) {
        newViewModel(entryStore(), onEpisodeChanged = null).attach()
        val downloaded = sessions.put(
            PlaybackRequest(media, season(1, episodes), episode(1), source("a", "vf-1"), offline = true),
        )
        newViewModel(entryStore(), key = downloaded, onEpisodeChanged = null).attach()
        runCurrent()

        assertEquals(listOf(false, true), engine.offline)
        clearAll()
    }

    @Test
    fun `lecture auto moves on when the source shows nothing in time`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        vm.attach()
        advanceTimeBy(PlayerViewModel.AUTO_START_TIMEOUT_MS + 600)
        runCurrent()

        assertEquals("alt", playing(vm))
        assertEquals(listOf("vf-1"), memory.failures)
        clearAll()
    }

    @Test
    fun `a source the viewer picked, a paused one or an answering one is not skipped`() = runTest(dispatcher) {
        val picked = newViewModel(entryStore(), key = autoSession(auto = false), onEpisodeChanged = null)
        picked.attach()
        advanceTimeBy(PlayerViewModel.AUTO_START_TIMEOUT_MS * 2)
        runCurrent()
        assertEquals("vf-1", playing(picked))

        val paused = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        paused.attach()
        runCurrent()
        engine.players.last().playWhenReady = false
        advanceTimeBy(PlayerViewModel.AUTO_START_TIMEOUT_MS * 2)
        runCurrent()
        assertEquals("vf-1", playing(paused))

        val ready = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        ready.attach()
        runCurrent()
        engine.players.last().listener!!.onPlaybackStateChanged(Player.STATE_READY)
        advanceTimeBy(PlayerViewModel.AUTO_START_TIMEOUT_MS * 2)
        runCurrent()
        assertEquals("vf-1", playing(ready))
        assertEquals(emptyList<String>(), memory.failures)
        clearAll()
    }

    @Test
    fun `without a network nothing is skipped or held against a source`() = runTest(dispatcher) {
        online = false
        val vm = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        engine.players.last().listener!!.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        advanceTimeBy(PlayerViewModel.AUTO_START_TIMEOUT_MS * 2)
        runCurrent()

        assertEquals("vf-1", playing(vm))
        assertEquals(emptyList<String>(), memory.failures)
        clearAll()
    }

    @Test
    fun `a network error before the first picture skips in lecture auto`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        engine.players.last().listener!!.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        runCurrent()

        assertEquals("alt", playing(vm))
        assertEquals(listOf("vf-1"), memory.failures)
        clearAll()
    }

    @Test
    fun `a source that already played is not held against on retry`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        engine.players.last().listener!!.onPlaybackStateChanged(Player.STATE_READY)
        vm.retry()
        advanceTimeBy(PlayerViewModel.AUTO_START_TIMEOUT_MS * 2)
        runCurrent()
        engine.players.last().listener!!.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        runCurrent()

        assertEquals("vf-1", playing(vm))
        assertEquals(emptyList<String>(), memory.failures)
        clearAll()
    }

    @Test
    fun `an error while the next source is being prepared does not skip a second time`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        val first = engine.players.last().listener!!
        first.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        first.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        runCurrent()

        assertEquals("alt", playing(vm))
        assertEquals(listOf("vf-1"), memory.failures)
        clearAll()
    }

    @Test
    fun `a source found while the app is in the background does not start`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), key = autoSession(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        val first = engine.players.last().listener!!
        vm.onStop()
        first.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        runCurrent()

        assertEquals("alt", playing(vm))
        assertFalse(engine.players.last().playWhenReady)
        clearAll()
    }

    private fun refuse() =
        engine.players.last().listener!!.onPlayerError(playbackError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))

    private fun ready() = engine.players.last().listener!!.onPlaybackStateChanged(Player.STATE_READY)

    /** A started player on a resolved source, whose resolver key is gone but whose origin is kept. */
    private fun startedViewModel(alternatives: Boolean = true): PlayerViewModel {
        val found = source("a", "vf-1", language = "VF")
        val key = sessions.put(
            PlaybackRequest(
                media,
                season(1, episodes),
                episode(1),
                found.copy(url = "https://a.example/old.m3u8", resolverKey = null, unresolved = found),
                alternatives = if (alternatives) listOf(source("a", "alt", language = "VF")) else emptyList(),
            ),
        )
        return newViewModel(entryStore(), key = key, onEpisodeChanged = null)
    }

    @Test
    fun `a refusal while playing is waited out on the same source, without a dialog`() = runTest(dispatcher) {
        val vm = startedViewModel()
        vm.attach()
        runCurrent()
        ready()
        refuse()
        // Media3 reports the stopped player after the error: the wheel must stay.
        engine.players.last().listener!!.onPlaybackStateChanged(Player.STATE_IDLE)
        runCurrent()

        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.isBuffering)
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals("vf-1", playing(vm))
        assertEquals("https://a.example/old.m3u8", vm.state.value.request?.source?.url)
        assertNull(vm.state.value.error)
        clearAll()
    }

    @Test
    fun `a refusal that lasts gets a new link, then moves to the next source`() = runTest(dispatcher) {
        val vm = startedViewModel()
        vm.attach()
        runCurrent()
        ready()
        repeat(3) {
            refuse()
            advanceTimeBy(15_100)
            runCurrent()
        }
        assertEquals("vf-1", playing(vm))
        assertEquals("https://a.example/vf-1.m3u8?resolved", vm.state.value.request?.source?.url)

        repeat(4) {
            refuse()
            advanceTimeBy(15_100)
            runCurrent()
        }
        assertEquals("alt", playing(vm))
        assertEquals(emptyList<String>(), memory.failures)
        clearAll()
    }

    @Test
    fun `with nothing else to try the dialog ends up showing`() = runTest(dispatcher) {
        val vm = startedViewModel(alternatives = false)
        vm.attach()
        runCurrent()
        ready()
        repeat(6) {
            refuse()
            assertNull(vm.state.value.error)
            advanceTimeBy(15_100)
            runCurrent()
        }
        refuse()
        runCurrent()
        assertNotNull(vm.state.value.error)

        // The viewer asks again: a new link, and a new round of tries.
        vm.retry()
        advanceTimeBy(100)
        runCurrent()
        assertNull(vm.state.value.error)
        refuse()
        assertNull(vm.state.value.error)
        clearAll()
    }

    @Test
    fun `a recovery keeps the viewer's pause`() = runTest(dispatcher) {
        val vm = startedViewModel()
        vm.attach()
        runCurrent()
        ready()
        engine.players.last().playWhenReady = false
        refuse()
        advanceTimeBy(1_100)
        runCurrent()

        assertFalse(engine.players.last().playWhenReady)
        clearAll()
    }

    @Test
    fun `a source refused before its first picture still gives way at once`() = runTest(dispatcher) {
        val vm = startedViewModel()
        vm.attach()
        runCurrent()
        refuse()
        runCurrent()

        assertEquals("alt", playing(vm))
        clearAll()
    }

    @Test
    fun `leaving the player during a recovery stops it`() = runTest(dispatcher) {
        val vm = startedViewModel()
        vm.attach()
        runCurrent()
        ready()
        refuse()
        vm.detach()
        advanceTimeBy(5_000)
        runCurrent()

        assertNull(vm.player.value)
        clearAll()
    }

    @Test
    fun `a silent embed is skipped only in lecture auto`() = runTest(dispatcher) {
        val picked = newViewModel(entryStore(), key = autoSession(auto = false, kind = StreamKind.WEB_EMBED), onEpisodeChanged = null)
        picked.attach()
        runCurrent()
        picked.skipSilentEmbed()
        runCurrent()
        assertEquals("vf-1", playing(picked))

        val vm = newViewModel(entryStore(), key = autoSession(kind = StreamKind.WEB_EMBED), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        vm.skipSilentEmbed()
        runCurrent()
        assertEquals("alt", playing(vm))
        assertEquals(listOf("vf-1"), memory.failures)
        clearAll()
    }

    @Test
    fun `when the host replaces the screen the old view model releases its player and never loads the new episode`() = runTest(dispatcher) {
        val changes = mutableListOf<Pair<String, String?>>()
        val oldStore = entryStore()
        val old = newViewModel(oldStore) { seasonId, episodeId -> changes += seasonId to episodeId }

        old.attach()
        runCurrent()
        val first = engine.players.single()
        first.positionMs = 300_000L
        advanceTimeBy(600) // one ticker round
        runCurrent()
        old.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()

        assertEquals(listOf("season-1" to "s1e2"), changes)
        assertEquals("session replaced before the host is told", "s1e2", sessions.get(sessionKey)?.episode?.id)
        assertTrue("old player released", first.released)
        assertEquals("the old view model prepared only the first episode", 1, first.count("prepare"))
        assertEquals(1, engine.players.size)

        // The navigation then builds the new screen's view model for the same session key.
        val fresh = newViewModel(entryStore()) { _, _ -> }
        fresh.attach()
        runCurrent()
        assertEquals("s1e2", fresh.state.value.request?.episode?.id)
        assertEquals("one player per episode, never a third", 2, engine.players.size)
        assertEquals(1, engine.players[1].count("prepare"))

        // The old entry is finally cleared (after the transition): it must not touch the new episode.
        oldStore.clear()
        runCurrent()
        assertFalse(engine.players[1].released)
        assertNull("new episode untouched by the old view model", library.progress(media.id, 1, 2))
        assertEquals("old episode progress kept", 300_000L, library.progress(media.id, 1, 1)?.positionMs)
        clearAll()
    }

    @Test
    fun `a retired view model ignores retry, attach, stop and source change`() = runTest(dispatcher) {
        val old = newViewModel(entryStore()) { _, _ -> }
        old.attach()
        runCurrent()
        engine.players.single().positionMs = 300_000L
        advanceTimeBy(600) // one ticker round
        runCurrent()
        old.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()
        val before = sessions.get(sessionKey)

        old.retry()
        old.attach()
        old.onStop()
        old.nextSource()
        old.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()

        assertEquals("no player was created", 1, engine.players.size)
        assertEquals("session untouched", before, sessions.get(sessionKey))
        assertNull(library.progress(media.id, 1, 2))
        assertTrue(old.state.value.episodeBusy)
        clearAll()
    }

    @Test
    fun `without a host callback the new episode is played in place`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        vm.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()

        assertEquals("s1e2", vm.state.value.request?.episode?.id)
        assertEquals(1, engine.players.size)
        assertEquals(2, engine.players.single().count("prepare"))
        assertFalse(engine.players.single().released)
        clearAll()
    }

    @Test
    fun `a cleared view model cannot load again`() = runTest(dispatcher) {
        val vmStore = entryStore()
        val vm = newViewModel(vmStore) { _, _ -> }
        vm.attach()
        runCurrent()
        vmStore.clear()
        runCurrent()
        assertTrue(engine.players.single().released)

        vm.retry()
        runCurrent()

        assertEquals(1, engine.players.size)
        assertEquals(1, engine.players.single().count("prepare"))
    }

    private fun embedSessionKey() = sessions.put(
        PlaybackRequest(
            media, season(1, episodes), episode(1),
            source("a", "web-1", language = "VF", kind = StreamKind.WEB_EMBED),
        ),
    )

    private val captured = CapturedStream(
        url = "https://cdn.example/stream/master.m3u8",
        headers = mapOf("Referer" to "https://a.example/"),
    )

    @Test
    fun `a stream captured from a web embed is played natively`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey()) { _, _ -> }
        vm.attach()
        runCurrent()
        assertTrue("the embed starts as a page", vm.state.value.isEmbed)
        assertTrue(engine.players.isEmpty())

        vm.playCaptured(captured)
        runCurrent()

        assertFalse("now a native stream", vm.state.value.isEmbed)
        assertEquals(StreamKind.HLS, vm.state.value.request?.source?.kind)
        assertEquals(captured.url, vm.state.value.request?.source?.url)
        assertEquals(captured.headers, vm.state.value.request?.source?.headers)
        assertEquals(1, engine.players.single().count("prepare"))
        clearAll()
    }

    @Test
    fun `a captured stream that fails to play brings the web page back and is not captured again`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey()) { _, _ -> }
        vm.attach()
        runCurrent()
        vm.playCaptured(captured)
        runCurrent()
        val player = engine.players.single()

        try {
            player.listener?.onPlayerError(playbackError())
            runCurrent()

            assertTrue("back on the page", vm.state.value.isEmbed)
            assertNull("no error dialog: the page is the fallback", vm.state.value.error)
            assertTrue("native player released", player.released)
            assertFalse("the page must not hand its stream over again", vm.canCapture(vm.state.value.request!!.source))
        } finally {
            clearAll()
        }
    }

    @Test
    fun `a captured stream refused while playing is waited for, then captured again from its page`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        vm.playCaptured(captured)
        runCurrent()
        ready()
        refuse()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(captured.url, vm.state.value.request?.source?.url)

        repeat(2) {
            refuse()
            advanceTimeBy(15_100)
            runCurrent()
        }
        assertTrue("back on the page", vm.state.value.isEmbed)
        assertNull(vm.state.value.error)
        assertTrue("which may hand its stream over again", vm.canCapture(vm.state.value.request!!.source))
        clearAll()
    }

    @Test
    fun `a recovery after a change of episode never brings the previous episode's page back`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        vm.playCaptured(captured)
        runCurrent()
        vm.changeEpisode(EpisodeDirection.NEXT)
        runCurrent()
        assertEquals("vf-2", playing(vm))
        ready()
        repeat(3) {
            refuse()
            advanceTimeBy(15_100)
            runCurrent()
        }

        assertEquals("vf-2", playing(vm))
        assertEquals(2, vm.state.value.request?.episode?.number)
        clearAll()
    }

    @Test
    fun `an imposed quality gives way when it keeps being refused`() = runTest(dispatcher) {
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences("audio_language" to null, "subtitle_language" to null)),
        ).also { prefs -> prefs.update { it.copy(maxVideoHeight = 480) } }
        val vm = newViewModel(entryStore(), key = autoSession(auto = false), preferences = preferences, onEpisodeChanged = null)
        vm.attach()
        runCurrent()
        ready()
        refuse()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(480, vm.state.value.selectedQuality)

        refuse()
        advanceTimeBy(4_100)
        runCurrent()
        assertNull(vm.state.value.selectedQuality)
        assertEquals(Int.MAX_VALUE, engine.players.last().trackSelectionParameters.maxVideoHeight)
        assertEquals("the viewer's choice is kept for the next video", 480, preferences.settings.value.maxVideoHeight)
        clearAll()
    }

    @Test
    fun `a manifest that is not http or https is refused`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), embedSessionKey()) { _, _ -> }
        vm.attach()
        runCurrent()

        vm.playCaptured(CapturedStream("file:///sdcard/x.m3u8", emptyMap()))
        runCurrent()

        assertTrue(vm.state.value.isEmbed)
        assertTrue(engine.players.isEmpty())
        clearAll()
    }

    @Test
    fun `standard effect is configured before initial prepare and SDR enables it without rebuilding`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()

        val player = engine.players.single()
        assertTrue(player.calls.indexOf("setVideoEffects") < player.calls.indexOf("setMediaSource"))
        assertTrue(player.calls.indexOf("setVideoEffects") < player.calls.indexOf("prepare"))
        assertSame(player.proxy, vm.player.value)

        player.analyticsListener!!.onVideoInputFormatChanged(
            unusedEventTime(),
            sdrFormat(),
            null,
        )

        assertEquals(1, engine.players.size)
        assertFalse(player.released)
        assertTrue(enhancementEnabledOf(vm) == true)
        clearAll()
    }

    @Test
    fun `events from a replaced player cannot change the active player state`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.OFF.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        val original = engine.players.single()
        original.listener!!.onPlaybackStateChanged(Player.STATE_READY)
        original.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        preferences.update { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }
        runCurrent()
        val active = engine.players.last()
        active.listener!!.onPlaybackStateChanged(Player.STATE_READY)
        assertFalse(vm.state.value.isBuffering)

        original.listener!!.onPlaybackStateChanged(Player.STATE_BUFFERING)
        original.listener!!.onPlayerError(playbackError(PlaybackException.ERROR_CODE_DECODING_FAILED))

        assertFalse(vm.state.value.isBuffering)
        assertNull(vm.state.value.error)
        assertSame(active.proxy, vm.player.value)
        clearAll()
    }

    @Test
    fun `format reported synchronously during replacement prepare is retained`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val formatReportedDuringPrepare = sdrFormat()
        engine.formatOnPrepare = formatReportedDuringPrepare
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()

        assertSame(formatReportedDuringPrepare, enhancementFormatOf(vm))
        assertEquals(1, engine.players.size)
        clearAll()
    }

    @Test
    fun `switching enhancement off restores a player without a video effect graph`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        engine.players.single().analyticsListener!!.onVideoInputFormatChanged(
            unusedEventTime(),
            sdrFormat(),
            null,
        )
        val enhanced = engine.players.last()

        preferences.update { it.copy(videoEnhancement = VideoEnhancement.OFF) }
        runCurrent()

        val restored = engine.players.last()
        assertTrue(enhanced.released)
        assertEquals(-1, restored.calls.indexOf("setVideoEffects"))
        assertTrue(restored.calls.indexOf("setMediaSource") < restored.calls.indexOf("prepare"))
        clearAll()
    }

    @Test
    fun `both mode switches rebuild the pipeline and HDR input disables enhancement`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        engine.players.single().analyticsListener!!.onVideoInputFormatChanged(
            unusedEventTime(),
            sdrFormat(),
            null,
        )
        val firstEnhanced = engine.players.last()

        preferences.update { it.copy(videoEnhancement = VideoEnhancement.OFF) }
        runCurrent()
        val offPlayer = engine.players.last()
        assertTrue(firstEnhanced.released)
        assertEquals(-1, offPlayer.calls.indexOf("setVideoEffects"))

        preferences.update { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }
        runCurrent()
        offPlayer.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        val secondEnhanced = engine.players.last()
        assertTrue(offPlayer.released)
        assertTrue(secondEnhanced.calls.contains("setVideoEffects"))

        secondEnhanced.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), hdrFormat(), null)
        assertFalse(secondEnhanced.released)
        assertSame(secondEnhanced.proxy, vm.player.value)
        assertTrue(enhancementEnabledOf(vm) == false)
        clearAll()
    }

    @Test
    fun `switching from standard to auto keeps the configured player and reports active mode`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        val player = engine.players.single()
        player.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        assertEquals(VideoEnhancement.STANDARD, vm.state.value.activeVideoEnhancement)

        preferences.update { it.copy(videoEnhancement = VideoEnhancement.AUTO) }
        runCurrent()

        assertEquals(1, engine.players.size)
        assertFalse(player.released)
        assertEquals(VideoEnhancement.AUTO, vm.state.value.activeVideoEnhancement)
        clearAll()
    }

    @Test
    fun `auto enhancement suspends after repeated dropped frames for this playback only`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.AUTO.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        val enhanced = engine.players.single()
        enhanced.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        enhanced.positionMs = 45_000L
        enhanced.playWhenReady = false

        enhanced.analyticsListener!!.onDroppedVideoFrames(unusedEventTime(), 5, 10_000L)
        runCurrent()

        val fallback = engine.players.last()
        fallback.listener!!.onPlaybackStateChanged(Player.STATE_READY)
        val activeMode = vm.state.value.activeVideoEnhancement
        val isBuffering = vm.state.value.isBuffering
        val suppressed = preferences.automaticEnhancementSuppressed
        clearAll()

        assertTrue(enhanced.released)
        assertEquals(45_000L, fallback.mediaSourceStartPosition)
        assertFalse(fallback.playWhenReady)
        assertEquals(-1, fallback.calls.indexOf("setVideoEffects"))
        assertEquals(VideoEnhancement.OFF, activeMode)
        assertFalse(suppressed)
        assertFalse(isBuffering)
    }

    @Test
    fun `processing failure falls back to native playback preserving pause position and speed`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        engine.players.single().analyticsListener!!.onVideoInputFormatChanged(
            unusedEventTime(),
            sdrFormat(),
            null,
        )
        val enhanced = engine.players.last()
        vm.setSpeed(1.5f)
        enhanced.positionMs = 45_000L
        enhanced.playWhenReady = false

        enhanced.listener!!.onPlayerError(
            playbackError(PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED),
        )

        val fallback = engine.players.last()
        assertTrue(enhanced.released)
        assertEquals(-1, fallback.calls.indexOf("setVideoEffects"))
        assertEquals(45_000L, fallback.mediaSourceStartPosition)
        assertFalse(fallback.playWhenReady)
        assertEquals(1.5f, fallback.playbackParameters.speed)
        fallback.listener!!.onPlaybackStateChanged(Player.STATE_READY)
        assertFalse(vm.state.value.isBuffering)
        assertNull(vm.state.value.error)
        assertEquals(VideoEnhancement.OFF, vm.state.value.activeVideoEnhancement)
        clearAll()
    }

    @Test
    fun `auto processing failure remains suppressed across a new playback session`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.AUTO.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        engine.players.single().analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        engine.players.last().listener!!.onPlayerError(
            playbackError(PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED),
        )
        runCurrent()

        assertTrue(preferences.automaticEnhancementSuppressed)
        vm.retry()
        runCurrent()

        assertEquals(VideoEnhancement.AUTO, preferences.settings.value.videoEnhancement)
        assertTrue(preferences.automaticEnhancementSuppressed)
        assertTrue(engine.players.last().calls.none { it == "setVideoEffects" })
        clearAll()
    }

    @Test
    fun `effect setup exception restores playback without the graph`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        engine.failVideoEffectConfiguration = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        val failedSetup = engine.players.first()
        val fallback = engine.players.last()
        assertTrue(failedSetup.released)
        assertTrue(engine.players.size >= 2)
        assertEquals(-1, fallback.calls.indexOf("setVideoEffects"))
        assertTrue(fallback.calls.indexOf("setMediaSource") < fallback.calls.indexOf("prepare"))
        clearAll()
    }

    @Test
    fun `switching standard off and back preserves position pause and speed`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_enhancement" to VideoEnhancement.STANDARD.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }
        vm.attach()
        runCurrent()
        val enhanced = engine.players.single()
        enhanced.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        vm.setSpeed(1.5f)
        enhanced.positionMs = 45_000L
        enhanced.playWhenReady = false

        preferences.update { it.copy(videoEnhancement = VideoEnhancement.OFF) }
        runCurrent()

        val normal = engine.players.last()
        assertTrue(enhanced.released)
        assertEquals(45_000L, normal.mediaSourceStartPosition)
        assertFalse(normal.playWhenReady)
        assertEquals(1.5f, normal.playbackParameters.speed)
        assertEquals(-1, normal.calls.indexOf("setVideoEffects"))

        normal.positionMs = 78_000L
        engine.formatOnPrepare = sdrFormat()
        preferences.update { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }
        runCurrent()
        normal.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), sdrFormat(), null)
        val enhancedAgain = engine.players.last()

        assertTrue(normal.released)
        assertEquals(78_000L, enhancedAgain.mediaSourceStartPosition)
        assertFalse(enhancedAgain.playWhenReady)
        assertEquals(1.5f, enhancedAgain.playbackParameters.speed)
        assertTrue(enhancedAgain.calls.contains("setVideoEffects"))
        assertTrue(enhancementEnabledOf(vm) == true)
        enhancedAgain.listener!!.onPlaybackStateChanged(Player.STATE_READY)
        assertFalse(vm.state.value.isBuffering)
        clearAll()
    }

    @Test
    fun `native mute toggles output and remains muted after player recreation`() = runTest(dispatcher) {
        val vm = newViewModel(entryStore(), onEpisodeChanged = null)
        vm.attach()
        runCurrent()

        val first = engine.players.single()
        assertEquals(1f, first.volume)
        vm.toggleMute()
        assertEquals(0f, first.volume)
        assertTrue(vm.state.value.isMuted)

        vm.detach()
        runCurrent()
        vm.attach()
        runCurrent()

        val recreated = engine.players.last()
        assertEquals(0f, recreated.volume)
        vm.toggleMute()
        assertEquals(1f, recreated.volume)
        assertFalse(vm.state.value.isMuted)
        clearAll()
    }

    @Test
    fun `picture profile is enabled for SDR and disabled for HDR`() = runTest(dispatcher) {
        engine.videoEffectsSupported = true
        engine.formatOnPrepare = sdrFormat()
        val preferences = PlayerPreferences(
            SharedPreferencesFile(InMemoryPreferences(
                "audio_language" to null,
                "subtitle_language" to null,
                "video_picture_mode" to VideoPictureMode.CINEMA.name,
            )),
        )
        val vm = newViewModel(entryStore(), preferences = preferences) { _, _ -> }

        vm.attach()
        runCurrent()

        val player = engine.players.single()
        assertTrue(player.calls.contains("setVideoEffects"))
        assertTrue(pictureEnabledOf(vm))
        assertEquals(VideoPictureMode.CINEMA, vm.state.value.activeVideoPicture)

        player.analyticsListener!!.onVideoInputFormatChanged(unusedEventTime(), hdrFormat(), null)

        assertFalse(pictureEnabledOf(vm))
        assertEquals(VideoPictureMode.OFF, vm.state.value.activeVideoPicture)
        clearAll()
    }

}

/** An [ExoPlayer] stand-in: a dynamic proxy that records calls and answers the few getters the view model reads. */
private class FakePlayer(
    private val failVideoEffectConfiguration: Boolean = false,
    private val formatOnPrepare: Format? = null,
) {
    val calls = mutableListOf<String>()
    var positionMs = 0L
    var released = false
    var listener: Player.Listener? = null
    var analyticsListener: AnalyticsListener? = null
    var playWhenReady = false
    var volume = 1f
    var playbackParameters = PlaybackParameters.DEFAULT
    var trackSelectionParameters = TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
    var mediaSourceStartPosition = 0L
    private var hasMediaSource = false

    fun count(name: String) = calls.count { it == name }

    val proxy: ExoPlayer = Proxy.newProxyInstance(
        ExoPlayer::class.java.classLoader,
        arrayOf(ExoPlayer::class.java),
        InvocationHandler { self, method, args ->
            when (method.name) {
                "equals" -> return@InvocationHandler self === args?.firstOrNull()
                "hashCode" -> return@InvocationHandler System.identityHashCode(self)
                "toString" -> return@InvocationHandler "FakePlayer"
            }
            calls += method.name
            when (method.name) {
                "release" -> released = true
                "addListener" -> listener = args?.firstOrNull() as? Player.Listener
                "addAnalyticsListener" -> analyticsListener = args?.firstOrNull() as? AnalyticsListener
                "getTrackSelectionParameters" -> return@InvocationHandler trackSelectionParameters
                "setTrackSelectionParameters" -> trackSelectionParameters = args?.first() as TrackSelectionParameters
                "getPlaybackParameters" -> return@InvocationHandler playbackParameters
                "setPlaybackParameters" -> playbackParameters = args?.first() as PlaybackParameters
                "getPlayWhenReady" -> return@InvocationHandler playWhenReady
                "setPlayWhenReady" -> playWhenReady = args?.first() as Boolean
                "getVolume" -> return@InvocationHandler volume
                "setVolume" -> volume = args?.first() as Float
                "setVideoEffects" -> if (failVideoEffectConfiguration) {
                    throw UnsupportedOperationException("test-only effect setup failure")
                }
                "setMediaSource" -> {
                    hasMediaSource = true
                    if ((args?.size ?: 0) > 1) {
                        mediaSourceStartPosition = args!![1] as Long
                    }
                }
                "getMediaItemCount" -> return@InvocationHandler if (hasMediaSource) 1 else 0
                "prepare" -> formatOnPrepare?.let { format ->
                    analyticsListener?.onVideoInputFormatChanged(unusedEventTime(), format, null)
                }
                "getCurrentPosition" -> return@InvocationHandler positionMs
                "getDuration" -> return@InvocationHandler 1_200_000L
                "getPlaybackState" -> return@InvocationHandler Player.STATE_READY
            }
            defaultFor(method.returnType)
        },
    ) as ExoPlayer
}

/**
 * A [PlaybackException] without running its constructor, which reads android.os.SystemClock (not available in
 * JVM unit tests). The view model only reads the error code from it.
 */
private fun playbackError(errorCode: Int = 0): PlaybackException {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = field.get(null)
    val error = unsafeClass.getMethod("allocateInstance", Class::class.java)
        .invoke(unsafe, PlaybackException::class.java) as PlaybackException
    PlaybackException::class.java.getDeclaredField("errorCode").apply {
        isAccessible = true
        setInt(error, errorCode)
    }
    return error
}

private fun defaultFor(type: Class<*>): Any? = when (type) {
    java.lang.Long.TYPE -> 0L
    java.lang.Integer.TYPE -> 0
    java.lang.Boolean.TYPE -> false
    java.lang.Float.TYPE -> 0f
    java.lang.Double.TYPE -> 0.0
    else -> null
}

private class FakeEngine : PlayerEngine {
    val players = mutableListOf<FakePlayer>()
    var videoEffectsSupported = false
    var failVideoEffectConfiguration = false
    var formatOnPrepare: Format? = null

    override fun createPlayer(): ExoPlayer =
        FakePlayer(failVideoEffectConfiguration, formatOnPrepare).also { players += it }.proxy

    override fun supportsVideoEffects(): Boolean = videoEffectsSupported

    /** The `offline` of every media source asked for. */
    val offline = mutableListOf<Boolean>()

    override fun createMediaSource(source: StreamSource, client: OkHttpClient, offline: Boolean): MediaSource =
        also { this.offline += offline }.proxySource()

    private fun proxySource(): MediaSource =
        Proxy.newProxyInstance(
            MediaSource::class.java.classLoader,
            arrayOf(MediaSource::class.java),
            InvocationHandler { self, method, args ->
                when (method.name) {
                    "equals" -> self === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(self)
                    else -> defaultFor(method.returnType)
                }
            },
        ) as MediaSource

    override fun createMediaSession(player: ExoPlayer, id: String): MediaSession? = null
}

private fun enhancementFormatOf(viewModel: PlayerViewModel): Format? =
    PlayerViewModel::class.java.getDeclaredField("enhancementFormat").apply {
        isAccessible = true
    }.get(viewModel) as Format?

private fun enhancementEnabledOf(viewModel: PlayerViewModel): Boolean? =
    (PlayerViewModel::class.java.getDeclaredField("enhancementGate").apply {
        isAccessible = true
    }.get(viewModel) as java.util.concurrent.atomic.AtomicBoolean?)?.get()

private fun pictureEnabledOf(viewModel: PlayerViewModel): Boolean =
    (PlayerViewModel::class.java.getDeclaredField("pictureGate").apply {
        isAccessible = true
    }.get(viewModel) as java.util.concurrent.atomic.AtomicBoolean?)?.get() == true

private fun unusedEventTime(): AnalyticsListener.EventTime {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = field.get(null)
    return unsafeClass.getMethod("allocateInstance", Class::class.java)
        .invoke(unsafe, AnalyticsListener.EventTime::class.java) as AnalyticsListener.EventTime
}

private fun sdrFormat(): Format {
    val colorInfo = ColorInfo.Builder()
        .setColorTransfer(C.COLOR_TRANSFER_SDR)
        .build()
    return Format.Builder().setWidth(1920).setHeight(1080).setColorInfo(colorInfo).build()
}

private fun hdrFormat(): Format {
    val colorInfo = ColorInfo.Builder()
        .setColorTransfer(C.COLOR_TRANSFER_HLG)
        .build()
    return Format.Builder().setWidth(3840).setHeight(2160).setColorInfo(colorInfo).build()
}

/** Minimal in-memory [SharedPreferences] for [PlayerPreferences]. */
private class InMemoryPreferences(vararg initial: Pair<String, Any?>) : SharedPreferences {
    private val values = mutableMapOf<String, Any?>(*initial)

    override fun getAll(): MutableMap<String, *> = values
    override fun getString(key: String, defValue: String?): String? =
        if (key in values) values[key] as? String else defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { pending[key] = null }
        override fun clear() = apply { values.clear() }
        override fun commit(): Boolean {
            values.putAll(pending)
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
