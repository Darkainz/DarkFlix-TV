package com.darkflix.tv.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsDownloadPlaylistTest {
    private val master = "https://u14.vidzy.org/hls/abc123_o/master.m3u8?s=sig123&e=1799999999"

    private fun rewritten(text: String, url: String = master) =
        String(HlsPlaylistFilter.rewriteForDownload(text.toByteArray(), url, null))

    @Test
    fun `variants keys and segments of a signed vidzy playlist carry its token`() {
        val result = rewritten(
            """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=1920x1080
            v_hd/index.m3u8
            """.trimIndent(),
        )
        assertTrue("URI=\"https://u14.vidzy.org/hls/abc123_o/key.bin?s=sig123&e=1799999999\"" in result)
        assertTrue("https://u14.vidzy.org/hls/abc123_o/v_hd/index.m3u8?s=sig123&e=1799999999" in result)
    }

    @Test
    fun `other playlists are served as they are`() {
        val text = "#EXTM3U\r\nseg.ts\r\n"
        val bytes = text.toByteArray()
        assertArrayEquals(bytes, HlsPlaylistFilter.rewriteForDownload(bytes, "https://cdn.example/a.m3u8", null))
    }

    @Test
    fun `segment bytes are never re-encoded`() {
        val segment = byteArrayOf(0x47, 0x40, 0x00, -1, -2, -128, 13, 10, 0x47)
        assertArrayEquals(
            segment,
            HlsPlaylistFilter.rewriteForDownload(segment, "https://u14.vidzy.org/hls/abc/seg-1.ts?s=sig&e=1", 720),
        )
    }

    /** The dialog offers 1280x534 as "720p" (see ManifestParsing): the download must keep that variant. */
    @Test
    fun `a wide picture is chosen by the height the dialog offered`() {
        val text = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=3000,RESOLUTION=1280x534
            wide720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000,RESOLUTION=960x540
            sd.m3u8
        """.trimIndent()
        val kept = HlsPlaylistFilter.selectVariant(text, 720)!!
        assertTrue("wide720.m3u8" in kept)
        assertTrue("sd.m3u8" !in kept)
    }
}
