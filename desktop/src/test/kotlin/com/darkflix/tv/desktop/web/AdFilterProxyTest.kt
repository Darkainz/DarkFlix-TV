package com.darkflix.tv.desktop.web

import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.core.isPrivateOrLocalHost
import okhttp3.Dns
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AdFilterProxyTest {

    private val resources = CopyOnWriteArrayList<AutoCloseable>()
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    @After
    fun tearDown() {
        resources.forEach { it.close() }
    }

    @Test
    fun `tunnels bytes both ways through CONNECT`() {
        val server = fakeServer { socket ->
            val received = socket.getInputStream().readExactly(4)
            socket.getOutputStream().write("re:".toByteArray() + received)
        }
        val client = connect(openProxy().start())

        client.send("CONNECT fake.example.com:${server.localPort} HTTP/1.1\r\nHost: fake.example.com\r\n\r\n")
        assertTrue(client.readHead().startsWith("HTTP/1.1 200"))
        client.send("ping")

        assertEquals("re:ping", client.readAll())
    }

    @Test
    fun `sends one plain request with proxy headers stripped`() {
        val requests = LinkedBlockingQueue<String>()
        val extra = LinkedBlockingQueue<String>()
        val server = fakeServer { socket ->
            requests.add(socket.readHead())
            socket.getOutputStream()
                .write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\nok".toByteArray())
            socket.shutdownOutput()
            extra.add(socket.readAll())
        }
        val port = server.localPort
        val client = connect(openProxy().start())

        client.send(
            "GET http://fake.example.com:$port/a?b=1 HTTP/1.1\r\nHost: other.example.com\r\n" +
                "Proxy-Authorization: secret\r\nProxy-Connection: keep-alive\r\nAccept: */*\r\n\r\n" +
                "GET http://ads.example.com:$port/second HTTP/1.1\r\nHost: ads.example.com\r\n\r\n",
        )
        val response = client.readAll()
        client.close()

        assertEquals("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok", response)
        assertEquals(
            "GET /a?b=1 HTTP/1.1\r\nHost: fake.example.com:$port\r\nAccept: */*\r\nConnection: close\r\n\r\n",
            requests.poll(5, TimeUnit.SECONDS),
        )
        // The pipelined request never reached the server.
        assertEquals("", extra.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `forwards exactly the declared body`() {
        val bodies = LinkedBlockingQueue<ByteArray>()
        val server = fakeServer { socket ->
            socket.readHead()
            bodies.add(socket.getInputStream().readExactly(5))
            socket.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray())
        }
        val client = connect(openProxy().start())

        client.send(
            "POST http://fake.example.com:${server.localPort}/ HTTP/1.1\r\nContent-Length: 5\r\n\r\nhelloEXTRA",
        )

        assertTrue(client.readAll().startsWith("HTTP/1.1 204"))
        assertArrayEquals("hello".toByteArray(), bodies.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `refuses and counts blocked hosts`() {
        val proxy = openProxy(blocked = { it == "ads.example.com" })
        val port = proxy.start()

        assertEquals(403, status(port, "CONNECT ADS.example.com.:443 HTTP/1.1\r\n\r\n"))
        assertEquals(403, status(port, "GET http://ads.example.com/x HTTP/1.1\r\n\r\n"))

        assertEquals(2, proxy.blockedCount.value)
        proxy.resetCount()
        assertEquals(0, proxy.blockedCount.value)
    }

    @Test
    fun `lets blocked hosts through when filtering is off`() {
        val server = fakeServer { }
        val proxy = openProxy(blocked = { true }, enabled = { false })

        assertEquals(200, status(proxy.start(), "CONNECT ads.example.com:${server.localPort} HTTP/1.1\r\n\r\n"))
        assertEquals(0, proxy.blockedCount.value)
    }

    @Test
    fun `refuses local destinations even with filtering off`() {
        val server = fakeServer { }
        val proxy = track(AdFilterProxy(isBlockedHost = { false }, enabled = { false }))
        val port = proxy.start()
        val local = listOf("127.0.0.1", "localhost", "[::1]", "[::ffff:127.0.0.1]", "192.168.1.1", "2130706433", "nas")

        for (host in local) {
            assertEquals(host, 403, status(port, "CONNECT $host:${server.localPort} HTTP/1.1\r\n\r\n"))
            assertEquals(host, 403, status(port, "GET http://$host:${server.localPort}/ HTTP/1.1\r\n\r\n"))
        }
    }

    @Test
    fun `refuses a public name that resolves to a private address`() {
        val rebinding = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)), loopback)
        }
        val server = fakeServer { }
        val proxy = track(AdFilterProxy({ false }, { true }, ::isPrivateOrLocalHost, SafeDns(rebinding)::lookup))

        assertEquals(502, status(proxy.start(), "CONNECT rebind.example.com:${server.localPort} HTTP/1.1\r\n\r\n"))
    }

    @Test
    fun `refuses low ports and requests that are not proxy requests`() {
        val port = openProxy().start()

        assertEquals(403, status(port, "CONNECT fake.example.com:25 HTTP/1.1\r\n\r\n"))
        assertEquals(403, status(port, "CONNECT fake.example.com:80 HTTP/1.1\r\n\r\n"))
        assertEquals(403, status(port, "GET http://fake.example.com:22/ HTTP/1.1\r\n\r\n"))
        assertEquals(400, status(port, "GET / HTTP/1.1\r\nHost: fake.example.com\r\n\r\n"))
        assertEquals(400, status(port, "GET https://fake.example.com/ HTTP/1.1\r\n\r\n"))
        assertEquals(400, status(port, "GET http://user@fake.example.com/ HTTP/1.1\r\n\r\n"))
        assertEquals(400, status(port, "CONNECT fake.example.com HTTP/1.1\r\n\r\n"))
        assertEquals(501, status(port, "POST http://fake.example.com/ HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"))
        assertEquals(
            400,
            status(port, "POST http://fake.example.com/ HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n"),
        )
    }

    @Test
    fun `refuses an oversized header`() {
        val client = connect(openProxy().start())

        val response = try {
            client.send("GET http://fake.example.com/ HTTP/1.1\r\nX-Big: " + "a".repeat(40_000) + "\r\n\r\n")
            client.readAll()
        } catch (_: SocketException) {
            "" // Closing with unread bytes may reset the connection before the status is read.
        }

        assertTrue(response.isEmpty() || response.startsWith("HTTP/1.1 431"))
    }

    @Test
    fun `closes a client that never finishes its header`() {
        val client = connect(openProxy(headerTimeout = 200).start())

        client.send("GET http://fake.example.com/ HTTP/1.1\r\n")

        assertTrue(client.isClosedByPeer())
    }

    @Test
    fun `closes an idle tunnel`() {
        val server = fakeServer { it.readAll() }
        val client = connect(openProxy(idleTimeout = 200).start())

        client.send("CONNECT fake.example.com:${server.localPort} HTTP/1.1\r\n\r\n")
        assertTrue(client.readHead().startsWith("HTTP/1.1 200"))

        assertTrue(client.isClosedByPeer())
    }

    @Test
    fun `drops connections over the limit`() {
        val server = fakeServer { it.readAll() }
        val port = openProxy(maxConnections = 1).start()
        val first = connect(port)
        first.send("CONNECT fake.example.com:${server.localPort} HTTP/1.1\r\n\r\n")
        assertTrue(first.readHead().startsWith("HTTP/1.1 200"))

        assertTrue(connect(port).isClosedByPeer())
    }

    @Test
    fun `close stops listening and ends open tunnels`() {
        val server = fakeServer { it.readAll() }
        val proxy = openProxy()
        val port = proxy.start()
        val client = connect(port)
        client.send("CONNECT fake.example.com:${server.localPort} HTTP/1.1\r\n\r\n")
        client.readHead()

        proxy.close()

        assertTrue(client.isClosedByPeer())
        // On Linux the port is only freed once the thread waiting in accept() has woken up, just after close().
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (accepts(port)) {
            assertTrue("still listening", System.nanoTime() < deadline)
            Thread.sleep(20)
        }
    }

    private fun accepts(port: Int): Boolean = try {
        Socket(loopback, port).close()
        true
    } catch (_: IOException) {
        false
    }

    /** A proxy that treats every name as public and resolves it to the local fake server. */
    private fun openProxy(
        blocked: (String) -> Boolean = { false },
        enabled: () -> Boolean = { true },
        headerTimeout: Long = 5_000,
        idleTimeout: Long = 5_000,
        maxConnections: Int = 16,
    ) = track(
        AdFilterProxy(blocked, enabled, { false }, { listOf(loopback) }, headerTimeout, idleTimeout, maxConnections),
    )

    private fun <T : AutoCloseable> track(resource: T): T = resource.also { resources.add(it) }

    private fun fakeServer(handle: (Socket) -> Unit): ServerSocket {
        val server = track(ServerSocket(0, 50, loopback))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                track(socket)
                thread(isDaemon = true) {
                    try {
                        socket.use(handle)
                    } catch (_: IOException) {
                        // The test is over or the proxy closed the connection.
                    }
                }
            }
        }
        return server
    }

    private fun connect(port: Int): Socket = track(Socket(loopback, port)).apply { soTimeout = 5_000 }

    private fun status(port: Int, request: String): Int {
        val client = connect(port)
        client.send(request)
        return client.readHead().split(' ')[1].toInt()
    }

    private fun Socket.send(text: String) {
        getOutputStream().write(text.toByteArray(Charsets.ISO_8859_1))
        getOutputStream().flush()
    }

    private fun Socket.readHead(): String {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val next = getInputStream().read()
            if (next < 0) break
            head.append(next.toChar())
        }
        return head.toString()
    }

    private fun Socket.readAll(): String = String(getInputStream().readBytes(), Charsets.ISO_8859_1)

    /** True when the peer ends or resets the connection before the read timeout. */
    private fun Socket.isClosedByPeer(): Boolean = try {
        getInputStream().read() < 0
    } catch (_: SocketException) {
        true
    }

    private fun InputStream.readExactly(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = read(bytes, offset, count - offset)
            if (read < 0) throw IOException("stream ended early")
            offset += read
        }
        return bytes
    }
}
