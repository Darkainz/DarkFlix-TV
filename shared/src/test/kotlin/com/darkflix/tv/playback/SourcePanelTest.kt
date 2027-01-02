package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourcePanelTest {

    private fun groups(
        sources: List<StreamSource>,
        current: StreamSource,
        providers: List<String>,
        pending: Set<String> = emptySet(),
        failed: Set<String> = emptySet(),
        supports: (StreamSource) -> Boolean = { true },
    ) = PanelModel.groups(
        sources = sources,
        current = current,
        providers = providers,
        pending = pending,
        failed = failed,
        providerName = { it.uppercase() },
        preference = PickPreference("fr", 1080, supports),
        memory = { 0 },
        playedHeight = { 0 },
    )

    @Test
    fun `panel groups by provider and marks the current entry`() {
        val playing = source("a", "one", language = "VF", quality = "720p", label = "A · Alpha")
        val better = source("a", "two", language = "VF", quality = "1080p", label = "A · Beta")
        val dash = source("a", "dash", kind = StreamKind.DASH, label = "A · Gamma")
        val closed = source("a", "closed", label = "Delta").copy(unavailabilityReason = "Jeton manquant.")
        val other = source("b", "x", label = "B · Multi · serveurs")

        val groups = groups(
            listOf(other, closed, dash, playing, better),
            current = playing,
            providers = listOf("a", "b"),
            supports = { it.kind != StreamKind.DASH },
        )

        assertEquals(listOf("a", "b"), groups.map { it.providerId })
        val a = groups[0]
        assertEquals("A", a.providerName)
        assertEquals(PanelStatus.READY, a.status)
        assertEquals(true, a.current)
        assertEquals(better, a.auto)
        assertEquals(PickReason.QUALITY, a.reason)
        assertEquals(listOf("Beta", "Alpha", "Delta", "Gamma"), a.entries.map { it.name })
        assertEquals(listOf(false, true, false, false), a.entries.map { it.current })
        assertEquals(
            listOf(null, null, "Jeton manquant.", AppStrings.get(Texts.source_unsupported_here)),
            a.entries.map { it.unavailable },
        )
        assertEquals(false, groups[1].current)
        assertEquals("Multi · serveurs", groups[1].entries.single().name)
        assertEquals(PickReason.ONLY, groups[1].reason)
    }

    @Test
    fun `a source behind a check is listed with the reason, never picked`() {
        val playing = source("a", "one", quality = "720p")
        val manual = source("a", "two", quality = "1080p").behindCheck()

        val group = groups(listOf(playing, manual), current = playing, providers = listOf("a")).single()

        assertEquals("one", group.auto?.id)
        assertEquals(listOf("one", "two"), group.entries.map { it.source.id })
        assertEquals(listOf(null, AppStrings.get(Texts.source_verify_from_list)), group.entries.map { it.unavailable })
    }

    @Test
    fun `panel shows searching, empty and failed providers`() {
        val playing = source("a", "one")
        val closed = source("e", "closed").copy(unavailabilityReason = "Jeton manquant.")

        val groups = groups(
            listOf(playing, closed),
            current = playing,
            providers = listOf("a", "b", "c", "d", "e"),
            pending = setOf("a", "b"),
            failed = setOf("d"),
        )

        assertEquals(listOf("a", "e", "b", "c", "d"), groups.map { it.providerId })
        assertEquals(
            listOf(PanelStatus.SEARCHING, PanelStatus.READY, PanelStatus.SEARCHING, PanelStatus.EMPTY, PanelStatus.FAILED),
            groups.map { it.status },
        )
        // What is already known stays listed while its provider is asked again.
        assertEquals(1, groups[0].entries.size)
        // Nothing playable: listed, with nothing to pick automatically.
        assertNull(groups[1].auto)
        assertNull(groups[1].reason)
        assertNull(groups[2].auto)
    }

    @Test
    fun `providers with players come first, the current one before the others`() {
        val playing = source("d", "one")

        val groups = groups(
            listOf(playing, source("c", "x")),
            current = playing,
            providers = listOf("a", "b", "c", "d", "e"),
            pending = setOf("b"),
            failed = setOf("e"),
        )

        assertEquals(listOf("d", "c", "b", "a", "e"), groups.map { it.providerId })
    }

    @Test
    fun `a source of an unlisted provider still gets its group`() {
        val playing = source("z", "one")

        val groups = groups(listOf(playing), current = playing, providers = listOf("a"))

        assertEquals(listOf("z", "a"), groups.map { it.providerId })
    }
}
