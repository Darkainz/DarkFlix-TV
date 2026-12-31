package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepeatedQualityTest {

    @Test
    fun `a quality the label already says is not repeated`() {
        assertNull(PlaybackFormatting.qualityNotInLabel("Internet Archive · 360p", "360p"))
        assertEquals("360p", PlaybackFormatting.qualityNotInLabel("Internet Archive · MP4", "360p"))
        assertEquals("720p", PlaybackFormatting.qualityNotInLabel("Serveur 1720p", "720p"))
        assertNull(PlaybackFormatting.qualityNotInLabel("Server", null))
    }
}
