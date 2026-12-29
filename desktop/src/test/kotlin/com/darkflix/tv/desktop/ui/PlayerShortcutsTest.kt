package com.darkflix.tv.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerShortcutsTest {
    @Test
    fun thePagesKeysGiveThePlayersCommands() {
        val keys = listOf(" ", "ArrowLeft", "ArrowRight", "F", "m", "n", "Escape", "?")

        assertEquals(PlayerCommand.entries.toSet(), keys.mapNotNull(::shortcutForPageKey).toSet())
        assertEquals(keys.size, PlayerCommand.entries.size)
    }

    @Test
    fun otherKeysAreLeftAlone() {
        assertNull(shortcutForPageKey("a"))
        assertNull(shortcutForPageKey("Enter"))
    }

    @Test
    fun escapeClosesTheSourceListBeforeAnythingElse() {
        assertEquals(EscapeStep.CLOSE_SOURCES, escapeStep(sourcesOpen = true, fullscreen = true, help = true))
        assertEquals(EscapeStep.LEAVE_FULLSCREEN, escapeStep(sourcesOpen = false, fullscreen = true, help = true))
        assertEquals(EscapeStep.CLOSE_HELP, escapeStep(sourcesOpen = false, fullscreen = false, help = true))
        assertEquals(EscapeStep.LEAVE, escapeStep(sourcesOpen = false, fullscreen = false, help = false))
    }
}
