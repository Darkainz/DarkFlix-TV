package com.darkflix.tv.playback

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedRemoteMuteTest {
    @Test
    fun `mute command is distinct and the embed guard keeps user-muted video silent`() {
        assertNotEquals(EmbedRemote.MUTE, EmbedRemote.UNMUTE)
        assertTrue(EmbedRemote.SCRIPT.contains("mutedByUser = true"))
        assertTrue(EmbedRemote.SCRIPT.contains("if (mutedByUser)"))
    }
}
