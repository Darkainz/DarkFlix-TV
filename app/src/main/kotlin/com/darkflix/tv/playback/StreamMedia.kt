package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import com.darkflix.tv.core.isPrivateOrLocalHost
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

    /** Content of a valid subtitle file of type [mimeType] with nothing in it. */
    fun emptySubtitles(mimeType: String): String = when (mimeType) {
        MIME_VTT -> "WEBVTT\n\n"
        MIME_TTML -> "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body/></tt>"
        else -> "\n"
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

    /** Whether a web embed starts on HTTPS at a host assigned to that source, on the default port. */
    fun isAllowedEmbedSource(url: String, allowedHosts: Set<String> = emptySet()): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.ROOT) != "https" || uri.userInfo != null || !isDefaultHttpsPort(uri.port)) {
            return false
        }
        val host = normalizeHost(uri.host) ?: return false
        return navigationRoots(host, allowedHosts).any { hostMatches(host, it) }
    }

    /** Host roots used for one embed's main-frame navigation policy. */
    fun embedNavigationHosts(sourceUrl: String, allowedHosts: Set<String> = emptySet()): Set<String> {
        val sourceHost = normalizeHost(hostOf(sourceUrl)) ?: return emptySet()
        return navigationRoots(sourceHost, allowedHosts)
    }

    /**
     * Whether a web embed may navigate to [targetUrl]: https only, on one of this source's allowed
     * host roots or its subdomains. Custom ports and credentials are never allowed.
     */
    fun isEmbedNavigationAllowed(embedHost: String?, targetUrl: String): Boolean =
        embedHost?.let { isEmbedNavigationAllowed(setOf(it), targetUrl) } ?: false

    fun isEmbedNavigationAllowed(allowedHosts: Set<String>, targetUrl: String): Boolean {
        val uri = runCatching { URI(targetUrl.trim()) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.ROOT) != "https" || uri.userInfo != null || !isDefaultHttpsPort(uri.port)) {
            return false
        }
        val target = normalizeHost(uri.host) ?: return false
        return allowedHosts.mapNotNull(::normalizeHost).any { hostMatches(target, it) }
    }

    /**
     * The host [targetUrl] when it is the same video page as [pageUrl] on another address, else null. Some
     * hosts (VOE, Mixdrop) answer on a fixed address and send on to the one in use that day, keeping the path
     * and its video code; an ad never does.
     */
    fun mirrorHost(pageUrl: String, targetUrl: String): String? {
        val page = runCatching { URI(pageUrl.trim()) }.getOrNull() ?: return null
        val target = runCatching { URI(targetUrl.trim()) }.getOrNull() ?: return null
        if (target.scheme?.lowercase(Locale.ROOT) != "https" || target.userInfo != null || !isDefaultHttpsPort(target.port)) {
            return null
        }
        val path = target.path?.trimEnd('/') ?: return null
        if (path != page.path?.trimEnd('/') || !VIDEO_CODE.matches(path.substringAfterLast('/').removeSuffix(".html"))) return null
        return normalizeHost(target.host)?.takeUnless { isPrivateOrLocalHost(it) }
    }

    private val VIDEO_CODE = Regex("(embed-)?(?=[A-Za-z]*[0-9])[A-Za-z0-9]{8,64}")

    /**
     * Whether refusing this navigation leaves the embed with nothing to show: the server is redirecting the
     * page itself elsewhere before anything was shown. Later or in-frame navigations (ads) do not count.
     */
    fun isDeadEndRedirect(
        allowedHosts: Set<String>,
        targetUrl: String,
        isMainFrame: Boolean,
        isRedirect: Boolean,
        pageShown: Boolean,
    ): Boolean = isMainFrame && isRedirect && !pageShown && !isEmbedNavigationAllowed(allowedHosts, targetUrl)

    /** A redirect interstitial that tries to navigate the main frame outside this embed's host policy. */
    fun isBlockedRedirectInterstitial(
        title: String?,
        allowedHosts: Set<String>,
        targetUrl: String,
        isMainFrame: Boolean,
    ): Boolean = isMainFrame &&
        title?.trim()?.equals("Redirecting...", ignoreCase = true) == true &&
        !isEmbedNavigationAllowed(allowedHosts, targetUrl)

    /** Subtitles that may be attached to the media item (valid http(s) URLs only). */
    fun playableSubtitles(source: StreamSource): List<SubtitleTrack> =
        source.subtitles.filter { isAllowedUrl(it.url, StreamKind.PROGRESSIVE) }

    private fun navigationRoots(sourceHost: String, allowedHosts: Set<String>): Set<String> =
        if (allowedHosts.isEmpty()) {
            setOf(sourceHost)
        } else {
            allowedHosts.mapNotNull(::normalizeHost).toSet()
        }

    private fun hostMatches(host: String, root: String): Boolean = host == root || host.endsWith(".$root")

    private fun normalizeHost(host: String?): String? = host
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.trimEnd('.')
        ?.removePrefix("www.")
        ?.takeIf { it.isNotBlank() && ':' !in it && '/' !in it && '@' !in it }

    private fun isDefaultHttpsPort(port: Int): Boolean = port == -1 || port == 443
}
