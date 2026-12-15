package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCapturerTest {
    private val embed = "https://player.example.com/embed/movie/123"
    private val ua = "Mozilla/5.0 (Linux; Android 12) Chrome/120"
    private fun capturer() = StreamCapturer(embed, ua)

    @Test
    fun `a manifest is recognised by its path, whatever the query`() {
        assertTrue(StreamCapturer.isManifestUrl("https://cdn.example.com/a/master.m3u8"))
        assertTrue(StreamCapturer.isManifestUrl("https://cdn.example.com/a/MASTER.M3U8?token=abc&x=1"))
        assertFalse("m3u8 only in the query is not a manifest", StreamCapturer.isManifestUrl("https://cdn.example.com/a/page?file=x.m3u8"))
        assertFalse(StreamCapturer.isManifestUrl("https://cdn.example.com/a/seg0.ts"))
        assertFalse(StreamCapturer.isManifestUrl("not a url"))
    }

    @Test
    fun `only the first manifest is reported`() {
        val c = capturer()
        assertNull(c.onRequest("https://cdn.example.com/app.js", emptyMap()))
        val first = c.onRequest("https://cdn.example.com/a/master.m3u8", emptyMap())
        assertEquals("https://cdn.example.com/a/master.m3u8", first?.url)
        assertNull("a second manifest is ignored", c.onRequest("https://cdn.example.com/b/other.m3u8", emptyMap()))
    }

    @Test
    fun `headers keep the page Referer and Origin and always carry the user agent`() {
        val withHeaders = capturer().onRequest(
            "https://cdn.example.com/a/master.m3u8",
            mapOf("referer" to "https://player.example.com/embed/x", "Origin" to "https://player.example.com", "Cookie" to "secret"),
        )
        assertNotNull(withHeaders)
        assertEquals("https://player.example.com/embed/x", withHeaders!!.headers["Referer"])
        assertEquals("https://player.example.com", withHeaders.headers["Origin"])
        assertEquals(ua, withHeaders.headers["User-Agent"])
        assertFalse("cookies are never forwarded", withHeaders.headers.keys.any { it.equals("Cookie", ignoreCase = true) })
    }

    @Test
    fun `without request headers the embed origin is used`() {
        val headers = capturer().onRequest("https://cdn.example.com/a/master.m3u8", emptyMap())!!.headers
        assertEquals("https://player.example.com/", headers["Referer"])
        assertEquals("https://player.example.com", headers["Origin"])
    }

    @Test
    fun `subtitle files seen before the manifest come with it, later ones do not`() {
        val c = capturer()
        c.onRequest("https://cdn.example.com/subs/fr.vtt?x=1", emptyMap())
        c.onRequest("https://cdn.example.com/subs/en.vtt", emptyMap())
        val found = c.onRequest("https://cdn.example.com/a/master.m3u8", emptyMap())!!
        assertEquals(
            listOf("https://cdn.example.com/subs/fr.vtt?x=1", "https://cdn.example.com/subs/en.vtt"),
            found.subtitles.map { it.url },
        )
        assertNull(c.onRequest("https://cdn.example.com/subs/de.vtt", emptyMap()))
    }
}
