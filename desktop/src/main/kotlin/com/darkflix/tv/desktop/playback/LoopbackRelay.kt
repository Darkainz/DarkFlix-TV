package com.darkflix.tv.desktop.playback

import com.darkflix.tv.playback.VidzyToken
import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.core.isPrivateOrLocalHost
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serves streams to the Windows media player from 127.0.0.1, because the player cannot send the headers the
 * stream hosts ask for.
 *
 * Addresses and playlists come from untrusted pages and loopback is open to every local process, so this is
 * not a general proxy: it only fetches what the app registered, or what a registered playlist names, behind a
 * random token, and never from the local network unless the app says the registered server lives there.
 * Nothing is logged, since addresses carry access tokens.
 */
class LoopbackRelay internal constructor(
    client: OkHttpClient,
    private val backoffMillis: List<Long>,
    private val isPrivateHost: (String) -> Boolean,
    guardDns: (Dns) -> Dns,
    private val maxEntries: Int,
    private val maxPlaylistBytes: Long,
    /** Gives a playlist's address the token of the playlist that names it. */
    private val carryToken: (HttpUrl, HttpUrl) -> HttpUrl = VidzyToken::carry,
) : StreamRelay, AutoCloseable {

    constructor(client: OkHttpClient) : this(
        client,
        backoffMillis = listOf(250L, 750L, 1_500L),
        isPrivateHost = ::isPrivateOrLocalHost,
        guardDns = { SafeDns(it) },
        maxEntries = 50_000,
        maxPlaylistBytes = 4L * 1024 * 1024,
    )

    /** An upstream status of 400 or more that the retries did not clear. */
    @Volatile
    override var onRefused: ((status: Int) -> Unit)? = null

    @Volatile
    override var maxHeight: Int? = null

    @Volatile
    override var onQualities: ((List<Int>) -> Unit)? = null

    @Volatile
    override var audioName: String? = null

    @Volatile
    override var audioLanguage: String? = null

    @Volatile
    override var onAudios: ((List<AudioOption>, String) -> Unit)? = null

    private data class Entry(
        val url: HttpUrl,
        val extension: String,
        val headers: Map<String, String>,
        val rootScheme: String,
        val rootHost: String,
        val rootPort: Int,
        val allowPrivate: Boolean,
        val generation: Int,
    ) {
        fun isRoot(other: HttpUrl) = other.host == rootHost && other.port == rootPort
    }

    private class Fetched(val call: Call, val response: Response)

    // Interceptors and cookies go: they could add the app's own headers to a stranger's request, or log it.
    // No proxy, because a proxy would resolve names itself and skip the address check.
    private val trustedClient: OkHttpClient = client.newBuilder()
        .apply {
            interceptors().clear()
            networkInterceptors().clear()
        }
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val guardedClient: OkHttpClient = trustedClient.newBuilder().dns(guardDns(client.dns)).build()

    private val random = SecureRandom()
    private val lock = Any()

    // All four are guarded by lock. Registered entries stay; playlist entries drop out oldest-used first,
    // so a long live stream cannot grow the map without end.
    private var token = randomHex(TOKEN_BYTES)
    private var generation = 0
    private val registered = HashMap<String, Entry>()
    private val derived = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private val ids = HashMap<Entry, String>()

    private val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()

    private val threadCount = AtomicInteger()
    private val executor = ThreadPoolExecutor(
        THREADS,
        THREADS,
        30,
        TimeUnit.SECONDS,
        LinkedBlockingQueue<Runnable>(QUEUE),
    ) { task -> Thread(task, "relay-${threadCount.incrementAndGet()}").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }

    private val server: HttpServer =
        HttpServer.create(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 0)
    private val authority: String

    init {
        server.executor = executor
        server.createContext("/") { handle(it) }
        server.start()
        authority = "127.0.0.1:${server.address.port}"
    }

    /**
     * Returns the local address that plays [url]. [allowPrivateOrigin] is for a server the user configured: it
     * opens that exact host and port on the local network, and keeps [headers] from going anywhere else.
     */
    override fun register(url: String, headers: Map<String, String>, hls: Boolean, allowPrivateOrigin: Boolean): String =
        add(url, if (hls) "m3u8" else "mp4", headers, allowPrivateOrigin)

    /** Same rules as [register], for a WebVTT file. */
    override fun registerSubtitle(url: String, headers: Map<String, String>, allowPrivateOrigin: Boolean): String =
        add(url, "vtt", headers, allowPrivateOrigin)

    /** Forgets every entry and changes the token, so addresses of the previous playback stop working. */
    override fun clear() {
        synchronized(lock) {
            generation++
            token = randomHex(TOKEN_BYTES)
            registered.clear()
            derived.clear()
            ids.clear()
        }
        calls.forEach(Call::cancel)
        calls.clear()
    }

    override fun close() {
        clear()
        server.stop(0)
        executor.shutdownNow()
    }

    private fun add(url: String, extension: String, headers: Map<String, String>, allowPrivate: Boolean): String {
        // The messages never quote the input: it may end up in a crash report.
        val parsed = requireNotNull(url.toHttpUrlOrNull()) { "Not an http(s) address." }
        require(!parsed.hasUserInfo()) { "An address with user info is refused." }
        require(headers.values.none { '\r' in it || '\n' in it }) { "A header value with a line break is refused." }
        val kept = LinkedHashMap<String, String>()
        for (name in FORWARDED) {
            val value = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
            if (value != null && value.all { it in ' '..'~' }) kept[name] = value
        }
        // A sign-in token is only for the viewer's own server, never for a host a web page names.
        if (allowPrivate) {
            headers.entries.firstOrNull { it.key.equals(SERVER_TOKEN, ignoreCase = true) }?.value
                ?.takeIf { value -> value.all { it in ' '..'~' } }
                ?.let { kept[SERVER_TOKEN] = it }
        }
        return synchronized(lock) {
            val entry =
                Entry(parsed, extension, kept, parsed.scheme, parsed.host, parsed.port, allowPrivate, generation)
            val known = ids[entry]
            val id = known ?: randomHex(ID_BYTES)
            derived.remove(id)
            registered[id] = entry
            ids[entry] = id
            localUrl(id, extension)
        }
    }

    /** Adds what a playlist of [parent] names; null once [clear] has made the parent obsolete. */
    private fun addChild(parent: Entry, url: HttpUrl, extension: String): String? = synchronized(lock) {
        if (parent.generation != generation) return@synchronized null
        val entry = parent.copy(url = url, extension = extension)
        var id = ids[entry]
        if (id == null) {
            id = randomHex(ID_BYTES)
            derived[id] = entry
            ids[entry] = id
            while (derived.size > maxEntries) {
                val eldest = derived.entries.iterator()
                ids.remove(eldest.next().value)
                eldest.remove()
            }
        } else {
            derived[id] // marks it as recently used
        }
        localUrl(id, extension)
    }

    /** Must be called while holding the lock. */
    private fun localUrl(id: String, extension: String) = "http://$authority/$token/$id.$extension"

    /** The entry the request is allowed to read, or null: every refusal then looks the same to the caller. */
    private fun admit(exchange: HttpExchange): Entry? {
        if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") return null
        val request = exchange.requestHeaders
        // Exact Host stops DNS rebinding; browsers mark their own requests with Origin or Sec-Fetch.
        if (request["Host"]?.singleOrNull() != authority) return null
        if (request.containsKey("Origin") || request.keys.any { it.startsWith("Sec-Fetch-", ignoreCase = true) }) return null
        val uri = exchange.requestURI
        if (uri.rawQuery != null) return null
        val parts = uri.rawPath?.split('/') ?: return null
        if (parts.size != 3 || parts[0].isNotEmpty()) return null
        val id = parts[2].substringBeforeLast('.')
        return synchronized(lock) {
            if (!MessageDigest.isEqual(parts[1].toByteArray(), token.toByteArray())) return@synchronized null
            (registered[id] ?: derived[id])?.takeIf { parts[2] == "$id.${it.extension}" }
        }
    }

    private fun handle(exchange: HttpExchange) {
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        val entry = admit(exchange)
        if (entry == null) {
            reply(exchange, 404)
            return
        }
        var started = false
        var fetched: Fetched? = null
        try {
            val range = exchange.requestHeaders.getFirst("Range")
                ?.takeIf { entry.extension != "m3u8" && RANGE.matches(it) }
            val result = fetch(entry, range)
            fetched = result
            result.response.use { response ->
                val status = response.code
                if (status >= 400) {
                    // A refused subtitle file says nothing about the video.
                    if (entry.extension != "vtt") runCatching { onRefused?.invoke(status) }
                    response.header("Content-Range")?.let { exchange.responseHeaders.set("Content-Range", it) }
                    reply(exchange, status)
                    return
                }
                if (status != 200 && status != 206) throw IOException("Unexpected upstream status.")
                val body = response.body ?: throw IOException("Empty upstream answer.")
                val source = body.source()
                // Judged by content, not by name: a playlist passed through as a segment would hand the
                // player raw upstream addresses.
                if (isPlaylist(source)) {
                    if (status != 200 || source.request(maxPlaylistBytes + 1)) throw IOException("Refused playlist.")
                    val text = source.readUtf8()
                    val bytes = rewrite(text, carryToken(response.request.url, entry.url), entry).toByteArray()
                    exchange.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl")
                    started = true
                    if (exchange.requestMethod == "HEAD") {
                        exchange.responseHeaders.set("Content-Length", bytes.size.toString())
                        exchange.sendResponseHeaders(200, -1)
                    } else {
                        exchange.sendResponseHeaders(200, bytes.size.toLong())
                        exchange.responseBody.write(bytes)
                    }
                } else {
                    // A player could still read it as a playlist and go to its addresses itself.
                    if (entry.extension == "m3u8") throw IOException("Refused playlist.")
                    val upstream = body.contentType()
                    val type = if (upstream != null && (upstream.type == "video" || upstream.type == "audio")) {
                        upstream.toString()
                    } else {
                        contentType(entry.extension)
                    }
                    exchange.responseHeaders.set("Content-Type", type)
                    for (name in listOf("Content-Range", "Accept-Ranges")) {
                        response.header(name)?.let { exchange.responseHeaders.set(name, it) }
                    }
                    val length = body.contentLength()
                    started = true
                    if (exchange.requestMethod == "HEAD") {
                        if (length >= 0) exchange.responseHeaders.set("Content-Length", length.toString())
                        exchange.sendResponseHeaders(status, -1)
                    } else {
                        // For the server, 0 means "unknown length" and -1 means "no body".
                        exchange.sendResponseHeaders(status, if (length > 0) length else if (length == 0L) -1L else 0L)
                        if (length != 0L) source.inputStream().copyTo(exchange.responseBody, BUFFER)
                    }
                }
                Unit
            }
            exchange.close()
        } catch (failure: Exception) {
            // Once the answer has started, throwing makes the server cut the connection. Closing the exchange
            // instead would end a chunked answer cleanly and pass a truncated stream off as complete.
            if (started) throw IOException("Relay stream interrupted.")
            reply(exchange, 502)
        } finally {
            fetched?.let { calls.remove(it.call) }
        }
    }

    private fun reply(exchange: HttpExchange, status: Int) {
        try {
            exchange.sendResponseHeaders(status, -1)
        } finally {
            exchange.close()
        }
    }

    /** Stream hosts often refuse a first request that succeeds a moment later. */
    private fun fetch(entry: Entry, range: String?): Fetched {
        var attempt = 0
        while (true) {
            val fetched = follow(entry, range)
            val status = fetched.response.code
            val transient = status == 403 || status == 429 || status >= 500
            if (!transient || attempt >= backoffMillis.size) return fetched
            fetched.response.close()
            calls.remove(fetched.call)
            Thread.sleep(backoffMillis[attempt++])
        }
    }

    /** Redirects are followed by hand so that every hop passes the same destination rules. */
    private fun follow(entry: Entry, range: String?): Fetched {
        var url = entry.url
        repeat(MAX_REDIRECTS + 1) {
            if (synchronized(lock) { entry.generation != generation }) throw IOException("Entry forgotten.")
            val trusted = entry.allowPrivate && entry.isRoot(url)
            if (url.hasUserInfo() || (!trusted && isPrivateHost(url.host))) throw IOException("Refused destination.")
            val request = Request.Builder().url(url)
            if (!entry.allowPrivate || entry.isRoot(url)) {
                entry.headers.forEach { (name, value) ->
                    // Not over another scheme either, which would send the token in clear.
                    if (name != SERVER_TOKEN || url.scheme == entry.rootScheme) request.header(name, value)
                }
            }
            range?.let { request.header("Range", it) }
            // Media keeps its real length and ranges; only playlists are worth compressing.
            if (entry.extension != "m3u8") request.header("Accept-Encoding", "identity")
            val call = (if (trusted) trustedClient else guardedClient).newCall(request.build())
            calls.add(call)
            try {
                val response = call.execute()
                if (response.code !in REDIRECTS) return Fetched(call, response)
                val next = response.header("Location")?.let { url.resolve(it) }
                response.close()
                url = next ?: throw IOException("Refused redirect.")
            } catch (failure: IOException) {
                calls.remove(call)
                throw failure
            }
            calls.remove(call) // only a redirect gets here
        }
        throw IOException("Too many redirects.")
    }

    private fun isPlaylist(source: okio.BufferedSource): Boolean {
        source.request(SNIFF_BYTES)
        val length = minOf(source.buffer.size, SNIFF_BYTES)
        val start = source.peek().readByteArray(length).toString(Charsets.UTF_8)
        val text = start.removePrefix("\uFEFF").trimStart()
        // Nothing but blanks this far could still be a playlist the player would read.
        if (text.isEmpty() && length == SNIFF_BYTES) throw IOException("Refused playlist.")
        return text.startsWith("#EXTM3U")
    }

    /**
     * Points every address of a playlist at this relay, resolved against [base], the address after redirects.
     * What cannot be relayed is removed: the player must never see an upstream address.
     */
    private fun rewrite(text: String, base: HttpUrl, parent: Entry): String {
        val current = synchronized(lock) { parent.generation == generation }
        val lines = offered(text.removePrefix("\uFEFF").lines().map { it.trim() }, current)
        val fragmented = lines.any { it.startsWith("#EXT-X-MAP:") }
        var count = 0
        fun local(url: HttpUrl, extension: String): String {
            if (++count > maxEntries) throw IOException("Too many playlist entries.")
            return addChild(parent, carryToken(url, base), extension) ?: throw IOException("Entry forgotten.")
        }

        val out = StringBuilder()
        // Lines waiting for their address, flagged when they describe only that address and go with it.
        val pending = ArrayList<Pair<String, Boolean>>()
        var variant = false
        for (line in lines) {
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF") || line.startsWith("#EXT-X-BYTERANGE") -> pending.add(line to true)
                line.startsWith("#EXT") -> {
                    val isVariant = line.startsWith("#EXT-X-STREAM-INF")
                    if (isVariant) variant = true
                    val tag = rewriteTag(line, base, ::local) ?: continue
                    if (isVariant || pending.isNotEmpty()) pending.add(tag to isVariant) else out.append(tag).append('\n')
                }
                line.startsWith("#") -> Unit // a comment may quote an address
                else -> {
                    val url = base.resolve(line)?.takeUnless { it.hasUserInfo() }
                    if (url == null) {
                        pending.filterNot { it.second }.forEach { out.append(it.first).append('\n') }
                    } else {
                        pending.forEach { out.append(it.first).append('\n') }
                        out.append(local(url, if (variant) "m3u8" else segmentExtension(url, fragmented))).append('\n')
                    }
                    pending.clear()
                    variant = false
                }
            }
        }
        pending.filterNot { it.second }.forEach { out.append(it.first).append('\n') }
        return out.toString()
    }

    /** A variant of a master playlist: the lines of its tag and address, and what its tag says. */
    private class Variant(val tag: Int, val address: Int, val height: Int?, val bandwidth: Long, val audio: String?, val codecs: String)

    private class Rendition(val line: Int, val group: String?, val option: AudioOption)

    private fun attributes(line: String) = ATTRIBUTE.findAll(line.substringAfter(':'))
        .associate { it.groupValues[1].uppercase() to it.groupValues[2].trim('"') }

    private fun variants(lines: List<String>): List<Variant> = lines.indices.mapNotNull { tag ->
        if (!lines[tag].startsWith("#EXT-X-STREAM-INF")) return@mapNotNull null
        val address = (tag + 1 until lines.size).firstOrNull { lines[it].isNotEmpty() && !lines[it].startsWith("#") }
            ?: return@mapNotNull null
        val said = attributes(lines[tag])
        val size = said["RESOLUTION"]?.split('x')
        val width = size?.getOrNull(0)?.toIntOrNull()
        val height = size?.getOrNull(1)?.toIntOrNull()
        // A wide film is shorter than its class (1920x800 is 1080p); 2048x1080 is already 1080p.
        val shown = if (width == null || height == null) null else if (width * 90 <= height * 176) height else (width * 9 + 8) / 16
        Variant(tag, address, shown, said["BANDWIDTH"]?.toLongOrNull() ?: 0L, said["AUDIO"], said["CODECS"].orEmpty())
    }

    /** The audio tracks of a master playlist. One without an address of its own is the sound inside the video. */
    private fun renditions(lines: List<String>): List<Rendition> = lines.indices.mapNotNull { line ->
        if (!lines[line].startsWith("#EXT-X-MEDIA:")) return@mapNotNull null
        val said = attributes(lines[line])
        val name = said["NAME"]?.takeIf { said["TYPE"] == "AUDIO" } ?: return@mapNotNull null
        Rendition(line, said["GROUP-ID"], AudioOption(name, said["LANGUAGE"], said["DEFAULT"] == "YES"))
    }

    /**
     * The lines of a master playlist the player is given: all of them, or, under [maxHeight], with one variant
     * only, and with the wanted audio track alone in its group. The Windows player has no way to hold a quality
     * itself, stays low for long after a seek, and freezes the picture when it is told to switch track.
     */
    private fun offered(lines: List<String>, tell: Boolean): List<String> {
        val variants = variants(lines)
        // H.264 where the stream has it: Windows does not decode every other codec.
        val decodable = variants.filter { it.codecs.isEmpty() || "avc" in it.codecs }
        val choosable = if (decodable.any { "avc" in it.codecs && it.height != null }) decodable else variants
        val heights = choosable.mapNotNull { it.height }.distinct().sortedDescending()
        if (heights.size >= 2 && tell) onQualities?.invoke(heights)
        // Under a maximum, a single H.264 height still has to be kept apart from the codecs left out.
        val height = if (heights.size >= 2 || choosable.size < variants.size) pickHeight(heights, maxHeight) else null
        var pool = if (height == null) variants else choosable.filter { it.height == height }

        val renditions = renditions(lines)
        // Only the groups a remaining variant plays: a track of another could be picked and not heard.
        val played = pool.mapNotNullTo(HashSet()) { it.audio }
        val heard = renditions.filter { played.isEmpty() || it.group in played }
        val options = heard.map { it.option }.distinctBy { it.name }
        val wanted = if (options.size < 2) null else pickAudio(options, audioName, audioLanguage)
        if (options.size >= 2 && tell) {
            onAudios?.invoke(options, (wanted ?: options.firstOrNull { it.isDefault } ?: options.first()).name)
        }
        // In each group, the wanted track under its name, else its language.
        val chosen = if (wanted == null) emptyMap() else heard.groupBy { it.group }.mapNotNull { (group, tracks) ->
            val pick = pickAudio(tracks.map { it.option }, wanted.name, wanted.language) ?: return@mapNotNull null
            group to tracks.first { it.option == pick }
        }.toMap()
        // Where one group has it, the variants playing another group would be heard in another language.
        if (chosen.isNotEmpty()) pool = pool.filter { it.audio == null || it.audio in chosen }.ifEmpty { pool }
        if (height != null) {
            // The first audio group listed is the one every player can decode.
            pool = listOf(pool.filter { it.audio == pool.first().audio }.maxBy { it.bandwidth })
        }

        val kept = chosen.values.mapTo(HashSet()) { it.line }
        val dropped = variants.filter { it !in pool }.flatMapTo(HashSet()) { listOf(it.tag, it.address) }
        heard.filter { it.group in chosen && it.line !in kept }.forEach { dropped.add(it.line) }
        return lines.indices.filter { it !in dropped }.map { if (it in kept) asDefault(lines[it]) else lines[it] }
    }

    private fun asDefault(line: String): String =
        line.replace(DEFAULTING, "").trimEnd(',') + ",DEFAULT=YES,AUTOSELECT=YES"

    /** The tag with its `URI="..."` made local, or null when it names something that cannot be relayed. */
    private fun rewriteTag(line: String, base: HttpUrl, local: (HttpUrl, String) -> String): String? {
        val colon = line.indexOf(':')
        if (colon < 0) return line
        val name = line.substring(0, colon)
        var usable = true
        val attributes = ATTRIBUTE.replace(line.substring(colon + 1)) { match ->
            val key = match.groupValues[1].uppercase()
            val value = match.groupValues[2]
            val quoted = value.length >= 2 && value.startsWith('"') && value.endsWith('"')
            val plain = value.trim('"')
            if (key == "URI") {
                val url = if (quoted) base.resolve(plain)?.takeUnless { it.hasUserInfo() } else null
                if (url == null) {
                    usable = false
                    match.value
                } else {
                    val extension = when (name) {
                        "#EXT-X-MEDIA", "#EXT-X-I-FRAME-STREAM-INF", "#EXT-X-IMAGE-STREAM-INF",
                        "#EXT-X-RENDITION-REPORT",
                        -> "m3u8"
                        "#EXT-X-MAP" -> "mp4"
                        "#EXT-X-KEY", "#EXT-X-SESSION-KEY" -> "ts"
                        else -> segmentExtension(url, false)
                    }
                    "${match.groupValues[1]}=\"${local(url, extension)}\""
                }
            } else {
                // Other address attributes point to lists of further addresses, which are not rewritten.
                if (key.endsWith("-URI") || key == "X-ASSET-LIST" || "://" in plain || plain.startsWith("//")) {
                    usable = false
                }
                match.value
            }
        }
        return if (usable) "$name:$attributes" else null
    }

    private fun segmentExtension(url: HttpUrl, fragmented: Boolean): String {
        val suffix = url.encodedPath.substringAfterLast('.').lowercase()
        return when {
            suffix == "m3u8" -> "m3u8"
            suffix == "vtt" || suffix == "webvtt" -> "vtt"
            fragmented || suffix in MP4_SUFFIXES -> "mp4"
            else -> "ts"
        }
    }

    private fun contentType(extension: String) = when (extension) {
        "mp4" -> "video/mp4"
        "ts" -> "video/mp2t"
        "vtt" -> "text/vtt; charset=utf-8"
        else -> "application/octet-stream"
    }

    private fun HttpUrl.hasUserInfo() = username.isNotEmpty() || password.isNotEmpty()

    private fun randomHex(bytes: Int): String =
        ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TOKEN_BYTES = 16
        const val ID_BYTES = 12
        const val THREADS = 16
        const val QUEUE = 256
        const val MAX_REDIRECTS = 8
        const val BUFFER = 64 * 1024
        const val SNIFF_BYTES = 4096L
        val FORWARDED = listOf("Referer", "Origin", "User-Agent")
        const val SERVER_TOKEN = "X-Emby-Token"
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        val MP4_SUFFIXES = setOf("mp4", "m4s", "m4a", "m4v", "cmfv", "cmfa")
        val RANGE = Regex("bytes=\\d*-\\d*")
        private val DEFAULTING = Regex("(?<=[:,])(DEFAULT|AUTOSELECT)=(YES|NO),?")
        val ATTRIBUTE = Regex("([A-Za-z0-9-]+)=(\"[^\"]*\"?|[^,]*)")
    }
}
