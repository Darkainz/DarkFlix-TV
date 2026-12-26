package com.darkflix.tv.playback

import com.darkflix.tv.domain.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFormattingTest {

    private val timeUnset = Long.MIN_VALUE + 1 // Media3 C.TIME_UNSET

    @Test
    fun `formats minutes and hours`() {
        assertEquals("00:00", PlaybackFormatting.formatTime(0))
        assertEquals("00:00", PlaybackFormatting.formatTime(-5_000))
        assertEquals("12:34", PlaybackFormatting.formatTime(754_000))
        assertEquals("1:02:03", PlaybackFormatting.formatTime(3_723_000))
    }

    @Test
    fun `unknown duration reads as dashes`() {
        assertEquals("--:--", PlaybackFormatting.formatDuration(0))
        assertEquals("--:--", PlaybackFormatting.formatDuration(timeUnset))
        assertEquals("45:00", PlaybackFormatting.formatDuration(2_700_000))
        assertFalse(PlaybackFormatting.isKnownDuration(timeUnset))
    }

    @Test
    fun `forward seek with unknown duration moves forward instead of jumping to zero`() {
        assertEquals(70_000, PlaybackFormatting.seekTarget(40_000, 30_000, timeUnset))
        assertEquals(70_000, PlaybackFormatting.seekTarget(40_000, 30_000, 0))
    }

    @Test
    fun `seek is clamped to the known duration and to zero`() {
        assertEquals(100_000, PlaybackFormatting.seekTarget(90_000, 30_000, 100_000))
        assertEquals(0, PlaybackFormatting.seekTarget(5_000, -10_000, 100_000))
        assertEquals(0, PlaybackFormatting.seekTarget(-1, -10_000, timeUnset))
    }

    @Test
    fun `fraction is zero when the duration is unknown`() {
        assertEquals(0f, PlaybackFormatting.fraction(10_000, timeUnset))
        assertEquals(0.5f, PlaybackFormatting.fraction(50, 100))
        assertEquals(1f, PlaybackFormatting.fraction(150, 100))
    }

    @Test
    fun `episode headline skips generic titles`() {
        val generic = Episode(id = "e3", number = 3, title = "Épisode 3")
        val named = Episode(id = "e3", number = 3, title = "Le retour")
        assertEquals("S1 · E3", PlaybackFormatting.episodeHeadline(season(1), generic))
        assertEquals("S2 · E3 · Le retour", PlaybackFormatting.episodeHeadline(season(2), named))
        assertEquals("E3 · Le retour", PlaybackFormatting.episodeHeadline(null, named))
        assertEquals("S4 · E3 · Le retour", PlaybackFormatting.episodeHeadline(null, named.copy(seasonNumber = 4)))
        assertEquals("", PlaybackFormatting.episodeHeadline(null, null))
    }

    @Test
    fun `normalizes language codes`() {
        assertEquals("fr", PlaybackFormatting.normalizeLanguage("fr-FR"))
        assertEquals("fr", PlaybackFormatting.normalizeLanguage("fre"))
        assertEquals("fr", PlaybackFormatting.normalizeLanguage("fra"))
        assertEquals("ja", PlaybackFormatting.normalizeLanguage("jpn"))
        assertNull(PlaybackFormatting.normalizeLanguage("und"))
        assertNull(PlaybackFormatting.normalizeLanguage("VOSTFR"))
        assertNull(PlaybackFormatting.normalizeLanguage(null))
    }

    @Test
    fun `language labels are french`() {
        assertEquals("Français", PlaybackFormatting.languageLabel("fr"))
        assertEquals("Japonais", PlaybackFormatting.languageLabel("jpn"))
        assertEquals("VOSTFR", PlaybackFormatting.languageLabel("vostfr"))
        assertNull(PlaybackFormatting.languageLabel("und"))
        assertTrue(PlaybackFormatting.languageLabel("en")!!.startsWith("Anglais"))
    }

    @Test
    fun `generated episode titles are recognised in both languages`() {
        listOf("Épisode 5", "Episode 5", "episode 5", "Ep 5", "E5", "5").forEach {
            assertTrue(it, PlaybackFormatting.isGenericEpisodeTitle(it, 5))
        }
        assertFalse(PlaybackFormatting.isGenericEpisodeTitle("Episode 6", 5))
        assertFalse(PlaybackFormatting.isGenericEpisodeTitle("Le retour", 5))
    }
}
