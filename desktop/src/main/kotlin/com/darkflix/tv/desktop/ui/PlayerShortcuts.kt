package com.darkflix.tv.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint

enum class PlayerCommand { TOGGLE, BACK_STEP, FORWARD_STEP, FULLSCREEN, MUTE, ESCAPE, NEXT_EPISODE, HELP }

/** What Escape closes, one thing per press. */
enum class EscapeStep { CLOSE_SOURCES, LEAVE_FULLSCREEN, CLOSE_HELP, LEAVE }

fun escapeStep(sourcesOpen: Boolean, fullscreen: Boolean, help: Boolean): EscapeStep = when {
    sourcesOpen -> EscapeStep.CLOSE_SOURCES
    fullscreen -> EscapeStep.LEAVE_FULLSCREEN
    help -> EscapeStep.CLOSE_HELP
    else -> EscapeStep.LEAVE
}

/** Whether the controls may leave a picture that is moving: never from under the pointer. */
fun barsMayHide(playing: Boolean, pointerOnBars: Boolean): Boolean = playing && !pointerOnBars

/** The player command of a key press in the window, or null when the key is not one of the player's. */
fun shortcutFor(event: KeyEvent): PlayerCommand? {
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return null
    // "?" is Shift with the slash key on a QWERTY keyboard and with the comma key on an AZERTY one.
    if (event.utf16CodePoint == '?'.code || (event.isShiftPressed && (event.key == Key.Slash || event.key == Key.Comma))) {
        return PlayerCommand.HELP
    }
    return when (event.key) {
        Key.Spacebar -> PlayerCommand.TOGGLE
        Key.DirectionLeft -> PlayerCommand.BACK_STEP
        Key.DirectionRight -> PlayerCommand.FORWARD_STEP
        Key.F -> PlayerCommand.FULLSCREEN
        Key.M -> PlayerCommand.MUTE
        Key.N -> PlayerCommand.NEXT_EPISODE
        Key.Escape -> PlayerCommand.ESCAPE
        else -> null
    }
}

/** The same commands, from the key names a web reader's page reports. */
fun shortcutForPageKey(key: String): PlayerCommand? = when (key) {
    " " -> PlayerCommand.TOGGLE
    "ArrowLeft" -> PlayerCommand.BACK_STEP
    "ArrowRight" -> PlayerCommand.FORWARD_STEP
    "f", "F" -> PlayerCommand.FULLSCREEN
    "m", "M" -> PlayerCommand.MUTE
    "n", "N" -> PlayerCommand.NEXT_EPISODE
    "Escape" -> PlayerCommand.ESCAPE
    "?" -> PlayerCommand.HELP
    else -> null
}
