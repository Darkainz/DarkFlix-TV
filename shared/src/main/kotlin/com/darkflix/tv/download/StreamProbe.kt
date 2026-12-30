package com.darkflix.tv.download

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** What reading a stream manifest tells about it. */
data class StreamProbeResult(
    /** Every video height advertised by the manifest (HLS RESOLUTION, DASH height), highest first. */
    val heights: List<Int> = emptyList(),
    /** Highest video height advertised by the manifest; 0 when unknown. */
    val height: Int = heights.maxOrNull() ?: 0,
    /** Peak bitrate of the best variant in bits per second; 0 when unknown. */
    val bitrateBps: Long = 0L,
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
                client.newCall(request).execute().use { response ->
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
    private val RESOLUTION = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE)
    private val BANDWIDTH = Regex("""(?:^|[:,])\s*BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
    private val AVERAGE_BANDWIDTH = Regex("""AVERAGE-BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
    private val EXT_BITRATE = Regex("""#EXT-X-BITRATE:(\d+)""", RegexOption.IGNORE_CASE)
    private val HEIGHT = Regex("""\bheight="(\d+)"""", RegexOption.IGNORE_CASE)
    private val REPRESENTATION = Regex("""<Representation\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val MPD_BANDWIDTH = Regex("""\bbandwidth="(\d+)"""", RegexOption.IGNORE_CASE)
    private val MPD_HEIGHT = Regex("""\bheight="(\d+)"""", RegexOption.IGNORE_CASE)

    /**
     * HLS: a master playlist lists variants with RESOLUTION and BANDWIDTH. Every advertised resolution
     * is kept (highest first) so the download dialog can offer each of them, with the bitrate of the
     * best variant. A media playlist has no resolution, but its EXT-X-BITRATE gives an average bitrate.
     */
    fun hls(text: String): StreamProbeResult {
        if (!text.contains("#EXTM3U", ignoreCase = true)) return StreamProbeResult()
        val heights = mutableSetOf<Int>()
        var bestHeight = 0
        var bestBitrate = 0L
        var anyVariant = false
        text.lineSequence().map { it.trim() }.filter { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }.forEach { line ->
            anyVariant = true
            val height = RESOLUTION.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (height > 0) heights += height
            val bandwidth = BANDWIDTH.find(line)?.groupValues?.get(1)?.toLongOrNull()
                ?: AVERAGE_BANDWIDTH.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            if (height > bestHeight || (height == bestHeight && bandwidth > bestBitrate)) {
                if (height > bestHeight) {
                    bestHeight = height
                    bestBitrate = bandwidth
                } else {
                    bestBitrate = maxOf(bestBitrate, bandwidth)
                }
            }
        }
        if (anyVariant) {
            return StreamProbeResult(heights = heights.sortedDescending(), height = bestHeight, bitrateBps = bestBitrate)
        }
        // EXT-X-BITRATE is expressed in kilobits per second; the probe result is always bits per second.
        val bitrateKbps = EXT_BITRATE.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return StreamProbeResult(height = 0, bitrateBps = bitrateKbps * 1000L)
    }

    /**
     * DASH: the MPD lists Representations with height and bandwidth. Every video height is kept
     * (highest first) with the bandwidth of the best representation that offers the highest one.
     */
    fun dash(text: String): StreamProbeResult {
        if (!text.contains("<MPD", ignoreCase = true)) return StreamProbeResult()
        val heights = mutableSetOf<Int>()
        var bestHeight = 0
        var bestBitrate = 0L
        REPRESENTATION.findAll(text).forEach { match ->
            val tag = match.value
            val height = MPD_HEIGHT.find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val bandwidth = MPD_BANDWIDTH.find(tag)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            if (height > 0) heights += height
            if (height > bestHeight || (height == bestHeight && bandwidth > bestBitrate)) {
                if (height > bestHeight) {
                    bestHeight = height
                    bestBitrate = bandwidth
                } else {
                    bestBitrate = maxOf(bestBitrate, bandwidth)
                }
            }
        }
        // Representations without height (audio only, or attributes on the AdaptationSet).
        if (heights.isEmpty()) {
            HEIGHT.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it > 0 }.forEach { heights += it }
            if (bestHeight == 0) bestHeight = heights.maxOrNull() ?: 0
        }
        return StreamProbeResult(heights = heights.sortedDescending(), height = bestHeight, bitrateBps = bestBitrate)
    }
}
