package com.darkflix.tv.playback

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Vidzy's playback token. The master address carries `s` and `e`, but its playlists name files without them,
 * and Vidzy refuses those with a 403: the token has to follow every request, as their own player does.
 */
object VidzyToken {
    private val DOMAINS = listOf("vidzy.org", "vidzy.cc")

    /** [url] with the token of [from]; unchanged outside Vidzy's media, or when it has a token of its own. */
    fun carry(url: HttpUrl, from: HttpUrl): HttpUrl {
        if (!url.isVidzyMedia() || !from.isVidzyMedia()) return url
        val source = from.encodedQuery.orEmpty().split('&')
        val signature = source.firstOrNull { it.startsWith("s=") } ?: return url
        val expiry = source.firstOrNull { it.startsWith("e=") } ?: return url
        if (url.queryParameterNames.contains("s")) return url
        val own = url.encodedQuery?.let { "$it&" }.orEmpty()
        return url.newBuilder().encodedQuery("$own$signature&$expiry").build()
    }

    fun carry(url: String, from: String): String {
        val target = url.toHttpUrlOrNull() ?: return url
        val source = from.toHttpUrlOrNull() ?: return url
        val carried = carry(target, source)
        return if (carried == target) url else carried.toString()
    }

    /** For a player that resolves playlist addresses itself: [client], signing what it asks for [master]'s stream. */
    fun client(client: OkHttpClient, master: String): OkHttpClient {
        val source = master.toHttpUrlOrNull()?.takeIf { it.isVidzyMedia() } ?: return client
        return client.newBuilder().apply {
            // First, so that whatever else the client does sees the address as it will be asked.
            interceptors().add(0) { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(carry(request.url, source)).build())
            }
        }.build()
    }

    private fun HttpUrl.isVidzyMedia() =
        isHttps && encodedPath.startsWith("/hls/") && DOMAINS.any { host == it || host.endsWith(".$it") }
}
