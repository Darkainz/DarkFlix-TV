package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun `without a limiter boosts are brought down and cuts are kept`() {
        val profile = AudioEnhancerProfiles.profile(
            AudioEnhancerMode.CUSTOM,
            AudioEnhancerSettings(bassDb = 6f, midDb = -8f, trebleDb = 2f),
        )

        val safe = AudioEnhancerProfiles.withoutLimiter(profile)

        assertEquals(4f, safe.bassDb)
        assertEquals(-8f, safe.midDb)
        assertEquals(2f, safe.trebleDb)
        assertTrue(AudioEnhancerProfiles.hasBoost(profile))
        assertFalse(AudioEnhancerProfiles.hasBoost(AudioEnhancerProfiles.profile(AudioEnhancerMode.OFF, AudioEnhancerSettings())))
    }

    @Test
    fun `presets already fit within the boost allowed without a limiter`() {
        AudioEnhancerMode.entries.forEach { mode ->
            val profile = AudioEnhancerProfiles.profile(mode, AudioEnhancerSettings())
            assertEquals(profile, AudioEnhancerProfiles.withoutLimiter(profile))
        }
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

        assertEquals(6f, profile.bassDb)
        assertEquals(-10f, profile.midDb)
        assertEquals(3f, profile.trebleDb)
        assertEquals(-40f, profile.compressorThresholdDb)
        assertEquals(8f, profile.compressorRatio)
    }
}
