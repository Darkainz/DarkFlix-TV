package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import java.net.URI
import java.util.Locale

/** How a [StreamSource] maps onto Media3: MIME types and URL checks, free of Android types. */
object StreamMedia {
    const val MIME_HLS = "application/x-mpegURL"
    const val MIME_DASH = "application/dash+xml"
    const val MIME_VTT = "text/vtt"
    const val MIME_SRT = "application/x-subrip"
    const val MIME_SSA = "text/x-ssa"
    const val MIME_TTML = "application/ttml+xml"

    /** MIME type forced on the media item; null lets Media3 detect a progressive container. */
    fun mimeTypeFor(kind: StreamKind): String? = when (kind) {
        StreamKind.HLS -> MIME_HLS
        StreamKind.DASH -> MIME_DASH
        StreamKind.PROGRESSIVE, StreamKind.WEB_EMBED -> null
    }

    /**
     * MIME type of a subtitle file. Providers often leave the default "text/vtt" even for .srt files,
     * so the URL extension wins when it is explicit.
     */
    fun subtitleMimeType(track: SubtitleTrack): String {
        val path = runCatching { URI(track.url).path }.getOrNull().orEmpty().lowercase(Locale.ROOT)
        val fromExtension = when {
            path.endsWith(".srt") -> MIME_SRT
            path.endsWith(".vtt") || path.endsWith(".webvtt") -> MIME_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MIME_SSA
            path.endsWith(".ttml") || path.endsWith(".dfxp") || path.endsWith(".xml") -> MIME_TTML
            else -> null
        }
        if (fromExtension != null) return fromExtension
        return when (track.mimeType.trim().lowercase(Locale.ROOT)) {
            "srt", "subrip", "application/x-subrip", "text/srt" -> MIME_SRT
            "ass", "ssa", "text/x-ssa", "text/x-ass" -> MIME_SSA
            "ttml", "application/ttml+xml", "dfxp" -> MIME_TTML
            else -> MIME_VTT
        }
    }

    /**
     * Whether [url] may be loaded. Native streams accept http (a media server on the local network)
     * and https; web embeds require https. Every other scheme (file, content, javascript...) is refused.
     */
    fun isAllowedUrl(url: String, kind: StreamKind): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (uri.host.isNullOrBlank()) return false
        return when (kind) {
            StreamKind.WEB_EMBED -> scheme == "https"
            else -> scheme == "https" || scheme == "http"
        }
    }

    /** Lower-case host of [url], or null. */
    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull()

    /**
     * Whether a web embed may navigate to [targetUrl]: https only, on the embed host or one of its
     * subdomains. Keeps the WebView from wandering to ads or other sites.
     */
    fun isEmbedNavigationAllowed(embedHost: String?, targetUrl: String): Boolean {
        val host = embedHost?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return false
        val uri = runCatching { URI(targetUrl.trim()) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.ROOT) != "https") return false
        val target = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return false
        return target == host || target.endsWith(".$host")
    }

    /** Subtitles that may be attached to the media item (valid http(s) URLs only). */
    fun playableSubtitles(source: StreamSource): List<SubtitleTrack> =
        source.subtitles.filter { isAllowedUrl(it.url, StreamKind.PROGRESSIVE) }
}
