package com.darkflix.tv.download

import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.StreamCookies
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** What reading a stream manifest tells about it. */
data class StreamProbeResult(
    /** Every video height advertised by the manifest (HLS RESOLUTION, DASH height), highest first. */
    val heights: List<Int> = emptyList(),
    /** Highest video height advertised by the manifest; 0 when unknown. */
    val height: Int = heights.maxOrNull() ?: 0,
    /** Peak bitrate of the best variant in bits per second; 0 when unknown. */
    val bitrateBps: Long = 0L,
    /** Audio track languages (ISO 639-1 when known), in manifest order. */
    val audioLanguages: List<String> = emptyList(),
    /** Subtitle track languages (ISO 639-1 when known), in manifest order. */
    val subtitleLanguages: List<String> = emptyList(),
    /** True when a master playlist has variants whose height is not advertised. */
    val hasUnknownHeightVariants: Boolean = false,
    /** Bits per second of the stream a download of each height takes; only the advertised ones. */
    val bitrates: Map<Int, Long> = emptyMap(),
    /** Part of each of [bitrates] a VOSTFR download leaves out: French audio beside another one. */
    val frenchAudioBps: Long = 0L,
)

/**
 * Reads the manifest of a stream to learn the resolutions it really offers, independently of the
 * provider's own quality label. Returns empty results when the stream cannot be read.
 */
fun interface StreamProbe {
    suspend fun inspect(source: StreamSource, durationSeconds: Int?): StreamProbeResult

    companion object {
        /** No manifest reading: heights come from the provider labels only. */
        val None = StreamProbe { _, _ -> StreamProbeResult() }
    }
}

/** Text of HLS/DASH manifests, capped so a huge answer can never exhaust memory. */
internal fun interface ManifestFetcher {
    suspend fun fetch(url: String, headers: Map<String, String>): String?
}

/**
 * Fetches the playlist or MPD of a source and extracts its real resolutions and bitrate. Playlists
 * are small text files; only the first [MAX_MANIFEST_BYTES] of the answer are parsed.
 */
