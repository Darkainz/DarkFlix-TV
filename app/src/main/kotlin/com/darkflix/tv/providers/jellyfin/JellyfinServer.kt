package com.darkflix.tv.providers.jellyfin

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * A configured Jellyfin server: base address plus API key.
 *
 * Authentication: every API request carries `X-Emby-Token`. The same header is attached to the
 * [com.darkflix.tv.provider.StreamSource] objects (Media3 sends them on the manifest AND on every
 * segment request, because they become default request properties of the data source), so the key
 * stays out of stream URLs. Only subtitle URLs embed `api_key`, because
 * [com.darkflix.tv.provider.SubtitleTrack] has no header field. Images are served by Jellyfin without
 * authentication, so image URLs never carry the key.
 */
internal class JellyfinServer(val base: HttpUrl, private val apiKey: String) {

    /** Only for subtitle URLs (see class doc). */
    val apiKeyForSubtitles: String get() = apiKey

    /** Header map for stream sources. */
    val authHeaders: Map<String, String> get() = mapOf(TOKEN_HEADER to apiKey)

    /** `base/seg1/seg2?query`, with correct percent-encoding and support for reverse-proxy sub-paths. */
    fun url(vararg segments: String, query: List<Pair<String, String>> = emptyList()): HttpUrl =
        base.newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

    fun get(url: HttpUrl): Request = Request.Builder().url(url)
        .header(TOKEN_HEADER, apiKey)
        .header("Accept", "application/json")
        .build()

    fun postEmptyJson(url: HttpUrl): Request = Request.Builder().url(url)
        .header(TOKEN_HEADER, apiKey)
        .header("Accept", "application/json")
        .post("{}".toRequestBody("application/json".toMediaType()))
        .build()

    /** Image URL, or null when the item has no image of that kind (the [tag] is its cache key). */
    fun imageUrl(itemId: String, kind: String, tag: String?, index: Int? = null): String? {
        if (tag == null) return null
        val segments = buildList {
            addAll(listOf("Items", itemId, "Images", kind))
            if (index != null) add(index.toString())
        }
        return url(*segments.toTypedArray(), query = listOf("tag" to tag)).toString()
    }

    companion object {
        const val TOKEN_HEADER = "X-Emby-Token"

        /**
         * Parses the user's server address: trims spaces and trailing slashes, assumes `http://` when no
         * scheme is typed (LAN servers), and accepts only http or https. Null when unusable.
         */
        fun normalize(raw: String): HttpUrl? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            if (url.scheme != "http" && url.scheme != "https") return null
            if (url.scheme == "http" && !isPrivateOrLocalHost(url.host)) return null
            return url.newBuilder().query(null).fragment(null).build()
        }

        private fun isPrivateOrLocalHost(host: String): Boolean {
            val normalized = host.lowercase().trimEnd('.').removePrefix("[").removeSuffix("]")
            if (normalized == "localhost" || normalized.endsWith(".localhost") || normalized.endsWith(".local") ||
                normalized.endsWith(".lan") || normalized.endsWith(".docker.internal")
            ) return true
            if (normalized.contains(':')) {
                return normalized == "::1" || normalized == "0:0:0:0:0:0:0:1" ||
                    normalized.startsWith("::ffff:127.") || normalized.startsWith("fc") || normalized.startsWith("fd") ||
                    normalized.startsWith("fe8") || normalized.startsWith("fe9") ||
                    normalized.startsWith("fea") || normalized.startsWith("feb")
            }
            val octets = normalized.split('.').mapNotNull { it.toIntOrNull() }
            if (octets.size != 4 || octets.any { it !in 0..255 }) return false
            return octets[0] == 10 ||
                octets[0] == 0 ||
                (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168) ||
                octets[0] == 127 ||
                (octets[0] == 169 && octets[1] == 254)
        }
    }
}
