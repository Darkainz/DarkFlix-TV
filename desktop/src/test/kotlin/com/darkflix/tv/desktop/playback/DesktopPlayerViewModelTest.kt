package com.darkflix.tv.desktop.playback

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.data.JsonSettingsFile
import com.darkflix.tv.desktop.ui.PanelKey
import com.darkflix.tv.desktop.ui.SourceActions
import com.darkflix.tv.desktop.ui.SourceMenu
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.provider.ManualSourceVerification
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import com.darkflix.tv.ui.player.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopPlayerViewModelTest {
    internal class FakeEngine : NativeEngine {
        class Opened(val url: String, val positionMs: Long, val playNow: Boolean)

        val opened = mutableListOf<Opened>()
        var releases = 0
        var loudness = 1f
        override var listener: NativeEngine.Listener? = null
        override var positionMs: Long? = null
        override var durationMs: Long? = null
        override var isPlaying: Boolean? = null
        override var playWhenReady: Boolean? = null
        override var ended = false
        override var idle = false
        override var videoHeight: Int? = null

        override fun open(url: String, positionMs: Long, playNow: Boolean) {
            opened += Opened(url, positionMs, playNow)
            this.positionMs = positionMs
            durationMs = 0L
            isPlaying = false
            playWhenReady = playNow
        }

        override fun play() {
            playWhenReady = true
        }

        override fun pause() {
            playWhenReady = false
        }

        override fun seekTo(positionMs: Long) {
            this.positionMs = positionMs
        }

        override fun setMuted(muted: Boolean) = Unit
        override fun setSpeed(speed: Float) = Unit
        override fun setVolume(volume: Float) {
            loudness = volume
        }

        override fun release() {
            releases++
            positionMs = null
            durationMs = null
            isPlaying = null
            playWhenReady = null
        }
    }

    internal class FakeRelay : StreamRelay {
        val registered = mutableListOf<String>()
        override var onRefused: ((status: Int) -> Unit)? = null
        override var maxHeight: Int? = null
        override var onQualities: ((List<Int>) -> Unit)? = null
        override var audioName: String? = null
        override var audioLanguage: String? = null
        override var onAudios: ((List<AudioOption>, String) -> Unit)? = null

        override fun register(url: String, headers: Map<String, String>, hls: Boolean, allowPrivateOrigin: Boolean): String {
            registered += url
            return "local:${registered.size}"
        }

        override fun registerSubtitle(url: String, headers: Map<String, String>, allowPrivateOrigin: Boolean) =
            "local-sub:${url.substringAfterLast('/')}"

        override fun clear() = Unit
    }

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val engine = FakeEngine()
    private val relay = FakeRelay()
    private val store = ViewModelStore()
    private lateinit var container: DesktopContainer

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        container = DesktopContainer(folder.root)
        // No provider is left to ask, so that nothing here can leave the machine.
        val manager = container.providerManager
        manager.allProviders.forEach { manager.setEnabled(it.id, false) }
    }

    @After
    fun tearDown() {
        container.applicationScope.cancel()
        Dispatchers.resetMain()
    }

    private fun source(kind: StreamKind = StreamKind.HLS, subtitles: List<SubtitleTrack> = emptyList()) = StreamSource(
        providerId = "test",
        id = "one",
        label = "one",
        url = "https://test.example/one.m3u8",
        kind = kind,
        subtitles = subtitles,
    )

    private val movie = Media(id = "test:movie", title = "Film", type = MediaType.MOVIE)

    /** The view model's ticker never ends: it is cleared before [runTest] waits for the scheduler. */
    private fun play(
        request: PlaybackRequest,
        body: suspend TestScope.(DesktopPlayerViewModel) -> Unit,
    ) = runTest(dispatcher) {
        val key = container.playbackSessions.put(request)
        // Created through the store, so that clearing it calls onCleared as leaving the screen does.
        val factory = viewModelFactory { initializer { DesktopPlayerViewModel(key, container, engine, relay) } }
        val model = ViewModelProvider.create(store, factory)[DesktopPlayerViewModel::class]
        try {
            model.attach()
            runCurrent()
            body(model)
        } finally {
            store.clear()
        }
    }

    @Test
    fun `the resume position reaches the engine`() =
        play(PlaybackRequest(movie, null, null, source(), startPositionMs = 42_000L)) {
            val opened = engine.opened.single()
            assertEquals("local:1", opened.url)
            assertEquals(42_000L, opened.positionMs)
            assertTrue(opened.playNow)
            assertEquals(listOf("https://test.example/one.m3u8"), relay.registered)
        }

    @Test
    fun `a refused stream that stalls is reported once, however often it is refused`() =
        play(PlaybackRequest(movie, null, null, source(), startPositionMs = 5_000L)) { model ->
            // 404 waits a second before loading again, so the one failure can be told from the reload.
            repeat(3) {
                relay.onRefused!!.invoke(404)
                advanceTimeBy(2_500)
            }
            assertEquals(1, engine.opened.size)

            // 8 s after the first refusal the failure is raised, and the recovery reloads a second later.
            advanceTimeBy(1_600)
            runCurrent()
            assertEquals(2, engine.opened.size)
            assertEquals(5_000L, engine.opened.last().positionMs)
            assertNull(model.state.value.error)
            // The stalled stream was closed, so that it cannot come back to life behind what follows.
            assertEquals(1, engine.releases)

            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(2, engine.opened.size)
        }

    @Test
    fun `a refusal the player gets over changes nothing`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            relay.onRefused!!.invoke(404)
            engine.listener!!.onState(buffering = false, idle = false, ended = false, ready = true, durationMs = 60_000L)

            advanceTimeBy(30_000)
            runCurrent()

            assertEquals(1, engine.opened.size)
            assertNull(model.state.value.error)
        }

    @Test
    fun `a video that never gets ready is given up after half a minute`() {
        val other = source().copy(id = "two", label = "two")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(other))) { model ->
            advanceTimeBy(29_500)
            assertNull(model.state.value.error)

            advanceTimeBy(1_000)
            runCurrent()

            assertTrue(engine.releases > 0)
            assertEquals(true, model.state.value.error?.canTryNextSource)
            assertEquals(false, model.state.value.isBuffering)
        }
    }

    @Test
    fun `a pause is not a video that does not start`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            model.onStop()
            advanceTimeBy(120_000)
            runCurrent()

            assertNull(model.state.value.error)
        }

    @Test
    fun `moving the volume up ends the silence`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            model.toggleMute()
            model.setVolume(0.4f)

            assertEquals(0.4f, engine.loudness, 0f)
            assertEquals(false, model.state.value.isMuted)
        }

    @Test
    fun `a source behind a check is not offered here`() {
        val direct = StreamSource("a", "one", "A", "https://a.example/one.mp4", StreamKind.PROGRESSIVE)
        val verification = ManualSourceVerification("https://portal.example", siteKeyModuleUrl = null, action = "test")

        assertTrue(DesktopPlayerViewModel.canPlay(direct))
        assertEquals(false, DesktopPlayerViewModel.canPlay(direct.copy(manualVerification = verification)))
    }

    @Test
    fun `a DASH source releases the engine and fails`() =
        play(PlaybackRequest(movie, null, null, source(StreamKind.DASH))) { model ->
            assertTrue(engine.opened.isEmpty())
            assertTrue(relay.registered.isEmpty())
            assertTrue(engine.releases > 0)
            assertNotNull(model.state.value.error)
            assertEquals(false, model.state.value.isBuffering)
        }

    @Test
    fun `a DASH player is neither switched to nor picked`() {
        val dash = source(StreamKind.DASH).copy(providerId = "other", id = "dash", url = "https://test.example/a.mpd")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(dash))) { model ->
            model.loadSources()
            runCurrent()
            val listed = model.state.value.sourceGroups.single { it.providerId == "other" }
            assertNotNull(listed.entries.single().unavailable)
            assertNull(listed.auto)

            model.switchSource(dash)
            model.switchProviderAuto("other")
            runCurrent()

            assertEquals("one", model.state.value.request?.source?.id)
            assertEquals(1, engine.opened.size)
            assertEquals(0, engine.releases)
            assertNotNull(model.state.value.notice)
        }
    }

    @Test
    fun `the panel's keyboard switches the player where the video is`() {
        val two = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(two))) { model ->
            engine.durationMs = 6_000_000L
            engine.positionMs = 90_000L
            engine.isPlaying = true
            advanceTimeBy(1_100)
            model.loadSources()
            runCurrent()
            val menu = SourceMenu(model.state.value)
            val actions = SourceActions(
                pick = model::switchSource,
                auto = model::switchProviderAuto,
                back = model::switchBack,
                retry = model::retry,
                keep = model::stayOnSource,
                search = model::loadSources,
                close = {},
            )

            menu.press(PanelKey.DOWN, model.state.value, actions)
            menu.press(PanelKey.ACTIVATE, model.state.value, actions)
            runCurrent()

            assertEquals(2, engine.opened.size)
            assertEquals(90_000L, engine.opened.last().positionMs)
            assertEquals("two", model.state.value.request?.source?.id)
            assertTrue(menu.isDone(model.state.value))
            assertEquals("one", model.state.value.previousSource?.id)
        }
    }

    @Test
    fun `the chosen subtitle is kept for the next videos`() {
        val tracks = listOf(
            SubtitleTrack("https://test.example/fr.vtt", "fr", "Français"),
            SubtitleTrack("https://test.example/en.vtt", "en", "English"),
        )
        play(PlaybackRequest(movie, null, null, source(subtitles = tracks))) { model ->
            assertEquals("fr", model.subtitle.value?.language)

            model.chooseSubtitle(model.subtitles.value.first { it.language == "en" })
            assertEquals("local-sub:en.vtt", model.subtitle.value?.url)
            assertEquals("en", saved().preferredSubtitleLanguage)
            assertTrue(saved().subtitlesEnabled)

            model.chooseSubtitle(null)
            assertNull(model.subtitle.value)
            assertEquals("en", saved().preferredSubtitleLanguage)
            assertEquals(false, saved().subtitlesEnabled)
        }
    }

    /** As a new start of the app would read it. */
    private fun saved() =
        PlayerPreferences(JsonSettingsFile(File(folder.root, "${PlayerPreferences.FILE_NAME}.json"))).settings.value

    @Test
    fun `the end of an episode saves it and counts down to the next one`() {
        val episodes = listOf(Episode("e1", 1, "Un"), Episode("e2", 2, "Deux"))
        val season = Season("s1", 1, "Saison 1", episodes)
        val series = Media(id = "test:series", title = "Série", type = MediaType.SERIES, seasons = listOf(season))
        play(PlaybackRequest(series, season, episodes.first(), source())) { model ->
            assertTrue(model.state.value.hasNext)
            engine.durationMs = 1_200_000L
            engine.positionMs = 1_200_000L
            engine.ended = true

            engine.listener!!.onState(buffering = false, idle = false, ended = true, ready = true, durationMs = 1_200_000L)
            runCurrent()

            assertTrue(model.state.value.isEnded)
            assertEquals(PlaybackController.AUTOPLAY_COUNTDOWN_SECONDS, model.state.value.countdownSeconds)
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(PlaybackController.AUTOPLAY_COUNTDOWN_SECONDS - 3, model.state.value.countdownSeconds)
            // Cancelled before waiting on real threads, during which the test clock runs on by itself.
            model.cancelCountdown()

            // The write runs on the application's real threads, not on the test's clock.
            val progress = withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    var saved = container.library.progress(series.id, 1, 1)
                    while (saved == null) {
                        delay(20)
                        saved = container.library.progress(series.id, 1, 1)
                    }
                    saved
                }
            }
            assertEquals(1_200_000L, progress.positionMs)
        }
    }

    private fun ready() = engine.listener!!.onState(buffering = false, idle = false, ended = false, ready = true, durationMs = 60_000L)

    private fun stall() = engine.listener!!.onState(buffering = true, idle = false, ended = false, ready = false, durationMs = 60_000L)

    @Test
    fun `picking a quality opens the stream again where it was, at that quality`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            relay.onQualities!!.invoke(listOf(1080, 720, 480))
            runCurrent()
            assertEquals(listOf(1080, 720, 480), model.state.value.qualities)
            assertNull(model.state.value.selectedQuality)

            engine.positionMs = 12_000L
            engine.pause()
            model.selectQuality(720)

            assertEquals(720, relay.maxHeight)
            assertEquals(12_000L, engine.opened.last().positionMs)
            assertEquals(false, engine.opened.last().playNow)
            assertEquals(720, model.state.value.selectedQuality)
        }

    @Test
    fun `the maximum quality of the settings applies, until the viewer picks another in the player`() {
        container.playerPreferences.update { it.copy(maxVideoHeight = 480) }
        play(PlaybackRequest(movie, null, null, source())) { model ->
            assertEquals(480, relay.maxHeight)
            relay.onQualities!!.invoke(listOf(720, 360))
            runCurrent()
            assertEquals(360, model.state.value.selectedQuality)

            engine.positionMs = 1_000L
            model.selectQuality(null)

            assertNull(relay.maxHeight)
        }
    }

    @Test
    fun `a stream that stops delivering during playback ends in an error, not in an endless wait`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            ready()
            engine.positionMs = 9_000L
            stall()
            advanceTimeBy(29_000)
            assertNull(model.state.value.error)

            advanceTimeBy(2_000)
            runCurrent()

            assertNotNull(model.state.value.error)
            assertEquals(false, model.state.value.isBuffering)
            assertTrue(engine.releases > 0)
        }

    @Test
    fun `a wait that ends, or a paused player, is not a lost stream`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            ready()
            stall()
            advanceTimeBy(20_000)
            ready()
            advanceTimeBy(20_000)
            engine.pause()
            stall()
            advanceTimeBy(120_000)
            runCurrent()

            assertNull(model.state.value.error)
            assertEquals(0, engine.releases)
        }

    @Test
    fun `picking an audio track opens the stream again with it, and prefers its language from then on`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            assertEquals("fr", relay.audioLanguage)
            val english = AudioOption("English", "en", isDefault = true)
            val spanish = AudioOption("Español", "es")
            relay.onAudios!!.invoke(listOf(english, spanish), "English")
            runCurrent()
            assertEquals("English", model.audios.value.selected)

            engine.positionMs = 7_000L
            model.selectAudio(spanish)

            assertEquals("Español", relay.audioName)
            assertEquals("es", relay.audioLanguage)
            assertEquals(7_000L, engine.opened.last().positionMs)
        }

    @Test
    fun `a stream reopened or failed is not said to be playing`() =
        play(PlaybackRequest(movie, null, null, source())) { model ->
            relay.onQualities!!.invoke(listOf(1080, 720))
            runCurrent()
            engine.listener!!.onPlaying(true, pausedByViewer = false)
            assertTrue(model.state.value.isPlaying)

            engine.positionMs = 3_000L
            model.selectQuality(720)
            assertEquals(false, model.state.value.isPlaying)

            engine.listener!!.onPlaying(true, pausedByViewer = false)
            engine.listener!!.onError(EngineFailure.CODEC.errorCode)
            assertEquals(false, model.state.value.isPlaying)
        }

    @Test
    fun `nothing is reopened behind an error message`() {
        play(PlaybackRequest(movie, null, null, source())) { model ->
            advanceTimeBy(31_000)
            runCurrent()
            assertNotNull(model.state.value.error)
            engine.positionMs = 1_000L
            val opened = engine.opened.size

            model.selectQuality(720)
            model.selectAudio(AudioOption("Español", "es"))

            assertEquals(opened, engine.opened.size)
        }
    }

    @Test
    fun `an audio track picked on one source is not asked of another by its name`() {
        val other = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(other))) { model ->
            engine.positionMs = 1_000L
            model.selectAudio(AudioOption("Audio 2", null))
            assertEquals("Audio 2", relay.audioName)

            model.switchSource(other)
            runCurrent()

            assertNull(relay.audioName)
        }
    }

    @Test
    fun `a picked audio track is asked for again on its source, whose link may have been renewed`() {
        val other = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(other))) { model ->
            engine.positionMs = 1_000L
            model.selectAudio(AudioOption("Audio 2", null))
            model.switchSource(other)
            runCurrent()

            model.switchSource(source().copy(url = "https://test.example/renewed.m3u8"))
            runCurrent()

            assertEquals("Audio 2", relay.audioName)
        }
    }

    /** A slow connection is no quicker on the next source: the pick is a maximum, not that source's picture. */
    @Test
    fun `a quality picked in the player stays the maximum on another source, among its own pictures`() {
        container.playerPreferences.update { it.copy(maxVideoHeight = 1080) }
        val other = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(other))) { model ->
            relay.onQualities!!.invoke(listOf(1080, 720, 480))
            runCurrent()
            engine.positionMs = 1_000L
            model.selectQuality(480)

            model.switchSource(other)
            runCurrent()

            assertEquals(480, relay.maxHeight)
            assertTrue(model.state.value.qualities.isEmpty())
            relay.onQualities!!.invoke(listOf(720, 360))
            runCurrent()
            assertEquals(360, model.state.value.selectedQuality)
        }
    }

    @Test
    fun `automatic picked in the player is not bounded again by the setting on another source`() {
        container.playerPreferences.update { it.copy(maxVideoHeight = 480) }
        val other = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(other))) { model ->
            relay.onQualities!!.invoke(listOf(720, 360))
            runCurrent()
            engine.positionMs = 1_000L
            model.selectQuality(null)

            model.switchSource(other)
            runCurrent()

            assertNull(relay.maxHeight)
        }
    }

    @Test
    fun `the audio tracks of a source left are not offered on the next one, native or web`() {
        val other = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        val page = source(StreamKind.WEB_EMBED).copy(id = "page", label = "page", url = "https://test.example/page")
        val tracks = listOf(AudioOption("English", "en", isDefault = true), AudioOption("Español", "es"))
        play(PlaybackRequest(movie, null, null, source(), alternatives = listOf(other, page))) { model ->
            for (next in listOf(other, page)) {
                relay.onAudios!!.invoke(tracks, "English")
                runCurrent()
                assertEquals(tracks, model.audios.value.options)

                model.switchSource(next)
                runCurrent()

                assertEquals(next.id, model.state.value.request?.source?.id)
                assertTrue(model.audios.value.options.isEmpty())
            }
        }
    }

    @Test
    fun `opening the stream again for a quality is not a change of source`() {
        val two = source().copy(id = "two", label = "two", url = "https://test.example/two.m3u8")
        val request = PlaybackRequest(movie, null, null, source(), alternatives = listOf(two), auto = true)
        play(request) { model ->
            engine.durationMs = 6_000_000L
            engine.positionMs = 90_000L
            engine.isPlaying = true
            ready()
            advanceTimeBy(1_100)
            relay.onQualities!!.invoke(listOf(1080, 720))
            runCurrent()
            val menu = SourceMenu(model.state.value)

            model.selectQuality(720)
            // The variant served may not be quite as long: this is no other video, so the place is kept.
            engine.listener!!.onState(buffering = false, idle = false, ended = false, ready = true, durationMs = 95_000L)
            runCurrent()

            assertEquals(90_000L, engine.positionMs)
            assertNull(model.state.value.notice)
            assertNull(model.state.value.previousSource)
            assertTrue(!menu.isDone(model.state.value))

            // A refusal of the reopened stream is one of a source that has played: it is loaded again, not skipped.
            relay.onRefused!!.invoke(404)
            runCurrent()
            engine.listener!!.onError(EngineFailure.NETWORK.errorCode)
            advanceTimeBy(1_100)
            runCurrent()

            assertEquals("one", model.state.value.request?.source?.id)
            assertNull(model.state.value.error)
            assertEquals("https://test.example/one.m3u8", relay.registered.last())
            // Opened, reopened for the quality, then loaded again after the refusal.
            assertEquals(3, engine.opened.size)
            assertEquals(720, relay.maxHeight)
            assertEquals(90_000L, engine.opened.last().positionMs)
        }
    }
}
