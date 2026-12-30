package com.darkflix.tv.download

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * Vidzy HLS links created since 2026-12-28 carry a signature query (`s` and `e`) on `/hls/…`.
 * The player must copy those two parameters onto relative variant, segment and key URLs
 * (which otherwise answer 403); plain URI resolution drops them. Pure helpers shared by
 * the Movix resolver, the download playlist rewriter and unit tests.
 */
object VidzyHls {
    private val EXPIRY = Regex("""[0-9]{1,12}""")
    private val URI_ATTRIBUTE = Regex("""URI="([^"]+)"\s*""")

    /** Returns `"s=…&e=…"` when [playlistUrl] is a signed Vidzy `/hls/` URL, else null. */
    fun tokenOf(playlistUrl: String): String? {
        val http = playlistUrl.trim().toHttpUrlOrNull() ?: return null
        if (http.scheme != "https" || !isVidzyHlsPath(http.host, http.encodedPath)) return null
        val s = queryValue(http.encodedQuery, "s") ?: return null
        val e = queryValue(http.encodedQuery, "e") ?: return null
        if (s.isBlank() || !EXPIRY.matches(e)) return null
        return "s=$s&e=$e"
    }

    /** Appends the playlist's `s`/`e` token to a Vidzy HLS [url] that has no `s=` parameter yet. */
    fun signUrl(url: String, playlistUrl: String): String {
        val token = tokenOf(playlistUrl) ?: return url
        val trimmed = url.trim()
        val http = trimmed.toHttpUrlOrNull() ?: return trimmed
        if (http.scheme != "https" || !isVidzyHlsPath(http.host, http.encodedPath)) return trimmed
        val query = http.encodedQuery.orEmpty()
        if (query.split('&').any { it.startsWith("s=") }) return trimmed
        val hashIndex = trimmed.indexOf('#')
        val base = if (hashIndex >= 0) trimmed.substring(0, hashIndex) else trimmed
        val fragment = if (hashIndex >= 0) trimmed.substring(hashIndex) else ""
        val separator = if (base.contains('?')) {
            if (base.endsWith('?') || base.endsWith('&')) "" else "&"
        } else {
            "?"
        }
        return base + separator + token + fragment
    }

    /**
     * Rewrites relative media/variant lines and `URI="…"` attributes to absolute signed URLs so a
     * standard HLS downloader (Media3) never loses the signature on a relative request.
     */
    fun rewritePlaylist(text: String, playlistUrl: String): String {
        if (!text.contains("#EXTM3U") || tokenOf(playlistUrl) == null) return text
        val base = playlistUrl.trim().toHttpUrlOrNull() ?: return text
        fun absoluteAndSigned(reference: String): String {
            val resolved = base.resolve(reference.trim())?.toString() ?: return reference
            return signUrl(resolved, playlistUrl)
        }
        return buildString {
            for (raw in text.lineSequence()) {
                val line = raw.trimEnd('\r')
                val clean = line.trim()
                val rewritten = when {
                    clean.isEmpty() || clean.startsWith("#") -> {
                        if (clean.startsWith("#") && "URI=\"" in clean) {
                            URI_ATTRIBUTE.replace(line) { match -> "URI=\"${absoluteAndSigned(match.groupValues[1])}\"" }
                        } else {
                            line
                        }
                    }
                    else -> absoluteAndSigned(clean)
                }
                appendLine(rewritten)
            }
        }
    }

    private fun isVidzyHlsPath(host: String, path: String): Boolean {
        val normalized = host.lowercase(Locale.ROOT).trimEnd('.')
        val vidzyHost = normalized == "vidzy.org" || normalized.endsWith(".vidzy.org") ||
            normalized == "vidzy.cc" || normalized.endsWith(".vidzy.cc")
        return vidzyHost && path.startsWith("/hls/")
    }

    private fun queryValue(rawQuery: String?, name: String): String? {
        rawQuery.orEmpty().split('&').forEach { part ->
            val key = part.substringBefore('=')
            if (key == name) return part.substringAfter('=', "")
        }
        return null
    }
}
