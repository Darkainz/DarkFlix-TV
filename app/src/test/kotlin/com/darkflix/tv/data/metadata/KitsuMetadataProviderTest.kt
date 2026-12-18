package com.darkflix.tv.data.metadata

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class KitsuMetadataProviderTest {
    private fun providerAnswering(body: String) = KitsuMetadataProvider(
        OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/vnd.api+json".toMediaType()))
                    .build()
            },
        ).build(),
    )

    @Test
    fun aTitleKitsuHasNoValueForDoesNotFailTheWholeSearch() = runBlocking {
        // Kitsu answers "ja_jp": null for "Teen Titans: Trouble in Tokyo" in the page it returns for
        // "L'Attaque des Titans"; the other results of that page must still be read.
        val page = """
            {"data":[
              {"id":"7442","attributes":{"canonicalTitle":"Attack on Titan",
                "titles":{"en":"Attack on Titan","en_jp":"Shingeki no Kyojin","ja_jp":"進撃の巨人"},
                "abbreviatedTitles":["AoT"],"subtype":"TV","episodeCount":25,"startDate":"2013-04-07"}},
              {"id":"7944","attributes":{"canonicalTitle":"Teen Titans: Trouble in Tokyo",
                "titles":{"en":"Teen Titans: Trouble in Tokyo","en_jp":"Teen Titans: Trouble in Tokyo","ja_jp":null},
                "abbreviatedTitles":[null,"TTTT"],"subtype":"movie","startDate":"2006-09-15"}}
            ]}
        """.trimIndent()

        val results = providerAnswering(page).searchAll("L'Attaque des Titans")

        assertEquals(listOf("7442", "7944"), results.map { it.kitsuId })
        assertEquals(listOf("Shingeki no Kyojin", "進撃の巨人", "AoT"), results.first().alternativeTitles)
        assertEquals(listOf("TTTT"), results.last().alternativeTitles)
    }
}
