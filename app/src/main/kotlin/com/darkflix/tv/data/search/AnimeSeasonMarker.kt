package com.darkflix.tv.data.search

/**
 * Kitsu gives every season of a series its own title ("Sousou no Frieren 2nd Season"), while Anime-Sama holds
 * all the seasons on one page. These helpers read the season a title announces, and give the title without it,
 * so a later season can be tied to the page of its series.
 */
private val SEASON_MARKER = Regex(
    """(?<![\p{L}\d])(?:(\d{1,2})(?:st|nd|rd|th)\s+season|(?:season|saison)\s+(\d{1,2})|(second|third|fourth|fifth|sixth)\s+season)(?![\p{L}\d])""",
    RegexOption.IGNORE_CASE,
)

private val ORDINALS = mapOf("second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6)

/** The season number a title announces ("2nd Season", "Season 2", "Saison 2", "Second Season"), or null. */
internal fun animeSeasonNumber(title: String): Int? {
    val match = SEASON_MARKER.find(title) ?: return null
    return match.groupValues[1].toIntOrNull()
        ?: match.groupValues[2].toIntOrNull()
        ?: ORDINALS[match.groupValues[3].lowercase()]
}

/** The first season number announced by [titles], the main title coming first. */
internal fun firstAnimeSeasonNumber(titles: List<String>): Int? =
    titles.firstNotNullOfOrNull { animeSeasonNumber(it) }

/** [title] without its season marker and the separators left behind ("Frieren: Season 2" gives "Frieren"). */
internal fun withoutAnimeSeasonMarker(title: String): String =
    title.replace(SEASON_MARKER, " ")
        .replace(Regex("""\s{2,}"""), " ")
        .replace(Regex("""[\s:\-–]+$"""), "")
        .trim()
