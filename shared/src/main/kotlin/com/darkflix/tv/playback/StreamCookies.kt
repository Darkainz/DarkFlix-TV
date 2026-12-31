package com.darkflix.tv.playback

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * A stream's headers go with every request of it (playlists, segments, keys, subtitles), on whatever host
 * serves them. A `Cookie` among them belongs to the stream's own host: it is dropped everywhere else.
 */
object StreamCookies {
    private const val COOKIE = "Cookie"

    /** [client] for the stream of [url] sent with [headers]; unchanged when those carry no cookie. */
    fun client(client: OkHttpClient, url: String, headers: Map<String, String>): OkHttpClient {
        if (headers.keys.none { it.equals(COOKIE, ignoreCase = true) }) return client
        val own = url.toHttpUrlOrNull()
        return client.newBuilder()
            // A network interceptor sees every hop, redirects included.
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val target = request.url
                val ownHost = own != null && target.host == own.host && (target.isHttps || !own.isHttps)
                chain.proceed(if (ownHost) request else request.newBuilder().removeHeader(COOKIE).build())
            }
            .build()
    }
}
