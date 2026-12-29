package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbedLanguageTest {

    @Test
    fun `each supporting embed gets its own parameter`() {
        assertEquals(
            "https://vsembed.su/embed/tv/1/1/1?autoplay=1&ds_lang=fr",
            EmbedLanguage.apply("https://vsembed.su/embed/tv/1/1/1?autoplay=1", "fr"),
        )
        assertEquals("https://vidfast.vc/movie/1?sub=es", EmbedLanguage.apply("https://vidfast.vc/movie/1", "es"))
        assertEquals(
            "https://embed.vidrift.net/embed/movie/1?sub=en",
            EmbedLanguage.apply("https://embed.vidrift.net/embed/movie/1", "en"),
        )
        assertEquals(
            "https://bingeapi.st/embed/movie/27205?sub_os=1&sub_lang=fr",
            EmbedLanguage.apply("https://bingeapi.st/embed/movie/27205?sub_os=1", "fr"),
        )
        assertEquals(
            "https://mirror.bingeapi.example/embed/movie/27205?sub_os=1&sub_lang=fr",
            EmbedLanguage.apply("https://mirror.bingeapi.example/embed/movie/27205?sub_os=1", "fr"),
        )
    }

    @Test
    fun `other embeds and odd values leave the address unchanged`() {
        val vidnest = "https://vidnest.fun/tv/1/1/1"
        assertEquals(vidnest, EmbedLanguage.apply(vidnest, "fr"))
        val vidsrc = "https://vsembed.su/embed/movie/1"
        assertEquals(vidsrc, EmbedLanguage.apply(vidsrc, null))
        assertEquals(vidsrc, EmbedLanguage.apply(vidsrc, "fr&x=1"))
    }

    @Test
    fun `the player row turns subtitles on before changing their language`() {
        assertEquals("fr", EmbedLanguage.step("fr", enabled = false, delta = 1))
        assertEquals("en", EmbedLanguage.step("fr", enabled = true, delta = 1))
        assertEquals("pt", EmbedLanguage.step("fr", enabled = true, delta = -1))
        assertEquals("fr", EmbedLanguage.step(null, enabled = true, delta = 1))
        assertEquals("fr", EmbedLanguage.step("ja", enabled = true, delta = 1))
    }

    @Test
    fun `audio and subtitle lists are told apart`() {
        assertEquals(EmbedTracks(listOf("English", "Français"), 1), EmbedRemote.parseAudios("audios\n1\nEnglish\nFrançais"))
        assertNull(EmbedRemote.parseAudios("tracks\n0\nEnglish"))
        assertNull(EmbedRemote.parseTracks("audios\n0\nEnglish"))
    }
}
