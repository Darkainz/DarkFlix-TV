package com.darkflix.tv.desktop.playback

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList

class LoopbackRelayTest {
    /** A stand-in stream host on loopback that remembers what it was asked. */
    private class Upstream(private val answer: Upstream.(HttpExchange) -> Unit) : AutoCloseable {
        class Hit(val path: String, val headers: Map<String, String>)

        val hits = CopyOnWriteArrayList<Hit>()
        private val server = HttpServer.create(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 0)
        val base: String

        init {
            server.createContext("/") { exchange ->
                val headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
                hits.add(Hit(exchange.requestURI.path, headers))
                answer(exchange)
                exchange.close()
            }
            server.start()
            base = "http://127.0.0.1:${server.address.port}"
        }

        fun send(exchange: HttpExchange, status: Int, body: ByteArray, headers: Map<String, String> = emptyMap()) {
            headers.forEach { (name, value) -> exchange.responseHeaders.set(name, value) }
            exchange.sendResponseHeaders(status, if (body.isEmpty()) -1L else body.size.toLong())
            if (body.isNotEmpty()) exchange.responseBody.write(body)
        }

        fun send(exchange: HttpExchange, text: String) = send(exchange, 200, text.toByteArray())

        override fun close() = server.stop(0)
    }

    private class Answer(val status: Int, val body: ByteArray, val headers: okhttp3.Headers) {
        val text get() = body.toString(Charsets.UTF_8)
    }

    private val closeables = mutableListOf<AutoCloseable>()
    private val player = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()

    @After
    fun tearDown() = closeables.forEach { it.close() }

    private fun upstream(answer: Upstream.(HttpExchange) -> Unit) = Upstream(answer).also { closeables.add(it) }

    private fun relay() = LoopbackRelay(OkHttpClient()).also { closeables.add(it) }

    /** Treats loopback as public, the only way to play a public host with local fake servers. */
    private fun openRelay(maxEntries: Int = 1_000, maxPlaylistBytes: Long = 1L shl 20) = LoopbackRelay(
        OkHttpClient(),
        backoffMillis = listOf(1L, 1L, 1L),
        isPrivateHost = { false },
        guardDns = { it },
        maxEntries = maxEntries,
        maxPlaylistBytes = maxPlaylistBytes,
    ).also { closeables.add(it) }

    private fun get(url: String, method: String = "GET", vararg headers: Pair<String, String>): Answer {
        val request = Request.Builder().url(url)
            .method(method, if (method == "POST") ByteArray(0).toRequestBody() else null)
        headers.forEach { (name, value) -> request.header(name, value) }
        return player.newCall(request.build()).execute().use { Answer(it.code, it.body!!.bytes(), it.headers) }
    }

    private fun lines(playlist: String) = playlist.lines().filter { it.isNotEmpty() && !it.startsWith("#") }

    private val local = Regex("http://127\\.0\\.0\\.1:\\d+/[0-9a-f]{32}/[0-9a-f]{24}\\.(m3u8|mp4|vtt|ts)")

