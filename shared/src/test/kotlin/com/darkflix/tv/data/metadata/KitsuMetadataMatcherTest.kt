package com.darkflix.tv.data.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class KitsuMetadataMatcherTest {
    @Test
    fun matchesCanonicalTitleAndPrefersMainTvEntryOverSameNamedOna() {
        val tv = metadata(id = "tv", title = "Jujutsu Kaisen", subtype = "TV", episodes = 24)
        val ona = metadata(id = "ona", title = "Jujutsu Kaisen", subtype = "ONA", episodes = 3)

        assertEquals(tv, matchKitsuMetadata("Jujutsu Kaisen", listOf(ona, tv)))
    }

    @Test
    fun doesNotMatchArtworkByOnlyOneSharedTitleWord() {
        val blackClover = metadata(
            id = "black-clover",
            title = "Black Clover",
            subtype = "TV",
            episodes = 170,
        )

        assertNull(matchKitsuMetadata("Black Torch", listOf(blackClover)))
    }

    @Test
    fun matchesExplicitSeasonNumberWithoutInventingOtherSeasonData() {
        val season2 = metadata(
            id = "s2",
            title = "Jujutsu Kaisen Season 2",
            subtype = "TV",
            episodes = 23,
        )
        val season3 = metadata(
            id = "s3",
            title = "Jujutsu Kaisen: Shimetsu Kaiyu Zenpen",
            subtype = "TV",
            episodes = 12,
        )

        assertEquals(
            season2,
            matchKitsuSeasonMetadata(
                animeTitle = "Jujutsu Kaisen",
                seasonNumber = 2,
                seasonTitle = "Saison 2",
                contentType = "Série",
                candidates = listOf(season2, season3),
            ),
        )
        assertNull(
            matchKitsuSeasonMetadata(
                animeTitle = "Jujutsu Kaisen",
                seasonNumber = 1,
                seasonTitle = "Saison 1",
                contentType = "Série",
                candidates = listOf(season2, season3),
            ),
        )
        assertEquals(
            season3,
            matchKitsuSeasonMetadata(
                animeTitle = "Jujutsu Kaisen",
                seasonNumber = 3,
                seasonTitle = "Saison 3",
                contentType = "Série",
                candidates = listOf(season3),
                directSeasonSearch = true,
            ),
        )
    }

    @Test
    fun movieMetadataIsMatchedByCatalogFilmNumber() {
        val movie = metadata(
            id = "movie",
            title = "Jujutsu Kaisen 0",
            subtype = "movie",
            episodes = 1,
        )

        assertEquals(
            movie,
            matchKitsuSeasonMetadata(
                animeTitle = "Jujutsu Kaisen",
                seasonNumber = null,
                seasonTitle = "Film 0",
                contentType = "Film",
                candidates = listOf(movie),
            ),
        )
    }

    @Test
    fun decodesKitsuPosterAndEpisodeThumbnailFields() {
        val json = Json { ignoreUnknownKeys = true }
        val anime = json.decodeFromString<KitsuPage>(
            """
            {"data":[{"id":"42765","attributes":{
              "canonicalTitle":"Jujutsu Kaisen",
              "startDate":"2024-01-06",
              "posterImage":{"large":"https://media.kitsu.app/anime/42765/poster.jpg"},
              "episodeCount":24,"subtype":"TV"
            }}]}
            """.trimIndent(),
        ).data.single()
        val episode = json.decodeFromString<KitsuEpisodePage>(
            """
            {"data":[{"attributes":{
              "number":1,
              "thumbnail":{"original":"https://media.kitsu.app/episodes/1.png"}
            }}]}
            """.trimIndent(),
        ).data.single()

        assertEquals("https://media.kitsu.app/anime/42765/poster.jpg", anime.attributes.posterImage?.large)
        assertEquals(2024, anime.attributes.startDate?.take(4)?.toInt())
        assertEquals(24, anime.attributes.episodeCount)
        assertEquals(1, episode.attributes.number)
        assertEquals("https://media.kitsu.app/episodes/1.png", episode.attributes.thumbnail?.original)
    }

    @Test
    fun normalizesAccentsPunctuationAndPreservesJapaneseVoicing() {
        assertEquals("ete my hero academia", normalizeAnimeTitle("Été: My Hero, Academia!"))
        assertEquals("shingeki no kyojin", normalizeAnimeTitle("Shingeki-no-Kyojin"))
        assertTrue(normalizeAnimeTitle("ガ") != normalizeAnimeTitle("カ"))
        assertEquals("saoirse", normalizeAnimeTitle("Saoirse"))
        assertEquals("o", normalizeAnimeTitle("Ọ̀"))
    }

    @Test
    fun matchesKnownAlternateTitlesAndAbbreviations() {
        val attackOnTitan = metadata(
            id = "aot",
            title = "Attack on Titan",
            subtype = "TV",
            episodes = 25,
        ).copy(alternativeTitles = listOf("Shingeki no Kyojin", "進撃の巨人", "AoT"))
        val demonSlayer = metadata(
            id = "demon-slayer",
            title = "Demon Slayer",
            subtype = "TV",
            episodes = 26,
        ).copy(alternativeTitles = listOf("Kimetsu no Yaiba"))

        assertEquals(
            attackOnTitan,
            matchKitsuMetadata("Shingeki no Kyojin", listOf(attackOnTitan)),
        )
        assertEquals(
            demonSlayer,
            matchKitsuMetadata("Kimetsu no Yaiba", listOf(demonSlayer)),
        )
        assertEquals("Jujutsu Kaisen", com.darkflix.tv.data.catalog.expandAnimeSearchAlias("JJK"))
    }

    @Test
    fun recognizesRequestedAnimeTitlesWithoutAssumingCatalogAvailability() {
        val onePiece = metadata("one-piece", "One Piece", "TV", 1100)
        val frieren = metadata(
            id = "frieren",
            title = "Frieren: Beyond Journey's End",
            subtype = "TV",
            episodes = 28,
        ).copy(alternativeTitles = listOf("Sousou no Frieren"))
        val myHero = metadata(
            id = "my-hero",
            title = "My Hero Academia",
            subtype = "TV",
            episodes = 13,
        ).copy(alternativeTitles = listOf("Boku no Hero Academia"))

        assertNotNull(matchKitsuMetadata("One Piece", listOf(onePiece)))
        assertNotNull(matchKitsuMetadata("Sousou no Frieren", listOf(frieren)))
        assertNotNull(matchKitsuMetadata("Boku no Hero Academia", listOf(myHero)))
    }

    @Test
    fun keepsEquallyScoredTitlesAsAmbiguousCandidates() {
        val first = metadata("first", "Blue Lock", "TV", 24)
        val second = metadata("second", "Blue Lock", "TV", 12)

        val matches = rankKitsuMetadata("Blue Lock", listOf(first, second))

        assertEquals(listOf(first, second), matches.map { it.metadata })
        assertTrue(matches.all { it.score == 100 })
    }

    private fun metadata(
        id: String,
        title: String,
        subtype: String,
        episodes: Int,
    ) = KitsuMetadata(
        kitsuId = id,
        title = title,
        alternativeTitles = emptyList(),
        synopsis = null,
        genres = emptyList(),
        subtype = subtype,
        episodeCount = episodes,
    )
}
