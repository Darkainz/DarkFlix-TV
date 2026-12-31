package com.darkflix.tv.download

import com.darkflix.tv.playback.SkipKind
import com.darkflix.tv.playback.SkipTime
import com.darkflix.tv.playback.activeAt
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamProbeTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `hls master playlist keeps every resolution and the bitrate of the highest one`() {
        val manifest = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
            1080.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2500000,RESOLUTION=1280x720
            720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480
            480.m3u8
        """.trimIndent()
        val result = ManifestParsing.hls(manifest)
        assertEquals(listOf(1080, 720, 480, 360), result.heights)
        assertEquals(1080, result.height)
        assertEquals(6_000_000L, result.bitrateBps)
    }

    @Test
    fun `hls master playlist falls back to average bandwidth and handles attributes in any order`() {
        val manifest = """
            #EXTM3U
            #EXT-X-STREAM-INF:RESOLUTION=1280x720,AVERAGE-BANDWIDTH=2400000
            720.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=1800000,BANDWIDTH=3000000,RESOLUTION=1280x720
            720b.m3u8
        """.trimIndent()
        val result = ManifestParsing.hls(manifest)
        assertEquals(listOf(720), result.heights)
        assertEquals(720, result.height)
        assertEquals(3_000_000L, result.bitrateBps)
    }

    @Test
    fun `hls media playlist reports its declared bitrate in bits per second`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-BITRATE:2500
            #EXTINF:6.0,
            seg0.ts
        """.trimIndent()
        val result = ManifestParsing.hls(playlist)
        assertEquals(0, result.height)
        assertEquals(2_500_000L, result.bitrateBps)
    }

    @Test
    fun `text that is not a manifest reports nothing`() {
        assertEquals(StreamProbeResult(), ManifestParsing.hls("<html>error</html>"))
        assertEquals(StreamProbeResult(), ManifestParsing.dash("not xml"))
        assertEquals(StreamProbeResult(), ManifestParsing.hls("#EXTM3U"))
    }

    @Test
    fun `dash mpd keeps the highest video representation height`() {
        val mpd = """
            <?xml version="1.0"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="1" bandwidth="1500000" width="1280" height="720"/>
                  <Representation id="2" bandwidth="5200000" width="1920" height="1080"/>
                  <Representation id="3" bandwidth="4000000" width="1920" height="1080"/>
                  <Representation id="4" bandwidth="600000" width="640" height="360"/>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation id="a" bandwidth="128000"/>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        val result = ManifestParsing.dash(mpd)
        assertEquals(listOf(1080, 720, 360), result.heights)
        assertEquals(1080, result.height)
        assertEquals(5_200_000L, result.bitrateBps)
    }

    @Test
    fun `dash bitrate counts one audio representation per audio set, as the download keeps`() {
        val mpd = """
            <MPD>
              <Period>
                <AdaptationSet contentType="video">
                  <Representation id="v" bandwidth="5000000" width="1920" height="1080"/>
                </AdaptationSet>
                <AdaptationSet contentType="audio" lang="fr">
                  <Representation id="f1" bandwidth="64000"/>
                  <Representation id="f2" bandwidth="128000"/>
                </AdaptationSet>
                <AdaptationSet lang="ja">
                  <Representation id="j" mimeType="audio/mp4" bandwidth="96000"/>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        val result = ManifestParsing.dash(mpd)
        assertEquals(mapOf(1080 to 5_224_000L), result.bitrates)
        assertEquals(128_000L, result.frenchAudioBps)
    }

    @Test
    fun `dash height on an adaptation set is used when representations omit it`() {
        val mpd = """
            <MPD>
              <AdaptationSet mimeType="video/mp4" height="480">
                <Representation id="1" bandwidth="900000"/>
              </AdaptationSet>
            </MPD>
        """.trimIndent()
        val result = ManifestParsing.dash(mpd)
        assertEquals(listOf(480), result.heights)
        assertEquals(480, result.height)
    }

    @Test
    fun `hls reads audio and subtitle languages and scope class heights`() {
        val manifest = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Français, VF",LANGUAGE="fra",DEFAULT=YES,URI="fr.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="en",URI="en.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="sub",NAME="FR",LANGUAGE="fr",URI="fr.vtt"
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x804,AUDIO="aud"
            video-1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,AUDIO="aud"
            video-360.m3u8
        """.trimIndent()
        val result = ManifestParsing.hls(manifest)
        assertEquals(listOf(1080, 360), result.heights)
        assertEquals(listOf("fr", "en"), result.audioLanguages)
        assertEquals(listOf("fr"), result.subtitleLanguages)
        assertEquals(false, result.hasUnknownHeightVariants)
    }

    @Test
    fun `dash inherits adaptation height and collects audio and subtitle languages separately`() {
        val mpd = """
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011">
              <Period>
                <AdaptationSet mimeType="video/mp4" height="480">
                  <Representation id="v1" bandwidth="900000"/>
                </AdaptationSet>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v2" width="1920" height="804" bandwidth="4000000"/>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4" lang="fr">
                  <Representation id="a1" bandwidth="128000"/>
                </AdaptationSet>
                <AdaptationSet contentType="text" lang="en">
                  <Representation id="s1" bandwidth="1000"/>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        val result = ManifestParsing.dash(mpd)
        assertEquals(listOf(1080, 480), result.heights)
        assertEquals(4_000_000L, result.bitrateBps)
        assertEquals(listOf("fr"), result.audioLanguages)
        assertEquals(listOf("en"), result.subtitleLanguages)
    }

    @Test
    fun `dash ignores doctype declarations rather than fetching external entities`() {
        val malicious = """
            <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <MPD><Period><AdaptationSet mimeType="video/mp4"><Representation height="720" bandwidth="10"/></AdaptationSet></Period></MPD>
        """.trimIndent()
        assertEquals(StreamProbeResult(), ManifestParsing.dash(malicious))
    }

    @Test
    fun `aniskip answer is converted to sorted and valid millisecond intervals`() {
        val body = """
            {
              "found": true,
              "results": [
                { "interval": { "startTime": 1300.0, "endTime": 1390.4 }, "skipType": "ed" },
                { "interval": { "startTime": 90.25, "endTime": 180.0 }, "skipType": "op" },
                { "interval": { "startTime": -5.0, "endTime": 10.0 }, "skipType": "op" },
                { "interval": { "startTime": 100.0, "endTime": 50.0 }, "skipType": "op" },
                { "interval": { "startTime": 10.0, "endTime": 20.0 }, "skipType": "unknown" }
              ]
            }
        """.trimIndent()
        val parsed = AniSkipClient.parse(json, body)
        assertEquals(
            listOf(
                SkipTime(90_250L, 180_000L, SkipKind.INTRO),
                SkipTime(1_300_000L, 1_390_400L, SkipKind.OUTRO),
            ),
            parsed,
        )
    }

    @Test
    fun `aniskip answer that found nothing or is malformed gives no interval`() {
        assertTrue(AniSkipClient.parse(json, """{"found": false, "results": []}""").isEmpty())
        assertTrue(AniSkipClient.parse(json, "not json").isEmpty())
        assertTrue(AniSkipClient.parse(json, """{"found": true}""").isEmpty())
    }

    @Test
    fun `aniskip url asks for every intro and outro type of one episode`() {
        val client = AniSkipClient(OkHttpClient())
        assertEquals(
            "https://api.aniskip.com/v2/skip-times/21/3?types%5B%5D=op&types%5B%5D=ed&types%5B%5D=mixed-op&types%5B%5D=mixed-ed",
            client.url("21", 3),
        )
    }

    private val master = """
        #EXTM3U
        #EXT-X-INDEPENDENT-SEGMENTS
        #EXT-X-STREAM-INF:BANDWIDTH=3728285,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
        https://cdn.example/high/index.m3u8?t=abc
        #EXT-X-STREAM-INF:BANDWIDTH=446423,RESOLUTION=852x480,CODECS="avc1.4d401f,mp4a.40.2"
        https://cdn.example/low/index.m3u8?t=abc
        #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720
        https://cdn.example/mid/index.m3u8?t=abc
        #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=466175,RESOLUTION=1920x1080,URI="https://cdn.example/high/iframes.m3u8"
        #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=73777,RESOLUTION=852x480,URI="https://cdn.example/low/iframes.m3u8"
    """.trimIndent()

    @Test
    fun `hls master filter keeps only the chosen height and drops iframe playlists`() {
        val low = HlsPlaylistFilter.selectVariant(master, targetHeight = 480)!!
        assertEquals(
            listOf(
                "#EXTM3U",
                "#EXT-X-INDEPENDENT-SEGMENTS",
                "#EXT-X-STREAM-INF:BANDWIDTH=446423,RESOLUTION=852x480,CODECS=\"avc1.4d401f,mp4a.40.2\"",
                "https://cdn.example/low/index.m3u8?t=abc",
            ),
            low.lines().filter { it.isNotBlank() },
        )
        assertTrue(!low.contains("iframes"))
        assertTrue(!low.contains("high/index"))
    }

    @Test
    fun `hls master filter best keeps the highest variant only`() {
        val best = HlsPlaylistFilter.selectVariant(master, targetHeight = null)!!
        assertEquals(
            listOf(
                "#EXTM3U",
                "#EXT-X-INDEPENDENT-SEGMENTS",
                "#EXT-X-STREAM-INF:BANDWIDTH=3728285,RESOLUTION=1920x1080,CODECS=\"avc1.640028,mp4a.40.2\"",
                "https://cdn.example/high/index.m3u8?t=abc",
            ),
            best.lines().filter { it.isNotBlank() },
        )
        // A height with no exact variant falls back to the closest below, then to the closest above.
        assertTrue(HlsPlaylistFilter.selectVariant(master, 600)!!.contains("low/index.m3u8"))
        assertTrue(HlsPlaylistFilter.selectVariant(master, 1440)!!.contains("high/index.m3u8"))
        assertTrue(HlsPlaylistFilter.selectVariant(master, 360)!!.contains("low/index.m3u8"))
    }

    @Test
    fun `hls master filter downloads only one video variant when several share the height`() {
        val duplicated = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1920x1080
            1080-low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5500000,RESOLUTION=1920x1080
            1080-high.m3u8
        """.trimIndent()
        val kept = HlsPlaylistFilter.selectVariant(duplicated, targetHeight = 1080)!!
        assertTrue(kept.contains("1080-high.m3u8"))
        assertTrue(!kept.contains("1080-low.m3u8"))
    }

    @Test
    fun `hls master filter keeps every variant when no resolution is advertised`() {
        val unknown = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1000000
            https://cdn.example/a.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000
            https://cdn.example/b.m3u8
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=50000,URI="https://cdn.example/iframes.m3u8"
        """.trimIndent()
        val kept = HlsPlaylistFilter.selectVariant(unknown, targetHeight = 720)!!
        assertTrue(kept.contains("a.m3u8"))
        assertTrue(kept.contains("b.m3u8"))
        assertTrue(!kept.contains("iframes"))
    }

    @Test
    fun `media playlists and other bodies are not rewritten`() {
        assertNull(HlsPlaylistFilter.selectVariant("#EXTM3U\n#EXTINF:10,\nseg1.ts", targetHeight = 1080))
        assertNull(HlsPlaylistFilter.selectVariant("<html>not a playlist</html>", targetHeight = null))
        assertNull(HlsPlaylistFilter.selectVariant("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n", targetHeight = null))
    }

    @Test
    fun `active skip interval is the one covering the current position`() {
        val times = listOf(
            SkipTime(10_000L, 20_000L, SkipKind.INTRO),
            SkipTime(50_000L, 60_000L, SkipKind.OUTRO),
        )
        assertEquals(SkipKind.INTRO, times.activeAt(10_000L)?.kind)
        assertEquals(SkipKind.INTRO, times.activeAt(19_999L)?.kind)
        assertNull(times.activeAt(20_000L))
        assertNull(times.activeAt(0L))
        assertEquals(SkipKind.OUTRO, times.activeAt(55_000L)?.kind)
    }
}
