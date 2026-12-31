package com.darkflix.tv.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VidzyHlsTest {
    private val master = "https://u14.vidzy.org/hls/abc123_o/master.m3u8?s=sig123&e=1799999999"

    @Test
    fun `token extracted only from signed vidzy hls urls`() {
        assertEquals("s=sig123&e=1799999999", VidzyHls.tokenOf(master))
        assertNull(VidzyHls.tokenOf("https://u14.vidzy.org/hls/abc/master.m3u8"))
        assertNull(VidzyHls.tokenOf("https://cdn.other.example/hls/a.m3u8?s=sig&e=1799999999"))
        assertNull(VidzyHls.tokenOf("https://u14.vidzy.org/embed/abc.m3u8?s=sig&e=1799999999"))
        assertNull(VidzyHls.tokenOf("https://u14.vidzy.org/hls/abc.m3u8?s=sig&e=abc"))
    }

    @Test
    fun `signUrl appends token and preserves existing query`() {
        val variant = "https://u14.vidzy.org/hls/abc123_o/v_hd/index.m3u8?t=xyz"
        assertEquals(
            "https://u14.vidzy.org/hls/abc123_o/v_hd/index.m3u8?t=xyz&s=sig123&e=1799999999",
            VidzyHls.signUrl(variant, master),
        )
        val alreadySigned = "https://u14.vidzy.org/hls/a/index.m3u8?s=other"
        assertEquals(alreadySigned, VidzyHls.signUrl(alreadySigned, master))
    }

    @Test
    fun `rewritePlaylist absolutizes and signs variants keys and segments`() {
        val playlist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=1920x1080
            v_hd/index.m3u8
        """.trimIndent()
        val rewritten = VidzyHls.rewritePlaylist(playlist, master)
        assertTrue("https://u14.vidzy.org/hls/abc123_o/key.bin?s=sig123&e=1799999999" in rewritten)
        assertTrue("https://u14.vidzy.org/hls/abc123_o/v_hd/index.m3u8?s=sig123&e=1799999999" in rewritten)
        // Media playlists and non-Vidzy playlists are left untouched.
        assertEquals("#EXTM3U\nseg.ts", VidzyHls.rewritePlaylist("#EXTM3U\nseg.ts", "https://cdn.example/a.m3u8"))
    }
}
