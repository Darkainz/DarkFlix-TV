package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class EmbedRemoteTest {
    @Test
    fun `a film or an episode is the title, an advert or a teaser is not`() {
        val unknownRuntime = EmbedPlayback.contentMinDurationMs(null)
        assertTrue(EmbedPlayback(0, 22 * 60_000L, true).isContent(unknownRuntime))
        assertFalse(EmbedPlayback(0, 90_000L, true).isContent(unknownRuntime))
    }

    @Test
    fun `a short episode counts once its runtime is known`() {
        val fiveMinutes = EmbedPlayback.contentMinDurationMs(5)
        assertEquals(150_000L, fiveMinutes)
        assertTrue(EmbedPlayback(0, 5 * 60_000L, true).isContent(fiveMinutes))
        assertFalse(EmbedPlayback(0, 60_000L, true).isContent(fiveMinutes))
        // Never below two minutes, never above ten.
        assertEquals(EmbedPlayback.MIN_CONTENT_MS, EmbedPlayback.contentMinDurationMs(1))
        assertEquals(EmbedPlayback.FULL_LENGTH_MS, EmbedPlayback.contentMinDurationMs(150))
        assertEquals(EmbedPlayback.FULL_LENGTH_MS, EmbedPlayback.contentMinDurationMs(0))
    }

    @Test
    fun `an episode of unknown runtime may be a short one`() {
        assertEquals(EmbedPlayback.MIN_CONTENT_MS, EmbedPlayback.contentMinDurationMs(null, isEpisode = true))
        assertEquals(EmbedPlayback.FULL_LENGTH_MS, EmbedPlayback.contentMinDurationMs(null, isEpisode = false))
    }

    @Test
    fun `a page that only shows an advert or a held player is stuck`() {
        // An advert loops with its sound on: neither the video nor the sound proves the film plays.
        assertTrue(EmbedPlayback.isStuck(failed = false, viewerActed = false, fullLengthPlayed = false, sawVideo = true, soundPlaying = true))
        assertTrue(EmbedPlayback.isStuck(failed = false, viewerActed = false, fullLengthPlayed = false, sawVideo = false, soundPlaying = false))
    }

    @Test
    fun `a page is not stuck once the film played, the viewer acted, or sound plays where no video is seen`() {
        assertFalse(EmbedPlayback.isStuck(failed = false, viewerActed = false, fullLengthPlayed = true, sawVideo = true, soundPlaying = false))
        assertFalse(EmbedPlayback.isStuck(failed = false, viewerActed = true, fullLengthPlayed = false, sawVideo = true, soundPlaying = false))
        assertFalse(EmbedPlayback.isStuck(failed = false, viewerActed = false, fullLengthPlayed = false, sawVideo = false, soundPlaying = true))
        assertFalse(EmbedPlayback.isStuck(failed = true, viewerActed = false, fullLengthPlayed = false, sawVideo = true, soundPlaying = false))
    }

    @Test
    fun `a film or episode is read from the page report`() {
        assertEquals(EmbedPlayback(12_500, 1_400_000, true), EmbedRemote.parse("12.5:1400:0"))
        assertEquals(EmbedPlayback(1_000, 120_000, false), EmbedRemote.parse("1:120:1"))
        // Rewound to the very start: still the same video.
        assertEquals(EmbedPlayback(0, 1_400_000, false), EmbedRemote.parse("0:1400:1"))
    }

    @Test
    fun `ads, absurd values and garbage leave the keys to the page`() {
        listOf(null, "", "5:30:0", "5:0:0", "5:NaN:0", "5:Infinity:0", "1:1e300:0", "-1:1400:0", "1500:1400:0",
            "NaN:1400:0", "5:1400", "5:1400:2", "a:b:c",
        ).forEach { assertNull(it, EmbedRemote.parse(it)) }
    }

    @Test
    fun `seek commands are whole seconds`() {
        assertEquals("seek:-10", EmbedRemote.seek(-10_000))
        assertEquals("seek:30", EmbedRemote.seek(30_000))
    }

    @Test
    fun `quality and server lists and commands are parsed and formatted`() {
        assertEquals(EmbedTracks(listOf("1080p", "720p", "480p"), 1), EmbedRemote.parseQualities("qualities\n1\n1080p\n720p\n480p"))
        assertEquals(EmbedTracks(listOf("1080p", "720p"), -1), EmbedRemote.parseQualities("qualities\n-1\n1080p\n720p"))
        assertNull(EmbedRemote.parseQualities("servers\n0\nSirius"))
        assertEquals(EmbedTracks(listOf("Sirius", "Vega"), 0), EmbedRemote.parseServers("servers\n0\nSirius\nVega"))
        assertNull(EmbedRemote.parseServers("qualities\n0\n1080p"))
        assertEquals("quality:-1", EmbedRemote.quality(-1))
        assertEquals("quality:2", EmbedRemote.quality(2))
        assertEquals("server:1", EmbedRemote.server(1))
    }
}
