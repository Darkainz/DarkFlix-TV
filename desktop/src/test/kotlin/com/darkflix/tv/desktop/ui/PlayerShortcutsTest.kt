package com.darkflix.tv.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(InternalComposeUiApi::class)
class PlayerShortcutsTest {
    @Test
    fun thePagesKeysGiveThePlayersCommands() {
        val keys = listOf(" ", "ArrowLeft", "ArrowRight", "F", "m", "n", "Escape", "?", "s")

        assertEquals(PlayerCommand.entries.toSet(), keys.mapNotNull(::shortcutForPageKey).toSet())
        assertEquals(keys.size, PlayerCommand.entries.size)
    }

    @Test
    fun otherKeysAreLeftAlone() {
        assertNull(shortcutForPageKey("a"))
        assertNull(shortcutForPageKey("Enter"))
    }

    @Test
    fun thePagesArrowsAndEnterDriveTheSourcePanel() {
        val keys = listOf("ArrowUp", "ArrowDown", "ArrowRight", "ArrowLeft", "Enter")

        assertEquals(PanelKey.entries, keys.map(::panelKeyForPageKey))
        assertNull(panelKeyForPageKey("Escape"))
        assertNull(panelKeyForPageKey("s"))
    }

    @Test
    fun theWindowsArrowsAndEnterDriveTheSourcePanelPressedOrReleased() {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
            assertEquals(PanelKey.DOWN, panelKeyFor(KeyEvent(Key.DirectionDown, type)))
            assertEquals(PanelKey.ACTIVATE, panelKeyFor(KeyEvent(Key.NumPadEnter, type)))
            assertNull(panelKeyFor(KeyEvent(Key.Spacebar, type)))
        }
        // Alt and the left arrow goes back.
        assertNull(panelKeyFor(KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isAltPressed = true)))
        assertEquals(PlayerCommand.SOURCES, shortcutFor(KeyEvent(Key.S, KeyEventType.KeyDown)))
    }

    @Test
    fun escapeClosesTheSourceListBeforeAnythingElse() {
        assertEquals(EscapeStep.CLOSE_SOURCES, escapeStep(sourcesOpen = true, fullscreen = true, help = true))
        assertEquals(EscapeStep.LEAVE_FULLSCREEN, escapeStep(sourcesOpen = false, fullscreen = true, help = true))
        assertEquals(EscapeStep.CLOSE_HELP, escapeStep(sourcesOpen = false, fullscreen = false, help = true))
        assertEquals(EscapeStep.LEAVE, escapeStep(sourcesOpen = false, fullscreen = false, help = false))
    }
}
