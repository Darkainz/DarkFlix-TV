package com.darkflix.tv.playback

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class VidzyTokenTest {
    private val master = "https://u1.vidzy.org/hls/abc/master.m3u8?s=a%2Fb&e=42&f=1"

    private fun carried(url: String, from: String = master) = VidzyToken.carry(url, from)

    @Test
    fun `a Vidzy address without the token receives it as it was written`() {
        assertEquals("https://u1.vidzy.org/hls/abc/seg-1.ts?s=a%2Fb&e=42", carried("https://u1.vidzy.org/hls/abc/seg-1.ts"))
        assertEquals("https://s2.vidzy.cc/hls/abc/index.m3u8?n=1&s=a%2Fb&e=42", carried("https://s2.vidzy.cc/hls/abc/index.m3u8?n=1"))
    }

    @Test
    fun `an address with its own token is left alone`() {
        val own = "https://u1.vidzy.org/hls/abc/seg-1.ts?s=other&e=7"
        assertEquals(own, carried(own))
    }

    @Test
    fun `the token never leaves Vidzy, its media folder or https`() {
        listOf(
            "https://cdn.example.com/hls/abc/seg-1.ts",
            "https://vidzy.org.evil.com/hls/abc/seg-1.ts",
            "https://notvidzy.org/hls/abc/seg-1.ts",
            "http://u1.vidzy.org/hls/abc/seg-1.ts",
            "https://u1.vidzy.org/subs/fr.vtt",
        ).forEach { assertEquals(it, carried(it)) }
        val foreign = "https://cdn.example.com/hls/a.m3u8?s=a&e=1"
        assertEquals("https://u1.vidzy.org/hls/x.ts", carried("https://u1.vidzy.org/hls/x.ts", from = foreign))
    }

    @Test
    fun `a master without both parts of the token changes nothing`() {
        val url = "https://u1.vidzy.org/hls/abc/seg-1.ts"
        assertEquals(url, carried(url, from = "https://u1.vidzy.org/hls/abc/master.m3u8?s=a"))
        assertEquals(url, carried(url, from = "https://u1.vidzy.org/hls/abc/master.m3u8"))
    }

    @Test
    fun `the player's client signs each request of a Vidzy stream`() {
        var asked = ""
        val base = OkHttpClient.Builder().addInterceptor { chain ->
            asked = chain.request().url.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("".toResponseBody()).build()
        }.build()
        // The signing interceptor has to run before the one that stands in for the network.
        val signing = VidzyToken.client(base, master)

        signing.newCall(Request.Builder().url("https://u1.vidzy.org/hls/abc/seg-1.ts").build()).execute().close()

        assertEquals("https://u1.vidzy.org/hls/abc/seg-1.ts?s=a%2Fb&e=42", asked)
        assertSame(base, VidzyToken.client(base, "https://cdn.example.com/master.m3u8"))
    }
}
