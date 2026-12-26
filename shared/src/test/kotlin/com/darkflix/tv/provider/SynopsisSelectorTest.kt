package com.darkflix.tv.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SynopsisSelectorTest {
    private val goodFrench = SynopsisCandidate(
        "Dans un monde où les esprits anciens vivent parmi les humains, une jeune héroïne " +
            "découvre ses pouvoirs et doit protéger son village d'une menace grandissante.",
        "fr-FR",
    )
    private val goodEnglish = SynopsisCandidate(
        "In a world where ancient spirits live among humans, a young heroine discovers her " +
            "powers and must protect her village from a growing threat.",
        "en-US",
    )

    @Test
    fun `skips blank and poor descriptions in favour of a good one from another source`() {
        val selected = SynopsisSelector.select(
            listOf(
                SynopsisCandidate(" ", "fr-FR"),
                SynopsisCandidate("Une aventure commence.", "fr-FR"),
                goodFrench,
            ),
        )
        assertEquals(goodFrench, selected)
    }

    @Test
    fun `prefers French when quality is comparable`() {
        val french = SynopsisCandidate(
            "Dans un monde divisé, une équipe d'amis part à la recherche d'un artefact ancien.",
            "fr-FR",
        )
        val english = SynopsisCandidate(
            "In a divided world, a team of friends sets out to find an ancient artifact.",
            "en-US",
        )
        assertEquals(french, SynopsisSelector.select(listOf(english, french)))
    }

    @Test
    fun `prefers English when it is the app language`() {
        assertEquals(goodEnglish, SynopsisSelector.select(listOf(goodFrench, goodEnglish), preferredLanguage = "en"))
        assertEquals(goodFrench, SynopsisSelector.select(listOf(goodEnglish, goodFrench)))
    }

    @Test
    fun `a better English synopsis beats a poor French tagline`() {
        val tagline = SynopsisCandidate("Une aventure commence.", "fr")
        assertEquals(goodEnglish, SynopsisSelector.select(listOf(tagline, goodEnglish)))
    }

    @Test
    fun `returns null when every candidate is blank or a placeholder`() {
        assertNull(
            SynopsisSelector.select(
                listOf(
                    SynopsisCandidate("", "fr-FR"),
                    SynopsisCandidate("Aucun synopsis disponible", "fr-FR"),
                    SynopsisCandidate("N/A"),
                    SynopsisCandidate("  Unknown. "),
                    SynopsisCandidate("No synopsis available yet", "en"),
                ),
            ),
        )
        assertNull(SynopsisSelector.select(emptyList()))
    }

    @Test
    fun `a real synopsis that merely starts with a placeholder word is kept`() {
        val text = "Unknown forces awaken beneath the city and a retired detective must follow the trail."
        assertEquals(text, SynopsisSelector.select(listOf(SynopsisCandidate(text)))?.text)
    }

    @Test
    fun `equal candidates keep the caller order`() {
        val first = SynopsisCandidate("Une équipe d'amis cherche un artefact ancien dans un monde divisé.", "fr")
        val second = SynopsisCandidate("Un groupe d'amis cherche un objet ancien dans un monde divisé.", "fr")
        assertEquals(first, SynopsisSelector.select(listOf(first, second)))
        assertEquals(second, SynopsisSelector.select(listOf(second, first)))
    }

    @Test
    fun `selected text is trimmed`() {
        val selected = SynopsisSelector.select(listOf(SynopsisCandidate("  English synopsis for this film.  ", "en")))
        assertEquals("English synopsis for this film.", selected?.text)
    }

    @Test
    fun `explicit language wins over detection and tags are normalised`() {
        assertEquals("fr", SynopsisSelector.languageOf(SynopsisCandidate("The cat and the dog.", "fr-FR")))
        assertEquals("en", SynopsisSelector.languageOf(SynopsisCandidate("Le chat et le chien.", "EN_us")))
    }

    @Test
    fun `language is detected when the source does not say`() {
        assertEquals("fr", SynopsisSelector.detectLanguage("Une jeune femme découvre un secret dans la forêt."))
        assertEquals("fr", SynopsisSelector.detectLanguage("L'équipe part à l'aventure avec ses amis."))
        assertEquals("en", SynopsisSelector.detectLanguage("A young woman discovers a secret in the forest."))
        assertNull(SynopsisSelector.detectLanguage("Naruto"))
        assertNull(SynopsisSelector.detectLanguage(""))
    }

    @Test
    fun `detected French beats detected English at the same quality`() {
        val english = SynopsisCandidate("A team of friends sets out to find an ancient artifact in a divided world.")
        val french = SynopsisCandidate("Une équipe d'amis part à la recherche d'un artefact ancien dans un monde divisé.")
        assertEquals(french, SynopsisSelector.select(listOf(english, french)))
    }

    @Test
    fun `isUsable rejects blank and placeholder texts`() {
        assertFalse(SynopsisSelector.isUsable(null))
        assertFalse(SynopsisSelector.isUsable("   "))
        assertFalse(SynopsisSelector.isUsable("Synopsis non disponible."))
        assertFalse(SynopsisSelector.isUsable("..."))
        assertTrue(SynopsisSelector.isUsable("Un résumé."))
    }
}
