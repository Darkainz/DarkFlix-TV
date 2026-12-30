package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.playback.AudioOption
import com.darkflix.tv.desktop.playback.DesktopPlayerViewModel
import com.darkflix.tv.desktop.playback.DesktopPlayerViewModelTest
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.VideoFit
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import com.darkflix.tv.ui.player.PlayerUiState
import dev.nucleusframework.mediaplayer.VideoPlayerState
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The real bar, with every button it can have, in the room left to it in the smallest window. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalComposeUiApi::class)
class PlayerBarLayoutTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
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

    @Test
    fun theLastButtonsAreThereBesideThePanel() = assertLastButtonsAnswer(episodeBusy = false)

    /** The spinner of an episode being searched must not push them out. */
    @Test
    fun theLastButtonsStayWhileAnEpisodeIsSearchedBesideThePanel() = assertLastButtonsAnswer(episodeBusy = true)

    private fun assertLastButtonsAnswer(episodeBusy: Boolean) = runTest(dispatcher) {
        val source = StreamSource(
            providerId = "test",
            id = "one",
            label = "one",
            url = "https://test.example/one.m3u8",
            kind = StreamKind.HLS,
            subtitles = listOf(SubtitleTrack("https://test.example/fr.vtt", "fr", "Français")),
        )
        val movie = Media(id = "test:movie", title = "Film", type = MediaType.MOVIE)
        val request = PlaybackRequest(movie, null, null, source)
        val key = container.playbackSessions.put(request)
        val relay = DesktopPlayerViewModelTest.FakeRelay()
        val store = ViewModelStore()
        val factory = viewModelFactory {
            initializer { DesktopPlayerViewModel(key, container, DesktopPlayerViewModelTest.FakeEngine(), relay) }
        }
        val model = ViewModelProvider.create(store, factory)[DesktopPlayerViewModel::class]
        try {
            model.attach()
            runCurrent()
            relay.onAudios!!.invoke(listOf(AudioOption("English", "en"), AudioOption("Español", "es")), "English")
            runCurrent()
            val state = PlayerUiState(
                request = request,
                hasPrevious = true,
                hasNext = true,
                episodeBusy = episodeBusy,
                qualities = listOf(1080, 720),
            )
            val commands = mutableListOf<PlayerCommand>()
            var sources = 0
            val scene = ImageComposeScene(BESIDE_PANEL, HEIGHT, Density(1f)) {
                DarkFlixTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                        BottomBar(
                            model, noTracks(), state,
                            playing = true,
                            fit = VideoFit.FIT,
                            onFit = {},
                            fullscreen = false,
                            step = 10,
                            hovered = "",
                            onHover = null,
                            narrow = true,
                            onMenu = { _, _ -> },
                            onSources = { sources++ },
                            run = { commands += it },
                        )
                    }
                }
            }
            try {
                scene.render()
                scene.click(FULLSCREEN_X)
                assertEquals(listOf(PlayerCommand.FULLSCREEN), commands)
                scene.click(SOURCES_X)
                assertEquals(1, sources)
            } finally {
                scene.close()
            }
        } finally {
            store.clear()
        }
    }

    private fun ImageComposeScene.click(x: Float) {
        val at = Offset(x, BUTTONS_Y)
        sendPointerEvent(PointerEventType.Move, at)
        sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        render()
        sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons(), button = PointerButton.Primary)
        render()
    }

    /** The bar only asks the native player for the audio tracks of a file, and here the playlist has them. */
    private fun noTracks() = Proxy.newProxyInstance(
        VideoPlayerState::class.java.classLoader,
        arrayOf(VideoPlayerState::class.java),
    ) { _, method, _ -> if (method.name == "getTracks") emptyList<Any>() else error("Not expected: ${method.name}") } as VideoPlayerState

    private companion object {
        /** The minimum window of 1024 less the sources panel of 340. */
        const val BESIDE_PANEL = 684
        const val HEIGHT = 200
        /** The centres of the last two buttons: 16 of margin, 38 a button and 6 between them. */
        const val FULLSCREEN_X = BESIDE_PANEL - 16f - 19f
        const val SOURCES_X = FULLSCREEN_X - 44f
        /** Inside a button of the bottom row, whether the row is 38 high or as high as the spinner. */
        const val BUTTONS_Y = 170f
    }
}
