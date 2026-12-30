package com.darkflix.tv.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NestedPlaylistUrlTest {
    private val page = "https://host.example/api/manifest"

    private fun found(address: String) =
        EmbedRequestCollector.nestedPlaylistUrl("""{"file":"$address"}""", page)

    @Test
    fun `only a public https playlist named by a response is followed`() {
        assertEquals("https://cdn.example/v/index.m3u8?t=1", found("""https:\/\/cdn.example\/v\/index.m3u8?t=1"""))
        assertNull(found("https://192.168.1.1/admin.m3u8"))
        assertNull(found("https://localhost/a.m3u8"))
        assertNull(found("https://nas/a.m3u8"))
        assertNull(found("http://cdn.example/a.m3u8"))
    }

    @Test
    fun `a subtitle on the local network is not kept from a page`() {
        val collector = EmbedRequestCollector("https://host.example/e/1", "agent")
        collector.onRequest("http://192.168.1.1/fr.vtt", emptyMap())
        collector.onRequest("https://cdn.example/fr.vtt", emptyMap())
        assertEquals(listOf("https://cdn.example/fr.vtt"), collector.subtitleSnapshot().map { it.url })
    }
}
