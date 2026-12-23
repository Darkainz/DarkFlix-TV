package com.darkflix.tv.providers.cinemeta

import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemetaMapperTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    private fun meta(body: String): CinemetaMeta = json.decodeFromString(CinemetaMeta.serializer(), body)

    @Test
    fun `a catalogue film keeps its ids, French title and English synopsis`() {
        val media = CinemetaMapper.toMedia(
            meta(
                """{"id":"tt15239678","imdb_id":"tt15239678","type":"movie","name":"Dune: Part Two",
                "releaseInfo":"2024","moviedb_id":693134,"genres":["Science Fiction","Sci-Fi","Adventure"],
                "imdbRating":"8.5","runtime":"166 min","description":"Paul Atreides unites with the Fremen.",
                "poster":"https://images.metahub.space/poster/small/tt15239678/img",
                "background":"https://images.metahub.space/background/medium/tt15239678/img",
                "cast":["Timothée Chalamet","Zendaya"],"country":"United States"}""",
            ),
            frenchTitle = "Dune : Deuxième partie",
        )!!

        assertEquals("tmdb:movie:693134", media.id)
        assertEquals("Dune : Deuxième partie", media.title)
        assertEquals(listOf("Dune: Part Two"), media.alternativeTitles)
        assertEquals(MediaType.MOVIE, media.type)
        assertTrue(media.isFilm)
        assertEquals("693134", media.externalIds.tmdbId)
        assertEquals("tt15239678", media.externalIds.imdbId)
        assertEquals("en", media.synopsisLanguage)
        assertEquals(listOf("Science-fiction", "Aventure"), media.genres)
        assertEquals(2024, media.releaseYear)
        assertEquals(166, media.runtimeMinutes)
        assertEquals(8.5, media.rating!!, 0.0001)
        assertEquals("https://images.metahub.space/poster/medium/tt15239678/img", media.posterUrl)
        assertEquals(listOf("Timothée Chalamet", "Zendaya"), media.cast.map { it.name })
        assertEquals(listOf(ProviderRef("cinemeta", "tt15239678", locator = "movie")), media.sources)
    }

    @Test
    fun `without a French title the English one is kept and not repeated`() {
        val media = CinemetaMapper.toMedia(meta("""{"id":"tt1160419","type":"movie","name":"Dune","year":"2021"}"""))!!

        assertEquals("Dune", media.title)
        assertTrue(media.alternativeTitles.isEmpty())
        assertNull(media.synopsisLanguage)
        // Search results carry no TMDB id: the IMDb id names the title.
        assertEquals("imdb:tt1160419", media.id)
    }

    @Test
    fun `preferred title falls back on blank French names`() {
        assertEquals("Le Trône de fer", CinemetaMapper.preferredTitle(" Le Trône de fer ", "Game of Thrones"))
        assertEquals("Game of Thrones", CinemetaMapper.preferredTitle("  ", "Game of Thrones"))
        assertEquals("Game of Thrones", CinemetaMapper.preferredTitle(null, "Game of Thrones"))
    }

    @Test
    fun `kinds follow the same rules as TMDB`() {
        assertEquals(MediaType.ANIME, CinemetaMapper.mediaType("series", listOf("Animation"), "Japan, United States"))
        assertEquals(MediaType.CARTOON, CinemetaMapper.mediaType("movie", listOf("Animation", "Comedy"), "France"))
        assertEquals(MediaType.DOCUMENTARY, CinemetaMapper.mediaType("movie", listOf("Documentary"), null))
        assertEquals(MediaType.SERIES, CinemetaMapper.mediaType("series", listOf("Drama"), "Japan"))
        assertEquals(MediaType.MOVIE, CinemetaMapper.mediaType("movie", emptyList(), null))
    }

    @Test
    fun `a series gets its seasons from the videos, specials left out`() {
        val media = CinemetaMapper.toMedia(
            meta(
                """{"id":"tt0944947","type":"series","name":"Game of Thrones","year":"2011–2019","moviedb_id":"1399",
                "videos":[
                  {"id":"tt0944947:0:1","season":0,"episode":1,"name":"Making of"},
                  {"id":"tt0944947:1:2","season":1,"episode":2,"name":"The Kingsroad","overview":"Bran's fate.","thumbnail":"https://x/2.jpg"},
                  {"id":"tt0944947:1:1","season":1,"episode":1,"name":"Winter Is Coming"},
                  {"id":"tt0944947:1:1","season":1,"episode":1,"name":"Duplicate"},
                  {"id":"tt0944947:2:1","season":2,"number":1,"title":"The North Remembers"}
                ]}""",
            ),
            withSeasons = true,
        )!!

        assertEquals("tmdb:tv:1399", media.id)
        assertFalse(media.isFilm)
        assertEquals(2011, media.releaseYear)
        assertEquals(listOf(1, 2), media.seasons.map { it.number })
        val first = media.seasons.first()
        assertEquals("cinemeta", first.providerId)
        assertEquals(1, first.sourceSeasonNumber)
        assertEquals(listOf("Winter Is Coming", "The Kingsroad"), first.episodes.map { it.title })
        assertEquals("Bran's fate.", first.episodes[1].summary)
        assertEquals("https://x/2.jpg", first.episodes[1].posterUrl)
        assertEquals("tmdb:tv:1399:s1:e2", first.episodes[1].id)
        assertEquals("The North Remembers", media.seasons[1].episodes.single().title)
    }

    @Test
    fun `lists carry no seasons and broken entries are dropped`() {
        val series = CinemetaMapper.toMedia(meta("""{"id":"tt1","type":"series","name":"X","videos":[{"season":1,"episode":1}]}"""))!!
        assertTrue(series.seasons.isEmpty())
        assertNull(CinemetaMapper.toMedia(meta("""{"id":"not-imdb","type":"movie","name":"X"}""")))
        assertNull(CinemetaMapper.toMedia(meta("""{"id":"tt2","type":"channel","name":"X"}""")))
        assertNull(CinemetaMapper.toMedia(meta("""{"id":"tt3","type":"movie","name":"  "}""")))
    }

    @Test
    fun `runtime reads hours and minutes, insecure images are refused`() {
        val media = CinemetaMapper.toMedia(
            meta("""{"id":"tt4","type":"movie","name":"Long","runtime":"2h 10min","poster":"http://insecure/p.jpg"}"""),
        )!!
        assertEquals(130, media.runtimeMinutes)
        assertNull(media.posterUrl)
    }
}
