package com.darkflix.tv.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbNumberingTest {
    private fun season(number: Int, source: Int? = null, ranges: List<TmdbEpisodeRange> = emptyList()) =
        Season(id = "s", number = number, title = "S", episodes = emptyList(), sourceSeasonNumber = source,
            tmdbEpisodeRanges = ranges)

    /** One Piece as anime catalogues number it: one run of episodes that TMDB splits into seasons. */
    private val onePiece = season(
        1,
        source = 1,
        ranges = listOf(
            TmdbEpisodeRange(1, 61, tmdbSeason = 1),
            TmdbEpisodeRange(62, 77, tmdbSeason = 2),
            TmdbEpisodeRange(1156, null, tmdbSeason = 23),
        ),
    )

    @Test
    fun `a continuous run lands in the TMDB season holding each episode`() {
        assertEquals(1, onePiece.tmdbSeasonOf(61))
        assertEquals(61, onePiece.tmdbEpisodeOf(61))
        assertEquals(2, onePiece.tmdbSeasonOf(62))
        assertEquals(62, onePiece.tmdbEpisodeOf(62))
        assertEquals(23, onePiece.tmdbSeasonOf(1200))
    }

    @Test
    fun `a later cour is shifted into its TMDB season`() {
        val secondCour = season(1, source = 1, ranges = listOf(TmdbEpisodeRange(1, 23, tmdbSeason = 1, episodeOffset = 24)))
        assertEquals(1, secondCour.tmdbSeasonOf(1))
        assertEquals(25, secondCour.tmdbEpisodeOf(1))
    }

    @Test
    fun `an episode no range covers has no TMDB place`() {
        assertNull(onePiece.tmdbSeasonOf(100))
        assertNull(onePiece.tmdbEpisodeOf(100))
        assertNull(onePiece.tmdbSeasonOf(null))
    }

    @Test
    fun `without ranges a season keeps its own numbering`() {
        assertEquals(3, season(1, source = 3).tmdbSeasonOf(5))
        assertEquals(4, season(4).tmdbSeasonOf(5))
        assertEquals(5, season(4).tmdbEpisodeOf(5))
        assertNull((null as Season?).tmdbSeasonOf(5))
        assertEquals(5, (null as Season?).tmdbEpisodeOf(5))
        assertNull(season(4).tmdbEpisodeOf(null))
    }
}
