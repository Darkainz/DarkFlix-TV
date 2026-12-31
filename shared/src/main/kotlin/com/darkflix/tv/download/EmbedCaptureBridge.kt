package com.darkflix.tv.download

import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.StreamCapturer
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.playback.AdBlocker
import com.darkflix.tv.core.isPrivateOrLocalHost
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * Resolves a web-embed page into one or more verified, natively downloadable streams (HLS, DASH or
 * progressive). Implementations must bound their own work, close their resources on cancellation and
 * never block indefinitely. Returning an empty list means "nothing capturable from this route".
 */
fun interface EmbedCaptureBridge {
    suspend fun capture(source: StreamSource): List<StreamSource>

    companion object {
        /** Used on platforms without a WebView bridge and in tests that do not exercise embed capture. */
        val None = EmbedCaptureBridge { emptyList() }
    }
}

/**
 * Orders web-embed routes round-robin per canonical language (VF, VOSTFR, VO, MULTI, unknown) so a
 * bounded batch of captures covers every announced language before trying a second mirror of one.
 */
internal fun embedLaunchOrder(sources: List<StreamSource>): List<StreamSource> {
    val groups = LinkedHashMap<String, MutableList<StreamSource>>()
    sources.forEach { source ->
        val tag = SourceMetadataParser.canonicalLanguageTag(source.language)
            ?: source.language?.trim()?.takeIf { it.isNotEmpty() && it != "?" }
            ?: "__unknown__"
        groups.getOrPut(tag) { mutableListOf() }.add(source)
    }
    // French-capable tags first, untagged routes last, so a bounded batch never spends its window
    // on untagged English embeds while tagged VF routes sit in the queue.
    val groupRank: (String) -> Int = { tag ->
        when (tag) {
            "VF" -> 0
            "MULTI" -> 1
            "VOSTFR" -> 2
            "VO" -> 3
            "__unknown__" -> 5
            else -> 4
        }
    }
    val orderedGroups = groups.entries.sortedBy { groupRank(it.key) }.map { it.value }
    val ordered = mutableListOf<StreamSource>()
    var round = 0
    while (true) {
        var added = false
        orderedGroups.forEach { group ->
            group.getOrNull(round)?.let {
                ordered += it
                added = true
            }
        }
        if (!added) break
        round++
    }
    return ordered
}

/** A manifest-looking network request observed inside an embed page. */
data class EmbedManifestCandidate(
    val url: String,
    val kindHint: StreamKind,
    val headers: Map<String, String>,
    val priority: Int = 100,
)

/**
 * Pure request filter for embed capture: keeps HLS/DASH manifests (never segments, never known ad hosts),
 * derives safe replay headers (Referer/Origin/User-Agent, no Cookie) and remembers external subtitle tracks.
 */
