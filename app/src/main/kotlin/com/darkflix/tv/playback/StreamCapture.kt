package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.provider.SubtitleTrack
import java.net.URI
import java.util.Locale

/** A stream found while a web embed was loading, with what ExoPlayer needs to replay it. */
data class CapturedStream(
    val url: String,
    val headers: Map<String, String>,
    val subtitles: List<SubtitleTrack> = emptyList(),
)

/**
 * Finds the HLS manifest a web embed asks for, so it can be played natively (no page, no ads, remote
 * control works) instead of inside the WebView. One instance per embed page: it reports the first
 * manifest once, together with the WebVTT subtitle files seen up to then.
 *
 * Only the path of a request is looked at (never the query), and URLs are never logged.
 */
class StreamCapturer(private val embedUrl: String, private val userAgent: String) {
    private val subtitleUrls = LinkedHashSet<String>()
    private var captured = false

    /**
     * Feeds one request of the page. Returns the [CapturedStream] the first time a manifest is seen,
     * null for every other request. Safe to call from the WebView's request threads.
     */
    @Synchronized
    fun onRequest(url: String, requestHeaders: Map<String, String>): CapturedStream? {
        if (captured) return null
        when {
            isSubtitleUrl(url) -> subtitleUrls += url
            isManifestUrl(url) -> {
                captured = true
                return CapturedStream(
                    url = url,
                    headers = headersFor(embedUrl, requestHeaders, userAgent),
                    subtitles = subtitleUrls.mapIndexed { index, subtitle ->
                        SubtitleTrack(url = subtitle, language = "", label = AppStrings.get(Texts.subtitles_numbered, index + 1))
                    },
                )
            }
        }
        return null
    }

    companion object {
        /** Whether the path of [url] is an HLS manifest. */
        fun isManifestUrl(url: String): Boolean = pathOf(url)?.endsWith(".m3u8") == true

        /** Whether the path of [url] is a WebVTT subtitle file. */
        fun isSubtitleUrl(url: String): Boolean = pathOf(url)?.endsWith(".vtt") == true

        /**
         * Headers to replay the stream: the page's own Referer and Origin when the request carried them,
         * otherwise those of the embed; always the user agent the page used. Nothing else is forwarded.
         */
        fun headersFor(embedUrl: String, requestHeaders: Map<String, String>, userAgent: String): Map<String, String> {
            val origin = originOf(embedUrl)
            fun header(name: String) = requestHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
                ?.takeIf { it.isNotBlank() }
            val result = LinkedHashMap<String, String>()
            (header("Referer") ?: origin?.let { "$it/" })?.let { result["Referer"] = it }
            (header("Origin") ?: origin)?.let { result["Origin"] = it }
            result["User-Agent"] = userAgent
            return result
        }

        private fun pathOf(url: String): String? =
            runCatching { URI(url.trim()).path }.getOrNull()?.lowercase(Locale.ROOT)

        private fun originOf(url: String): String? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val scheme = uri.scheme ?: return null
            val host = uri.host ?: return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return "$scheme://$host$port"
        }
    }
}
