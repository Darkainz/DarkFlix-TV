package com.darkflix.tv.ui.player

import com.darkflix.tv.playback.TrackKey
import com.darkflix.tv.playback.TrackOption
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTabsTest {
    private fun source(label: String = "Bravo", quality: String? = null, language: String? = null) = StreamSource(
        providerId = "p",
        id = "1",
        label = label,
        url = "https://example.test/a.m3u8",
        kind = StreamKind.HLS,
        qualityLabel = quality,
        language = language,
    )

    private fun track(label: String) = TrackOption(TrackKey(0, 0), label, null, false)

    @Test
    fun `tabs follow the order of the panel`() {
        assertEquals(
            listOf("Source", "Image", "Audio", "Sous-titres", "Lecture"),
            SettingsTab.entries.map { it.label },
        )
    }

    @Test
    fun `audio choice needs at least two tracks`() {
        val none = PlayerUiState(request = null)
        val one = none.copy(audioOptions = listOf(track("VF")))
        val two = none.copy(audioOptions = listOf(track("VF"), track("VO")))
        assertFalse(PlayerCapabilities.of(none, 33).audioTrackChoice)
        assertFalse(PlayerCapabilities.of(one, 33).audioTrackChoice)
        assertTrue(PlayerCapabilities.of(two, 33).audioTrackChoice)
    }

    @Test
    fun `quality choice needs at least two resolutions`() {
        val none = PlayerUiState(request = null)
        assertFalse(PlayerCapabilities.of(none.copy(qualities = listOf(1080)), 33).qualityChoice)
        assertTrue(PlayerCapabilities.of(none.copy(qualities = listOf(720, 1080)), 33).qualityChoice)
    }

    @Test
    fun `compressor exists from Android 9 only`() {
        val state = PlayerUiState(request = null)
        assertFalse(PlayerCapabilities.of(state, 27).compressor)
        assertTrue(PlayerCapabilities.of(state, 28).compressor)
    }

    @Test
    fun `title joins what the source says about itself`() {
        assertEquals("Bravo · 1080p · VOSTFR", sourceTitle(source(quality = "1080p", language = "VOSTFR")))
        assertEquals("Bravo · VF", sourceTitle(source(language = "VF")))
        assertEquals("Bravo", sourceTitle(source(quality = "  ")))
    }

    @Test
    fun `title is absent without a source or a name`() {
        assertNull(sourceTitle(null))
        assertNull(sourceTitle(source(label = " ")))
    }
}
