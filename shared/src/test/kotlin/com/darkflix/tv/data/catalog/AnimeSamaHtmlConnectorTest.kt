package com.darkflix.tv.data.catalog

import kotlinx.coroutines.test.runTest
import com.darkflix.tv.domain.model.catalogVersionOption
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AnimeSamaHtmlConnectorTest {
    @Test
    fun searchSkipsQueriesShorterThanTwoCharacters() = runTest {
        val connector = AnimeSamaHtmlConnector()

        assertTrue(connector.search("a").isEmpty())
        assertTrue(connector.search("  ").isEmpty())
    }

    @Test
    fun seasonLinkIsNullWhenCatalogHasNoSeasonLink() {
        val document = Jsoup.parse("<html><body><a href='/catalogue/one-piece/scan/'>Scan</a></body></html>", BASE_URL)

        assertNull(findFirstCatalogSeason(document, "one-piece", "$BASE_URL/catalogue/one-piece/"))
    }

    @Test
    fun seasonComesFromCatalogAndSkipsScans() {
        val document = Jsoup.parse(
            """
            <html><body>
              <a href="/catalogue/one-piece/scan/">Scan</a>
              <a href="/catalogue/one-piece/saison2/vostfr/">Saison 2</a>
            </body></html>
            """.trimIndent(),
            BASE_URL,
        )

        val season = findFirstCatalogSeason(document, "one-piece", "$BASE_URL/catalogue/one-piece/")

        assertEquals("$BASE_URL/catalogue/one-piece/saison2/vostfr/", season?.url)
        assertEquals("Saison 2", season?.name)
        assertEquals("VOSTFR", season?.language)
    }

    @Test
    fun parsesOnlyDeclaredSeasonsAndPreservesMissingSeasonNumbers() {
        val document = Jsoup.parse(
            """
            <script>
              panneauAnime("Film 0", "film/vostfr");
              panneauAnime("Saison 3", "saison3/vostfr");
              panneauAnime("Scans couleur", "scan/vostfr");
              panneauAnime("Saison 2", "saison2/vostfr");
            </script>
            """.trimIndent(),
            "$BASE_URL/catalogue/jujutsu-kaisen/",
        )

        val seasons = orderAnimeSamaSeasons(
            parseAnimeSamaCatalogSeasons(
                document,
                "jujutsu-kaisen",
                "$BASE_URL/catalogue/jujutsu-kaisen/",
            ),
        )

        assertEquals(listOf("Saison 2", "Saison 3", "Film 0"), seasons.map { it.name })
        assertEquals(listOf(2, 3, null), seasons.map { it.seasonNumber })
        assertEquals(listOf("Série", "Série", "Film"), seasons.map { it.contentType })
    }

    @Test
    fun episodeParserSkipsEmptySlotsAndKeepsCatalogEpisodeNumbers() {
        val episodes = parseAnimeSamaEpisodeReferences(
            """"lien:episode-1", "", "lien:episode-3", "not-a-catalogue-reference"""",
        )

        assertEquals(listOf(1, 3), episodes.map { it.number })
        assertEquals(listOf("lien:episode-1", "lien:episode-3"), episodes.map { it.reference })
    }

    @Test
    fun parsesRealCatalogEpisodeReferencesFromSeasonHtml() {
        val episodes = parseAnimeSamaEpisodeReferencesFromHtml(
            """<script>var eps1 = ["lien:episode-1", "", "not-an-episode"];</script>""",
        )

        assertEquals(listOf(1), episodes.map { it.number })
        assertEquals("lien:episode-1", episodes.single().reference)
    }

    @Test
    fun parsesSeasonDeclaredByCatalogScriptAndIgnoresScanPanels() {
        val document = Jsoup.parse(
            """
            <script>
              panneauAnime("nom", "url");
              panneauAnime("Scans couleur", "scan/vf");
              panneauAnime("Saga 1 East Blue", "saison1/vostfr");
            </script>
            """.trimIndent(),
            "$BASE_URL/catalogue/one-piece/",
        )

        val season = findFirstCatalogSeason(
            document,
            "one-piece",
            "$BASE_URL/catalogue/one-piece/",
        )

        assertEquals("Saga 1 East Blue", season?.name)
        assertEquals("$BASE_URL/catalogue/one-piece/saison1/vostfr/", season?.url)
    }

    @Test
    fun languageOptionsUseOnlyLinksPresentOnTheSeasonPage() {
        val seasonUrl = "$BASE_URL/catalogue/one-piece/saison1/vostfr/"
        val document = Jsoup.parse(
            """
            <div class="ct-langues">
              <a href="../vostfr"><span>VOSTFR</span></a>
              <a href="../vf"><span>VF</span></a>
              <a href="../vf2"><span>VF2</span></a>
            </div>
            """.trimIndent(),
            seasonUrl,
        )

        assertEquals(
            mapOf(
                "VOSTFR" to "$BASE_URL/catalogue/one-piece/saison1/vostfr/",
                "VF" to "$BASE_URL/catalogue/one-piece/saison1/vf/",
            ),
            parseAnimeSamaLanguageUrls(document),
        )
    }

    @Test
    fun seasonOptionsExcludeScansAndResolveAgainstTheActualVersionPage() {
        val seasonUrl = "$BASE_URL/catalogue/one-piece/saison1/vostfr/"
        val document = Jsoup.parse(
            """
            <select aria-label="Changer de saison">
              <option value="/catalogue/one-piece/saison1/vostfr/">Saga 1 East Blue</option>
              <option value="/catalogue/one-piece/scan/vf/">Scans (couleur)</option>
              <option value="/catalogue/one-piece/film/vostfr/">Films</option>
            </select>
            """.trimIndent(),
            seasonUrl,
        )

        val seasons = parseAnimeSamaSeasonOptions(document)

        assertEquals(2, seasons.size)
        assertEquals("Série", seasons[0].contentType)
        assertEquals("Film", seasons[1].contentType)
        assertEquals("$BASE_URL/catalogue/one-piece/saison1/vostfr/", seasons[0].url)
    }

    @Test
    fun languageFilteringDoesNotKeepCatalogFallbackSeasons() {
        val seasons = listOf(
            AnimeSamaSeason("Saga 1", "$BASE_URL/catalogue/one-piece/saison1/vostfr/", "VOSTFR"),
            AnimeSamaSeason("Saga 2", "$BASE_URL/catalogue/one-piece/saison2/vf/", "VF"),
        )

        assertEquals(
            listOf(seasons[1]),
            filterAnimeSamaSeasonsForLanguage(seasons, "VF"),
        )
    }

    @Test
    fun parsesSearchResultsFromCurrentAnimeSamaMarkup() {
        val html = """
            <a href="https://anime-sama.tv/catalogue/one-piece/" class="asn-search-result">
              <img src="https://cdn.jsdelivr.net/gh/Anime-Sama/IMG@img/contenu/thumb/one-piece.webp" />
              <div><h3 class="asn-search-result-title"><mark>One Piece</mark></h3></div>
            </a>
        """.trimIndent()

        val entries = parseAnimeSamaSearchResults(
            html = html,
            baseUrl = "https://anime-sama.tv",
        )

        assertEquals(1, entries.size)
        assertEquals("one-piece", entries.single().slug)
        assertEquals("One Piece", entries.single().title)
        assertEquals("https://anime-sama.tv/catalogue/one-piece/", entries.single().detailUrl)
    }

    @Test
    fun keepsTheOtherNamesListedUnderAFrenchHeading() {
        val html = """
            <a href="https://anime-sama.tv/catalogue/les-carnets-de-lapothicaire" class="asn-search-result">
              <div class="asn-search-result-content">
                <h3 class="asn-search-result-title">Les Carnets de l&#039;Apothicaire </h3>
                <p class="asn-search-meta">Anime · Scans · 2023</p>
                <p class="asn-search-result-subtitle">The Apothecary Diaries, Kusuriya no Hitorigoto, Apothecary&#039;s Soliloquy</p>
              </div>
            </a>
            <a class="asn-search-tout" href="https://anime-sama.tv/catalogue/?search=kusuriya">Voir tous les résultats</a>
        """.trimIndent()

        val entry = parseAnimeSamaSearchResults(html, BASE_URL).single()

        assertEquals("Les Carnets de l'Apothicaire", entry.title)
        assertEquals(
            listOf("The Apothecary Diaries", "Kusuriya no Hitorigoto", "Apothecary's Soliloquy"),
            entry.alternativeTitles,
        )
    }

    @Test
    fun canonicalizesAnimeSamaSearchUrlsWithoutTrailingSlash() {
        val entries = parseAnimeSamaSearchResults(
            html = """
                <a href="https://anime-sama.tv/catalogue/blue-lock" class="asn-search-result">
                  <div><h3 class="asn-search-result-title"><mark>Blue Lock</mark></h3></div>
                </a>
            """.trimIndent(),
            baseUrl = BASE_URL,
        )

        assertEquals("https://anime-sama.tv/catalogue/blue-lock/", entries.single().detailUrl)
    }

    @Test
    fun canonicalizesOfficialAnimeSamaAliasesAndRejectsUntrustedHosts() {
        assertEquals(
            "$BASE_URL/catalogue/blue-lock/",
            normalizeAnimeSamaDetailUrl(
                "https://anime-sama.org/catalogue/blue-lock",
                "blue-lock",
            ),
        )
        assertTrue(isAnimeSamaSiteUrl("https://www.anime-sama.org/catalogue/blue-lock/"))
        assertFalse(isAnimeSamaSiteUrl("http://anime-sama.org/catalogue/blue-lock/"))
        assertFalse(isAnimeSamaSiteUrl("https://anime-sama.org.evil/catalogue/blue-lock/"))
        assertFalse(isAnimeSamaSiteUrl("https://anime-sama.org:8443/catalogue/blue-lock/"))
        assertFalse(isAnimeSamaSiteUrl("https://user@anime-sama.tv/catalogue/blue-lock/"))
        assertNull(normalizeAnimeSamaDetailUrl("https://evil.example/catalogue/blue-lock", "blue-lock"))
    }

    @Test
    fun searchCanonicalizesOfficialAliasLinksToTheActiveCatalogHost() {
        val entries = parseAnimeSamaSearchResults(
            html = """
                <a href="https://anime-sama.org/catalogue/blue-lock/">
                  <h3>Blue Lock</h3>
                </a>
            """.trimIndent(),
            baseUrl = "https://anime-sama.org",
        )

        assertEquals("$BASE_URL/catalogue/blue-lock/", entries.single().detailUrl)
    }

    @Test
    fun seasonLanguageAndOptionLinksAreCanonicalizedAndForeignHostsDropped() {
        val document = Jsoup.parse(
            """
            <html><body>
              <a href="https://anime-sama.si/catalogue/one-piece/saison1/vostfr/">Saison 1</a>
              <a href="https://evil.example/catalogue/one-piece/saison2/vostfr/">Saison 2</a>
              <div class="ct-langues">
                <a href="https://www.anime-sama.to/catalogue/one-piece/saison1/vf/"><span>VF</span></a>
                <a href="https://evil.example/catalogue/one-piece/saison1/vf1/"><span>VF1</span></a>
              </div>
              <select class="ct-select-saison">
                <option value="https://anime-sama.org/catalogue/one-piece/saison3/vostfr/">Saison 3</option>
                <option value="https://evil.example/catalogue/one-piece/saison4/vostfr/">Saison 4</option>
              </select>
            </body></html>
            """.trimIndent(),
            "https://anime-sama.si/catalogue/one-piece/",
        )

        assertEquals(
            listOf("$BASE_URL/catalogue/one-piece/saison1/vostfr/", "$BASE_URL/catalogue/one-piece/saison1/vf/"),
            parseAnimeSamaCatalogSeasons(document, "one-piece", "https://anime-sama.si/catalogue/one-piece/").map { it.url },
        )
        assertEquals(
            mapOf("VF" to "$BASE_URL/catalogue/one-piece/saison1/vf/"),
            parseAnimeSamaLanguageUrls(document),
        )
        assertEquals(
            listOf("$BASE_URL/catalogue/one-piece/saison3/vostfr/"),
            parseAnimeSamaSeasonOptions(document).map { it.url },
        )
    }

    @Test
    fun searchTitleFilteringPreservesUnicodeAndRomajiTitles() {
        val entries = parseAnimeSamaSearchResults(
            html = """
                <a href="/catalogue/shingeki-no-kyojin/">
                  <h3>Shingeki no Kyojin</h3>
                </a>
            """.trimIndent(),
            baseUrl = BASE_URL,
        )

        assertEquals("shingeki-no-kyojin", entries.single().slug)

        val japaneseEntries = parseAnimeSamaSearchResults(
            html = """
                <a href="/catalogue/shingeki-no-kyojin/">
                  <h3>進撃の巨人</h3>
                </a>
            """.trimIndent(),
            baseUrl = BASE_URL,
        )
        assertEquals("shingeki-no-kyojin", japaneseEntries.single().slug)
    }

    @Test
    fun resolvesDeclaredSeasonsFromCatalogUrlsWithoutTrailingSlash() {
        val document = Jsoup.parse(
            """<script>
                panneauAnime("Saison 1", "saison1/vostfr");
                panneauAnime("Saison 2", "saison2/vostfr");
              </script>""".trimIndent(),
            "$BASE_URL/catalogue/one-piece",
        )

        val seasons = parseAnimeSamaCatalogSeasons(
            document,
            "one-piece",
            "$BASE_URL/catalogue/one-piece",
        )

        assertEquals(
            listOf(
                "$BASE_URL/catalogue/one-piece/saison1/vostfr/",
                "$BASE_URL/catalogue/one-piece/saison2/vostfr/",
            ),
            seasons.map { it.url },
        )
    }

    @Test
    fun searchVerificationChecksLaterSeasonsWhenFirstHasNoEpisodes() = runTest {
        val seasons = listOf(
            AnimeSamaSeason("Saison 1", "$BASE_URL/catalogue/blue-lock/saison1/vostfr/", seasonNumber = 1),
            AnimeSamaSeason("Saison 2", "$BASE_URL/catalogue/blue-lock/saison2/vostfr/", seasonNumber = 2),
        )
        val laterSeasonHtml = """<script>var eps1 = ["lien:episode-1"];</script>"""

        val hasEpisodes = hasEpisodeReferencesInAnySeason(
            seasons = seasons,
            firstSeasonHtml = """<script>var eps1 = ["", ""];</script>""",
            loadSeasonHtml = { laterSeasonHtml },
        )

        assertTrue(hasEpisodes)
    }

    @Test
    fun versionOptionsNormalizeKnownVersionsAndRejectOthers() {
        assertEquals("VF", catalogVersionOption("vf2"))
        assertEquals("VF", catalogVersionOption(" VF1 "))
        assertEquals("VOSTFR", catalogVersionOption("Vostfr"))
        listOf("VA", "VJ", "VAR", "VKR", "VCN", "VQC").forEach { version ->
            assertEquals(version, catalogVersionOption(version.lowercase()))
        }
        assertNull(catalogVersionOption("VX"))
        assertNull(catalogVersionOption(""))
    }

    @Test
    fun expandsCommonAnimeAbbreviationsBeforeSearch() {
        assertEquals("Jujutsu Kaisen", expandAnimeSearchAlias("JJK"))
        assertEquals("Dragon Ball Z", expandAnimeSearchAlias("dbz"))
        assertEquals("Attack on Titan", expandAnimeSearchAlias("A.O.T"))
        assertEquals("Jujutsu Kaisen Season 2", expandAnimeSearchAlias("JJK Season 2"))
        assertEquals("some unknown title", expandAnimeSearchAlias("some unknown title"))
    }

    @Test
    fun findsAndVerifiesAnAnimeFromItsHyphenatedSlug() = runTest {
        val requests = mutableListOf<String>()
        val connector = connectorAnswering { path ->
            requests += path
            if (path.endsWith("/saison1/vostfr/")) {
                200 to """<script>var eps1 = ["lien:episode-1"];</script>"""
            } else {
                200 to """
                    <html><head>
                      <title>Beast Tamer | Anime-Sama - Catalogue</title>
                      <meta property="og:title" content="Beast Tamer | Anime-Sama">
                      <meta property="og:image" content="https://images.example/beast-tamer.jpg">
                      <meta name="description" content="Beast Tamer synopsis">
                    </head><body>
                      <script>panneauAnime("Saison 1", "saison1/vostfr");</script>
                    </body></html>
                """.trimIndent()
            }
        }

        val match = connector.findBySlug("beast-tamer")

        assertEquals("beast-tamer", match?.entry?.slug)
        assertEquals("Beast Tamer", match?.entry?.title)
        assertEquals("$BASE_URL/catalogue/beast-tamer/", match?.entry?.detailUrl)
        assertEquals(true, match?.details?.hasCatalogEpisodes)
        assertEquals(listOf("/catalogue/beast-tamer/", "/catalogue/beast-tamer/saison1/vostfr/"), requests)
    }

    @Test
    fun aSlugWithoutAPageOrWithoutEpisodesIsNotAMatch() = runTest {
        val missing = connectorAnswering { 404 to "not found" }
        assertNull(missing.findBySlug("does-not-exist"))

        val withoutEpisodes = connectorAnswering { path ->
            if (path.endsWith("/saison1/vostfr/")) {
                200 to """<script>var eps1 = [""];</script>"""
            } else {
                200 to """<meta property="og:title" content="Empty | Anime-Sama"><script>panneauAnime("Saison 1", "saison1/vostfr");</script>"""
            }
        }
        assertNull(withoutEpisodes.findBySlug("empty"))
    }

    @Test
    fun aServerErrorWhileLookingUpASlugIsNotReportedAsAMissingPage() = runTest {
        val connector = connectorAnswering { 503 to "down" }

        val failure = runCatching { connector.findBySlug("beast-tamer") }.exceptionOrNull()

        assertTrue(failure is AnimeSamaHttpException)
    }

    @Test
    fun rejectsInvalidDirectSlugsBeforeMakingARequest() = runTest {
        val requests = AtomicInteger()
        val connector = connectorAnswering {
            requests.incrementAndGet()
            200 to "<html/>"
        }

        assertNull(connector.findBySlug("../beast-tamer"))
        assertNull(connector.findBySlug("beast tamer"))
        assertNull(connector.findBySlug(""))
        assertEquals(0, requests.get())
    }

    @Test
    fun ignoresCommentedTemplateSeasonDeclarations() {
        val document = Jsoup.parse(
            """
            <script>
              /* panneauAnime("nom", "saison1/vostfr"); */
              // panneauAnime("Ancienne", "saison9/vostfr");
              panneauAnime("Saison 1", "saison1/vostfr");
              var url = "https://x.example/a//b"; panneauAnime("Saison 2", "saison2/vostfr");
            </script>
            """.trimIndent(),
            "$BASE_URL/catalogue/solo-leveling/",
        )

        val seasons = parseAnimeSamaCatalogSeasons(document, "solo-leveling", "$BASE_URL/catalogue/solo-leveling/")

        assertEquals(listOf("Saison 1", "Saison 2"), seasons.map { it.name })
    }

    @Test
    fun seasonUrlsGetOneCanonicalFormAndOnlyCatalogueSeasonRoutesPass() {
        assertEquals(
            "$BASE_URL/catalogue/one-piece/saison1/vostfr/",
            normalizeAnimeSamaSeasonLanguageUrl("https://www.anime-sama.org/catalogue/one-piece/saison1/vostfr"),
        )
        assertEquals(
            "$BASE_URL/catalogue/one-piece/film/vf2/",
            normalizeAnimeSamaSeasonLanguageUrl("$BASE_URL/catalogue/one-piece/film/vf2/"),
        )
        assertNull(normalizeAnimeSamaSeasonLanguageUrl("$BASE_URL/catalogue/one-piece/"))
        assertNull(normalizeAnimeSamaSeasonLanguageUrl("$BASE_URL/catalogue/one-piece/scan/vf/"))
        assertNull(normalizeAnimeSamaSeasonLanguageUrl("https://evil.example/catalogue/one-piece/saison1/vf/"))
        assertNull(normalizeAnimeSamaSeasonLanguageUrl("http://anime-sama.tv/catalogue/one-piece/saison1/vf/"))
    }

    @Test
    fun theSameSeasonWithAndWithoutATrailingSlashIsOnlyListedOnce() {
        val document = Jsoup.parse(
            """
            <script>panneauAnime("Saison 1", "saison1/vostfr");</script>
            <select class="ct-select-saison">
              <option value="/catalogue/one-piece/saison1/vostfr">Saison 1</option>
            </select>
            """.trimIndent(),
            "$BASE_URL/catalogue/one-piece/",
        )

        val all = parseAnimeSamaCatalogSeasons(document, "one-piece", "$BASE_URL/catalogue/one-piece/") +
            parseAnimeSamaSeasonOptions(document)

        assertEquals(1, orderAnimeSamaSeasons(all).size)
    }

    @Test
    fun pageTitlesLoseTheSiteSuffixButKeepTheirOwnDashes() {
        assertEquals("Beast Tamer", "Beast Tamer | Anime-Sama - Catalogue".cleanAnimeSamaTitle())
        assertEquals("Beast Tamer", "Beast Tamer - Anime-Sama".cleanAnimeSamaTitle())
        assertEquals("Re:Zero - Starting Life", "Re:Zero - Starting Life | Anime-Sama".cleanAnimeSamaTitle())
        assertEquals("Anime-Sama", "Anime-Sama".cleanAnimeSamaTitle())
    }

    @Test
    fun searchPostsToTheCatalogueAndKeepsEveryEntryTheSiteReturns() = runTest {
        var postedTo: String? = null
        val connector = connectorAnswering(onRequest = { postedTo = it.url.encodedPath }) {
            200 to """<a href="/catalogue/frieren/"><h3>Frieren: Beyond Journey's End</h3></a>"""
        }

        val entries = connector.search("sousou no frieren")

        assertEquals("/template-php/defaut/fetch.php", postedTo)
        assertEquals(listOf("frieren"), entries.map { it.slug })
    }

    /** A connector whose HTTP layer answers [respond] (status to body, from the request path) without any network. */
    private fun connectorAnswering(
        onRequest: (okhttp3.Request) -> Unit = {},
        respond: (path: String) -> Pair<Int, String>,
    ): AnimeSamaHtmlConnector {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                onRequest(chain.request())
                val (status, body) = respond(chain.request().url.encodedPath)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("test")
                    .body(body.toResponseBody())
                    .build()
            }
            .build()
        return AnimeSamaHtmlConnector(
            AnimeSamaHttpClient(client = client, limiter = AnimeSamaRateLimiter(minIntervalMillis = 0L)),
        )
    }

    private companion object {
        const val BASE_URL = "https://anime-sama.tv"
    }
}
