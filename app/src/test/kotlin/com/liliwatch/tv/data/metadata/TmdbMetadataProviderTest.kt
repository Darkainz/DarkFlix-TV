package com.liliwatch.tv.data.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbMetadataProviderTest {
    @Test
    fun matchesOnlyExactNormalizedAnimeTitles() {
        val blackClover = TmdbTvShow(
            id = 1,
            name = "Black Clover",
            originalName = "ブラッククローバー",
        )
        val blackTorch = TmdbTvShow(
            id = 2,
            name = "Black Torch",
        )

        assertEquals(
            blackTorch,
            matchTmdbTvShow(setOf("black torch"), listOf(blackClover, blackTorch)),
        )
        assertNull(matchTmdbTvShow(setOf("black torch"), listOf(blackClover)))
    }

    @Test
    fun parsesOnlyEpisodesWithValidStillPaths() {
        val images = parseTmdbEpisodeImages(
            """
            {
              "episodes": [
                {"episode_number": 1, "still_path": "/episode-one.jpg"},
                {"episode_number": 2, "still_path": null},
                {"episode_number": 3, "still_path": "https://invalid.example/fake.jpg"}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(
            mapOf(1 to "https://image.tmdb.org/t/p/w500/episode-one.jpg"),
            images,
        )
    }
}
