package com.darkflix.tv.desktop.web

import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.core.isPrivateOrLocalHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/**
 * The HTTP proxy of the embedded web reader: it drops ad hosts, and keeps hostile pages off this machine
 * and the local network.
 *
 * A proxied browser no longer sees the address it connects to, so Chromium's own local network protection
 * is gone: this class has to replace it. Each host is resolved once, the whole answer is refused when any
 * address is private, and the connection goes to an address that was checked, so a second DNS answer cannot
 * be slipped in. That rule holds whether or not ad filtering is on.
 *
 * TLS is never terminated: HTTPS goes through `CONNECT` as opaque bytes. Nothing about the hosts is logged
 * or kept, only a count. The listener has no authentication (Chromium flags cannot carry any), which is why
 * it binds to 127.0.0.1 and can reach nothing that another local process could not reach directly.
 *
 * The internal constructor exists so tests can replace the address policy and reach a local fake server.
 */
class AdFilterProxy internal constructor(
    private val isBlockedHost: (String) -> Boolean,
    private val enabled: () -> Boolean,
    private val isLocalHost: (String) -> Boolean,
    private val resolve: (String) -> List<InetAddress>,
    private val headerTimeoutMillis: Long = HEADER_TIMEOUT_MILLIS,
    private val idleTimeoutMillis: Long = IDLE_TIMEOUT_MILLIS,
    maxConnections: Int = MAX_CONNECTIONS,
) : AutoCloseable {

    constructor(isBlockedHost: (String) -> Boolean, enabled: () -> Boolean) :
        this(isBlockedHost, enabled, ::isPrivateOrLocalHost, SafeDns()::lookup)

    private val count = MutableStateFlow(0)

    /** Requests refused because their host is an ad host, since the last [resetCount]. */
    val blockedCount: StateFlow<Int> = count.asStateFlow()

    // Each connection takes one permit and at most two threads, which bounds the pool.
    private val permits = Semaphore(maxConnections)
    private val connections: MutableSet<Connection> = ConcurrentHashMap.newKeySet()
    private var server: ServerSocket? = null
    private var workers: ExecutorService? = null
    private var watchdog: ScheduledExecutorService? = null

    @Volatile
    private var closed = false

    /** Listens on a random port of 127.0.0.1 and returns it. Throws when it cannot, so the caller can say so. */
    @Synchronized
    fun start(): Int {
        check(!closed) { "The proxy is closed." }
        server?.let { return it.localPort }
        val socket = ServerSocket(0, BACKLOG, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val pool = Executors.newCachedThreadPool(daemonThreads("adfilter-proxy"))
        val timer = Executors.newSingleThreadScheduledExecutor(daemonThreads("adfilter-watchdog"))
        // One watchdog rather than socket read timeouts: it also frees a write stuck on a peer that stopped
        // reading, and a header sent one byte at a time cannot push its deadline back.
        val period = (minOf(headerTimeoutMillis, idleTimeoutMillis) / 4).coerceIn(20L, 1_000L)
        timer.scheduleWithFixedDelay(::closeExpired, period, period, TimeUnit.MILLISECONDS)
        server = socket
        workers = pool
        watchdog = timer
        pool.execute { accept(socket, pool) }
        return socket.localPort
    }

    fun resetCount() {
        count.value = 0
    }

    @Synchronized
    override fun close() {
        closed = true
        server?.let { closeQuietly(it) }
        connections.forEach { it.close() }
        watchdog?.shutdownNow()
        workers?.shutdown()
    }

    private fun accept(listener: ServerSocket, pool: ExecutorService) {
        while (!closed) {
            val client = try {
                listener.accept()
            } catch (_: IOException) {
                if (listener.isClosed) return
                continue
            }
            if (!permits.tryAcquire()) {
                closeQuietly(client)
                continue
            }
            val connection = Connection(client, headerTimeoutMillis)
            connections.add(connection)
            // close() may have walked the set just before this connection joined it.
            if (closed) connection.close()
            try {
                pool.execute { serve(connection, pool) }
            } catch (_: RuntimeException) {
                release(connection)
            }
        }
    }

    private fun release(connection: Connection) {
        connection.close()
        connections.remove(connection)
        permits.release()
    }

    private fun closeExpired() {
        val now = System.nanoTime()
        connections.forEach { if (now - it.deadline > 0) it.close() }
    }

    private fun serve(connection: Connection, pool: ExecutorService) {
        try {
            val input = BufferedInputStream(connection.client.getInputStream())
            val output = connection.client.getOutputStream()
            try {
                val head = readHead(input, MAX_REQUEST_HEAD) ?: return
                val request = parseRequest(head)
                connection.touch(idleTimeoutMillis)
                val upstream = open(connection, request)
                if (request.isConnect) {
                    tunnel(connection, pool, input, output, upstream)
                } else {
                    forward(connection, pool, request, input, output, upstream)
                }
            } catch (refusal: Refusal) {
                reply(output, refusal.status)
            } catch (_: HeadTooLarge) {
                reply(output, "431 Request Header Fields Too Large")
            }
        } catch (_: Exception) {
            // Deliberately silent: an exception message can carry a host, and nothing here may log one.
        } finally {
            release(connection)
        }
    }

    /** Applies the filter and the address policy, then connects to an address that passed them. */
    private fun open(connection: Connection, request: Request): Socket {
        val host = request.host
        if (enabled() && isBlockedHost(host)) {
            count.update { it + 1 }
            throw Refusal(FORBIDDEN)
        }
        if (isLocalHost(host)) throw Refusal(FORBIDDEN)
        val addresses = try {
            resolve(host)
        } catch (_: IOException) {
            // Unknown host, or SafeDns refusing an answer that points into the local network.
            throw Refusal(BAD_GATEWAY)
        }
        for (address in addresses) {
            // No proxy: a system SOCKS setting would resolve or route behind the check above.
            val socket = Socket(Proxy.NO_PROXY)
            try {
                socket.connect(InetSocketAddress(address, request.port), CONNECT_TIMEOUT_MILLIS)
            } catch (_: IOException) {
                closeQuietly(socket)
                continue
            }
            if (!connection.attach(socket)) throw IOException("closed")
            connection.touch(idleTimeoutMillis)
            return socket
        }
        throw Refusal(BAD_GATEWAY)
    }

    private fun tunnel(
        connection: Connection,
        pool: ExecutorService,
        input: InputStream,
        output: OutputStream,
        upstream: Socket,
    ) {
        output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        output.flush()
        val sent = CountDownLatch(1)
        pool.execute {
            try {
                pump(connection, input, upstream.getOutputStream())
                upstream.shutdownOutput()
            } catch (_: IOException) {
                connection.close()
            } finally {
                sent.countDown()
            }
        }
        try {
            pump(connection, upstream.getInputStream(), output)
            connection.client.shutdownOutput()
        } catch (_: IOException) {
            connection.close()
        }
        // The other direction may still be running; the watchdog bounds the wait.
        sent.await()
    }

    /**
     * Sends exactly one request upstream, then relays its response and closes. Bytes the client sends after
     * the declared body are thrown away: piping them would carry a second request past the filter.
     */
    private fun forward(
        connection: Connection,
        pool: ExecutorService,
        request: Request,
        input: InputStream,
        output: OutputStream,
        upstream: Socket,
    ) {
        val toServer = upstream.getOutputStream()
        toServer.write(request.upstreamHead.toByteArray(Charsets.ISO_8859_1))
        toServer.flush()
        val clientGone = CountDownLatch(1)
        pool.execute {
            try {
                sendBody(connection, input, toServer, request.contentLength)
                val discarded = ByteArray(BUFFER_SIZE)
                while (input.read(discarded) >= 0) Unit
            } catch (_: IOException) {
                // The browser went away.
            } finally {
                connection.close()
                clientGone.countDown()
            }
        }
        // A failure here leaves the client open so that it can still be told; serve() closes both sockets.
        val fromServer = BufferedInputStream(upstream.getInputStream())
        relayResponseHead(connection, fromServer, output)
        pump(connection, fromServer, output)
        connection.client.shutdownOutput()
        // Let the browser close first, so that closing here cannot cut the end of the response.
        clientGone.await(LINGER_MILLIS, TimeUnit.MILLISECONDS)
        connection.close()
        clientGone.await()
    }

    /** Throws when the client stops early. A server that stops reading early still gets to answer. */
    private fun sendBody(connection: Connection, input: InputStream, output: OutputStream, length: Long) {
        val buffer = ByteArray(BUFFER_SIZE)
        var remaining = length
        var serverReading = true
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (read < 0) throw IOException("truncated body")
            connection.touch(idleTimeoutMillis)
            remaining -= read
            if (!serverReading) continue
            try {
                output.write(buffer, 0, read)
                output.flush()
            } catch (_: IOException) {
                serverReading = false
            }
        }
    }

    /** Rewrites the response head so the browser does not reuse a connection that takes no second request. */
    private fun relayResponseHead(connection: Connection, input: InputStream, output: OutputStream) {
        while (true) {
            val head = try {
                readHead(input, MAX_RESPONSE_HEAD)
            } catch (_: IOException) {
                null
            } ?: throw Refusal(BAD_GATEWAY)
            connection.touch(idleTimeoutMillis)
            val lines = head.split("\r\n")
            val status = lines.first().split(' ').getOrNull(1)?.toIntOrNull()
            if (!lines.first().startsWith("HTTP/1.") || status == null || status == 101) throw Refusal(BAD_GATEWAY)
            val interim = status in 100..199
            val kept = lines.drop(1).filterNot { isHopByHop(it.substringBefore(':').trim().lowercase(Locale.ROOT)) }
            val rewritten = buildString {
                append(lines.first()).append("\r\n")
                kept.forEach { append(it).append("\r\n") }
                if (!interim) append("Connection: close\r\n")
                append("\r\n")
            }
            output.write(rewritten.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            if (!interim) return
        }
    }

    private fun pump(connection: Connection, input: InputStream, output: OutputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            connection.touch(idleTimeoutMillis)
            output.write(buffer, 0, read)
            output.flush()
            connection.touch(idleTimeoutMillis)
        }
    }

    private fun reply(output: OutputStream, status: String) {
        output.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    /** The two sockets of one browser connection, closed together. */
    private class Connection(val client: Socket, timeoutMillis: Long) {
        @Volatile
        var deadline: Long = after(timeoutMillis)
            private set

        private var upstream: Socket? = null
        private var done = false

        fun touch(timeoutMillis: Long) {
            deadline = after(timeoutMillis)
        }

        @Synchronized
        fun attach(socket: Socket): Boolean {
            if (done) {
                closeQuietly(socket)
                return false
            }
            upstream = socket
            return true
        }

        @Synchronized
        fun close() {
            done = true
            closeQuietly(client)
            upstream?.let { closeQuietly(it) }
        }

        private fun after(millis: Long): Long = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)
    }

    private class Request(
        val isConnect: Boolean,
        val host: String,
        val port: Int,
        /** The head to send to the server; empty for `CONNECT`. */
        val upstreamHead: String,
        val contentLength: Long,
    )

    private class Refusal(val status: String) : RuntimeException()

    private class HeadTooLarge : IOException()

    private class Target(val host: String, val port: Int, val authority: String)

    private companion object {
        const val BACKLOG = 64
        const val MAX_CONNECTIONS = 128
        const val BUFFER_SIZE = 16 * 1024
        const val MAX_REQUEST_HEAD = 32 * 1024
        const val MAX_RESPONSE_HEAD = 128 * 1024
        const val HEADER_TIMEOUT_MILLIS = 15_000L
        const val IDLE_TIMEOUT_MILLIS = 120_000L
        const val CONNECT_TIMEOUT_MILLIS = 10_000
        const val LINGER_MILLIS = 2_000L
        const val BAD_REQUEST = "400 Bad Request"
        const val FORBIDDEN = "403 Forbidden"
        const val BAD_GATEWAY = "502 Bad Gateway"

        val TOKEN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        val HOST_NAME = Regex("[A-Za-z0-9_.-]{1,253}")
        val IPV6_LITERAL = Regex("[0-9A-Fa-f:.]{2,45}")
        val DIGITS = Regex("[0-9]{1,18}")
        val HOP_BY_HOP = setOf("connection", "keep-alive", "te", "upgrade")

        fun isHopByHop(name: String): Boolean = name in HOP_BY_HOP || name.startsWith("proxy-")

        fun daemonThreads(name: String) = ThreadFactory { task -> Thread(task, name).apply { isDaemon = true } }

        fun closeQuietly(closeable: AutoCloseable) {
            try {
                closeable.close()
            } catch (_: Exception) {
                // Nothing to do: it is being thrown away.
            }
        }

        /** Reads up to the blank line, without it; null when the stream ends first. */
        fun readHead(input: InputStream, limit: Int): String? {
            val bytes = ByteArrayOutputStream()
            var last = 0
            while (true) {
                val next = input.read()
                if (next < 0) return null
                if (bytes.size() >= limit) throw HeadTooLarge()
                bytes.write(next)
                last = (last shl 8) or next
                if (last == 0x0D0A0D0A) {
                    return String(bytes.toByteArray(), Charsets.ISO_8859_1).dropLast(4)
                }
            }
        }

        /** Strict on purpose: anything two parsers could read differently is refused. */
        fun parseRequest(head: String): Request {
            val lines = head.split("\r\n")
            if (lines.any { line -> line.any { it == '\r' || it == '\n' || it == '\u0000' } }) throw Refusal(BAD_REQUEST)
            val parts = lines.first().split(' ')
            if (parts.size != 3) throw Refusal(BAD_REQUEST)
            val (method, uri, version) = parts
            if (!TOKEN.matches(method) || (version != "HTTP/1.1" && version != "HTTP/1.0")) throw Refusal(BAD_REQUEST)
            if (uri.any { it <= ' ' || it == '\u007f' }) throw Refusal(BAD_REQUEST)
            val headers = lines.drop(1).map { line ->
                val name = line.substringBefore(':', "")
                if (!TOKEN.matches(name)) throw Refusal(BAD_REQUEST)
                name.lowercase(Locale.ROOT) to line
            }
            if (method == "CONNECT") {
                val target = parseAuthority(uri, defaultPort = null)
                if (target.port != 443 && target.port < 1024) throw Refusal(FORBIDDEN)
                return Request(true, target.host, target.port, "", 0)
            }
            return parsePlain(method, uri, headers)
        }

        fun parsePlain(method: String, uri: String, headers: List<Pair<String, String>>): Request {
            if (!uri.startsWith("http://", ignoreCase = true)) throw Refusal(BAD_REQUEST)
            val rest = uri.substring("http://".length).substringBefore('#')
            val pathStart = rest.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) rest.length else it }
            val target = parseAuthority(rest.substring(0, pathStart), defaultPort = 80)
            if (target.port != 80 && target.port != 443 && target.port < 1024) throw Refusal(FORBIDDEN)
            val path = rest.substring(pathStart)
            val originForm = if (path.startsWith("/")) path else "/$path"

            // Chromium never chunks an HTTP/1.1 upload through a proxy, so there is no chunk parser to get wrong.
            if (headers.any { it.first == "transfer-encoding" }) throw Refusal("501 Not Implemented")
            val lengths = headers.filter { it.first == "content-length" }.map { it.second.substringAfter(':').trim() }
            if (lengths.size > 1 || lengths.any { !DIGITS.matches(it) }) throw Refusal(BAD_REQUEST)
            val length = lengths.firstOrNull()?.toLong()

            val named = headers.filter { it.first == "connection" }
                .flatMap { it.second.substringAfter(':').split(',') }
                .map { it.trim().lowercase(Locale.ROOT) }
                .toSet()
            val head = buildString {
                append(method).append(' ').append(originForm).append(" HTTP/1.1\r\n")
                // Host comes from the URL that was filtered and checked, never from the client's header.
                append("Host: ").append(target.authority).append("\r\n")
                headers.forEach { (name, line) ->
                    if (name != "host" && name != "content-length" && !isHopByHop(name) && name !in named) {
                        append(line).append("\r\n")
                    }
                }
                if (length != null) append("Content-Length: ").append(length).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            return Request(false, target.host, target.port, head, length ?: 0)
        }

        /** `name`, `name:port` or `[v6]:port`. User info and anything unusual in the host are refused. */
        fun parseAuthority(authority: String, defaultPort: Int?): Target {
            val bracketed = authority.startsWith("[")
            val host: String
            val suffix: String
            if (bracketed) {
                val end = authority.indexOf(']')
                if (end < 0) throw Refusal(BAD_REQUEST)
                host = authority.substring(1, end)
                suffix = authority.substring(end + 1)
                if (!IPV6_LITERAL.matches(host)) throw Refusal(BAD_REQUEST)
            } else {
                val colon = authority.indexOf(':')
                host = if (colon < 0) authority else authority.substring(0, colon)
                suffix = if (colon < 0) "" else authority.substring(colon)
                if (!HOST_NAME.matches(host)) throw Refusal(BAD_REQUEST)
            }
            val port = when {
                suffix.isEmpty() -> defaultPort
                suffix.startsWith(":") -> suffix.drop(1).takeIf(DIGITS::matches)?.toIntOrNull()
                else -> null
            }
            if (port == null || port !in 1..65535) throw Refusal(BAD_REQUEST)
            val name = host.lowercase(Locale.ROOT).trimEnd('.')
            if (name.isEmpty()) throw Refusal(BAD_REQUEST)
            return Target(name, port, authority)
        }
    }
}
