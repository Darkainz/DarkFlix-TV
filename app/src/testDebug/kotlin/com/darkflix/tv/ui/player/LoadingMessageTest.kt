package com.darkflix.tv.ui.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.darkflix.tv.playback.LOADING_MESSAGE_DELAY_MS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When "Chargement du flux…" is said: at once for a new stream, later for a wait during playback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LoadingMessageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var buffering by mutableStateOf(true)
    private var load by mutableStateOf("first")
    private var known by mutableStateOf(false)
    private var shown = false

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent { shown = rememberLoadingMessageShown(buffering, load, known) }
        pass(100)
    }

    private fun pass(milliseconds: Long) {
        // The change of state reaches the screen before the clock moves.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(milliseconds)
        compose.waitForIdle()
    }

    private fun play() {
        known = true
        buffering = false
        pass(100)
    }

    private fun stall() {
        buffering = true
        pass(100)
    }

    @Test
    fun `a stream being opened is said at once`() {
        start()
        assertTrue(shown)
    }

    @Test
    fun `a short wait during playback is not said`() {
        start()
        play()
        stall()
        assertFalse(shown)
        pass(LOADING_MESSAGE_DELAY_MS / 2)
        assertFalse(shown)
    }

    @Test
    fun `a wait that lasts is said, and no longer once the picture is back`() {
        start()
        play()
        stall()
        pass(LOADING_MESSAGE_DELAY_MS)
        assertTrue(shown)
        play()
        assertFalse(shown)
    }

    @Test
    fun `short waits in a row do not add up`() {
        start()
        play()
        repeat(4) {
            stall()
            pass(LOADING_MESSAGE_DELAY_MS / 2)
            assertFalse(shown)
            play()
        }
        stall()
        assertFalse(shown)
    }

    /** A failure before the first picture, then "Réessayer": the same stream is opened again. */
    @Test
    fun `a stream that failed before its picture is said at once when tried again`() {
        start()
        buffering = false
        pass(100)
        stall()
        assertTrue(shown)
    }

    /** A change of quality reopens the stream, whose length is not known again yet. */
    @Test
    fun `a stream opened again is said at once`() {
        start()
        play()
        known = false
        stall()
        assertTrue(shown)
    }

    @Test
    fun `another stream is said at once again`() {
        start()
        play()
        load = "second"
        known = false
        stall()
        assertTrue(shown)
    }
}
