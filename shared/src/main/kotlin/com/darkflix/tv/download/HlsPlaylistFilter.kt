package com.darkflix.tv.download

import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.VidzyToken
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Rewrites an HLS multivariant (master) playlist so a download keeps only one quality: the variant
 * matching the chosen height (or the best one when [targetHeight] is null). I-frame playlists are
 * dropped too: they only feed seek previews and add hundreds of tiny segment requests. Of the audio
 * and subtitle renditions, only the groups of the kept variant stay, narrowed to the chosen language.
 *
 * The rewritten playlist is what gets stored under the master URL in the shared cache, so the
 * offline player only sees — and plays — the variant that was actually downloaded.
 */
object HlsPlaylistFilter {
    private val RESOLUTION = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
    private val BANDWIDTH = Regex("""(?:^|[:,])\s*BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)

    private val URI_ATTRIBUTE = Regex("""URI="([^"]+)"""")
    private val DEFAULT_ATTRIBUTES = Regex(""",(?:DEFAULT|AUTOSELECT)=(?:YES|NO)""")
    private val GROUP_TYPES = listOf("AUDIO", "SUBTITLES", "VIDEO")

    /**
     * What a download stores for the response of [url]: Vidzy's token on every address the playlist
     * names (see [VidzyToken]; the stored copy is read back with no network rule to add it), then only
     * the variant of [targetHeight] in [language]. [bytes] that are not a playlist, a segment say, come
     * back as they are.
     */
    fun rewriteForDownload(bytes: ByteArray, url: String, targetHeight: Int?, language: String? = null): ByteArray {
        val head = String(bytes, 0, minOf(bytes.size, 16), Charsets.UTF_8)
        if (!head.removePrefix("\uFEFF").startsWith("#EXTM3U")) return bytes
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        val signed = carryToken(text, url)
        val rewritten = selectVariant(signed ?: text, targetHeight, language) ?: signed ?: return bytes
        return rewritten.toByteArray(Charsets.UTF_8)
    }

    /** [text] with the token of [url] on its lines and `URI="…"` attributes, or null when none needs it. */
    private fun carryToken(text: String, url: String): String? {
        val base = url.toHttpUrlOrNull() ?: return null
        var changed = false
        fun carried(reference: String): String {
            val resolved = base.resolve(reference.trim()) ?: return reference
            val signed = VidzyToken.carry(resolved, base)
            if (signed == resolved) return reference
            changed = true
            return signed.toString()
        }
        val lines = text.lines().map { line ->
            when {
                line.isBlank() -> line
                line.startsWith("#") -> URI_ATTRIBUTE.replace(line) { "URI=\"${carried(it.groupValues[1])}\"" }
                else -> carried(line)
            }
        }
        return if (changed) lines.joinToString("\n") else null
    }

    /**
     * Rewritten playlist, or null when [text] is not a multivariant playlist (a media playlist or
     * anything else), in which case it must be served untouched. [language] is the version the user chose
     * (VF, VOSTFR...): see [renditionsToKeep].
     */
    fun selectVariant(text: String, targetHeight: Int?, language: String? = null): String? {
        if (!text.contains("#EXT-X-STREAM-INF")) return null
        val header = mutableListOf<String>()
        val variants = mutableListOf<Variant>()
        val renditions = mutableListOf<String>()
        var pending: MutableList<String>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> Unit // dropped
                line.startsWith("#EXT-X-STREAM-INF") -> pending = mutableListOf(line)
                line.startsWith("#EXT-X-MEDIA:") -> renditions.add(line) // allowed anywhere in the playlist
                line.startsWith("#") -> {
                    val current = pending
                    if (current != null) current.add(line) else if (variants.isEmpty()) header.add(line)
                }
                else -> {
                    val current = pending
                    if (current != null) {
                        variants.add(Variant(current, line, heightOf(current.first())))
                        pending = null
                    }
                }
            }
        }
        if (variants.isEmpty()) return null
        val chosen = choose(variants, targetHeight)
        return buildString {
            appendLine("#EXTM3U")
            header.filter { !it.equals("#EXTM3U", ignoreCase = true) }.forEach { appendLine(it) }
            renditionsToKeep(renditions, chosen, language).forEach { appendLine(it) }
            chosen.forEach { variant ->
                variant.tags.forEach { appendLine(it) }
                appendLine(variant.uri)
            }
        }
    }

    /**
     * The `#EXT-X-MEDIA` lines of the groups the [chosen] variants name. When a group has a rendition
     * in the language the user chose (French audio for VF, French subtitles for VOSTFR), only that one
     * stays, marked default, so the other tracks are not downloaded; other groups are kept whole.
     */
    private fun renditionsToKeep(renditions: List<String>, chosen: List<Variant>, language: String?): List<String> {
        val groups = chosen.flatMap { variant ->
            val streamInf = ManifestParsing.attributesOf(variant.tags.first().substringAfter(':'))
            GROUP_TYPES.mapNotNull { type -> streamInf[type]?.let { type to it } }
        }.toSet()
        val wantedType = when (SourceMetadataParser.canonicalLanguageTag(language)) {
            SourceMetadataParser.VF -> "AUDIO"
            SourceMetadataParser.VOSTFR -> "SUBTITLES"
            else -> null
        }
        return renditions
            .map { it to ManifestParsing.attributesOf(it.substringAfter(':')) }
            // Closed captions travel inside the video: they cost no extra request.
            .filter { (_, media) -> media["TYPE"] == "CLOSED-CAPTIONS" || media["TYPE"] to media["GROUP-ID"] in groups }
            .groupBy { (_, media) -> media["TYPE"] to media["GROUP-ID"] }
            .flatMap { (group, members) ->
                val matching = if (group.first == wantedType) members.filter { isFrench(it.second) } else emptyList()
                // A forced or described track only covers part of what was asked for.
                val best = matching.minByOrNull { (_, media) ->
                    (if (media["FORCED"] == "YES" || media["CHARACTERISTICS"] != null) 2 else 0) +
                        (if (media["DEFAULT"] == "YES") 0 else 1)
                }
                if (best == null) members.map { it.first } else listOf(markedDefault(best.first))
            }
    }

    private fun isFrench(media: Map<String, String>): Boolean {
        val code = PlaybackFormatting.normalizeLanguage(media["LANGUAGE"])
        if (code != null) return code == "fr"
        return SourceMetadataParser.canonicalLanguageTag(media["NAME"]) == SourceMetadataParser.VF ||
            media["NAME"].equals("français", ignoreCase = true)
    }

    private fun markedDefault(line: String): String =
        DEFAULT_ATTRIBUTES.replace(line, "") + ",DEFAULT=YES,AUTOSELECT=YES"

    private fun choose(variants: List<Variant>, targetHeight: Int?): List<Variant> =
        chooseByHeight(variants, targetHeight, { it.height }, ::bandwidthOf)?.let(::listOf) ?: variants

    /**
     * The one of [variants] to keep: at [targetHeight] (the highest when null), else the closest below, then
     * above; the best bitrate among equals. Null when no height is known.
     */
    internal fun <T> chooseByHeight(
        variants: List<T>,
        targetHeight: Int?,
        height: (T) -> Int,
        bandwidth: (T) -> Long,
    ): T? {
        val heights = variants.map(height).filter { it > 0 }
        val chosen = if (targetHeight == null || targetHeight <= 0) {
            heights.maxOrNull()
        } else {
            heights.filter { it <= targetHeight }.maxOrNull() ?: heights.minOrNull()
        } ?: return null
        return variants.filter { height(it) == chosen }.maxByOrNull(bandwidth)
    }

    private fun bandwidthOf(variant: Variant): Long =
        BANDWIDTH.find(variant.tags.first())?.groupValues?.get(1)?.toLongOrNull() ?: 0L

    /** The height the dialog offered for this variant (see [ManifestParsing]): a wide picture counts by its width. */
    private fun heightOf(streamInf: String): Int {
        val (width, height) = RESOLUTION.find(streamInf)?.destructured ?: return 0
        return SourceRanking.pictureHeight(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
    }

    private data class Variant(val tags: List<String>, val uri: String, val height: Int)
}
