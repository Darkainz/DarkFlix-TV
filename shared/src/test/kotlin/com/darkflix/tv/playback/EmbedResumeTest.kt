package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbedResumeTest {
    private val episode = 43 * 60_000L
    private val full = 10 * 60_000L

    private fun at(positionMs: Long, durationMs: Long = episode) = EmbedPlayback(positionMs, durationMs, isPlaying = true)

    @Test
    fun `a saved position takes the page's video there once`() {
        val resume = EmbedResume(startMs = 20 * 60_000L)
        assertEquals(20 * 60_000L - 1_000L, resume.seekFor(at(1_000L), nowMs = 0L, fullLengthMs = full))
        // Another frame chosen later does not jump back.
        assertNull(resume.seekFor(at(25 * 60_000L), nowMs = 9_000L, fullLengthMs = full))
    }

    @Test
    fun `nothing to resume seeks nowhere and keeps every position`() {
        val resume = EmbedResume(startMs = 0L)
        assertNull(resume.seekFor(at(1_000L), nowMs = 0L, fullLengthMs = full))
        assertEquals(1_000L, resume.keep(at(1_000L), nowMs = 0L))
    }

    @Test
    fun `an advert before the title neither takes the seek nor gives up the saved position`() {
        val resume = EmbedResume(startMs = 20 * 60_000L)
        assertNull(resume.seekFor(at(2_000L, durationMs = 30_000L), nowMs = 0L, fullLengthMs = full))
        assertNull(resume.keep(at(2_000L, durationMs = 30_000L), nowMs = 0L))
        assertEquals(20 * 60_000L - 500L, resume.seekFor(at(500L), nowMs = 31_000L, fullLengthMs = full))
    }

    @Test
    fun `a page that resumes by itself is not moved`() {
        val resume = EmbedResume(startMs = 20 * 60_000L)
        assertNull(resume.seekFor(at(20 * 60_000L - 2_000L), nowMs = 0L, fullLengthMs = full))
        assertEquals(20 * 60_000L - 2_000L, resume.keep(at(20 * 60_000L - 2_000L), nowMs = 0L))
    }

    @Test
    fun `positions from before the seek lands are not kept`() {
        val resume = EmbedResume(startMs = 20 * 60_000L)
        resume.seekFor(at(1_000L), nowMs = 0L, fullLengthMs = full)
        // The page still shows where it started: keeping that would overwrite 20:00 with 0:01.
        assertNull(resume.keep(at(1_500L), nowMs = 500L))
        assertEquals(20 * 60_000L + 500L, resume.keep(at(20 * 60_000L + 500L), nowMs = 1_000L))
        assertEquals(20 * 60_000L + 1_000L, resume.keep(at(20 * 60_000L + 1_000L), nowMs = 1_500L))
    }

    @Test
    fun `a page that ignores the seek is followed after a while`() {
        val resume = EmbedResume(startMs = 20 * 60_000L)
        resume.seekFor(at(1_000L), nowMs = 0L, fullLengthMs = full)
        assertNull(resume.keep(at(2_000L), nowMs = 1_000L))
        assertEquals(12_000L, resume.keep(at(12_000L), nowMs = 11_000L))
    }

    @Test
    fun `a position past the end of a shorter video is dropped`() {
        // Saved from another, longer cut: the page's video cannot hold it.
        val resume = EmbedResume(startMs = 50 * 60_000L)
        assertNull(resume.seekFor(at(1_000L), nowMs = 0L, fullLengthMs = full))
        assertEquals(1_000L, resume.keep(at(1_000L), nowMs = 0L))
    }

    @Test
    fun `a video which would only show its end is left where it is`() {
        val resume = EmbedResume(startMs = 1_795_000L)
        val report = EmbedPlayback(positionMs = 0L, durationMs = 1_800_000L, isPlaying = true)
        assertNull(resume.seekFor(report, nowMs = 0L, fullLengthMs = 600_000L))
        assertEquals(0L, resume.keep(report, nowMs = 0L))
    }
}
