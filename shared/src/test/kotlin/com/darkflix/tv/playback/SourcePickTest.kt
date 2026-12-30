package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Test

class SourcePickTest {

    private fun order(
        sources: List<StreamSource>,
        language: String? = "fr",
        maxHeight: Int? = 1080,
        memory: Map<String, Int> = emptyMap(),
        played: Map<String, Int> = emptyMap(),
        supports: (StreamSource) -> Boolean = { true },
    ) = SourcePick.order(sources, PickPreference(language, maxHeight, supports), { memory[it.id] ?: 0 }, { played[it.id] ?: 0 })
        .map { it.id }

    private fun reason(sources: List<StreamSource>, memory: Map<String, Int> = emptyMap()): PickReason {
        val preference = PickPreference("fr", 1080)
        val score = { source: StreamSource -> memory[source.id] ?: 0 }
        return SourcePick.reason(SourcePick.order(sources, preference, score) { 0 }, preference, score) { 0 }
    }

    @Test
    fun `vf 1080 beats vf 720 and vostfr 4k`() {
        val sources = listOf(
            source("a", "vf720", language = "VF", quality = "720p"),
            source("a", "vf1080", language = "VF", quality = "1080p"),
            source("a", "vost4k", language = "VOSTFR", quality = "4K"),
        )

        assertEquals(listOf("vf1080", "vf720", "vost4k"), order(sources))
    }

    @Test
    fun `unknown quality comes after known within the maximum`() {
        val sources = listOf(
            source("a", "uhd", quality = "2160p"),
            source("a", "unknown", quality = "Auto"),
            source("a", "qhd", quality = "1440p"),
            source("a", "hd", quality = "720p"),
        )

        assertEquals(listOf("hd", "unknown", "qhd", "uhd"), order(sources, language = null))
        // No maximum: every known height is welcome, the highest first.
        assertEquals(listOf("uhd", "qhd", "hd", "unknown"), order(sources, language = null, maxHeight = null))
    }

    @Test
    fun `the picture a source really gave counts before its label`() {
        val sources = listOf(source("a", "labelled", quality = "1080p"), source("a", "honest", quality = "720p"))

        assertEquals(listOf("honest", "labelled"), order(sources, language = null, played = mapOf("labelled" to 360)))
    }

    @Test
    fun `an unknown language comes after the requested one, and a French viewer's VO last`() {
        val sources = listOf(
            source("a", "original", language = "VO", quality = "1080p"),
            source("a", "subtitled", language = "VOSTFR", quality = "1080p"),
            source("a", "untagged", language = "?"),
            source("a", "dubbed", language = "VF"),
        )

        assertEquals(listOf("dubbed", "untagged", "subtitled", "original"), order(sources))
    }

    @Test
    fun `order does not depend on arrival`() {
        val sources = listOf(
            source("a", "2", label = "Lecteur"),
            source("a", "1", label = "Lecteur"),
            source("a", "3", label = "Autre"),
            source("a", "4", label = "Zed", kind = StreamKind.WEB_EMBED),
        )

        val expected = listOf("3", "1", "2", "4")
        assertEquals(expected, order(sources))
        assertEquals(expected, order(sources.reversed()))
        assertEquals(expected, order(listOf(sources[3], sources[0], sources[2], sources[1])))
    }

    @Test
    fun `recent failure comes last`() {
        val sources = listOf(
            source("a", "failed", language = "VF", quality = "1080p"),
            source("a", "page", language = "VOSTFR", kind = StreamKind.WEB_EMBED),
        )

        assertEquals(listOf("page", "failed"), order(sources, memory = mapOf("failed" to -1)))
    }

    @Test
    fun `unsupported kind is left out`() {
        val sources = listOf(
            source("a", "dash", kind = StreamKind.DASH),
            source("a", "hls"),
            source("a", "gone").copy(unavailabilityReason = "Jeton manquant."),
        )

        assertEquals(listOf("hls"), order(sources, supports = { it.kind != StreamKind.DASH }))
    }

    @Test
    fun `worked before comes before native, and native before a web page`() {
        val sources = listOf(
            source("a", "a-native"),
            source("a", "b-page", kind = StreamKind.WEB_EMBED),
            source("a", "c-native"),
        )

        assertEquals(listOf("b-page", "a-native", "c-native"), order(sources, memory = mapOf("b-page" to 1)))
        assertEquals(listOf("a-native", "c-native", "b-page"), order(sources))
    }

    @Test
    fun `the reason is the first criterion that separates the first two`() {
        val vf = source("a", "vf", language = "VF", quality = "720p")
        val vost = source("a", "vost", language = "VOSTFR", quality = "1080p")
        val vfHd = source("a", "vf-hd", language = "VF", quality = "1080p")
        val page = source("a", "page", language = "VF", quality = "720p", kind = StreamKind.WEB_EMBED)
        val twin = source("a", "vf-twin", language = "VF", quality = "720p")

        assertEquals(PickReason.ONLY, reason(listOf(vf)))
        assertEquals(PickReason.LANGUAGE, reason(listOf(vost, vf)))
        assertEquals(PickReason.QUALITY, reason(listOf(vf, vfHd)))
        assertEquals(PickReason.RELIABILITY, reason(listOf(vf, twin), memory = mapOf("vf-twin" to 1)))
        assertEquals(PickReason.RELIABILITY, reason(listOf(vf, twin), memory = mapOf("vf" to -1)))
        assertEquals(PickReason.PLAYER, reason(listOf(page, vf)))
        assertEquals(PickReason.DEFAULT, reason(listOf(vf, twin)))
    }
}