class HttpStreamProbe(
    httpClient: OkHttpClient,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val maxBytes: Long = MAX_MANIFEST_BYTES,
) : StreamProbe {
    private val client = httpClient.newBuilder()
        .cache(null)
        .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .build()

    private val fetcher = ManifestFetcher { url, headers ->
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .build()
                StreamCookies.client(client, url, headers).newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body ?: return@use null
                    val source = body.source()
                    source.request(maxBytes)
                    val bytes = source.buffer.clone()
                    val limited = bytes.readByteArray(minOf(bytes.size, maxBytes))
                    String(limited, Charsets.UTF_8)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    override suspend fun inspect(source: StreamSource, durationSeconds: Int?): StreamProbeResult {
        val kind = source.kind
        if (kind != StreamKind.HLS && kind != StreamKind.DASH) return StreamProbeResult()
        val text = fetcher.fetch(source.url, source.headers) ?: return StreamProbeResult()
        return when (kind) {
            StreamKind.HLS -> ManifestParsing.hls(text)
            StreamKind.DASH -> ManifestParsing.dash(text)
            else -> StreamProbeResult()
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 8_000L
        const val MAX_MANIFEST_BYTES = 512L * 1024L
    }
}

/** Parsers of HLS playlists and DASH manifests, free of Android and network so they can be unit tested. */
object ManifestParsing {
    private val BANDWIDTH = Regex("""(?:^|[:,])\s*BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
    private val AVERAGE_BANDWIDTH = Regex("""AVERAGE-BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
    private val EXT_BITRATE = Regex("""#EXT-X-BITRATE:(\d+)""", RegexOption.IGNORE_CASE)
    private val XML_NS = "http://www.w3.org/XML/1998/namespace"
    private val NAMED_LANGUAGES = mapOf(
        "french" to "fr", "français" to "fr", "english" to "en", "japanese" to "ja", "japonais" to "ja",
        "spanish" to "es", "español" to "es", "german" to "de", "allemand" to "de", "italian" to "it",
    )

    /**
     * HLS: every advertised resolution class is kept, and audio/subtitle EXT-X-MEDIA languages are read
     * with a quote-aware attribute parser (a comma inside NAME="..." must not break parsing).
     */
    fun hls(text: String): StreamProbeResult {
        if (!text.contains("#EXTM3U", ignoreCase = true)) return StreamProbeResult()
        val heights = mutableSetOf<Int>()
        val audioLanguages = linkedSetOf<String>()
        val subtitleLanguages = linkedSetOf<String>()
        var bestHeight = 0
        var bestBitrate = 0L
        // Per height: peak and average bitrate of the variant with the highest peak, the one downloaded.
        val variantBitrates = mutableMapOf<Int, Pair<Long, Long>>()
        var anyVariant = false
        var hasUnknownHeightVariant = false

        text.lineSequence().map { it.trim() }.forEach { line ->
            when {
                line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) -> {
                    anyVariant = true
                    val attributes = attributesOf(line.substringAfter(':'))
                    val (width, rawHeight) = resolutionOf(attributes["RESOLUTION"])
                    val height = if (width != null && rawHeight != null) SourceRanking.pictureHeight(width, rawHeight) else 0
                    if (height > 0) heights += height else hasUnknownHeightVariant = true
                    val bandwidth = BANDWIDTH.find(line)?.groupValues?.get(1)?.toLongOrNull()
                        ?: AVERAGE_BANDWIDTH.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    if (height > 0 && bandwidth > (variantBitrates[height]?.first ?: 0L)) {
                        val average = AVERAGE_BANDWIDTH.find(line)?.groupValues?.get(1)?.toLongOrNull()
                        variantBitrates[height] = bandwidth to (average?.takeIf { it > 0 } ?: bandwidth)
                    }
                    if (height > bestHeight) {
                        bestHeight = height
                        bestBitrate = bandwidth
                    } else if (height == bestHeight) {
                        bestBitrate = maxOf(bestBitrate, bandwidth)
                    }
                }
                line.startsWith("#EXT-X-MEDIA:", ignoreCase = true) -> {
                    val attributes = attributesOf(line.substringAfter(':'))
                    val type = attributes["TYPE"]?.uppercase(Locale.ROOT)
                    val language = isoOrNull(attributes["LANGUAGE"]) ?: isoOrNull(attributes["NAME"])
                    when {
                        type == "AUDIO" && language != null -> audioLanguages += language
                        type == "SUBTITLES" && language != null -> subtitleLanguages += language
                    }
                }
            }
        }
        if (anyVariant) {
            return StreamProbeResult(
                heights = heights.sortedDescending(),
                height = bestHeight,
                bitrateBps = bestBitrate,
                audioLanguages = audioLanguages.toList(),
                subtitleLanguages = subtitleLanguages.toList(),
                hasUnknownHeightVariants = hasUnknownHeightVariant,
                bitrates = variantBitrates.mapValues { it.value.second },
            )
        }
        // A media playlist may itself carry EXT-X-MEDIA? Rare, but keep whatever was found.
        val bitrateKbps = EXT_BITRATE.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return StreamProbeResult(
            height = 0,
            bitrateBps = bitrateKbps * 1000L,
            audioLanguages = audioLanguages.toList(),
            subtitleLanguages = subtitleLanguages.toList(),
        )
    }

    /**
     * DASH: parses MPD XML securely (no DTD/external entities), inherits height/width from AdaptationSet
     * when Representation omits them, and separates video heights from audio/subtitle language tracks.
     */
    fun dash(text: String): StreamProbeResult {
        val root = runCatching {
            secureFactory().newDocumentBuilder().parse(InputSource(StringReader(text))).documentElement
        }.getOrNull() ?: return StreamProbeResult()
        if (root == null || root.localNameOrTag() != "MPD") return StreamProbeResult()

        val heights = mutableSetOf<Int>()
        val audioLanguages = linkedSetOf<String>()
        val subtitleLanguages = linkedSetOf<String>()
        val bitratesByHeight = mutableMapOf<Int, Long>()
        var hasUnknownHeightVariant = false
        // Per period: the best bitrate of each audio set, and whether that set is French.
        val audioSets = mutableMapOf<Node, MutableList<Pair<Long, Boolean>>>()

        fun visit(element: Element) {
            if (element.localNameOrTag() == "AdaptationSet") {
                val mime = element.getAttribute("mimeType").lowercase(Locale.ROOT)
                val content = element.getAttribute("contentType").lowercase(Locale.ROOT)
                val children = directChildren(element).filter { it.localNameOrTag() == "Representation" }
                val isAudio = mime.startsWith("audio/") || content == "audio" || mime.isEmpty() && content.isEmpty() &&
                    children.any { it.getAttribute("mimeType").startsWith("audio/", ignoreCase = true) }
                val isText = content in setOf("text", "subtitle", "subtitles") ||
                    mime.contains("ttml") || mime.contains("vtt") || mime.contains("srt")
                val lang = languageOf(element)
                if (isAudio && lang != null) audioLanguages += lang
                if (isText && lang != null) subtitleLanguages += lang

                if (isAudio) {
                    val best = children.maxOfOrNull { attrLong(it, "bandwidth") ?: 0L } ?: 0L
                    audioSets.getOrPut(element.parentNode) { mutableListOf() } += best to (lang == "fr")
                }
                children.forEach { rep ->
                    val setHeight = attrInt(element, "height") ?: 0
                    val repHeight = attrInt(rep, "height") ?: setHeight
                    val width = attrInt(rep, "width") ?: attrInt(element, "width") ?: 0
                    val looksVideo = mime.startsWith("video/") || content == "video" || (!isAudio && !isText && repHeight > 0)
                    if (looksVideo && repHeight > 0) {
                        val height = if (width > 0) SourceRanking.pictureHeight(width, repHeight) else repHeight
                        heights += height
                        val bandwidth = attrLong(rep, "bandwidth") ?: attrLong(element, "bandwidth") ?: 0L
                        bitratesByHeight[height] = maxOf(bitratesByHeight[height] ?: 0L, bandwidth)
                    } else if (looksVideo) {
                        hasUnknownHeightVariant = true
                    }
                }
            }
            directChildren(element).forEach(::visit)
        }
        visit(root)

        val audio = audioSets.values.maxByOrNull { sets -> sets.sumOf { it.first } }.orEmpty()
        val audioBitrate = audio.sumOf { it.first }
        val frenchAudio = if (audio.any { !it.second }) audio.filter { it.second }.sumOf { it.first } else 0L

        val sorted = heights.sortedDescending()
        val bestHeight = sorted.firstOrNull() ?: 0
        return StreamProbeResult(
            heights = sorted,
            height = bestHeight,
            bitrateBps = bitratesByHeight[bestHeight] ?: 0L,
            audioLanguages = audioLanguages.toList(),
            subtitleLanguages = subtitleLanguages.toList(),
            hasUnknownHeightVariants = hasUnknownHeightVariant,
            // Audio is a separate representation in DASH, one kept per audio set.
            bitrates = bitratesByHeight.filterValues { it > 0 }.mapValues { it.value + audioBitrate },
            frenchAudioBps = frenchAudio,
        )
    }

    private fun isoOrNull(value: String?): String? {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) } ?: return null
        return PlaybackFormatting.normalizeLanguage(clean)
            ?: NAMED_LANGUAGES[clean.lowercase(Locale.ROOT)]
    }

    private fun languageOf(element: Element): String? {
        val raw = element.getAttribute("lang").ifBlank { element.getAttributeNS(XML_NS, "lang") }
            .ifBlank { element.getAttribute("xml:lang") }
        return isoOrNull(raw)
    }

    private fun resolutionOf(value: String?): Pair<Int?, Int?> {
        val parts = value?.split('x', 'X') ?: return null to null
        if (parts.size != 2) return null to null
        return parts[0].toIntOrNull() to parts[1].toIntOrNull()
    }

    /** Parses comma-separated key=value attributes, keeping commas inside double quotes. */
    internal fun attributesOf(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var index = 0
        while (index < text.length) {
            while (index < text.length && (text[index] == ',' || text[index].isWhitespace())) index++
            val keyStart = index
            while (index < text.length && text[index] != '=' && text[index] != ',') index++
            if (index >= text.length || text[index] != '=') break
            val key = text.substring(keyStart, index).trim().uppercase(Locale.ROOT)
            index++ // '='
            var value: String
            if (index < text.length && text[index] == '"') {
                index++
                val builder = StringBuilder()
                while (index < text.length && text[index] != '"') builder.append(text[index++])
                value = builder.toString()
                if (index < text.length) index++ // closing quote
            } else {
                val valueStart = index
                while (index < text.length && text[index] != ',') index++
                value = text.substring(valueStart, index).trim()
            }
            if (key.isNotEmpty()) result[key] = value
        }
        return result
    }

    internal fun secureFactory(): DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        runCatching { isXIncludeAware = false }
        runCatching { setExpandEntityReferences(false) }
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
    }

    private fun Element.localNameOrTag(): String = (localName ?: tagName).substringAfter(':')
    private fun directChildren(element: Element): List<Element> {
        val list = element.childNodes
        return (0 until list.length).mapNotNull { list.item(it) as? Element }
    }
    private fun attrInt(element: Element, name: String): Int? =
        element.getAttribute(name).trim().toIntOrNull()?.takeIf { it > 0 }
    private fun attrLong(element: Element, name: String): Long? =
        element.getAttribute(name).trim().toLongOrNull()?.takeIf { it >= 0 }
}
