package com.darkflix.tv.ui.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackInteractionTest {

    private fun action(key: PlaybackKey, surface: PlaybackFocusSurface, settingsVisible: Boolean = false) =
        playbackKeyAction(key, surface, settingsVisible)

    @Test
    fun `on the bare video OK toggles, left and right seek, up and down reveal the controls`() {
        assertEquals(PlaybackKeyAction.TOGGLE_PLAYBACK, action(PlaybackKey.SELECT, PlaybackFocusSurface.VIDEO))
        assertEquals(PlaybackKeyAction.SEEK_BACKWARD, action(PlaybackKey.LEFT, PlaybackFocusSurface.VIDEO))
        assertEquals(PlaybackKeyAction.SEEK_FORWARD, action(PlaybackKey.RIGHT, PlaybackFocusSurface.VIDEO))
        assertEquals(PlaybackKeyAction.REVEAL_CONTROLS, action(PlaybackKey.UP, PlaybackFocusSurface.VIDEO))
        assertEquals(PlaybackKeyAction.REVEAL_CONTROLS, action(PlaybackKey.DOWN, PlaybackFocusSurface.VIDEO))
    }

    @Test
    fun `on the timeline left and right seek and the rest is left to the focus system`() {
        assertEquals(PlaybackKeyAction.SEEK_TIMELINE_BACKWARD, action(PlaybackKey.LEFT, PlaybackFocusSurface.TIMELINE))
        assertEquals(PlaybackKeyAction.SEEK_TIMELINE_FORWARD, action(PlaybackKey.RIGHT, PlaybackFocusSurface.TIMELINE))
        assertNull(action(PlaybackKey.SELECT, PlaybackFocusSurface.TIMELINE))
        assertNull(action(PlaybackKey.UP, PlaybackFocusSurface.TIMELINE))
        assertNull(action(PlaybackKey.DOWN, PlaybackFocusSurface.TIMELINE))
    }

    @Test
    fun `buttons and the panel keep their own D-pad navigation`() {
        for (surface in listOf(PlaybackFocusSurface.CONTROLS, PlaybackFocusSurface.PANEL)) {
            for (key in listOf(PlaybackKey.SELECT, PlaybackKey.LEFT, PlaybackKey.RIGHT, PlaybackKey.UP, PlaybackKey.DOWN, PlaybackKey.OTHER)) {
                assertNull("$key on $surface", action(key, surface, settingsVisible = surface == PlaybackFocusSurface.PANEL))
            }
        }
    }

    @Test
    fun `back closes the panel first and leaves the player otherwise`() {
        assertEquals(PlaybackKeyAction.CLOSE_PANEL, action(PlaybackKey.BACK, PlaybackFocusSurface.PANEL, settingsVisible = true))
        for (surface in listOf(PlaybackFocusSurface.VIDEO, PlaybackFocusSurface.TIMELINE, PlaybackFocusSurface.CONTROLS)) {
            assertEquals(PlaybackKeyAction.EXIT_PLAYER, action(PlaybackKey.BACK, surface))
        }
    }

    @Test
    fun `the focus surface follows the panel, the controls and the timeline`() {
        assertEquals(PlaybackFocusSurface.VIDEO, focusSurface(settingsVisible = false, controlsVisible = false, timelineFocused = false))
        assertEquals(PlaybackFocusSurface.CONTROLS, focusSurface(settingsVisible = false, controlsVisible = true, timelineFocused = false))
        assertEquals(PlaybackFocusSurface.TIMELINE, focusSurface(settingsVisible = false, controlsVisible = true, timelineFocused = true))
        assertEquals(PlaybackFocusSurface.PANEL, focusSurface(settingsVisible = true, controlsVisible = true, timelineFocused = true))
        // A stale timeline focus never counts once the controls are hidden.
        assertEquals(PlaybackFocusSurface.VIDEO, focusSurface(settingsVisible = false, controlsVisible = false, timelineFocused = true))
        // An error or end dialog owns the D-pad whatever else is open.
        assertEquals(
            PlaybackFocusSurface.CONTROLS,
            focusSurface(settingsVisible = false, controlsVisible = false, timelineFocused = false, blockingOverlay = true),
        )
    }

    @Test
    fun `android key codes map to the remote keys`() {
        assertEquals(PlaybackKey.SELECT, playbackKeyFor(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(PlaybackKey.SELECT, playbackKeyFor(KeyEvent.KEYCODE_ENTER))
        assertEquals(PlaybackKey.LEFT, playbackKeyFor(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PlaybackKey.RIGHT, playbackKeyFor(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(PlaybackKey.UP, playbackKeyFor(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PlaybackKey.DOWN, playbackKeyFor(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(PlaybackKey.BACK, playbackKeyFor(KeyEvent.KEYCODE_BACK))
        assertEquals(PlaybackKey.OTHER, playbackKeyFor(KeyEvent.KEYCODE_VOLUME_UP))
    }

    private fun uiState(
        controlsVisible: Boolean = true,
        isPlaying: Boolean = true,
        settingsVisible: Boolean = false,
        isEnded: Boolean = false,
        hasError: Boolean = false,
    ) = PlaybackUiState(controlsVisible, isPlaying, settingsVisible, isEnded, hasError)

    @Test
    fun `controls hide by themselves only during uninterrupted playback`() {
        assertTrue(shouldAutoHideControls(uiState()))
        assertFalse("hidden already", shouldAutoHideControls(uiState(controlsVisible = false)))
        assertFalse("paused", shouldAutoHideControls(uiState(isPlaying = false)))
        assertFalse("panel open", shouldAutoHideControls(uiState(settingsVisible = true)))
        assertFalse("end of playback", shouldAutoHideControls(uiState(isEnded = true)))
        assertFalse("error", shouldAutoHideControls(uiState(hasError = true)))
    }

    @Test
    fun `a seek moves by one step and accelerates while the key is held, up to six times`() {
        assertEquals(20_000L, seekTarget(currentPositionMs = 10_000L, durationMs = 600_000L, direction = 1))
        assertEquals(0L, seekTarget(currentPositionMs = 10_000L, durationMs = 600_000L, direction = -1))
        // Held key: one more step every four repeats.
        assertEquals(110_000L, seekTarget(100_000L, 600_000L, direction = 1, repeatCount = 3))
        assertEquals(120_000L, seekTarget(100_000L, 600_000L, direction = 1, repeatCount = 4))
        assertEquals(130_000L, seekTarget(100_000L, 600_000L, direction = 1, repeatCount = 8))
        assertEquals(50_000L, seekTarget(100_000L, 600_000L, direction = -1, repeatCount = 16))
        // Capped at 6x: 20 repeats and 500 repeats seek the same distance.
        assertEquals(160_000L, seekTarget(100_000L, 600_000L, direction = 1, repeatCount = 20))
        assertEquals(160_000L, seekTarget(100_000L, 600_000L, direction = 1, repeatCount = 500))
    }

    @Test
    fun `a seek never leaves the stream`() {
        assertEquals(60_000L, seekTarget(59_000L, 60_000L, direction = 1))
        assertEquals(0L, seekTarget(2_000L, 60_000L, direction = -1, repeatCount = 40))
        assertEquals(0L, seekTarget(-5_000L, 60_000L, direction = -1))
        assertEquals(30_000L, seekTarget(30_000L, 60_000L, direction = 0))
    }

    @Test
    fun `an unknown duration does not clamp or jump to zero`() {
        assertEquals(40_000L, seekTarget(30_000L, durationMs = 0L, direction = 1))
        // Media3 reports C.TIME_UNSET (a large negative number) before the stream is prepared.
        assertEquals(40_000L, seekTarget(30_000L, durationMs = Long.MIN_VALUE + 1, direction = 1))
        assertEquals(20_000L, seekTarget(30_000L, durationMs = 0L, direction = -1))
    }

    @Test
    fun `a seek saturates instead of overflowing`() {
        assertEquals(
            Long.MAX_VALUE,
            seekTarget(Long.MAX_VALUE - 1, durationMs = 0L, direction = 1, baseStepMs = 10L),
        )
        assertEquals(
            Long.MAX_VALUE,
            seekTarget(1_000L, durationMs = 0L, direction = 1, repeatCount = 100, baseStepMs = Long.MAX_VALUE),
        )
        assertEquals(0L, seekTarget(1_000L, durationMs = 0L, direction = -1, baseStepMs = Long.MAX_VALUE))
    }

    @Test
    fun `the timeline step is one percent of the duration, at least five seconds`() {
        assertEquals(5_000L, timelineStepMs(60_000L))
        assertEquals(36_000L, timelineStepMs(3_600_000L))
        assertEquals(5_000L, timelineStepMs(0L))
    }
}