class EmbedRequestCollector(
    private val embedUrl: String,
    private val userAgent: String,
    private val maxCandidates: Int = 24,
    private val maxSubtitles: Int = 8,
) {
    private val candidates = linkedMapOf<String, EmbedManifestCandidate>()
    private val subtitles = linkedMapOf<String, SubtitleTrack>()

    /** Returns the new candidate when this request added one, else null. */
    fun onRequest(url: String, requestHeaders: Map<String, String>): EmbedManifestCandidate? {
        val clean = url.trim()
        if (AdBlocker.shouldBlock(clean)) return null
        if (isSubtitleUrl(clean) && subtitles.size < maxSubtitles && isPublicStreamUrl(clean)) {
            val track = subtitleTrack(clean)
            if (track != null && track.url !in subtitles) subtitles[track.url] = track
        }
        val hint = manifestHint(clean) ?: return null
        if (clean in candidates || candidates.size >= maxCandidates) return null
        if (!isPublicStreamUrl(clean)) return null
        val candidate = EmbedManifestCandidate(
            url = clean,
            kindHint = hint.first,
            headers = StreamCapturer.headersFor(embedUrl, requestHeaders, userAgent),
            priority = hint.second,
        )
        candidates[clean] = candidate
        return candidate
    }

    /** Best manifest hints first (explicit .m3u8/.mpd ahead of extensionless manifest endpoints). */
    fun candidates(): List<EmbedManifestCandidate> =
        candidates.values.sortedByDescending { it.priority }

    fun subtitleSnapshot(): List<SubtitleTrack> = subtitles.values.toList()

    companion object {
        private val STATIC_ASSET_SUFFIXES = setOf(
            ".js", ".mjs", ".css", ".png", ".jpg", ".jpeg", ".webp", ".svg", ".gif", ".ico",
            ".woff", ".woff2", ".ttf", ".otf", ".map", ".html", ".htm",
        )

        /** URL pre-filter; the actual manifest content is always verified over HTTP before use. */
        fun manifestKindHint(url: String): StreamKind? = manifestHint(url)?.first

        internal fun manifestHint(url: String): Pair<StreamKind, Int>? {
            if (!StreamMedia.isAllowedUrl(url, StreamKind.HLS)) return null
            if (AdBlocker.shouldBlock(url)) return null
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val path = uri.path.orEmpty().lowercase(Locale.ROOT)
            if (STATIC_ASSET_SUFFIXES.any { path.endsWith(it) }) return null
            if (path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".mp4") || path.endsWith(".mp3") || path.endsWith(".m4a")) return null
            val fileName = path.substringAfterLast('/')
            return when {
                path.endsWith(".m3u8") || path.endsWith(".m3u") -> StreamKind.HLS to 100
                path.endsWith(".mpd") -> StreamKind.DASH to 100
                uri.rawQuery.orEmpty().lowercase(Locale.ROOT).contains(".m3u8") -> StreamKind.HLS to 90
                "manifest" in fileName -> StreamKind.HLS to 85
                "playlist" in fileName || "master" in fileName -> StreamKind.HLS to 80
                "/hls/" in path || path.endsWith("/m3u8") -> StreamKind.HLS to 75
                else -> null
            }
        }

        private val EMBEDDED_M3U8 = Regex("""https?:\\?/\\?/[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?""")

        /**
         * The playlist address a response body of [url] names, when it may be requested: https, another
         * address than [url] and, as the page chose it, a public host.
         */
        fun nestedPlaylistUrl(text: String, url: String): String? = EMBEDDED_M3U8.find(text)?.value
            ?.replace("\\/", "/")
            ?.takeIf { it.startsWith("https://") && it != url && isPublicStreamUrl(it) }

        /** Blocks literal LAN/loopback targets so an embed page cannot steer probes at the home network. */
        fun isPublicStreamUrl(url: String): Boolean {
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.trim()
            if (scheme !in setOf("http", "https") || host.isNullOrBlank()) return false
            return !isPrivateOrLocalHost(host)
        }

        private fun isSubtitleUrl(url: String): Boolean {
            val path = runCatching { URI(url).path }.getOrNull().orEmpty().lowercase(Locale.ROOT)
            return path.endsWith(".vtt") || path.endsWith(".srt")
        }

        private val SUBTITLE_CODE = Regex("""(?:^|[._-])([a-z]{2,3})(?:[._-](?:forced|full|sdh|cc))?$""", RegexOption.IGNORE_CASE)

        private fun subtitleTrack(url: String): SubtitleTrack? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val base = uri.path.orEmpty().substringAfterLast('/').substringBeforeLast('.')
            val fromName = SUBTITLE_CODE.find(base)?.groupValues?.get(1)
            val fromQuery = uri.rawQuery.orEmpty().split('&').firstNotNullOfOrNull { pair ->
                val name = pair.substringBefore('=').lowercase(Locale.ROOT)
                if (name in setOf("lang", "language", "sub_lang")) {
                    runCatching { URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8") }.getOrNull()
                } else {
                    null
                }
            }
            val code = PlaybackFormatting.normalizeLanguage(fromQuery)
                ?: PlaybackFormatting.normalizeLanguage(fromName)
            val label = PlaybackFormatting.languageLabel(code)
                ?: fromQuery?.takeIf { it.isNotBlank() }
                ?: fromName?.uppercase(Locale.ROOT)
                ?: "Sous-titres"
            return SubtitleTrack(url, code ?: "und", label)
        }
    }
}
