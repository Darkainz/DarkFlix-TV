package com.darkflix.tv.download

import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.VidzyToken
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Rewrites an HLS multivariant (master) playlist so a download keeps only one quality: the variant
 * matching the chosen height (or the best one when [targetHeight] is null). I-frame playlists are
 * dropped too: they only feed seek previews and add hundreds of tiny segment requests. Of the audio
 * and subtitle renditions, only the groups of the kept variant stay, narrowed to the chosen language;
 * among variants of a height, the one whose groups have that language is kept.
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
        val wanted = SourceMetadataParser.canonicalLanguageTag(language)
        val parsed = renditions.map { Rendition(it, ManifestParsing.attributesOf(it.substringAfter(':'))) }
        val chosen = choose(variants, targetHeight, parsed, wanted)
        return buildString {
            appendLine("#EXTM3U")
            header.filter { !it.equals("#EXTM3U", ignoreCase = true) }.forEach { appendLine(it) }
            renditionsToKeep(parsed, chosen, wanted).forEach { appendLine(it) }
            chosen.forEach { variant ->
                variant.tags.forEach { appendLine(it) }
                appendLine(variant.uri)
            }
        }
    }

    /**
     * The `#EXT-X-MEDIA` lines of the groups the [chosen] variants name. When a group has a rendition
     * in the language the user chose (French audio for VF, French subtitles for VOSTFR), only that one
     * stays, marked default, so the other tracks are not downloaded; other groups are kept whole, except
     * that VOSTFR drops the French audio beside another one: the player, set to French, would play it.
     */
    private fun renditionsToKeep(renditions: List<Rendition>, chosen: List<Variant>, wanted: String?): List<String> {
        val groups = chosen.flatMap { variant ->
            val streamInf = streamInfOf(variant)
            GROUP_TYPES.mapNotNull { type -> streamInf[type]?.let { type to it } }
        }.toSet()
        val wantedType = when (wanted) {
            SourceMetadataParser.VF -> "AUDIO"
            SourceMetadataParser.VOSTFR -> "SUBTITLES"
            else -> null
        }
        return renditions
            // Closed captions travel inside the video: they cost no extra request.
            .filter { it.type == "CLOSED-CAPTIONS" || it.type to it.group in groups }
            .groupBy { it.type to it.group }
            .flatMap { (group, members) ->
                val matching = if (group.first == wantedType) members.filter { isFrench(it.media) } else emptyList()
                // A forced or described track only covers part of what was asked for.
                val best = matching.minByOrNull {
                    (if (it.media["FORCED"] == "YES" || it.media["CHARACTERISTICS"] != null) 2 else 0) +
                        (if (it.isDefault) 0 else 1)
                }
                when {
                    best != null -> listOf(markedDefault(best.line))
                    group.first == "AUDIO" && wanted == SourceMetadataParser.VOSTFR -> withoutDub(members)
                    else -> members.map { it.line }
                }
            }
    }

    /** The lines of an audio group without its French renditions, unless it has no other. */
    private fun withoutDub(members: List<Rendition>): List<String> {
        val others = members.filterNot { isFrench(it.media) }
        if (others.isEmpty() || others.size == members.size) return members.map { it.line }
        val lines = others.map { it.line }
        return if (others.any { it.isDefault }) lines else listOf(markedDefault(lines.first())) + lines.drop(1)
    }

    private fun isFrench(media: Map<String, String>): Boolean {
        val code = PlaybackFormatting.normalizeLanguage(media["LANGUAGE"])
        if (code != null) return code == "fr"
        return SourceMetadataParser.canonicalLanguageTag(media["NAME"]) == SourceMetadataParser.VF ||
            media["NAME"].equals("français", ignoreCase = true)
    }

    private fun markedDefault(line: String): String =
        DEFAULT_ATTRIBUTES.replace(line, "") + ",DEFAULT=YES,AUTOSELECT=YES"

    /**
     * The variant of [targetHeight] to keep: among those of that height, the one whose groups fit the
     * [wanted] version best (packagers may name one group per language), then the best bitrate.
     */
    private fun choose(
        variants: List<Variant>,
        targetHeight: Int?,
        renditions: List<Rendition>,
        wanted: String?,
    ): List<Variant> {
        val height = chooseByHeight(variants, targetHeight, { it.height }, ::bandwidthOf)?.height ?: return variants
        fun members(variant: Variant, type: String): List<Rendition>? =
            streamInfOf(variant)[type]?.let { group -> renditions.filter { it.type == type && it.group == group } }
        fun hasFrench(variant: Variant, type: String) = members(variant, type).orEmpty().any { isFrench(it.media) }
        fun fit(variant: Variant): Int = when (wanted) {
            SourceMetadataParser.VF -> if (hasFrench(variant, "AUDIO")) 1 else 0
            // The original audio matters most: subtitles may also be burned into the picture.
            SourceMetadataParser.VOSTFR ->
                (if (members(variant, "AUDIO")?.all { isFrench(it.media) } != true) 2 else 0) +
                    (if (hasFrench(variant, "SUBTITLES")) 1 else 0)
            else -> 0
        }
        return listOf(variants.filter { it.height == height }.maxWith(compareBy(::fit).thenBy(::bandwidthOf)))
    }

    private fun streamInfOf(variant: Variant): Map<String, String> =
        ManifestParsing.attributesOf(variant.tags.first().substringAfter(':'))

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

    private class Rendition(val line: String, val media: Map<String, String>) {
        val type get() = media["TYPE"]
        val group get() = media["GROUP-ID"]
        val isDefault get() = media["DEFAULT"] == "YES"
    }

    private data class Variant(val tags: List<String>, val uri: String, val height: Int)
}
