package com.darkflix.tv.provider

import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaMergerTest {
    private val priorities = mapOf("tmdb" to 100, "kitsu" to 80, "jellyfin" to 50, "anime-sama" to 20)
    private val merger = MediaMerger(priorityOf = { priorities[it] ?: 0 })

    private fun media(
        provider: String,
        title: String,
        type: MediaType = MediaType.MOVIE,
        year: Int? = null,
        ids: ExternalIds = ExternalIds(),
        poster: String? = null,
        alternatives: List<String> = emptyList(),
        runtimeMinutes: Int? = null,
    ) = Media(
        id = "$provider:$title",
        title = title,
        type = type,
        releaseYear = year,
        externalIds = ids,
        posterUrl = poster,
        runtimeMinutes = runtimeMinutes,
        alternativeTitles = alternatives,
        sources = listOf(ProviderRef(provider, title)),
    )

    @Test
    fun `same normalized title and year from two providers is merged with both sources`() {
        val merged = merger.merge(
            listOf(
                media("jellyfin", "Amélie", year = 2001),
                media("tmdb", "amelie", year = 2001, ids = ExternalIds(tmdbId = "194"), poster = "tmdb.jpg"),
            ),
        )

        assertEquals(1, merged.size)
        assertEquals(setOf("jellyfin", "tmdb"), merged.single().sources.map { it.providerId }.toSet())
        assertEquals("tmdb.jpg", merged.single().posterUrl)
        assertEquals("tmdb:movie:194", merged.single().id)
    }

    @Test
    fun `different years are different titles`() {
        val merged = merger.merge(listOf(media("tmdb", "Dune", year = 1984), media("jellyfin", "Dune", year = 2021)))
        assertEquals(2, merged.size)
    }

    @Test
    fun `unknown year on one side still merges`() {
        val merged = merger.merge(listOf(media("tmdb", "Dune", year = 2021), media("jellyfin", "Dune")))
        assertEquals(1, merged.size)
        assertEquals(2021, merged.single().releaseYear)
    }

    @Test
    fun `tmdb movie and tv ids with the same number are not merged`() {
        val merged = merger.merge(
            listOf(
                media("tmdb", "Alpha", MediaType.MOVIE, ids = ExternalIds(tmdbId = "42")),
                media("tmdb", "Beta", MediaType.SERIES, ids = ExternalIds(tmdbId = "42")),
            ),
        )
        assertEquals(2, merged.size)
    }

    @Test
    fun `conflicting ids of the same catalogue are never merged despite equal titles`() {
        val merged = merger.merge(
            listOf(
                media("tmdb", "The Office", MediaType.SERIES, ids = ExternalIds(tmdbId = "2316")),
                media("jellyfin", "The Office", MediaType.SERIES, ids = ExternalIds(tmdbId = "2996")),
            ),
        )
        assertEquals(2, merged.size)
    }

    @Test
    fun `shared kitsu id merges different titles and keeps the most specific type`() {
        val merged = merger.merge(
            listOf(
                media("tmdb", "Jujutsu Kaisen", MediaType.SERIES, ids = ExternalIds(tmdbId = "95479", kitsuId = "42765")),
                media("anime-sama", "JJK", MediaType.ANIME, ids = ExternalIds(kitsuId = "42765")),
            ),
        )
        assertEquals(1, merged.size)
        assertEquals(MediaType.ANIME, merged.single().type)
        assertEquals("Jujutsu Kaisen", merged.single().title)
        assertEquals(listOf("JJK"), merged.single().alternativeTitles)
    }

    @Test
    fun `alternative titles allow a match`() {
        val merged = merger.merge(
            listOf(
                media("kitsu", "Shingeki no Kyojin", MediaType.ANIME, alternatives = listOf("Attack on Titan")),
                media("tmdb", "Attack on Titan", MediaType.SERIES),
            ),
        )
        assertEquals(1, merged.size)
    }

    @Test
    fun `a movie never merges with a series of the same name`() {
        val merged = merger.merge(listOf(media("tmdb", "Fargo", MediaType.MOVIE), media("jellyfin", "Fargo", MediaType.SERIES)))
        assertEquals(2, merged.size)
    }

    @Test
    fun `normalization ignores accents case and punctuation`() {
        assertEquals("pokemon the movie", MediaMerger.normalizeTitle("Pokémon: The Movie!"))
        assertEquals("tom and jerry", MediaMerger.normalizeTitle("Tom & Jerry"))
    }

    @Test
    fun `unknown poster stays null`() {
        assertNull(merger.merge(listOf(media("tmdb", "X"), media("jellyfin", "X"))).single().posterUrl)
    }

    @Test
    fun `title-only record does not bridge conflicting tmdb ids`() {
        val merged = merger.merge(
            listOf(
                media("tmdb", "X", ids = ExternalIds(tmdbId = "1")),
                media("kitsu", "X"),
                media("jellyfin", "X", ids = ExternalIds(tmdbId = "2")),
            ),
        )

        assertEquals(2, merged.size)
    }

    @Test
    fun `runtime falls back to the next known provider value`() {
        val merged = merger.merge(
            listOf(
                media("tmdb", "X", poster = "tmdb.jpg"),
                media("jellyfin", "X", runtimeMinutes = 95),
            ),
        )

        assertEquals(95, merged.single().runtimeMinutes)
    }
}
