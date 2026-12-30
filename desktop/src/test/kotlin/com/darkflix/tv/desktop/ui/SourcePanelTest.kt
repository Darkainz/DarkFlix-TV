package com.darkflix.tv.desktop.ui

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.playback.PanelEntry
import com.darkflix.tv.playback.PanelGroup
import com.darkflix.tv.playback.PanelStatus
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.player.PlayerErrorUi
import com.darkflix.tv.ui.player.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcePanelTest {
    private val calls = mutableListOf<String>()
    private val actions = SourceActions(
        pick = { calls += "pick ${it.id}" },
        auto = { calls += "auto $it" },
        back = { calls += "back" },
        retry = { calls += "retry" },
        keep = { calls += "keep" },
        search = { calls += "search" },
        close = { calls += "close" },
    )

    private fun source(provider: String, id: String, kind: StreamKind = StreamKind.HLS) =
        StreamSource(providerId = provider, id = id, label = id, url = "https://$provider.example/$id", kind = kind)

    private val one = source("b", "one")
    private val two = source("b", "two")
    private val dash = source("b", "dash", StreamKind.DASH)
    private val other = source("a", "other")

    private fun group(id: String, vararg sources: StreamSource, current: StreamSource = one, auto: StreamSource? = sources.firstOrNull()) =
        PanelGroup(
            providerId = id,
            providerName = id.uppercase(),
            status = if (sources.isEmpty()) PanelStatus.SEARCHING else PanelStatus.READY,
            entries = sources.map { PanelEntry(it, it.id, it == current, if (it.kind == StreamKind.DASH) "no" else null) },
            auto = auto,
            reason = null,
            current = current.providerId == id,
        )

    private fun state(
        current: StreamSource = one,
        groups: List<PanelGroup> = listOf(group("b", one, two, dash), group("a", other)),
        previous: StreamSource? = null,
        error: PlayerErrorUi? = null,
        ended: Boolean = false,
        episode: Int? = null,
    ) = PlayerUiState(
        request = PlaybackRequest(
            media = Media(id = "test:movie", title = "Film", type = MediaType.MOVIE),
            season = null,
            episode = episode?.let { Episode(id = "e$it", number = it, seasonNumber = 1, title = "E$it") },
            source = current,
        ),
        sourceGroups = groups,
        previousSource = previous,
        error = error,
        isEnded = ended,
    )

    private fun SourceMenu.line(state: PlayerUiState) = selected(rows(state))?.key

    private fun SourceMenu.press(state: PlayerUiState, vararg keys: PanelKey) = keys.forEach { press(it, state, actions) }

    @Test
    fun `only the provider playing is unfolded, with automatic then its players`() {
        val menu = SourceMenu(state())

        assertEquals(
            listOf("provider:b", "auto:b", "player:b/one", "player:b/two", "player:b/dash", "provider:a"),
            menu.rows(state()).map { it.key },
        )
        assertEquals("player:b/one", menu.line(state()))
    }

    @Test
    fun `a web page says where its server is chosen, and the keyboard passes over that note`() {
        val page = source("b", "page", StreamKind.WEB_EMBED)
        val web = state(current = page, groups = listOf(group("b", page, two, current = page)))
        val menu = SourceMenu(web)

        assertEquals(listOf("provider:b", "auto:b", "player:b/page", "server-in-page", "player:b/two"), menu.rows(web).map { it.key })
        menu.press(web, PanelKey.DOWN)
        assertEquals("player:b/two", menu.line(web))
        menu.press(web, PanelKey.UP)
        assertEquals("player:b/page", menu.line(web))
    }

    @Test
    fun `the way back comes first`() {
        val after = state(current = two, previous = one)

        assertEquals("previous", SourceMenu(after).rows(after).first().key)
    }

    @Test
    fun `the keyboard stays on its line while providers answer`() {
        val early = state(groups = listOf(group("b", one, two)))
        val menu = SourceMenu(early)
        menu.press(early, PanelKey.DOWN)

        val later = state(groups = listOf(group("c", source("c", "late")), group("b", one, two)))
        assertEquals("player:b/two", menu.line(later))
    }

    @Test
    fun `arrows stop at both ends, open a provider and fold it`() {
        val menu = SourceMenu(state())
        menu.press(state(), PanelKey.DOWN, PanelKey.DOWN, PanelKey.DOWN, PanelKey.DOWN, PanelKey.DOWN)
        assertEquals("provider:a", menu.line(state()))

        menu.press(state(), PanelKey.OPEN)
        assertEquals("player:a/other", menu.rows(state()).last().key)
        menu.press(state(), PanelKey.DOWN, PanelKey.DOWN, PanelKey.CLOSE)
        assertEquals("provider:a", menu.line(state()))
        assertEquals("provider:a", menu.rows(state()).last().key)

        menu.press(state(), PanelKey.UP, PanelKey.UP, PanelKey.UP, PanelKey.UP, PanelKey.UP, PanelKey.UP)
        assertEquals("provider:b", menu.line(state()))
    }

    @Test
    fun `enter picks another player and leaves an unavailable one`() {
        val menu = SourceMenu(state())
        menu.press(state(), PanelKey.DOWN, PanelKey.DOWN, PanelKey.ACTIVATE)
        assertEquals(emptyList<String>(), calls)

        menu.press(state(), PanelKey.UP, PanelKey.ACTIVATE)
        assertEquals(listOf("pick two"), calls)
    }

    @Test
    fun `the player or the pick already playing is kept and the panel closes, or is tried again when it failed`() {
        // "keep" drops a choice still being prepared.
        SourceMenu(state()).press(state(), PanelKey.ACTIVATE)
        assertEquals(listOf("keep", "close"), calls)

        calls.clear()
        SourceMenu(state()).press(state(), PanelKey.UP, PanelKey.ACTIVATE)
        assertEquals(listOf("keep", "close"), calls)

        calls.clear()
        val failed = state(error = PlayerErrorUi("broken", false))
        SourceMenu(failed).press(failed, PanelKey.ACTIVATE)
        assertEquals(listOf("retry", "close"), calls)

        calls.clear()
        SourceMenu(failed).press(failed, PanelKey.UP, PanelKey.ACTIVATE)
        assertEquals(listOf("auto b"), calls)
    }

    @Test
    fun `automatic of another provider and the way back are asked for`() {
        val after = state(current = two, previous = one, groups = listOf(group("b", one, two, current = two), group("a", other, current = two)))
        val menu = SourceMenu(after)
        menu.choose(menu.rows(after).first(), after, actions)
        menu.choose(PanelRow.Auto(after.sourceGroups.last()), after, actions)

        assertEquals(listOf("back", "auto a"), calls)
    }

    @Test
    fun `the panel closes once what was asked for plays`() {
        val menu = SourceMenu(state())
        assertFalse(menu.isDone(state()))
        // The player moved on by itself: the viewer has not chosen yet.
        assertFalse(menu.isDone(state(current = two)))

        menu.press(state(), PanelKey.DOWN, PanelKey.ACTIVATE)
        // Still preparing, or it could not be.
        assertFalse(menu.isDone(state()))
        assertTrue(menu.isDone(state(current = two)))
    }

    @Test
    fun `the panel closes when the source playing as it opened is picked again after the player moved on`() {
        val menu = SourceMenu(state())
        val moved = state(current = two, groups = listOf(group("b", one, two, current = two)))

        menu.choose(PanelRow.Player(moved.sourceGroups.single().entries.first(), "B"), moved, actions)

        assertEquals(listOf("pick one"), calls)
        assertFalse(menu.isDone(moved))
        assertTrue(menu.isDone(state()))
    }

    @Test
    fun `a provider that failed is searched again from its line, one with nothing does nothing`() {
        val failed = group("c").copy(status = PanelStatus.FAILED)
        val empty = group("d").copy(status = PanelStatus.EMPTY)
        val now = state(groups = listOf(group("b", one), failed, empty))
        val menu = SourceMenu(now)

        menu.choose(PanelRow.Provider(failed, false), now, actions)
        menu.choose(PanelRow.Provider(empty, false), now, actions)

        assertEquals(listOf("search"), calls)
        assertEquals("+", providerMark(PanelRow.Provider(group("b", one), false), searching = false))
        assertEquals(AppStrings.get(Texts.retry), providerMark(PanelRow.Provider(failed, false), searching = false))
        // The search still runs: nothing would be asked again.
        assertEquals(null, providerMark(PanelRow.Provider(failed, false), searching = true))
        assertEquals(null, providerMark(PanelRow.Provider(empty, false), searching = false))
    }

    @Test
    fun `the panel closes with its episode and when playback ends under it`() {
        val first = state(episode = 1)
        assertTrue(SourceMenu(first).isDone(state(episode = 2)))
        assertTrue(SourceMenu(first).isDone(state(episode = 1, ended = true)))
        // Opened after the end, to watch it again elsewhere: it stays.
        assertFalse(SourceMenu(state(ended = true)).isDone(state(ended = true)))
    }
}
