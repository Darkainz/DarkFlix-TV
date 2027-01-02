package com.darkflix.tv.desktop.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** On Windows the library may keep saying "loading" all through a stream that plays. */
class LoadingWatchTest {
    private val watch = LoadingWatch()
    private var position = 0L

    private fun moves(polls: Int = 2) = repeat(polls) {
        position += 250L
        watch.note(position, loading = true, playing = true)
    }

    private fun still(polls: Int, playing: Boolean) = repeat(polls) { watch.note(position, loading = true, playing) }

    private fun seek(to: Long) {
        watch.afterSeek()
        position = to
    }

    private val waiting get() = watch.isWaiting(true)

    @Test
    fun loadingIsBelievedUntilThePositionMoves() {
        still(1, playing = true)
        assertTrue(waiting)
        moves()
        assertFalse(waiting)
    }

    @Test
    fun aPlayingVideoThatStopsMovingIsWaiting() {
        moves()
        still(LoadingWatch.STILL_POLLS - 1, playing = true)
        assertFalse(waiting)
        still(1, playing = true)
        assertTrue(waiting)
    }

    @Test
    fun aSeekWhilePausedWaitsForNothing() {
        moves()
        still(1, playing = false)
        seek(60_000L)
        still(20, playing = false)
        assertFalse(waiting)
    }

    @Test
    fun aSeekWhilePlayingIsNotAWaitUnlessThePictureStays() {
        moves()
        seek(60_000L)
        still(1, playing = true)
        assertFalse(waiting)
        still(LoadingWatch.STILL_POLLS, playing = true)
        assertTrue(waiting)
    }

    @Test
    fun resumingAfterALongPauseIsNotAWait() {
        moves()
        still(20, playing = false)
        still(1, playing = true)
        assertFalse(waiting)
    }

    @Test
    fun aNewStreamStartsOver() {
        moves()
        watch.reset()
        still(1, playing = true)
        assertTrue(waiting)
    }
}
