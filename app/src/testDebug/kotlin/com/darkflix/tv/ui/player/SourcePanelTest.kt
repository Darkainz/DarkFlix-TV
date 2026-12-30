package com.darkflix.tv.ui.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.darkflix.tv.playback.EmbedTracks
import com.darkflix.tv.playback.PanelEntry
import com.darkflix.tv.playback.PanelGroup
import com.darkflix.tv.playback.PanelStatus
import com.darkflix.tv.playback.PickReason
import com.darkflix.tv.playback.key
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The in-player sources panel: what it lists, what it does, and where the remote's focus stays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h900dp")
class SourcePanelTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun source(provider: String, id: String, language: String? = null, quality: String? = null) =
        StreamSource(provider, id, "$provider · $id", "https://x/$id", StreamKind.HLS, language = language, qualityLabel = quality)

    private fun group(
        id: String,
        vararg entries: StreamSource,
        current: String? = null,
        unavailable: Map<String, String> = emptyMap(),
    ) = PanelGroup(
        providerId = id,
        providerName = id.uppercase(),
        status = PanelStatus.READY,
        entries = entries.map { PanelEntry(it, it.id, it.id == current, unavailable[it.id]) },
        auto = entries.firstOrNull { it.id !in unavailable },
        reason = PickReason.QUALITY,
        current = current != null,
    )

    private val movix = group(
        "movix",
        source("movix", "one", language = "VF", quality = "1080p"),
        source("movix", "two"),
        source("movix", "off"),
        current = "two",
        unavailable = mapOf("off" to "Needs a token."),
    )

    private var state by mutableStateOf(SourcePanelState(groups = listOf(movix)))
    private val actions = mutableListOf<String>()

    private fun show() {
        compose.setContent {
            SourcePanel(
                state = state,
                onAuto = { actions += "auto:$it" },
                onPick = { actions += "pick:${it.id}" },
                onBack = { actions += "back" },
                onServer = { actions += "server:$it" },
                onRetry = { actions += "search" },
                onClose = { actions += "close" },
            )
        }
        compose.waitForIdle()
    }

    private fun row(text: String) = compose.onNode(hasText(text, substring = true) and hasClickAction())

    @Test
    fun `lists the current provider's players and focuses the one playing`() {
        show()

        row("two").assertIsFocused()
        row("one").assertIsDisplayed()
        row("one").performClick()
        row("Needs a token.").performClick()
        row("Automatic").performClick()

        assertEquals(listOf("pick:one", "auto:movix"), actions)
    }

    @Test
    fun `the focus stays on its line while other providers answer above it`() {
        show()
        row("two").assertIsFocused()

        state = state.copy(
            searching = true,
            previous = source("other", "before"),
            groups = listOf(group("animesama", source("animesama", "new")), movix),
        )
        compose.waitForIdle()

        row("two").assertIsFocused()
        row("two").assertIsDisplayed()
        compose.onNodeWithText("Searching for more sources…").assertIsDisplayed()
        row("ANIMESAMA").assertIsDisplayed()
        compose.onNodeWithTag(SOURCE_PANEL_LIST)
            .performScrollToNode(hasText("Back to the previous one", substring = true))
        row("Back to the previous one").performClick()
        assertEquals(listOf("back"), actions)
    }

    @Test
    fun `lists the servers the page offers under the source playing`() {
        state = state.copy(web = true, servers = EmbedTracks(listOf("Alpha", "Beta"), active = 0))
        show()

        row("Beta").performClick()

        assertEquals(listOf("server:1"), actions)
    }

    @Test
    fun `says the server is chosen in the page when the page lists none`() {
        state = state.copy(web = true)
        show()

        compose.onNodeWithText("The server is chosen in the page.").assertIsDisplayed()
    }

    @Test
    fun `a provider that failed offers to search again`() {
        state = state.copy(groups = listOf(movix, group("jellyfin").copy(status = PanelStatus.FAILED)))
        show()

        compose.onNodeWithTag(SOURCE_PANEL_LIST).performScrollToNode(hasText("JELLYFIN", substring = true))
        row("JELLYFIN").assert(hasText("Retry", substring = true))
        row("JELLYFIN").performClick()

        assertEquals(listOf("search"), actions)
    }

    @Test
    fun `a failed provider does not offer to search again while others are still searched`() {
        state = state.copy(searching = true, groups = listOf(movix, group("jellyfin").copy(status = PanelStatus.FAILED)))
        show()

        compose.onNodeWithTag(SOURCE_PANEL_LIST).performScrollToNode(hasText("JELLYFIN", substring = true))
        row("JELLYFIN").assert(hasText("Failed", substring = true) and !hasText("Retry", substring = true))
    }

    @Test
    fun `a provider with nothing has no mark to unfold it`() {
        state = state.copy(groups = listOf(movix, group("jellyfin").copy(status = PanelStatus.EMPTY)))
        show()

        compose.onNodeWithTag(SOURCE_PANEL_LIST).performScrollToNode(hasText("JELLYFIN", substring = true))
        row("JELLYFIN").assert(!hasText("+"))
    }

    @Test
    fun `the way back says when it is being prepared`() {
        val before = source("other", "before")
        state = state.copy(previous = before, switching = before.key)
        show()

        compose.onNodeWithTag(SOURCE_PANEL_LIST)
            .performScrollToNode(hasText("Back to the previous one", substring = true))

        row("Back to the previous one").assert(hasText("Preparing…", substring = true))
    }

    @Test
    fun `Back closes the panel`() {
        show()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertEquals(listOf("close"), actions)
    }

    @Test
    fun `a provider opens and closes from its own line`() {
        state = state.copy(groups = listOf(movix, group("jellyfin", source("jellyfin", "direct"))))
        show()

        compose.onNodeWithText("direct", substring = true).assertDoesNotExist()
        row("JELLYFIN").performClick()
        compose.onNodeWithTag(SOURCE_PANEL_LIST).performScrollToNode(hasText("direct", substring = true))

        row("direct").assertIsDisplayed()
    }
}
