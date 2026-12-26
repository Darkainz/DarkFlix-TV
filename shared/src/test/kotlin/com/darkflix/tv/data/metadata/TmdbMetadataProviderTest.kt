package com.darkflix.tv.data.metadata

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbMetadataProviderTest {
    /** Answers from [answer] without touching the network and records every requested URL. */
    private class FakeTmdb(private val answer: (String) -> String?) {
        val urls = mutableListOf<String>()
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                val url = chain.request().url.toString()
                urls += url
                val body = answer(url)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (body == null) 404 else 200)
                    .message(if (body == null) "Not Found" else "OK")
                    .body((body ?: "").toResponseBody("application/json".toMediaType()))
                    .build()
            },
        ).build()
    }

    private fun search(name: String) = """{"results":[{"id":42,"name":"$name"}]}"""

    private fun season(vararg stills: Pair<Int, String?>) = stills.joinToString(
        prefix = """{"episodes":[""",
        postfix = "]}",
    ) { (number, path) ->
        """{"episode_number":$number,"still_path":${path?.let { "\"$it\"" }}}"""
    }

    @Test
    fun findsAShowThatOnlyTheFrenchSearchKnows() = runBlocking {
        val fake = FakeTmdb { url ->
            when {
                "search/tv" in url && "language=fr-FR" in url -> search("Mon Anime")
                "search/tv" in url -> """{"results":[]}"""
                "/tv/42/season/1" in url -> season(1 to "/still-one.jpg")
                else -> null
            }
        }
        val provider = TmdbMetadataProvider({ "token" }, fake.client)

        val images = provider.episodeThumbnails("Mon Anime", emptyList(), 1)

        assertEquals(mapOf(1 to "https://image.tmdb.org/t/p/w500/still-one.jpg"), images)
        assertEquals(true, fake.urls.first().contains("search/tv") && fake.urls.first().contains("language=fr-FR"))
    }

    @Test
    fun fallsBackToEnglishWhenTheFrenchSeasonHasNoStills() = runBlocking {
        val fake = FakeTmdb { url ->
            when {
                "search/tv" in url -> search("My Anime")
                "/tv/42/season/1" in url && "language=fr-FR" in url -> season(1 to null)
                "/tv/42/season/1" in url -> season(1 to "/english-still.jpg")
                else -> null
            }
        }
        val provider = TmdbMetadataProvider({ "token" }, fake.client)

        val images = provider.episodeThumbnails("My Anime", emptyList(), 1)

        assertEquals(mapOf(1 to "https://image.tmdb.org/t/p/w500/english-still.jpg"), images)
        val seasonLanguages = fake.urls.filter { "/season/1" in it }
            .map { it.substringAfter("language=") }
        assertEquals(listOf("fr-FR", "en-US"), seasonLanguages)
    }

    @Test
    fun doesNotAskEnglishWhenTheFrenchSeasonHasStills() = runBlocking {
        val fake = FakeTmdb { url ->
            when {
                "search/tv" in url -> search("My Anime")
                "/tv/42/season/1" in url -> season(1 to "/french-still.jpg")
                else -> null
            }
        }
        val provider = TmdbMetadataProvider({ "token" }, fake.client)

        provider.episodeThumbnails("My Anime", emptyList(), 1)

        assertEquals(1, fake.urls.count { "/season/1" in it })
        assertEquals(1, fake.urls.count { "search/tv" in it })
    }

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
