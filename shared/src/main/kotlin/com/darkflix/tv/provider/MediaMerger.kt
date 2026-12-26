package com.darkflix.tv.provider

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import java.text.Normalizer

/**
 * Merges results describing the same title coming from several providers into one [Media].
 *
 * Two results are the same title when:
 * 1. they share an external id (TMDB, IMDb or Kitsu), or
 * 2. their normalized titles (main or alternative) are equal, their types are compatible, and their
 *    years are equal or one of them is unknown.
 *
 * The merged item keeps every [com.darkflix.tv.domain.model.ProviderRef], so the details page and the
 * player can ask each source. Scalar fields come from the provider with the highest metadata priority
 * that knows them; lists are unioned. The synopsis is the exception: [SynopsisSelector] picks the best
 * one (not blank, not a placeholder, substantial, French when comparable), whatever its source.
 */
class MediaMerger(
    private val priorityOf: (providerId: String) -> Int,
    /** Primary tag ("fr", "en") of the language synopses are preferred in. */
    private val preferredLanguage: () -> String = { SynopsisSelector.DEFAULT_LANGUAGE },
) {
    fun merge(results: List<Media>): List<Media> {
        val groups = mutableListOf<MutableList<Media>>()
        for (item in results) {
            val group = groups.firstOrNull { members -> members.all { sameTitle(it, item) } }
            if (group == null) groups += mutableListOf(item) else group += item
        }
        return groups.map(::combine)
    }

    fun combine(items: List<Media>): Media {
        if (items.size == 1) return items.single()
        val ranked = items.sortedByDescending { item -> item.sources.maxOfOrNull { priorityOf(it.providerId) } ?: 0 }
        val primary = ranked.first()
        fun <T> firstKnown(selector: (Media) -> T?): T? = ranked.firstNotNullOfOrNull(selector)
        val synopsis = SynopsisSelector.select(
            ranked.map { SynopsisCandidate(it.synopsis, it.synopsisLanguage) },
            preferredLanguage(),
        )
        return primary.copy(
            id = mergedId(ranked),
            type = mergedType(ranked),
            synopsis = synopsis?.text.orEmpty(),
            synopsisLanguage = synopsis?.let(SynopsisSelector::languageOf),
            alternativeTitles = ranked.flatMap { it.alternativeTitles + it.title }
                .filterNot { it.equals(primary.title, ignoreCase = true) }
                .distinctBy(::normalizeTitle),
            genres = ranked.flatMap { it.genres }.distinctBy { it.lowercase() },
            releaseYear = firstKnown { it.releaseYear },
            posterUrl = firstKnown { it.posterUrl },
            backdropUrl = firstKnown { it.backdropUrl },
            rating = firstKnown { it.rating },
            runtimeMinutes = firstKnown { it.runtimeMinutes },
            cast = ranked.firstOrNull { it.cast.isNotEmpty() }?.cast.orEmpty(),
            seasons = ranked.firstOrNull { it.seasons.isNotEmpty() }?.seasons.orEmpty(),
            externalIds = ranked.map { it.externalIds }.reduce { acc, ids -> acc.fillFrom(ids) },
            sources = ranked.flatMap { it.sources }.distinct(),
        )
    }

    private fun sameTitle(left: Media, right: Media): Boolean {
        val compatible = typesCompatible(left.type, right.type)
        val l = left.externalIds
        val r = right.externalIds
        if (l.imdbId != null && l.imdbId == r.imdbId) return true
        if (l.kitsuId != null && l.kitsuId == r.kitsuId) return true
        // TMDB movie and TV ids live in separate namespaces: a shared number only matches within one kind.
        if (left.isFilm == right.isFilm && l.tmdbId != null && l.tmdbId == r.tmdbId) return true
        if (!compatible) return false
        // Two different known ids of the same catalogue mean two different titles, whatever their names.
        if (l.conflictsWith(r)) return false
        val leftYear = left.releaseYear
        val rightYear = right.releaseYear
        if (leftYear != null && rightYear != null && leftYear != rightYear) return false
        val leftTitles = (left.alternativeTitles + left.title).map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
        val rightTitles = (right.alternativeTitles + right.title).map(::normalizeTitle).filter { it.isNotEmpty() }
        return rightTitles.any { it in leftTitles }
    }

    /** Anime and cartoons are series or movies in general-purpose catalogues such as TMDB. */
    private fun typesCompatible(left: MediaType, right: MediaType): Boolean {
        if (left == right) return true
        val episodic = setOf(MediaType.SERIES, MediaType.ANIME, MediaType.CARTOON, MediaType.DOCUMENTARY)
        return left in episodic && right in episodic
    }

    /** The most specific type wins: ANIME/CARTOON/DOCUMENTARY over the generic SERIES. */
    private fun mergedType(ranked: List<Media>): MediaType =
        ranked.map { it.type }.firstOrNull { it != MediaType.SERIES && it != MediaType.MOVIE }
            ?: ranked.first().type

    private fun mergedId(ranked: List<Media>): String =
        ranked.firstNotNullOfOrNull { it.externalIds.canonicalKey(it.isFilm) } ?: ranked.first().id

    companion object {
        fun normalizeTitle(value: String): String {
            val decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD)
                .replace(Regex("\\p{M}+"), "")
                .lowercase()
            return decomposed
                .replace("&", " and ")
                .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                .trim()
                .replace(Regex("\\s+"), " ")
        }
    }
}
