package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import java.util.Locale

/**
 * Orders stream sources so the best one comes first: sources Media3 plays natively before web embeds,
 * then the preferred language, then the highest quality. The original order breaks ties, so providers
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

    /** True when [source]'s language matches [preferredLanguage] (ISO code or version tag). */
    private fun lacksFrench(source: StreamSource, preferredLanguage: String?): Boolean =
        PlaybackFormatting.normalizeLanguage(preferredLanguage) == "fr" && source.language.equals("VO", ignoreCase = true)

    fun matchesLanguage(source: StreamSource, preferredLanguage: String?): Boolean {
        val wanted = preferredLanguage?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val actual = source.language?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (actual.equals(wanted, ignoreCase = true)) return true
        val wantedIso = PlaybackFormatting.normalizeLanguage(wanted)
        val actualIso = PlaybackFormatting.normalizeLanguage(actual) ?: versionTagLanguage(actual)
        return wantedIso != null && wantedIso == actualIso
    }

    /** "VF", "VFF", "VFQ" are French dubs; "VOSTFR" is the original audio and is not a match for "fr". */
    private fun versionTagLanguage(tag: String): String? = when (tag.uppercase(Locale.ROOT)) {
        "VF", "VFF", "VFQ", "TRUEFRENCH", "FRENCH" -> "fr"
        else -> null
    }

    /**
     * [sources] best first. [memory] scores what played or failed before: a source that failed recently comes
     * after every other playable source, web embeds included (it is never dropped), and one that played comes
     * first among sources of the same kind and language. Quality then breaks ties. For a French preference,
     * an original version with no French at all ("VO") comes after the other sources, native or not.
     */
    fun rank(
        sources: List<StreamSource>,
        preferredLanguage: String?,
        memory: (StreamSource) -> Int = { 0 },
    ): List<StreamSource> =
        sources.withIndex()
            .sortedWith(
                compareBy<IndexedValue<StreamSource>> { if (it.value.isPlayable) 0 else 1 }
                    .thenBy { if (memory(it.value) < 0) 1 else 0 }
                    .thenBy { if (lacksFrench(it.value, preferredLanguage)) 1 else 0 }
                    .thenBy { if (it.value.kind == StreamKind.WEB_EMBED) 1 else 0 }
                    .thenBy { if (matchesLanguage(it.value, preferredLanguage)) 0 else 1 }
                    .thenBy { if (memory(it.value) > 0) 0 else 1 }
                    .thenByDescending { qualityHeight(it.value.qualityLabel) }
                    .thenBy { it.index },
            )
            .map { it.value }

    /**
     * Sources grouped by provider for display. Groups are ordered by their best source, so the first
     * source of the first group is the overall best one.
     */
    fun groupByProvider(
        sources: List<StreamSource>,
        preferredLanguage: String?,
        memory: (StreamSource) -> Int = { 0 },
    ): List<Pair<String, List<StreamSource>>> {
        val ranked = rank(sources, preferredLanguage, memory)
        return ranked.groupBy { it.providerId }.toList()
    }
}
