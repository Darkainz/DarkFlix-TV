package com.darkflix.tv.download

import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.provider.SubtitleTrack
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Structured video quality facts read from a label or release name, without guessing vague labels. */
data class VideoQualityInfo(
    val height: Int? = null,
    val profile: String? = null,
    val codec: String? = null,
    val hdr: Boolean = false,
) {
    val label: String? get() = height?.let { "${it}p" }
}

/**
 * Multi-signal language and quality reader for downloadable sources. It never invents a language:
 * [inferLanguage] returns null when no signal is strong enough, and callers surface that as "Inconnue".
 */
object SourceMetadataParser {
    const val VF = "VF"
    const val VOSTFR = "VOSTFR"
    const val VO = "VO"
    const val MULTI = "MULTI"

    private val IGNORED_LANGUAGE_VALUES = setOf("", "?", "auto", "unknown", "inconnu", "inconnue", "und", "none", "n/a")

    /**
     * Canonical version/audio tag for a provider field or tag token. French dubs (VF, VFF, VFQ, VFI,
     * TRUEFRENCH, FR) collapse to VF, VOSTFR/STFR/SUBFRENCH stay VOSTFR, VO stays VO, MULTI stays MULTI.
     * A bare non-French ISO audio language ("en", "ja") is exposed as VO until a French-audio or
     * French-subtitle signal proves otherwise. Returns null for missing/placeholder values.
     */
    fun canonicalLanguageTag(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.lowercase(Locale.ROOT) !in IGNORED_LANGUAGE_VALUES } ?: return null
        val upper = clean.uppercase(Locale.ROOT).removeSuffix(".")
        return when {
            upper == MULTI || upper.startsWith("MULTI") && upper.drop(5).all(Char::isDigit) -> MULTI
            Regex("""^VOSTFR\d*$""").matches(upper) || upper in setOf("STFR", "SUBFRENCH", "SUBFR") -> VOSTFR
            upper in setOf("VOST", "VOENG") || upper == VO -> VO
            Regex("""^VF\d*$""").matches(upper) || Regex("""^VFF\d*$""").matches(upper) ||
                upper in setOf("VFQ", "VFI", "TRUEFRENCH", "FRENCH", "FR") -> VF
            else -> PlaybackFormatting.normalizeLanguage(clean)?.let { iso -> if (iso == "fr") VF else VO }
        }
    }

    /** Derives a version tag from actual audio-track languages and subtitle languages (ISO or BCP-47). */
    fun fromAudioTracks(audioLanguages: List<String>, subtitleLanguages: List<String> = emptyList()): String? {
        val audioIso = audioLanguages.mapNotNull { PlaybackFormatting.normalizeLanguage(it) }.distinct()
        val subtitleIso = subtitleLanguages.mapNotNull { PlaybackFormatting.normalizeLanguage(it) }.distinct()
        if (audioIso.isEmpty()) return null
        if (audioIso.size > 1) return MULTI
        return when (audioIso.single()) {
            "fr" -> VF
            else -> if ("fr" in subtitleIso) VOSTFR else VO
        }
    }

    /**
     * Combines signals by score. The highest score wins; ties prefer the most reliable origin.
     * Sources considered: manifest tracks, explicit provider language, release tags after year/SxxEyy,
     * URL query parameters and path segments, and finally reader labels.
     */
    fun inferLanguage(
        providerLanguage: String? = null,
        label: String? = null,
        url: String? = null,
        subtitles: List<SubtitleTrack> = emptyList(),
        manifestAudioLanguages: List<String> = emptyList(),
        manifestSubtitleLanguages: List<String> = emptyList(),
    ): String? {
        val scores = linkedMapOf<String, Int>()
        val priorities = linkedMapOf<String, Int>()

        fun record(tag: String?, score: Int, priority: Int) {
            if (tag == null) return
            val current = scores[tag]
            if (current == null || score > current || (score == current && priority > (priorities[tag] ?: -1))) {
                scores[tag] = score
                priorities[tag] = priority
            }
        }

        val sourceSubIso = subtitles.map { it.language }
        val allSubLanguages = manifestSubtitleLanguages + sourceSubIso
        if (manifestAudioLanguages.isNotEmpty()) {
            val manifestTag = fromAudioTracks(manifestAudioLanguages, allSubLanguages)
            // Multi-audio seen in the manifest is stronger than a single-language route label.
            val score = if (manifestTag == MULTI) 110 else if (manifestTag == VO) 65 else 95
            record(manifestTag, score, priority = 50)
        }
        record(canonicalLanguageTag(providerLanguage), score = 100, priority = 40)
        record(languageFromReleaseTail(label), score = 80, priority = 30)
        record(languageFromUrl(url), score = 68, priority = 20)
        record(languageFromLabel(label), score = 55, priority = 10)

        return scores.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { priorities[it.key] ?: 0 })
            .firstOrNull()?.key
    }

    private val YEAR_OR_EPISODE = Regex(
        """(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])|(?<![A-Za-z0-9])S[0-9]{1,2}E[0-9]{1,4}(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    private fun languageFromReleaseTail(text: String?): String? {
        val clean = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = YEAR_OR_EPISODE.find(clean) ?: return null
        return findTagInText(clean.substring(match.range.last + 1), allowFrenchWord = true)
    }

    private fun languageFromLabel(label: String?): String? {
        val clean = label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // A label such as "Movix · FrenchStream · Serveur" must not turn the brand into FRENCH/VF.
        return languageFromReleaseTail(clean) ?: findTagInText(clean, allowFrenchWord = false)
    }

    private fun findTagInText(text: String, allowFrenchWord: Boolean): String? {
        val upper = text.uppercase(Locale.ROOT)
        fun has(pattern: String) = Regex("(?<![A-Z0-9])(?:$pattern)(?![A-Z0-9])").containsMatchIn(upper)
        return when {
            has("MULTI") -> MULTI
            has("VOSTFR|SUBFRENCH|SUBFR|STFR") -> VOSTFR
            allowFrenchWord && has("TRUEFRENCH|FRENCH|VFF[0-9]*|VFQ|VFI|VF[0-9]*") -> VF
            !allowFrenchWord && has("TRUEFRENCH|VFF[0-9]*|VFQ|VFI|VF[0-9]*") -> VF
            has("VOENG|VO|VOST") -> VO
            else -> null
        }
    }

    private fun languageFromUrl(url: String?): String? {
        val uri = runCatching { URI(url?.trim().orEmpty()) }.getOrNull() ?: return null
        val queryLanguages = uri.rawQuery.orEmpty().split('&').mapNotNull { pair ->
            val name = decode(pair.substringBefore('=')).lowercase(Locale.ROOT)
            if (name !in setOf("lang", "language", "audio", "version")) return@mapNotNull null
            canonicalLanguageTag(decode(pair.substringAfter('=', "")))
        }
        val segmentLanguages = uri.path.orEmpty().split('/').mapNotNull { segment ->
            val clean = decode(segment).trim()
            when {
                clean.isEmpty() || clean.contains('.') -> null // skip file names with extensions
                else -> canonicalLanguageTag(clean).takeIf {
                    // A bare "en"/"fr" folder is common; arbitrary numeric or two-letter slugs are filtered by canonicalLanguageTag.
                    it != null
                }
            }
        }
        return queryLanguages.firstOrNull() ?: segmentLanguages.firstOrNull()
    }

    private fun decode(value: String): String = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private val EXPLICIT_HEIGHT = Regex("""(?<![A-Z0-9])([0-9]{3,4})\s*([PI])(?![A-Z0-9])""")
    private val DIMENSIONS = Regex("""(?<![A-Z0-9])([0-9]{3,4})X([0-9]{3,4})(?![A-Z0-9])""")
    private val STANDARD_HEIGHTS = setOf(4320, 2160, 1440, 1080, 720, 576, 540, 480, 360, 288, 240)
    private val STANDALONE_HEIGHT = Regex(
        """(?<![A-Z0-9])(4320|2160|1440|1080|720|576|540|480|360|288|240)(?![A-Z0-9])""",
    )

    /**
     * Strict quality parser for download choices. Unlike the legacy playback helper, it never accepts
     * arbitrary 3-4 digit numbers (years, H.264, 320 kbps) and never equates vague "HD" to 720p.
     */
    fun qualityInfo(text: String?): VideoQualityInfo {
        val clean = text?.trim()?.takeIf { it.isNotEmpty() } ?: return VideoQualityInfo()
        val upper = clean.uppercase(Locale.ROOT)
        val height = EXPLICIT_HEIGHT.find(upper)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in STANDARD_HEIGHTS }
            ?: DIMENSIONS.find(upper)?.let { match ->
                val width = match.groupValues[1].toIntOrNull() ?: return@let null
                val rawHeight = match.groupValues[2].toIntOrNull() ?: return@let null
                if (width !in 320..10_000 || rawHeight !in 240..4320) return@let null
                val classHeight = maxOf(rawHeight, width * 9 / 16)
                STANDARD_HEIGHTS.minByOrNull { kotlin.math.abs(it - classHeight) }
                    ?.takeIf { kotlin.math.abs(it - classHeight) <= 80 }
            }
            ?: STANDALONE_HEIGHT.find(upper)?.groupValues?.get(1)?.toIntOrNull()
            ?: when {
                Regex("""(?<![A-Z0-9])8K(?![A-Z0-9])""").containsMatchIn(upper) -> 4320
                Regex("""(?<![A-Z0-9])(4K|UHD)(?![A-Z0-9])""").containsMatchIn(upper) -> 2160
                Regex("""(?<![A-Z0-9])(FHD|FULL HD)(?![A-Z0-9])""").containsMatchIn(upper) -> 1080
                else -> null
            }
        val profile = when {
            Regex("""WEB[-_. ]?DL""").containsMatchIn(upper) -> "WEB-DL"
            Regex("""(?<![A-Z])WEBRIP(?![A-Z])""").containsMatchIn(upper) -> "WEBRip"
            Regex("""BLU[-_. ]?RAY|BDRIP|BRRIP""").containsMatchIn(upper) -> "BluRay"
            Regex("""(?<![A-Z])HDTV(?![A-Z])""").containsMatchIn(upper) -> "HDTV"
            Regex("""(?<![A-Z])CAM(?:RIP)?(?![A-Z])""").containsMatchIn(upper) -> "CAM"
            else -> null
        }
        val codec = when {
            Regex("""HEVC|H\.?265|X265""").containsMatchIn(upper) -> "HEVC"
            Regex("""AVC|H\.?264|X264""").containsMatchIn(upper) -> "AVC"
            Regex("""(?<![A-Z0-9])AV1(?![A-Z0-9])""").containsMatchIn(upper) -> "AV1"
            else -> null
        }
        val hdr = "HDR" in upper || "DOLBY VISION" in upper
        return VideoQualityInfo(height = height, profile = profile, codec = codec, hdr = hdr)
    }
}
