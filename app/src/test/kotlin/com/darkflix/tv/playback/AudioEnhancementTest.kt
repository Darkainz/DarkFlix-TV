package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioEnhancementTest {
    @Test
    fun `audio presets provide distinct EQ and compression profiles`() {
        val custom = AudioEnhancerSettings()
        val cinema = AudioEnhancerProfiles.profile(AudioEnhancerMode.CINEMA, custom)
        val music = AudioEnhancerProfiles.profile(AudioEnhancerMode.MUSIC, custom)
        val dialogue = AudioEnhancerProfiles.profile(AudioEnhancerMode.DIALOGUE, custom)

        assertEquals(3f, cinema.bassDb)
        assertEquals(3f, cinema.compressorRatio)
        assertEquals(2f, music.compressorRatio)
        assertEquals(4f, dialogue.midDb)
        assertEquals(4f, dialogue.compressorRatio)
    }

    @Test
    fun `custom audio settings clamp to supported ranges`() {
        val profile = AudioEnhancerProfiles.profile(
            AudioEnhancerMode.CUSTOM,
            AudioEnhancerSettings(
                bassDb = 12f,
                midDb = -12f,
                trebleDb = 3f,
                compressorThresholdDb = -50f,
                compressorRatio = 10f,
            ),
        )

        assertEquals(10f, profile.bassDb)
        assertEquals(-10f, profile.midDb)
        assertEquals(3f, profile.trebleDb)
        assertEquals(-40f, profile.compressorThresholdDb)
        assertEquals(8f, profile.compressorRatio)
    }
}
