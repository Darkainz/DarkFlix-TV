package com.darkflix.tv.data.search

import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.providers.animesama.locateAbsoluteEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimeSeasonMarkerTest {
    @Test
    fun readsTheSeasonAnnouncedByATitle() {
        assertEquals(2, animeSeasonNumber("Sousou no Frieren 2nd Season"))
        assertEquals(3, animeSeasonNumber("Dr. Stone Season 3"))
        assertEquals(2, animeSeasonNumber("Kaguya-sama Saison 2"))
        assertEquals(2, animeSeasonNumber("Spy x Family Second Season"))
        assertEquals(12, animeSeasonNumber("Long Runner 12th Season"))
    }

    @Test
    fun aTitleWithoutAMarkerOrWithAnUnrelatedNumberAnnouncesNothing() {
        assertNull(animeSeasonNumber("Sousou no Frieren"))
        assertNull(animeSeasonNumber("Mob Psycho 100"))
        assertNull(animeSeasonNumber("Seasoning of Life"))
        assertNull(animeSeasonNumber("Season of Mist"))
    }

    @Test
    fun theMainTitleComesFirstThenTheOtherTitles() {
        assertEquals(2, firstAnimeSeasonNumber(listOf("Frieren", "Frieren Season 2", "Frieren Season 3")))
        assertNull(firstAnimeSeasonNumber(emptyList()))
    }

    @Test
    fun removesTheMarkerAndTheSeparatorsItLeavesBehind() {
        assertEquals("Sousou no Frieren", withoutAnimeSeasonMarker("Sousou no Frieren 2nd Season"))
        assertEquals("Frieren: Beyond Journey's End", withoutAnimeSeasonMarker("Frieren: Beyond Journey's End Season 2"))
        assertEquals("Frieren", withoutAnimeSeasonMarker("Frieren - Saison 2"))
        assertEquals("Frieren", withoutAnimeSeasonMarker("Frieren"))
    }

    @Test
    fun anAbsoluteEpisodeIsLocatedFromTheRangeInTheSeasonName() {
        fun saga(name: String, number: Int, type: String = "Série") = Season("s$number", number, name, emptyList(), contentType = type)
        val seasons = listOf(
            saga("Saga 1 East Blue [Episode 1 à 61]", 1),
            saga("Saga 2 Alabasta [Episode 62 à 143]", 2),
            saga("Saga 12 Elbaf [Episode 1156 à ...]", 12),
            saga("Films", 13, "Film"),
        )

        assertEquals(1 to 61, locateAbsoluteEpisode(seasons, 61)!!.let { it.first.number to it.second })
        assertEquals(2 to 1, locateAbsoluteEpisode(seasons, 62)!!.let { it.first.number to it.second })
        assertEquals(12 to 45, locateAbsoluteEpisode(seasons, 1200)!!.let { it.first.number to it.second })
        assertNull(locateAbsoluteEpisode(seasons, 500))
        assertNull(locateAbsoluteEpisode(listOf(saga("Saison 1", 1)), 5))
    }
}
