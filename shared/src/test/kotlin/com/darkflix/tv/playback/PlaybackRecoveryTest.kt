package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryTest {
    private fun steps(status: Int?, started: Boolean = true) =
        generateSequence(0) { it + 1 }.map { PlaybackRecovery.next(it, status, started) }.takeWhile { it != null }.toList()

    @Test
    fun `a missing segment is waited for about a minute, mostly on the same link`() {
        val steps = steps(404).map { it!! }

        assertTrue(steps.sumOf { it.delayMs } in 55_000L..75_000L)
        assertFalse(steps.first().renewLink)
        assertEquals(1, steps.count { it.renewLink })
    }

    @Test
    fun `a refused link is renewed at once and given up on sooner`() {
        listOf(401, 403, 410).forEach { status ->
            val steps = steps(status).map { it!! }
            assertEquals(0L, steps.first().delayMs)
            assertTrue(steps.all { it.renewLink })
            assertEquals(3, steps.size)
        }
    }

    @Test
    fun `a source that never started gets fewer tries`() {
        assertEquals(3, steps(404, started = false).size)
        assertTrue(steps(503).size > 3)
    }

    @Test
    fun `only a server's refusal is recovered from`() {
        assertTrue(PlaybackRecovery.handles(PlaybackErrors.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(PlaybackRecovery.handles(PlaybackErrors.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(PlaybackRecovery.handles(PlaybackErrors.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
    }

    @Test
    fun `empty subtitles are a valid file of their type`() {
        assertTrue(StreamMedia.emptySubtitles(StreamMedia.MIME_VTT).startsWith("WEBVTT"))
        assertTrue(StreamMedia.emptySubtitles(StreamMedia.MIME_TTML).startsWith("<tt"))
        assertTrue(StreamMedia.emptySubtitles(StreamMedia.MIME_SRT).isBlank())
    }
}
