package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import java.util.Locale

/**
 * Orders stream sources so the best one comes first: the preferred language, then sources Media3 plays
 * natively before web embeds, then the highest quality. The original order breaks ties, so providers
 * keep the order they chose for their own sources.
 */
object SourceRanking {

    /** Height in pixels parsed from a quality label ("1080p", "720", "4K", "UHD", "HD"), or 0. */
    fun qualityHeight(label: String?): Int {
        val text = label?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return 0
        (Regex("""(\d{3,4})\s*[pi]\b""").find(text) ?: Regex("""\b(\d{3,4})\b""").find(text))
            ?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return when {
            "8k" in text -> 4320
            "4k" in text || "uhd" in text -> 2160
            "fhd" in text || "full hd" in text -> 1080
            "hd" in text -> 720
            "sd" in text -> 480
            else -> 0
        }
    }

    /** A French viewer has nothing French in an original version tagged "VO". */
    internal fun lacksFrench(source: StreamSource, preferredLanguage: String?): Boolean =
        PlaybackFormatting.normalizeLanguage(preferredLanguage) == "fr" && source.language.equals("VO", ignoreCase = true)

    /** True when [source]'s language matches [preferredLanguage] (ISO code or version tag). */
    fun matchesLanguage(source: StreamSource, preferredLanguage: String?): Boolean {
        val wanted = preferredLanguage?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val actual = source.language?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (actual.equals(wanted, ignoreCase = true)) return true
        val wantedIso = PlaybackFormatting.normalizeLanguage(wanted)
        // "MULTI" is how French sites tag a file with the French dub and the original audio.
        if (actual.equals("MULTI", ignoreCase = true)) return wantedIso == "fr"
        val actualIso = PlaybackFormatting.normalizeLanguage(actual) ?: versionTagLanguage(actual)
        return wantedIso != null && wantedIso == actualIso
    }

    /** "VF", "VFF", "VFQ" are French dubs; "VOSTFR" is the original audio and is not a match for "fr". */
    private fun versionTagLanguage(tag: String): String? = when (tag.uppercase(Locale.ROOT)) {
        "VF", "VFF", "VFQ", "TRUEFRENCH", "FRENCH" -> "fr"
        else -> null
    }

    /** Below this height a picture is not HD: a source known to give less comes after the HD ones. */
    const val HD_HEIGHT = 720

    /** From this height up ("1080p", 4K) a picture comes before plain HD, even one that played before. */
    const val FULL_HD_HEIGHT = 1080

    /**
     * [sources] best first. [memory] scores what played or failed before: a source that failed recently comes
     * after every other playable source, web embeds included (it is never dropped). The preferred language
     * comes before the kind of player: a VF web page is ahead of a native VOSTFR stream. Among sources of the
     * same language and kind, Full HD and above come first, then HD, then an unknown picture, then a smaller one,
     * judged on the picture a source really gave last time ([playedHeight]) rather than on its label. Within
     * one of those, a source that played comes first, then the higher picture. For a French preference,
     * an original version with no French at all ("VO") comes after the other sources, native or not.
     */
    fun rank(
        sources: List<StreamSource>,
        preferredLanguage: String?,
        memory: (StreamSource) -> Int = { 0 },
        playedHeight: (StreamSource) -> Int = { 0 },
    ): List<StreamSource> {
        val height = sources.associateWith { source ->
            playedHeight(source).takeIf { it > 0 } ?: qualityHeight(source.qualityLabel)
        }
        return sources.withIndex()
            .sortedWith(
                compareBy<IndexedValue<StreamSource>> { if (it.value.isPlayable) 0 else 1 }
                    .thenBy { if (memory(it.value) < 0) 1 else 0 }
                    .thenBy { if (lacksFrench(it.value, preferredLanguage)) 1 else 0 }
                    .thenBy { if (matchesLanguage(it.value, preferredLanguage)) 0 else 1 }
                    .thenBy { if (it.value.kind == StreamKind.WEB_EMBED) 1 else 0 }
                    .thenBy { heightClass(height.getValue(it.value)) }
                    .thenBy { if (memory(it.value) > 0) 0 else 1 }
                    .thenByDescending { height.getValue(it.value) }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    /**
     * The quality class of a [width] x [height] picture, as in "1080p": a wide film keeps its class
     * (3840x1604 is 2160, not 1604). 0 when the size is not known.
     */
    fun pictureHeight(width: Int, height: Int): Int = maxOf(height, width * 9 / 16).coerceAtLeast(0)

    /** Full HD and above, then HD, then a picture of unknown size, then one known to be below HD. */
    private fun heightClass(height: Int): Int = when {
        height >= FULL_HD_HEIGHT -> 0
        height >= HD_HEIGHT -> 1
        height == 0 -> 2
        else -> 3
    }

    /**
     * Sources grouped by provider for display. Groups are ordered by their best source, so the first
     * source of the first group is the overall best one.
     */
    fun groupByProvider(
        sources: List<StreamSource>,
        preferredLanguage: String?,
        memory: (StreamSource) -> Int = { 0 },
        playedHeight: (StreamSource) -> Int = { 0 },
    ): List<Pair<String, List<StreamSource>>> {
        val ranked = rank(sources, preferredLanguage, memory, playedHeight)
        return ranked.groupBy { it.providerId }.toList()
    }

    /** Provider id of Anime-Sama, whose readers the download probe tries first for animes. */
    const val ANIME_SAMA_PROVIDER_ID: String = "anime-sama"

    /** True when the source is the Vidmoly player (used by the download probe for animes). */
    fun isVidmoly(source: StreamSource): Boolean = isVidmoly(source.providerId, source.label, source.url)

    /** True when [providerId], [label] or [url] names Vidmoly. */
    fun isVidmoly(providerId: String?, label: String?, url: String?): Boolean =
        providerId?.contains("vidmoly", ignoreCase = true) == true ||
            label?.contains("vidmoly", ignoreCase = true) == true ||
            url?.contains("vidmoly", ignoreCase = true) == true

    /**
     * Priority of a source for an anime download: 0 for Vidmoly, 1 for another Anime-Sama reader,
     * 2 for any other provider.
     */
    fun animeTier(providerId: String?, label: String?, url: String?): Int = when {
        isVidmoly(providerId, label, url) -> 0
        providerId == ANIME_SAMA_PROVIDER_ID -> 1
        else -> 2
    }
}