    /** The rule itself is tested with VidzyToken: here, that every level of playlist goes through it. */
    @Test
    fun `a playlist's token follows its addresses down to the segments`() {
        val asked = CopyOnWriteArrayList<String>()
        val host = upstream { exchange ->
            asked.add(exchange.requestURI.toString())
            when (exchange.requestURI.path) {
                "/master.m3u8" -> send(exchange, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nindex.m3u8")
                "/index.m3u8" -> send(exchange, "#EXTM3U\n#EXTINF:4,\nseg-1.ts")
                else -> send(exchange, 200, byteArrayOf(1))
            }
        }
        val relay = LoopbackRelay(
            OkHttpClient(),
            backoffMillis = emptyList(),
            isPrivateHost = { false },
            guardDns = { it },
            maxEntries = 10,
            maxPlaylistBytes = 1L shl 20,
            carryToken = { url, from -> url.newBuilder().encodedQuery(from.encodedQuery).build() },
        ).also { closeables.add(it) }

        val master = get(relay.register("${host.base}/master.m3u8?s=sig&e=42", emptyMap(), true, false))
        val variant = get(lines(master.text).single())
        get(lines(variant.text).single())

        assertEquals(listOf("/master.m3u8", "/index.m3u8", "/seg-1.ts").map { "$it?s=sig&e=42" }, asked.toList())
    }

    @Test
    fun `rewrites every address of a playlist and serves the children`() {
        val segment = ByteArray(100_000) { it.toByte() }
        val host = upstream { exchange ->
            when (exchange.requestURI.path) {
                "/master.m3u8" -> send(
                    exchange,
                    """
                    #EXTM3U
                    # see http://leak.example/comment
                    #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="fr",URI="audio/index.m3u8"
                    #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
                    video/index.m3u8
                    """.trimIndent(),
                )
                "/video/index.m3u8" -> send(
                    exchange,
                    """
                    #EXTM3U
                    #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
                    #EXT-X-SESSION-DATA:DATA-ID="x",URI="data:text/plain,hello"
                    #EXTINF:4,
                    seg1.ts
                    #EXTINF:5,
                    file:///C:/secret.ts
                    #EXTINF:6,
                    //127.0.0.1:1/other.ts
                    """.trimIndent(),
                )
                else -> send(exchange, 200, segment)
            }
        }
        val relay = relay()
        val master = get(relay.register("${host.base}/master.m3u8", emptyMap(), hls = true, allowPrivateOrigin = true))

        assertEquals(200, master.status)
        assertFalse(master.text.contains("leak.example"))
        assertEquals(1, lines(master.text).size)
        assertTrue(local.matches(lines(master.text).single()))
        assertTrue(Regex("URI=\"${local.pattern}\"").containsMatchIn(master.text))

        val media = get(lines(master.text).single())
        assertEquals(200, media.status)
        assertFalse(media.text.contains("data:"))
        assertFalse(media.text.contains("file:"))
        assertFalse(media.text.contains("#EXTINF:5"))
        assertFalse(media.text.contains(host.base.removePrefix("http://")))
        assertTrue(media.text.contains("#EXT-X-KEY:METHOD=AES-128,URI=\"http://127.0.0.1:"))
        assertEquals(2, lines(media.text).size)
        lines(media.text).forEach { assertTrue(local.matches(it)) }

        assertArrayEquals(segment, get(lines(media.text).first()).body)
        // Another local port is not covered by the permission given to the registered one.
        assertEquals(502, get(lines(media.text).last()).status)
    }

    @Test
    fun `resolves against the address after redirects`() {
        val host = upstream { exchange ->
            when (exchange.requestURI.path) {
                "/start.m3u8" -> send(exchange, 302, ByteArray(0), mapOf("Location" to "/deep/list.m3u8"))
                "/deep/list.m3u8" -> send(exchange, "#EXTM3U\n#EXTINF:4,\npart.ts\n")
                else -> send(exchange, "data")
            }
        }
        val list = get(relay().register("${host.base}/start.m3u8", emptyMap(), true, true))

        assertEquals("data", get(lines(list.text).single()).text)
        assertEquals("/deep/part.ts", host.hits.last().path)
    }

    @Test
    fun `answers the same 404 to everything that is not the player`() {
        val host = upstream { send(it, "data") }
        val relay = relay()
        val url = relay.register("${host.base}/a.mp4", emptyMap(), hls = false, allowPrivateOrigin = true)
        val token = url.split('/')[3]

        val refused = listOf(
            get(url.replace(token, "0".repeat(32))),
            get(url.substringBeforeLast('/') + "/unknown.mp4"),
            get(url.removeSuffix("mp4") + "ts"),
            get("$url?x=1"),
            get(url, "GET", "Host" to "localhost"),
            get(url, "GET", "Origin" to "http://evil.example"),
            get(url, "GET", "Sec-Fetch-Mode" to "no-cors"),
            get(url, "POST"),
        )

        refused.forEach {
            assertEquals(404, it.status)
            assertEquals(0, it.body.size)
            assertNull(it.headers["Access-Control-Allow-Origin"])
        }
        assertTrue(host.hits.isEmpty())
        val accepted = get(url)
        assertEquals("data", accepted.text)
        assertEquals("no-store", accepted.headers["Cache-Control"])
        assertEquals("nosniff", accepted.headers["X-Content-Type-Options"])
    }

    @Test
    fun `clear forgets the entries and changes the token`() {
        val host = upstream { send(it, "data") }
        val relay = relay()
        val before = relay.register("${host.base}/a.mp4", emptyMap(), hls = false, allowPrivateOrigin = true)

        relay.clear()

        assertEquals(404, get(before).status)
        val after = relay.register("${host.base}/a.mp4", emptyMap(), hls = false, allowPrivateOrigin = true)
        assertNotEquals(before.split('/')[3], after.split('/')[3])
        assertEquals(200, get(after).status)
    }

    @Test
    fun `refuses local destinations unless the registration allows them`() {
        val host = upstream { send(it, "data") }
        val relay = relay()

        assertEquals(502, get(relay.register("${host.base}/a.mp4", emptyMap(), hls = false)).status)
        assertTrue(host.hits.isEmpty())
    }

    @Test
    fun `refuses a public name that resolves to the local network`() {
        val host = upstream { send(it, "data") }
        val loopback = object : Dns {
            override fun lookup(hostname: String) =
                listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
        }
        val relay = LoopbackRelay(OkHttpClient.Builder().dns(loopback).build()).also { closeables.add(it) }
        val url = host.base.replace("127.0.0.1", "public.example.com") + "/a.mp4"

        assertEquals(502, get(relay.register(url, emptyMap(), hls = false)).status)
        assertTrue(host.hits.isEmpty())
    }

    @Test
    fun `a redirect cannot leave the permitted local origin`() {
        val other = upstream { send(it, "secret") }
        val host = upstream { send(it, 302, ByteArray(0), mapOf("Location" to "${other.base}/x")) }

        val url = relay().register("${host.base}/a.mp4", emptyMap(), hls = false, allowPrivateOrigin = true)

        assertEquals(502, get(url).status)
        assertTrue(other.hits.isEmpty())
    }

    @Test
    fun `rejects addresses and headers that are unsafe to send`() {
        val relay = relay()

        for (url in listOf("file:///C:/a.mp4", "ftp://example.com/a", "http://user:pw@example.com/a")) {
            assertThrows(IllegalArgumentException::class.java) { relay.register(url, emptyMap(), hls = false) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            relay.register("https://example.com/a", mapOf("Referer" to "a\r\nCookie: b"), hls = false)
        }
    }

    @Test
    fun `sends only the allowed headers and passes ranges through`() {
        val host = upstream {
            send(it, 206, "cd".toByteArray(), mapOf("Content-Range" to "bytes 2-3/6"))
        }
        val given = mapOf("referer" to "https://page.example/", "User-Agent" to "agent", "Cookie" to "a=b")
        val url = relay().register("${host.base}/a.mp4", given, hls = false, allowPrivateOrigin = true)

        val answer = get(url, "GET", "Range" to "bytes=2-3")

        assertEquals(206, answer.status)
        assertEquals("cd", answer.text)
        assertEquals("bytes 2-3/6", answer.headers["Content-Range"])
        assertEquals("2", answer.headers["Content-Length"])
        val sent = host.hits.single().headers
        assertEquals("https://page.example/", sent["referer"])
        assertEquals("agent", sent["user-agent"])
        assertEquals("bytes=2-3", sent["range"])
        assertNull(sent["cookie"])
    }

    @Test
    fun `head reports the length without a body`() {
        val host = upstream { send(it, "12345") }
        val url = relay().register("${host.base}/a.mp4", emptyMap(), hls = false, allowPrivateOrigin = true)

        val answer = get(url, "HEAD")

        assertEquals(200, answer.status)
        assertEquals("5", answer.headers["Content-Length"])
        assertEquals(0, answer.body.size)
    }

    @Test
    fun `headers of a private server stay on its own origin`() {
        val other = upstream { send(it, "data") }
        val host = upstream { send(it, "#EXTM3U\n#EXTINF:4,\n${other.base}/seg.ts\n") }
        val relay = openRelay()
        val headers = mapOf("Referer" to "https://page.example/")

        for (private in listOf(true, false)) {
            val list = get(relay.register("${host.base}/a.m3u8", headers, true, allowPrivateOrigin = private))
            assertEquals(200, get(lines(list.text).single()).status)
        }

        assertNull(other.hits[0].headers["referer"])
        assertEquals("https://page.example/", other.hits[1].headers["referer"])
    }

    @Test
    fun `retries a refusal that passes`() {
        var failures = 2
        val host = upstream { if (failures-- > 0) send(it, 503, ByteArray(0)) else send(it, "data") }
        val relay = openRelay()
        val refused = CopyOnWriteArrayList<Int>()
        relay.onRefused = { refused.add(it) }

        assertEquals("data", get(relay.register("${host.base}/a.mp4", emptyMap(), hls = false)).text)
        assertEquals(3, host.hits.size)
        assertTrue(refused.isEmpty())
    }

    @Test
    fun `reports a refusal that stays`() {
        val host = upstream { send(it, if (it.requestURI.path == "/gone") 404 else 403, ByteArray(0)) }
        val relay = openRelay()
        val refused = CopyOnWriteArrayList<Int>()
        relay.onRefused = { refused.add(it) }

        assertEquals(403, get(relay.register("${host.base}/a.mp4", emptyMap(), hls = false)).status)
        assertEquals(4, host.hits.size)
        assertEquals(404, get(relay.register("${host.base}/gone", emptyMap(), hls = false)).status)
        assertEquals(5, host.hits.size)
        assertEquals(listOf(403, 404), refused.toList())
    }

    @Test
    fun `the sign-in token reaches the viewer's own server and no other`() {
        val other = upstream { send(it, "other") }
        val server = upstream { exchange ->
            if (exchange.requestURI.path == "/a.m3u8") {
                send(exchange, "#EXTM3U\n#EXTINF:4,\nown.ts\n#EXTINF:4,\n${other.base}/away.ts\n")
            } else {
                send(exchange, "own")
            }
        }
        val relay = openRelay()

        val playlist = get(relay.register("${server.base}/a.m3u8", mapOf("x-emby-token" to "secret"), true, true))
        lines(playlist.text).forEach { get(it) }

        assertEquals(listOf("secret", "secret"), server.hits.map { it.headers["x-emby-token"] })
        assertEquals(listOf<String?>(null), other.hits.map { it.headers["x-emby-token"] })
    }

    @Test
    fun `no sign-in token is sent to a host the viewer did not set up`() {
        val host = upstream { send(it, "video") }

        get(openRelay().register("${host.base}/a.mp4", mapOf("X-Emby-Token" to "secret"), hls = false))

        assertNull(host.hits.single().headers["x-emby-token"])
    }

    @Test
    fun `a playlist disguised as a subtitle is still rewritten`() {
        val host = upstream { send(it, "#EXTM3U\n#EXTINF:4,\nseg.ts\n") }
        val url = relay().registerSubtitle("${host.base}/a.vtt", emptyMap(), allowPrivateOrigin = true)

        assertTrue(local.matches(lines(get(url).text).single()))
    }

    @Test
    fun `a refused subtitle says nothing about the video`() {
        val host = upstream { send(it, 404, ByteArray(0)) }
        val relay = openRelay()
        val refused = CopyOnWriteArrayList<Int>()
        relay.onRefused = { refused.add(it) }

        assertEquals(404, get(relay.registerSubtitle("${host.base}/a.vtt", emptyMap())).status)

        assertTrue(refused.isEmpty())
    }

    @Test
    fun `a playlist entry answering something else is refused`() {
        val host = upstream { send(it, "<html>http://leak.example/a.ts</html>") }

        val answer = get(openRelay().register("${host.base}/a.m3u8", emptyMap(), hls = true))

        assertEquals(502, answer.status)
        assertEquals(0, answer.body.size)
    }

    @Test
    fun `a playlist after many blank lines is still rewritten`() {
        val host = upstream { send(it, "\r\n".repeat(1_500) + "#EXTM3U\n#EXTINF:4,\nseg.ts\n") }

        val answer = get(openRelay().register("${host.base}/a.m3u8", emptyMap(), hls = true))

        assertEquals(200, answer.status)
        assertTrue(local.matches(lines(answer.text).single()))
    }

    @Test
    fun `caps the size and the length of a playlist`() {
        val host = upstream { send(it, "#EXTM3U\n" + (1..5).joinToString("") { n -> "#EXTINF:4,\n$n.ts\n" }) }

        for (relay in listOf(openRelay(maxEntries = 4), openRelay(maxPlaylistBytes = 20))) {
            assertEquals(502, get(relay.register("${host.base}/a.m3u8", emptyMap(), hls = true)).status)
        }
    }

    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
        low.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=1920x800,AUDIO="aac"
        high.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=1920x1080,AUDIO="ac3"
        surround.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720
        mid.m3u8
    """.trimIndent()

    private fun masterRelay(): Pair<LoopbackRelay, String> {
        val host = upstream { exchange -> send(exchange, master) }
        val relay = relay()
        return relay to relay.register("${host.base}/master.m3u8", emptyMap(), hls = true, allowPrivateOrigin = true)
    }

    @Test
    fun `tells the qualities of a master playlist and leaves every variant to an automatic player`() {
        val (relay, address) = masterRelay()
        var told = emptyList<Int>()
        relay.onQualities = { told = it }

        val played = get(address).text

        assertEquals(listOf(1080, 720, 360), told)
        assertEquals(4, lines(played).size)
    }

    @Test
    fun `under a maximum height only the best variant within it is served`() {
        val (relay, address) = masterRelay()
        relay.maxHeight = 1080
        val top = get(address).text
        assertEquals(1, lines(top).size)
        // The wide film counts as 1080p, and the first audio group wins over a heavier one.
        assertTrue(top.contains("RESOLUTION=1920x800"))

        relay.maxHeight = 480
        assertTrue(get(address).text.contains("RESOLUTION=640x360"))

        relay.maxHeight = 100
        assertTrue(get(address).text.contains("RESOLUTION=640x360"))
    }

    @Test
    fun `picks the best height within the limit`() {
        assertNull(pickHeight(listOf(1080, 720), null))
        assertEquals(720, pickHeight(listOf(1080, 720), 1000))
        assertEquals(720, pickHeight(listOf(1080, 720), 480))
        assertNull(pickHeight(emptyList(), 720))
    }

    @Test
    fun `serves a playlist with the wanted audio track alone in its group`() {
        val playlist = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,URI="en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Deutsch",LANGUAGE="de",DEFAULT=NO,AUTOSELECT=NO,URI="de.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            video.m3u8
        """.trimIndent()
        val host = upstream { exchange -> send(exchange, playlist) }
        val relay = relay()
        var told = emptyList<String>()
        var served = ""
        relay.onAudios = { options, name -> told = options.map { it.name }; served = name }
        val address = relay.register("${host.base}/master.m3u8", emptyMap(), hls = true, allowPrivateOrigin = true)

        relay.audioLanguage = "fr"
        val untouched = get(address).text
        assertEquals(listOf("English", "Deutsch"), told)
        assertEquals("English", served)
        assertTrue(untouched.contains("NAME=\"Deutsch\""))

        relay.audioName = "Deutsch"
        val chosen = get(address).text
        assertEquals("Deutsch", served)
        assertFalse(chosen.contains("NAME=\"English\""))
        assertTrue(Regex("NAME=\"Deutsch\"[^\n]*,DEFAULT=YES,AUTOSELECT=YES").containsMatchIn(chosen))
    }

    @Test
    fun `offers the sound inside the video and no track of a variant it leaves out`() {
        val playlist = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="English",LANGUAGE="en",DEFAULT=YES
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="Deutsch",LANGUAGE="de",DEFAULT=NO,URI="de.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="ac3",NAME="Atmos",LANGUAGE="en",URI="atmos.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360,AUDIO="aac",CODECS="avc1.4d401e"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION=640x360,AUDIO="aac",CODECS="hvc1.2.4"
            hevc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1920x1080,AUDIO="ac3",CODECS="avc1.640028"
            high.m3u8
        """.trimIndent()
        val host = upstream { exchange -> send(exchange, playlist) }
        val relay = relay()
        var told = emptyList<String>()
        relay.onAudios = { options, _ -> told = options.map { it.name } }
        relay.maxHeight = 360
        relay.audioName = "Deutsch"

        val played = get(relay.register("${host.base}/master.m3u8", emptyMap(), hls = true, allowPrivateOrigin = true)).text

        assertEquals(listOf("English", "Deutsch"), told)
        assertFalse(played.contains("NAME=\"English\""))
        assertTrue(played.contains("avc1.4d401e"))
        assertFalse(played.contains("hvc1"))
    }

    private fun served(playlist: String, set: LoopbackRelay.() -> Unit): String {
        val host = upstream { exchange -> send(exchange, playlist.trimIndent()) }
        val relay = relay().apply(set)
        return get(relay.register("${host.base}/master.m3u8", emptyMap(), hls = true, allowPrivateOrigin = true)).text
    }

    @Test
    fun `a maximum quality leaves no sound only variant and no codec Windows may not decode`() {
        var told = emptyList<Int>()
        val text = served(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION=3840x2160,CODECS="hvc1.2.4"
            uhd.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5,RESOLUTION=2048x1080,CODECS="avc1.640028"
            full.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3,RESOLUTION=1280x720,CODECS="avc1.4d401f"
            mid.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1,CODECS="mp4a.40.2"
            sound.m3u8
            """,
        ) {
            maxHeight = 1080
            onQualities = { told = it }
        }

        assertEquals(listOf(1080, 720), told)
        assertEquals(1, lines(text).size)
        assertTrue(text.contains("2048x1080"))
    }

