package com.darkflix.tv.desktop.ui

import com.darkflix.tv.domain.model.Season
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeasonNameTest {
    private fun season(number: Int, title: String) = Season(id = "s$number", number = number, title = title, episodes = emptyList())

    @Test
    fun `the number is not repeated in front of the arc`() {
        assertEquals("Saison 8 · Arc Water Seven", seasonName(season(8, "S08 - Arc Water Seven")).full)
        assertEquals("Saison 2 · Le retour", seasonName(season(2, "Saison 2 : Le retour")).full)
    }

    @Test
    fun `a title that only says the number adds nothing`() {
        assertNull(seasonName(season(1, "Saison 1")).arc)
        assertNull(seasonName(season(3, "Season 3")).arc)
        assertNull(seasonName(season(4, "  ")).arc)
    }

    @Test
    fun `another number than the season's own stays visible`() {
        assertEquals("S02 - Kai", seasonName(season(1, "S02 - Kai")).arc)
        assertEquals("Saga 3", seasonName(season(1, "Saga 3")).arc)
        assertEquals("Shippuden", seasonName(season(2, "Shippuden")).arc)
    }

    @Test
    fun `season zero holds the specials`() {
        assertEquals("OAV", seasonName(season(0, "OAV")).arc)
    }
}
