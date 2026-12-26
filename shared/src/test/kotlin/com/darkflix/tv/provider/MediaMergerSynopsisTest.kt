package com.darkflix.tv.provider

import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaMergerSynopsisTest {
    private val merger = MediaMerger(priorityOf = { mapOf("tmdb" to 100, "kitsu" to 80, "jellyfin" to 50)[it] ?: 0 })

    private val frenchSynopsis = "Dans un monde divisé, une équipe d'amis part à la recherche d'un artefact ancien."
    private val englishSynopsis = "In a divided world, a team of friends sets out to find an ancient artifact."

    private fun media(
        provider: String,
        synopsis: String,
        language: String? = null,
        type: MediaType = MediaType.ANIME,
        tmdbId: String? = null,
        isFilm: Boolean = type == MediaType.MOVIE,
    ) = Media(
        id = "$provider:Blue Lock",
        title = "Blue Lock",
        type = type,
        synopsis = synopsis,
        synopsisLanguage = language,
        releaseYear = 2022,
        externalIds = ExternalIds(tmdbId = tmdbId),
        sources = listOf(ProviderRef(provider, "Blue Lock")),
        isFilm = isFilm,
    )

    @Test
    fun `a blank synopsis from the top priority source gives way to a real one`() {
        val merged = merger.combine(listOf(media("tmdb", "  "), media("kitsu", englishSynopsis)))
        assertEquals(englishSynopsis, merged.synopsis)
    }

    @Test
    fun `a placeholder or a tagline from the top priority source gives way to a real synopsis`() {
        val placeholder = merger.combine(listOf(media("tmdb", "Aucun synopsis disponible"), media("kitsu", englishSynopsis)))
        assertEquals(englishSynopsis, placeholder.synopsis)
        val tagline = merger.combine(listOf(media("tmdb", "Une aventure commence.", "fr"), media("kitsu", englishSynopsis)))
        assertEquals(englishSynopsis, tagline.synopsis)
    }

    @Test
    fun `French wins over English at comparable quality, whatever the priority`() {
        val merged = merger.combine(
            listOf(media("tmdb", englishSynopsis, "en"), media("jellyfin", frenchSynopsis, "fr")),
        )
        assertEquals(frenchSynopsis, merged.synopsis)
        assertEquals("fr", merged.synopsisLanguage)
    }

    @Test
    fun `French is detected for sources that do not declare a language`() {
        val merged = merger.combine(listOf(media("tmdb", englishSynopsis), media("jellyfin", frenchSynopsis)))
        assertEquals(frenchSynopsis, merged.synopsis)
        assertEquals("fr", merged.synopsisLanguage)
    }

    @Test
    fun `equal quality in the same language keeps the highest priority source`() {
        val other = "Un groupe de joueurs rivaux s'affronte dans un programme destiné à créer l'attaquant ultime."
        val merged = merger.combine(listOf(media("jellyfin", other, "fr"), media("tmdb", frenchSynopsis, "fr")))
        assertEquals(frenchSynopsis, merged.synopsis)
    }

    @Test
    fun `no usable synopsis stays empty without a language`() {
        val merged = merger.combine(listOf(media("tmdb", "", "fr"), media("kitsu", "N/A")))
        assertEquals("", merged.synopsis)
        assertNull(merged.synopsisLanguage)
    }

    @Test
    fun `details merge keeps the better synopsis already in the search result`() {
        // ProviderManager.details combines the search result first, then each source's details.
        val fromSearch = merger.combine(listOf(media("kitsu", englishSynopsis, "en"), media("jellyfin", frenchSynopsis, "fr")))
        val detailed = merger.combine(listOf(fromSearch, media("tmdb", englishSynopsis, "en")))
        assertEquals(frenchSynopsis, detailed.synopsis)
    }

    @Test
    fun `a movie and a series sharing a tmdb number stay two titles with their own ids`() {
        val merged = merger.merge(
            listOf(
                media("tmdb", englishSynopsis, type = MediaType.MOVIE, tmdbId = "77").copy(id = "tmdb:movie:77"),
                media("tmdb", englishSynopsis, type = MediaType.SERIES, tmdbId = "77", isFilm = false).copy(id = "tmdb:tv:77"),
            ),
        )
        assertEquals(listOf("tmdb:movie:77", "tmdb:tv:77"), merged.map { it.id })
    }

    @Test
    fun `the same movie from two sources is merged once and keeps the external id`() {
        val merged = merger.merge(
            listOf(
                media("jellyfin", frenchSynopsis, type = MediaType.MOVIE),
                media("tmdb", englishSynopsis, type = MediaType.MOVIE, tmdbId = "77"),
                media("tmdb", englishSynopsis, type = MediaType.SERIES, tmdbId = "77", isFilm = false).copy(id = "tmdb:tv:77"),
            ),
        )
        assertEquals(2, merged.size)
        assertEquals(setOf("tmdb:movie:77", "tmdb:tv:77"), merged.map { it.id }.toSet())
    }

    @Test
    fun `snapshots stored before synopsisLanguage existed still decode`() {
        val old = """{"id":"tmdb:movie:1","title":"Film","type":"MOVIE","synopsis":"Un résumé."}"""
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(Media.serializer(), old)
        assertNull(decoded.synopsisLanguage)
        assertEquals("Un résumé.", decoded.synopsis)
    }
}
