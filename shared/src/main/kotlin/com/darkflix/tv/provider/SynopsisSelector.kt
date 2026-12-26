package com.darkflix.tv.provider

/** A synopsis proposed by one source. [language] is a BCP-47 tag ("fr", "fr-FR", "en-US") or null when unknown. */
data class SynopsisCandidate(val text: String, val language: String? = null)

/**
 * Picks the best synopsis among those proposed by several providers. Pure and stateless.
 *
 * Rules:
 * 1. Blank texts and placeholders ("Aucun synopsis disponible", "N/A"...) are never selected.
 * 2. Remaining texts get a quality tier: 2 (substantial: at least 80 characters and 12 words), 1 (a
 *    short summary: at least 35 characters and 5 words), 0 (a tagline). A higher tier always wins, so a
 *    one-line teaser never hides a real synopsis coming from another source.
 * 3. Within one tier, the preferred language (the app language, French by default) wins over any other.
 * 4. Remaining ties go to the first candidate, so callers pass them by decreasing provider priority.
 *
 * Language: the explicit [SynopsisCandidate.language] is trusted when a provider knows it (TMDB tags its
 * `fr-FR` overview as French and its English fallback as English). When it is null, [detectLanguage]
 * guesses between French and English from common function words (Kitsu does not say which language its
 * synopses are written in).
 */
object SynopsisSelector {
    private const val SUBSTANTIAL_CHARS = 80
    private const val SUBSTANTIAL_WORDS = 12
    private const val SUMMARY_CHARS = 35
    private const val SUMMARY_WORDS = 5

    /** Placeholders that are the whole text (ignoring case and trailing punctuation). */
    private val placeholderTexts = setOf(
        "n/a", "na", "none", "null", "nil", "unknown", "inconnu", "error", "erreur", "tba", "tbd", "-", "--", "...",
    )

    /** Placeholders that start the text. */
    private val placeholderPrefixes = listOf(
        "no synopsis", "synopsis not available", "synopsis unavailable", "no description", "no overview",
        "description not available", "aucun synopsis", "pas de synopsis", "synopsis non disponible",
        "synopsis indisponible", "aucune description", "pas de description", "description non disponible",
        "aucun résumé", "résumé non disponible",
    )

    private val frenchWords = setOf(
        "le", "la", "les", "un", "une", "des", "du", "de", "et", "est", "sont", "dans", "pour", "qui", "que",
        "avec", "sur", "par", "au", "aux", "son", "sa", "ses", "leur", "leurs", "ce", "cette", "ces", "il",
        "elle", "ils", "elles", "mais", "ou", "où", "se", "en", "plus", "vie", "monde",
    )
    /** Prefixes of French elisions: l'équipe, d'amis, qu'il, s'est... */
    private val frenchElisions = setOf("l", "d", "qu", "s", "n", "j", "c", "m", "t")
    private val englishWords = setOf(
        "the", "a", "an", "of", "and", "is", "are", "in", "to", "for", "who", "that", "with", "on", "by", "his",
        "her", "their", "its", "this", "these", "he", "she", "they", "but", "or", "as", "at", "from", "when",
        "world", "life",
    )

    const val DEFAULT_LANGUAGE = "fr"

    /**
     * The best usable candidate, or null when every candidate is blank or a placeholder.
     * [preferredLanguage] is a primary tag ("fr", "en").
     */
    fun select(candidates: List<SynopsisCandidate>, preferredLanguage: String = DEFAULT_LANGUAGE): SynopsisCandidate? {
        val preferred = primaryTag(preferredLanguage)
        return candidates.mapNotNull(::rank)
            .sortedWith(compareByDescending<Ranked> { it.tier }.thenByDescending { it.language == preferred })
            .firstOrNull()
            ?.candidate
    }

    /** True when [text] is neither blank nor a placeholder. */
    fun isUsable(text: String?): Boolean = text != null && clean(text) != null

    /**
     * Primary language subtag ("fr", "en") of [candidate]: the declared one, else a guess from the text,
     * else null when the text gives no clear signal.
     */
    fun languageOf(candidate: SynopsisCandidate): String? =
        candidate.language?.let(::primaryTag) ?: detectLanguage(candidate.text)

    /** "fr" or "en" when the function words clearly point to one of them, otherwise null. */
    fun detectLanguage(text: String): String? {
        val words = text.lowercase().replace('’', '\'').split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }
        val french = words.count { it in frenchWords || it.substringBefore('\'', "") in frenchElisions }
        val english = words.count { it in englishWords }
        val accents = text.count { it in "àâçéèêëîïôùûœ" }
        val frenchScore = french + if (accents > 0) 1 else 0
        return when {
            frenchScore >= 2 && frenchScore > english -> "fr"
            english >= 2 && english > frenchScore -> "en"
            else -> null
        }
    }

    private data class Ranked(val candidate: SynopsisCandidate, val tier: Int, val language: String?)

    private fun rank(candidate: SynopsisCandidate): Ranked? {
        val text = clean(candidate.text) ?: return null
        val words = text.split(Regex("\\s+")).size
        val tier = when {
            text.length >= SUBSTANTIAL_CHARS && words >= SUBSTANTIAL_WORDS -> 2
            text.length >= SUMMARY_CHARS && words >= SUMMARY_WORDS -> 1
            else -> 0
        }
        val trimmed = candidate.copy(text = text)
        return Ranked(trimmed, tier, language = languageOf(trimmed))
    }

    /** The trimmed text, or null when it is blank or a placeholder. */
    private fun clean(text: String): String? {
        val trimmed = text.trim().takeIf { it.isNotEmpty() } ?: return null
        val normalized = trimmed.lowercase().trimEnd('.', '!', ' ')
        if (normalized in placeholderTexts || normalized.isEmpty()) return null
        if (placeholderPrefixes.any { normalized.startsWith(it) }) return null
        return trimmed
    }

    private fun primaryTag(tag: String): String = tag.trim().substringBefore('-').substringBefore('_').lowercase()
}