    private val perLanguage = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="en",NAME="English",LANGUAGE="en",DEFAULT=YES,URI="en.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="fr",NAME="French",LANGUAGE="fr",URI="fr.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1280x720,AUDIO="en"
        a.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1280x720,AUDIO="fr"
        b.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360,AUDIO="en"
        c.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360,AUDIO="fr"
        d.m3u8
    """

    @Test
    fun `the wanted language is kept when each language has its own variants`() {
        val capped = served(perLanguage) {
            maxHeight = 720
            audioLanguage = "fr"
        }
        assertEquals(1, lines(capped).size)
        assertTrue(capped.contains("RESOLUTION=1280x720,AUDIO=\"fr\""))

        val automatic = served(perLanguage) { audioLanguage = "fr" }
        assertEquals(2, lines(automatic).size)
        assertFalse(automatic.contains("AUDIO=\"en\""))
    }

    @Test
    fun `every group keeps the wanted language only, marked as the one to play`() {
        val text = served(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="lo",NAME="English",LANGUAGE="en",DEFAULT=YES,URI="en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="lo",NAME="Deutsch",LANGUAGE="de",URI="de.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="hi",NAME="English 5.1",LANGUAGE="en",DEFAULT=YES,URI="en6.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="hi",NAME="Deutsch 5.1",LANGUAGE="de",URI="de6.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="lo"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2,AUDIO="hi"
            high.m3u8
            """,
        ) { audioName = "Deutsch" }

        assertFalse(text.contains("NAME=\"English"))
        assertEquals(2, Regex("NAME=\"Deutsch[^\n]*,DEFAULT=YES,AUTOSELECT=YES").findAll(text).count())
    }

    @Test
    fun `a maximum quality holds even when H264 comes in a single height`() {
        val text = served(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1280x720,CODECS="avc1.64001f"
            avc.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4,RESOLUTION=1920x1080,CODECS="hvc1.1.6"
            hevc.m3u8
            """,
        ) { maxHeight = 1080 }

        assertEquals(1, lines(text).size)
        assertTrue(text.contains("1280x720"))
    }
}
