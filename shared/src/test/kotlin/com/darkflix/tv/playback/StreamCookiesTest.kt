package com.darkflix.tv.playback

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamCookiesTest {
    private fun get(client: OkHttpClient, url: String) {
        client.newCall(Request.Builder().url(url).header("Cookie", "session=1").header("Referer", "r").build())
            .execute().close()
    }

    @Test
    fun `a stream cookie reaches its own host only, redirects included`() {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(MockResponse()) }
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "http://127.0.0.1:${server.port}/moved"))
            server.enqueue(MockResponse())
            val own = "http://localhost:${server.port}/master.m3u8"
            val client = StreamCookies.client(OkHttpClient(), own, mapOf("Cookie" to "session=1"))

            get(client, own)
            get(client, "http://127.0.0.1:${server.port}/segment.ts")
            get(client, own)

            assertEquals("session=1", server.takeRequest().getHeader("Cookie"))
            server.takeRequest().let {
                assertNull(it.getHeader("Cookie"))
                assertEquals("r", it.getHeader("Referer"))
            }
            assertEquals("session=1", server.takeRequest().getHeader("Cookie"))
            assertNull(server.takeRequest().getHeader("Cookie"))
        }
    }
}
