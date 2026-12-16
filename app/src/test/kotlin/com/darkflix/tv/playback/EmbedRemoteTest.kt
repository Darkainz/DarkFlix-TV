package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbedRemoteTest {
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
}
