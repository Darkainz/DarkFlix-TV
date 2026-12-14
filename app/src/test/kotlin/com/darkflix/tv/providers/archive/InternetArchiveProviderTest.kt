package com.darkflix.tv.providers.archive

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ProviderSettingsStore
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InternetArchiveProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: InternetArchiveProvider
    private val requests = mutableListOf<RecordedRequest>()
    private var handler: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }

    private class NoSettings : ProviderSettingsStore {
        override val changes: StateFlow<Int> = MutableStateFlow(0)
        override fun isEnabled(info: ProviderInfo) = true
        override fun setEnabled(providerId: String, enabled: Boolean) = Unit
        override fun configValue(providerId: String, key: String): String? = null
        override fun setConfigValue(providerId: String, key: String, value: String?) = Unit
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return handler(request)
            }
        }
        server.start()
        val context = ProviderContext(OkHttpClient(), Json { ignoreUnknownKeys = true }, TwoLevelProviderCache(null), NoSettings())
        provider = InternetArchiveProvider(context, server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val searchBody = """
        {"response":{"numFound":3,"docs":[
          {"identifier":"nosferatu_1922","title":"Nosferatu","year":1922,
           "description":"<p>A <b>vampire</b> film &amp; classic.</p><br/>Second line","subject":["horror; silent","feature films"],
           "downloads":900,"collection":["feature_films","moviesandfilms"]},
          {"identifier":"popeye_cartoon","title":"Popeye","year":"1936","collection":["classic_cartoons"]},
          {"identifier":"midway","title":"The Battle of Midway","date":"1942-09-01","subject":"documentary","collection":"usgovfilms"},
          {"identifier":"notitle"}
        ]}}
    """.trimIndent()

    private fun success(result: ProviderResult<List<Media>>): List<Media> {
        assertTrue("expected success, got $result", result is ProviderResult.Success)
        return (result as ProviderResult.Success).value
    }

    @Test
    fun searchParsesTypesYearsAndSynopsis() = runTest {
        handler = { json(searchBody) }
        val items = success(provider.search("nosferatu"))
        assertEquals(listOf("ia:nosferatu_1922", "ia:popeye_cartoon", "ia:midway"), items.map { it.id })
        assertEquals(listOf(MediaType.MOVIE, MediaType.CARTOON, MediaType.DOCUMENTARY), items.map { it.type })
        assertEquals(listOf(1922, 1936, 1942), items.map { it.releaseYear })
        val first = items.first()
        assertEquals("A vampire film & classic.\n\nSecond line", first.synopsis)
        assertEquals(listOf("horror"), first.genres.take(1))
        assertEquals(server.url("/services/img/nosferatu_1922").toString(), first.posterUrl)
        assertEquals(listOf(ProviderRef("internet-archive", "nosferatu_1922")), first.sources)
    }

    @Test
    fun searchQueryIsSanitizedAndRestrictedToPublicDomain() = runTest {
        handler = { json(searchBody) }
        provider.search("star: (wars) OR \"x\"")
        val url = requests.single().requestUrl!!
        val q = url.queryParameter("q")!!
        assertTrue(q, q.contains("title:(star AND wars AND x)"))
        assertTrue(q, q.contains("mediatype:movies"))
        assertTrue(q, q.contains("licenseurl:*publicdomain*"))
        assertTrue(q, q.contains("collection:feature_films"))
        assertEquals("downloads desc", url.queryParameter("sort[]"))
    }

    @Test
    fun searchWithoutUsableTermsOrTypesDoesNoRequest() = runTest {
        assertTrue(success(provider.search("  ()  ")).isEmpty())
        assertTrue(success(provider.search("film", setOf(MediaType.SERIES, MediaType.ANIME))).isEmpty())
        assertEquals(0, requests.size)
    }

    @Test
    fun catalogUsesTheRightCollectionPerSection() = runTest {
        handler = { json(searchBody) }
        provider.catalog(CatalogSection.MOVIES)
        provider.catalog(CatalogSection.CARTOONS, page = 2)
        provider.catalog(CatalogSection.DOCUMENTARIES)
        val queries = requests.map { it.requestUrl!!.queryParameter("q")!! }
        assertTrue(queries[0].contains("collection:feature_films"))
        assertTrue(queries[1].contains("classic_cartoons"))
        assertEquals("2", requests[1].requestUrl!!.queryParameter("page"))
        assertTrue(queries[2].contains("subject:documentary"))
        assertTrue(success(provider.catalog(CatalogSection.SERIES)).isEmpty())
        assertTrue(success(provider.catalog(CatalogSection.ANIME)).isEmpty())
        assertEquals(3, requests.size)
    }

    @Test
    fun failuresAreReturnedNotThrown() = runTest {
        handler = { MockResponse().setResponseCode(503) }
        assertEquals(ProviderResult.Failure(ProviderError.Http(503)), provider.search("film"))
        handler = { MockResponse().setBody("<html>not json") }
        assertTrue((provider.search("film") as ProviderResult.Failure).error is ProviderError.Parsing)
        handler = { json("""{"unexpected":1}""") }
        assertTrue((provider.search("film") as ProviderResult.Failure).error is ProviderError.Parsing)
        server.shutdown()
        assertTrue((provider.search("film") as ProviderResult.Failure).error is ProviderError.Network)
    }

    private val metadataBody = """
        {"metadata":{"identifier":"nosferatu_1922","title":"Nosferatu","runtime":"1:34:30","date":"1922-03-04",
          "description":["Plain","&lt;3 &#233;"],"collection":["feature_films"]},
         "files":[
          {"name":"nosferatu_1922.mp4","format":"MPEG4","height":"480","source":"original"},
          {"name":"nosferatu_1922.ia.mp4","format":"h.264 IA","height":"480","source":"derivative"},
          {"name":"My Film 720.mp4","format":"HD MPEG4","height":"720","source":"derivative"},
          {"name":"low.mp4","format":"512Kb MPEG4","height":"240","source":"derivative"},
          {"name":"tiny.mp4","format":"MPEG4","height":"120","source":"derivative"},
          {"name":"nosferatu_1922.ogv","format":"Ogg Video","height":"360","source":"derivative"},
          {"name":"thumbs/a.jpg","format":"Thumbnail"},
          {"name":"sub.fr.srt","format":"SubRip"},
          {"name":"sub.vtt","format":"WebVTT"},
          {"name":"readme.txt","format":"Text"}
         ]}
    """.trimIndent()

    @Test
    fun detailsReadsRuntimeAndCleansDescription() = runTest {
        handler = { json(metadataBody) }
        val result = provider.details(ProviderRef("internet-archive", "nosferatu_1922"))
        val media = (result as ProviderResult.Success).value
        assertEquals(95, media.runtimeMinutes)
        assertEquals(1922, media.releaseYear)
        assertEquals("Plain\n\n<3 é", media.synopsis)
        assertEquals("/metadata/nosferatu_1922", requests.single().path)
    }

    @Test
    fun unknownIdentifierIsNotFound() = runTest {
        handler = { json("{}") }
        val result = provider.details(ProviderRef("internet-archive", "nope"))
        assertTrue((result as ProviderResult.Failure).error is ProviderError.NotFound)
    }

    private fun request(ref: ProviderRef?) = StreamRequest(
        media = Media(id = "x", title = "Nosferatu", type = MediaType.MOVIE),
        ref = ref,
    )

    @Test
    fun streamsPickUpToThreeMp4VariantsBestFirst() = runTest {
        handler = { json(metadataBody) }
        val sources = (provider.streams(request(ProviderRef("internet-archive", "nosferatu_1922"))) as ProviderResult.Success).value
        assertEquals(3, sources.size)
        assertEquals(listOf("720p", "480p", "240p"), sources.map { it.qualityLabel })
        assertTrue(sources.all { it.kind == StreamKind.PROGRESSIVE && it.providerId == "internet-archive" })
        assertTrue(sources[0].url.endsWith("/download/nosferatu_1922/My%20Film%20720.mp4"))
        // h.264 derivative wins over the original MPEG4 at the same height
        assertTrue(sources[1].url.endsWith("/download/nosferatu_1922/nosferatu_1922.ia.mp4"))
        assertEquals("nosferatu_1922/My Film 720.mp4", sources[0].id)
    }

    @Test
    fun streamsCarryEverySubtitleFile() = runTest {
        handler = { json(metadataBody) }
        val sources = (provider.streams(request(ProviderRef("internet-archive", "nosferatu_1922"))) as ProviderResult.Success).value
        val subs = sources.first().subtitles
        assertEquals(2, subs.size)
        assertEquals("application/x-subrip", subs[0].mimeType)
        assertEquals("fr", subs[0].language)
        assertEquals("Français", subs[0].label)
        assertEquals("text/vtt", subs[1].mimeType)
        assertEquals("und", subs[1].language)
    }

    @Test
    fun streamsForForeignItemsReturnEmptyWithoutNetwork() = runTest {
        assertEquals(ProviderResult.Success(emptyList<Any>()), provider.streams(request(null)))
        assertEquals(
            ProviderResult.Success(emptyList<Any>()),
            provider.streams(request(ProviderRef("tmdb", "603"))),
        )
        assertEquals(0, requests.size)
    }

    @Test
    fun darkItemHasNoStreams() = runTest {
        handler = { json("""{"is_dark":true,"metadata":{"title":"x"},"files":[{"name":"a.mp4","format":"MPEG4"}]}""") }
        val result = provider.streams(request(ProviderRef("internet-archive", "x")))
        assertEquals(ProviderResult.Success(emptyList<Any>()), result)
    }

    @Test
    fun parsingHelpers() {
        assertEquals(21, parseRuntimeMinutes("20:33"))
        assertEquals(90, parseRuntimeMinutes("5400.2"))
        assertEquals(93, parseRuntimeMinutes("93 minutes"))
        assertNull(parseRuntimeMinutes("n/a"))
        assertEquals("a\n\nb", stripHtml("<div>a</div><div></div><div>b</div>"))
    }
}
