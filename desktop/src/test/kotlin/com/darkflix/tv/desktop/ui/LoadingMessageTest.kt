package com.darkflix.tv.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.darkflix.tv.playback.LOADING_MESSAGE_DELAY_MS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When "Chargement du flux…" is said: at once for a new stream, later for a wait during playback. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class LoadingMessageTest {
    private var buffering by mutableStateOf(true)
    private var load by mutableStateOf("first")
    private var known by mutableStateOf(false)
    private var shown = false
    private val clock = TestCoroutineScheduler()
    private val scene = ImageComposeScene(10, 10, Density(1f), StandardTestDispatcher(clock)) {
        shown = rememberLoadingMessageShown(buffering, load, known)
    }

    /** Renders, runs what the effects started, lets [milliseconds] go by and renders what came of it. */
    private fun pass(milliseconds: Long = 0L) {
        repeat(2) {
            scene.render()
            clock.runCurrent()
        }
        clock.advanceTimeBy(milliseconds)
        clock.runCurrent()
        scene.render()
    }

    private fun play() {
        known = true
        buffering = false
        pass()
    }

    private fun stall() {
        buffering = true
        pass()
    }

    @Test
    fun aWaitIsSaidAtOnceForANewStreamAndOnlyIfItLastsAfterThat() {
        try {
            pass()
            assertTrue("opening", shown)
            play()
            assertFalse(shown)
            repeat(3) {
                stall()
                pass(LOADING_MESSAGE_DELAY_MS / 2)
                assertFalse("short wait", shown)
                play()
            }
            stall()
            pass(LOADING_MESSAGE_DELAY_MS + 1)
            assertTrue("lasting wait", shown)
            play()
            assertFalse(shown)
            load = "second"
            stall()
            assertTrue("another stream", shown)
            play()
            known = false
            stall()
            assertTrue("opened again", shown)
        } finally {
            scene.close()
        }
    }
}
