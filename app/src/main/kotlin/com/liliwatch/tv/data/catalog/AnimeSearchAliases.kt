package com.liliwatch.tv.data.catalog

import com.liliwatch.tv.data.metadata.normalizeAnimeTitle

private val animeSearchAliases = mapOf(
    "jjk" to "Jujutsu Kaisen",
    "dbz" to "Dragon Ball Z",
    "dbs" to "Dragon Ball Super",
    "aot" to "Attack on Titan",
    "snk" to "Attack on Titan",
    "mha" to "My Hero Academia",
    "bnha" to "My Hero Academia",
    "csm" to "Chainsaw Man",
    "hxh" to "Hunter x Hunter",
    "kny" to "Demon Slayer",
    "fmab" to "Fullmetal Alchemist: Brotherhood",
    "jjba" to "JoJo's Bizarre Adventure",
)

internal fun expandAnimeSearchAlias(query: String): String {
    val trimmed = query.trim()
    val key = normalizeAnimeTitle(trimmed).replace(" ", "")
    animeSearchAliases[key]?.let { return it }

    val words = trimmed.split(Regex("\\s+"), limit = 2)
    val firstWordKey = words.firstOrNull()
        ?.let(::normalizeAnimeTitle)
        ?.replace(" ", "")
    val expandedTitle = firstWordKey?.let(animeSearchAliases::get) ?: return trimmed
    return if (words.size > 1) "$expandedTitle ${words[1]}" else expandedTitle
}
