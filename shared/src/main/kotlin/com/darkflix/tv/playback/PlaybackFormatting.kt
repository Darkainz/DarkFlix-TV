package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Season
import java.util.Locale

/**
 * Pure formatting and seeking helpers used by the source picker and the player.
 *
 * A duration is "unknown" when it is not strictly positive: Media3 reports `C.TIME_UNSET`
 * (a large negative value) until the stream is prepared, and live streams never have one.
 */
object PlaybackFormatting {

    /** "mm:ss", or "h:mm:ss" past one hour. Negative or zero positions read "00:00". */
    fun formatTime(milliseconds: Long): String {
        if (milliseconds <= 0L) return "00:00"
        val totalSeconds = milliseconds / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    /** Like [formatTime] but shows "--:--" while the duration is unknown. */
    fun formatDuration(durationMs: Long): String = if (isKnownDuration(durationMs)) formatTime(durationMs) else "--:--"

    fun isKnownDuration(durationMs: Long): Boolean = durationMs > 0L

    /**
     * Target of a relative seek. Never below 0; clamped to the duration only when it is known, so that
     * "+30 s" on a stream whose duration is not known yet moves forward instead of jumping to 0.
     */
    fun seekTarget(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
        val target = (positionMs.coerceAtLeast(0L) + deltaMs).coerceAtLeast(0L)
        return if (isKnownDuration(durationMs)) target.coerceAtMost(durationMs) else target
    }

    /** Progress fraction in [0, 1]; 0 when the duration is unknown. */
    fun fraction(positionMs: Long, durationMs: Long): Float =
        if (isKnownDuration(durationMs)) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /**
     * "S1 · E3 · Titre" for an episode, "" for a movie. The title is omitted when it only repeats the
     * episode number ("Épisode 3").
     */
    fun episodeHeadline(season: Season?, episode: Episode?): String {
        if (episode == null) return season?.let { "S${it.number}" }.orEmpty()
        val seasonNumber = season?.number ?: episode.seasonNumber
        val title = episode.title.trim().takeIf { it.isNotEmpty() && !isGenericEpisodeTitle(it, episode.number) }
        return listOfNotNull(seasonNumber?.let { "S$it" }, "E${episode.number}", title).joinToString(" · ")
    }

    /** Whether [title] only repeats the episode number ("Épisode 5", "Episode 5", "Ep 5", "E5", "5"). */
    fun isGenericEpisodeTitle(title: String, number: Int): Boolean {
        val normalized = title.lowercase(Locale.FRENCH).replace("é", "e").trim()
        return normalized == "episode $number" || normalized == "ep $number" || normalized == "e$number" ||
            normalized == number.toString()
    }

    /** [quality] unless [label] already says it ("Internet Archive · 360p"), so it is not shown twice. */
    fun qualityNotInLabel(label: String, quality: String?): String? {
        val wanted = quality?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val word = Regex("""(?<![\p{L}\p{N}])${Regex.escape(wanted)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
        return wanted.takeUnless { word.containsMatchIn(label) }
    }

    /**
     * Label in the app language for a language code or a version tag: "fr" -> "Français", "jpn" -> "Japonais",
     * "VOSTFR" -> "VOSTFR". Null or blank stays null.
     */
    fun languageLabel(code: String?): String? {
        val raw = code?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", ignoreCase = true) } ?: return null
        // "VO" means the original version here, not the language whose ISO code is "vo".
        if (raw.equals("VO", ignoreCase = true)) return "VO"
        val iso = normalizeLanguage(raw) ?: return raw.uppercase(Locale.ROOT)
        val locale = AppStrings.locale()
        val display = Locale.forLanguageTag(iso).getDisplayLanguage(locale)
        if (display.isBlank() || display.equals(iso, ignoreCase = true)) return raw.uppercase(Locale.ROOT)
        return display.replaceFirstChar { it.titlecase(locale) }
    }

    /**
     * ISO 639-1 code for an ISO 639-1/639-2 code or a BCP-47 tag ("fr-FR", "fre", "fra" -> "fr").
     * Returns null for values that are not language codes (e.g. "VOSTFR", "VF").
     */
    fun normalizeLanguage(code: String?): String? {
        val primary = code?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
            ?.takeIf { it.isNotEmpty() && it != "und" } ?: return null
        ISO_639_2_TO_1[primary]?.let { return it }
        if (primary.length !in 2..3 || !primary.all { it in 'a'..'z' }) return null
        if (primary.length == 3) {
            // Locale knows the 3-letter code of every 2-letter language: invert that mapping.
            return Locale.getISOLanguages().firstOrNull { iso ->
                runCatching { Locale.forLanguageTag(iso).isO3Language }.getOrNull() == primary
            }
        }
        return primary.takeIf { it in Locale.getISOLanguages() }
    }

    /** Bibliographic ISO 639-2 codes that [Locale] does not map (it only knows the terminology codes). */
    private val ISO_639_2_TO_1 = mapOf(
        "fre" to "fr", "ger" to "de", "chi" to "zh", "dut" to "nl", "gre" to "el", "per" to "fa",
        "cze" to "cs", "slo" to "sk", "rum" to "ro", "arm" to "hy", "baq" to "eu", "bur" to "my",
        "geo" to "ka", "ice" to "is", "mac" to "mk", "mao" to "mi", "may" to "ms", "tib" to "bo",
        "wel" to "cy", "alb" to "sq",
    )
}
