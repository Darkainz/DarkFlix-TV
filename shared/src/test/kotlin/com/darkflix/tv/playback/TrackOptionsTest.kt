package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackOptionsTest {

    private fun audio(group: Int, track: Int, label: String? = null, language: String? = null, selected: Boolean = false) =
        TrackInfo(TrackKind.AUDIO, TrackKey(group, track), label = label, language = language, selected = selected)

    @Test
    fun `audio tracks with the same label stay distinct and only one is selected`() {
        // Legacy bug: selection was matched by label, so both "Français" tracks looked selected.
        val options = TrackOptions.audioOptions(
            listOf(
                audio(0, 0, label = "Français", language = "fr"),
                audio(1, 0, label = "Français", language = "fr", selected = true),
                audio(2, 0, language = "jpn"),
            ),
        )
        assertEquals(listOf("Français (1)", "Français (2)", "Japonais"), options.map { it.label })
        assertEquals(3, options.map { it.key }.toSet().size)
        assertEquals(TrackKey(1, 0), TrackOptions.selected(options)?.key)
        assertEquals(listOf("fr", "fr", "ja"), options.map { it.language })
    }

    @Test
    fun `unnamed tracks are numbered by position, not by index in their group`() {
        val options = TrackOptions.audioOptions(listOf(audio(0, 0), audio(1, 0)))
        assertEquals(listOf("Piste audio 1", "Piste audio 2"), options.map { it.label })
    }

    @Test
    fun `subtitles include external tracks and skip unsupported ones`() {
        val options = TrackOptions.subtitleOptions(
            listOf(
                TrackInfo(TrackKind.TEXT, TrackKey(3, 0), label = "Français (forcé)", language = "fr"),
                TrackInfo(TrackKind.TEXT, TrackKey(4, 0), language = "en", external = true),
                TrackInfo(TrackKind.TEXT, TrackKey(5, 0), language = "de", supported = false),
                audio(0, 0, language = "fr"),
            ),
        )
        assertEquals(2, options.size)
        assertEquals("Français (forcé)", options[0].label)
        assertTrue(options[1].label.startsWith("Anglais"))
        assertNull(TrackOptions.selected(options))
    }

    @Test
    fun `video qualities are distinct, supported and highest first`() {
        val tracks = listOf(
            TrackInfo(TrackKind.VIDEO, TrackKey(0, 0), height = 720),
            TrackInfo(TrackKind.VIDEO, TrackKey(0, 1), height = 1080, selected = true),
            TrackInfo(TrackKind.VIDEO, TrackKey(0, 2), height = 720),
            TrackInfo(TrackKind.VIDEO, TrackKey(0, 3), height = 2160, supported = false),
            TrackInfo(TrackKind.VIDEO, TrackKey(0, 4), height = 0),
        )
        assertEquals(listOf(1080, 720), TrackOptions.videoQualities(tracks))
        assertEquals(1080, TrackOptions.selectedVideoHeight(tracks))
        assertEquals("4K", TrackOptions.qualityLabel(2160))
        assertEquals("720p", TrackOptions.qualityLabel(720))
    }

    @Test
    fun `preference plan follows the saved settings`() {
        val enabled = TrackPreferencePlan.from(
            PlayerSettings(preferredAudioLanguage = "ja", preferredSubtitleLanguage = "fra", subtitlesEnabled = true, maxVideoHeight = 720),
        )
        assertEquals(TrackPreferencePlan("ja", "fr", textDisabled = false, maxVideoHeight = 720), enabled)

        val disabled = TrackPreferencePlan.from(PlayerSettings(subtitlesEnabled = false, maxVideoHeight = null))
        assertEquals(null, disabled.textLanguage)
        assertTrue(disabled.textDisabled)
        assertNull(disabled.maxVideoHeight)
    }
}
