package com.darkflix.tv.desktop.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioChoiceTest {
    private val english = AudioOption("English", "en", isDefault = true)
    private val french = AudioOption("Français", "fre")
    private val commentary = AudioOption("Commentary", "en")

    @Test
    fun takesThePreferredLanguage() =
        assertEquals(french, pickAudio(listOf(english, french), picked = null, preferred = "fr"))

    @Test
    fun takesTheMainTrackOfALanguageRatherThanACommentary() =
        assertEquals(english, pickAudio(listOf(commentary, english), picked = null, preferred = "en"))

    @Test
    fun leavesThePlayerItsOwnTrackWhenTheLanguageIsNotThere() {
        assertNull(pickAudio(listOf(english), picked = null, preferred = "fr"))
        assertNull(pickAudio(listOf(english, french), picked = null, preferred = null))
    }

    @Test
    fun theViewersOwnTrackComesBeforeTheLanguage() =
        assertEquals(commentary, pickAudio(listOf(english, french, commentary), picked = "Commentary", preferred = "fr"))
}
