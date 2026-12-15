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
}
