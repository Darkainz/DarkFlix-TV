package com.darkflix.tv.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbNumberingTest {
    private fun season(number: Int, source: Int? = null, tmdb: Int? = null, offset: Int = 0) =
        Season(id = "s", number = number, title = "S", episodes = emptyList(), sourceSeasonNumber = source,
            tmdbSeasonNumber = tmdb, tmdbEpisodeOffset = offset)

    @Test
    fun `the TMDB season wins, then the source's number, then the displayed one`() {
        assertEquals(2, season(1, source = 1, tmdb = 2).tmdbSeason())
        assertEquals(3, season(1, source = 3).tmdbSeason())
        assertEquals(4, season(4).tmdbSeason())
        assertNull((null as Season?).tmdbSeason())
    }

    @Test
    fun `episodes are shifted into the TMDB season`() {
        assertEquals(13, season(1, tmdb = 2, offset = 12).tmdbEpisode(1))
        assertEquals(5, season(1).tmdbEpisode(5))
        assertEquals(5, (null as Season?).tmdbEpisode(5))
        assertNull(season(1, offset = 12).tmdbEpisode(null))
    }
}
