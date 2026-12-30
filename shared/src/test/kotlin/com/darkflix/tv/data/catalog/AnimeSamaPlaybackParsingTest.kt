package com.darkflix.tv.data.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeSamaPlaybackParsingTest {
    @Test
    fun parsesUrlWithEscapedSlashes() {
        val json = """{"u":"https:\/\/video.sibnet.ru\/shell.php?videoid=123&a=b"}"""
        assertEquals("https://video.sibnet.ru/shell.php?videoid=123&a=b", parseLienUrl(json))
    }

    @Test
    fun parsesUrlWithUnicodeEscapesAndExtraFields() {
        val json = """{"ok":true,"u":"https:\/\/cdn.example.com\/v\u002findex.m3u8","t":1}"""
        assertEquals("https://cdn.example.com/v/index.m3u8", parseLienUrl(json))
    }

    @Test
    fun readsTheReaderNamesOfTheSeasonPage() {
        val html = """
            var epsMeta = {"32908":["ansembed.net"],"32919":["voe.sx"]};
            var hebergeursInfos = {"ansembed.net":{"nom":"Vidmoly","pub":1,"hd":true},
              "vidhigh-play.com":{"nom":"Earnvids","pub":2,"hd":true},"voe.sx":{"nom":"VOE","pub":2,"hd":false}};
        """
        assertEquals(
            mapOf("ansembed.net" to "Vidmoly", "vidhigh-play.com" to "Earnvids", "voe.sx" to "VOE"),
            parseReaderNames(html),
        )
        assertTrue(parseReaderNames("""var epsMeta = {"1":["ansembed.net"]};""").isEmpty())
    }

    @Test
    fun readerParserDiscoversReadersBeyondEightAndDoesNotGuessLanguageOrEpisode() {
        val html = """
            var epsMeta = {"101":["host9.example"],"102":["host10.example"]};
            var hebergeursInfos = {"host9.example":{"nom":"Miroir 9","pub":1},"host10.example":{"nom":"Miroir 10","pub":1}};
            var eps10 = ['lien:102'];
            var eps9 = ["lien:101"];
        """.trimIndent()
        val provider = AnimeSamaPlaybackProvider()
        val readers = provider.parseReaders(html, "https://anime-sama.example/catalogue/demo/saison1/", 1)
        assertEquals(listOf("reader-9-101", "reader-10-102"), readers.map { it.id })
        assertEquals("", readers.first().language)

        val vostfr = provider.parseReaders(html, "https://anime-sama.example/catalogue/demo/saison1/vostfr/", 1)
        assertEquals("VOSTFR", vostfr.first().language)
        assertTrue(provider.parseReaders(html, "https://anime-sama.example/catalogue/demo/saison1/vostfr/", 0).isEmpty())
        assertTrue(provider.parseReaders(html, "https://anime-sama.example/catalogue/demo/saison1/vostfr/", 2).isEmpty())
    }

    @Test
    fun acceptsPlainHttp() {
        assertEquals("http://cdn.example.com/a.mp4", parseLienUrl("""{"u":"http:\/\/cdn.example.com\/a.mp4"}"""))
    }

    @Test
    fun rejectsNonHttpSchemesAndMalformedPayloads() {
        assertNull(parseLienUrl("""{"u":"javascript:alert(1)"}"""))
        assertNull(parseLienUrl("""{"u":"file:///etc/passwd"}"""))
        assertNull(parseLienUrl("""{"u":"ftp:\/\/example.com\/a.mp4"}"""))
        assertNull(parseLienUrl("""{"u":"\/\/example.com\/a.mp4"}"""))
        assertNull(parseLienUrl("""{"u":42}"""))
        assertNull(parseLienUrl("""{"x":"https:\/\/example.com"}"""))
        assertNull(parseLienUrl("not json"))
        assertNull(parseLienUrl("[]"))
    }

    @Test
    fun isHttpUrlRequiresSchemeAndHost() {
        assertTrue(isHttpUrl("https://example.com/a"))
        assertFalse(isHttpUrl("https:///a"))
        assertFalse(isHttpUrl("example.com/a"))
        assertFalse(isHttpUrl("data:text/html,hi"))
        assertFalse(isHttpUrl("https://127.0.0.1/a"))
        assertFalse(isHttpUrl("http://192.168.1.10/a"))
        assertFalse(isHttpUrl("http://[::1]/a"))
    }

    @Test
    fun isHttpUrlRefusesEveryLocalOrNumericDestination() {
        listOf(
            "http://nas/a", "https://jellyfin/a", "http://100.64.0.5/a", "https://box.local/a", "https://x.lan/a",
            "https://svc.internal/a", "https://host.docker.internal/a", "http://media.home.arpa/a",
            "http://[fd00::1]/a", "http://[::ffff:10.0.0.1]/a", "http://2130706433/a", "http://0x7f.1/a",
            "http://localhost./a", "http://LOCALHOST/a",
        ).forEach { assertFalse(it, isHttpUrl(it)) }
        assertTrue(isHttpUrl("https://cdn.example.com/a.m3u8"))
        assertTrue(isHttpUrl("https://[2606:4700:4700::1111]/a"))
    }
}
