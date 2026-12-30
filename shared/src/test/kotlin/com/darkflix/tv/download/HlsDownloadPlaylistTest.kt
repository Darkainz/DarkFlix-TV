package com.darkflix.tv.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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

    /** Renditions written after the variants, as some packagers do. */
    private val renditionsLast = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=3000,RESOLUTION=1920x1080,AUDIO="hi",SUBTITLES="subs"
        hd.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=640x360,AUDIO="lo",SUBTITLES="subs"
        sd.m3u8
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="hi",NAME="Japanese",LANGUAGE="ja",DEFAULT=YES,AUTOSELECT=YES,URI="hi-ja.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="hi",NAME="French",LANGUAGE="fre",DEFAULT=NO,URI="hi-fr.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="lo",NAME="French",LANGUAGE="fr",URI="lo-fr.m3u8"
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,URI="en.m3u8"
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Français",LANGUAGE="fr",URI="fr.m3u8"
    """.trimIndent()

    private fun kept(height: Int?, language: String?) = HlsPlaylistFilter.selectVariant(renditionsLast, height, language)!!

    private fun uris(playlist: String) =
        Regex("""URI="([^"]+)\.m3u8"""").findAll(playlist).map { it.groupValues[1] }.toSet()

    @Test
    fun `renditions after the variants are kept for the groups of the kept variant`() {
        assertEquals(setOf("hi-ja", "hi-fr", "en", "fr"), uris(kept(1080, null)))
        assertEquals(setOf("lo-fr", "en", "fr"), uris(kept(360, null)))
        // The variant still comes with its address right after its tag.
        assertTrue(Regex("""#EXT-X-STREAM-INF:[^\n]*\nhd\.m3u8""").containsMatchIn(kept(1080, null)))
    }

    @Test
    fun `a French dub keeps only the French audio, marked default`() {
        val result = kept(1080, "VF")
        assertEquals(setOf("hi-fr", "en", "fr"), uris(result))
        val audio = result.lines().single { "TYPE=AUDIO" in it }
        assertTrue("DEFAULT=YES" in audio)
        assertTrue("AUTOSELECT=YES" in audio)
        assertTrue("DEFAULT=NO" !in audio)
    }

    @Test
    fun `subtitled French keeps only the French subtitles, marked default, and drops the French dub`() {
        val result = kept(1080, "VOSTFR")
        assertEquals(setOf("hi-ja", "fr"), uris(result))
        assertTrue("DEFAULT=YES" in result.lines().single { "TYPE=SUBTITLES" in it })
    }

    @Test
    fun `subtitled French keeps the French audio when it is the only one`() {
        assertEquals(setOf("lo-fr", "fr"), uris(kept(360, "VOSTFR")))
    }

    @Test
    fun `an audio track takes over as default when the dropped French dub was it`() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="French",LANGUAGE="fr",DEFAULT=YES,AUTOSELECT=YES,URI="fr.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Japanese",LANGUAGE="ja",DEFAULT=NO,URI="ja.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1920x1080,AUDIO="a"
            hd.m3u8
        """.trimIndent()
        val audio = HlsPlaylistFilter.selectVariant(text, 1080, "VOSTFR")!!.lines().single { "TYPE=AUDIO" in it }
        assertTrue("ja.m3u8" in audio)
        assertTrue("DEFAULT=YES" in audio)
        assertTrue("DEFAULT=NO" !in audio)
    }

    /** One variant per audio language at the same height, the French one not the heaviest. */
    private val variantPerLanguage = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="ja",NAME="Japanese",LANGUAGE="ja",URI="a-ja.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="fr",NAME="French",LANGUAGE="fr",URI="a-fr.m3u8"
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="en",NAME="English",LANGUAGE="en",URI="s-en.m3u8"
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="frs",NAME="French",LANGUAGE="fr",URI="s-fr.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=3200,RESOLUTION=1920x1080,AUDIO="ja",SUBTITLES="en"
        v-ja.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=3100,RESOLUTION=1920x1080,AUDIO="fr",SUBTITLES="en"
        v-fr.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=3000,RESOLUTION=1920x1080,AUDIO="ja",SUBTITLES="frs"
        v-vost.m3u8
    """.trimIndent()

    @Test
    fun `among variants of a height the one naming the French audio is kept for a dub`() {
        val result = HlsPlaylistFilter.selectVariant(variantPerLanguage, 1080, "VF")!!
        assertEquals(setOf("a-fr", "s-en"), uris(result))
        assertTrue("\nv-fr.m3u8" in result)
    }

    @Test
    fun `among variants of a height the one naming the French subtitles is kept for VOSTFR`() {
        val result = HlsPlaylistFilter.selectVariant(variantPerLanguage, 1080, "VOSTFR")!!
        assertEquals(setOf("a-ja", "s-fr"), uris(result))
        assertTrue("\nv-vost.m3u8" in result)
    }

    @Test
    fun `every rendition is kept without a matching language`() {
        val all = setOf("hi-ja", "hi-fr", "en", "fr")
        assertEquals(all, uris(kept(1080, "VO")))
        assertEquals(all, uris(kept(1080, "MULTI")))
        val english = renditionsLast.lines().filterNot { "French" in it || "Français" in it }.joinToString("\n")
        assertEquals(setOf("hi-ja", "en"), uris(HlsPlaylistFilter.selectVariant(english, 1080, "VF")!!))
    }

    @Test
    fun `the download rewrite applies the chosen language`() {
        val result = String(HlsPlaylistFilter.rewriteForDownload(renditionsLast.toByteArray(), "https://cdn.example/m.m3u8", 1080, "VF"))
        assertEquals(setOf("hi-fr", "en", "fr"), uris(result))
    }
}
