package com.darkflix.tv.ui.player

/**
 * Remote navigation of the web player's bar. The focus stays on the page (the WebView needs it), so the
 * selection drawn on DarkFlix's buttons is this state, not the Compose focus.
 */
/** [SOURCES] opens the sources panel: apart from the track settings. */
enum class WebButton { PLAY, MUTE, STEP_BACK, STEP_FORWARD, SUBTITLES, SETTINGS, SOURCES }

enum class WebRow { SERVER, QUALITY, SUBTITLES, LANGUAGE, AUDIO, SPEED, FIT, STEP, SOURCE }

enum class WebKey { UP, DOWN, LEFT, RIGHT, OK, BACK }

/** [button] is the selected button, [row] the selected line of the open settings panel; both null when idle. */
data class WebMenu(val button: WebButton? = null, val row: WebRow? = null)

sealed interface WebAction {
    data object None : WebAction
    data object Toggle : WebAction
    data object ToggleMute : WebAction
    data class Seek(val direction: Int) : WebAction
    data class Change(val row: WebRow, val delta: Int) : WebAction
    data object ChooseSource : WebAction
}

data class WebStep(val menu: WebMenu, val action: WebAction = WebAction.None)

/** Null when the key is not the bar's business (Back with nothing open leaves the player). */
fun webMenuKey(menu: WebMenu, key: WebKey, rows: List<WebRow>): WebStep? {
    val row = menu.row
    val button = menu.button
    return when {
        row != null -> panelKey(menu, row, key, rows)
        button != null -> buttonKey(menu, button, key, rows)
        else -> when (key) {
            WebKey.OK -> WebStep(menu, WebAction.Toggle)
            WebKey.LEFT -> WebStep(menu, WebAction.Seek(-1))
            WebKey.RIGHT -> WebStep(menu, WebAction.Seek(1))
            WebKey.UP -> WebStep(menu)
            WebKey.DOWN -> WebStep(WebMenu(button = WebButton.PLAY))
            WebKey.BACK -> null
        }
    }
}

private fun buttonKey(menu: WebMenu, button: WebButton, key: WebKey, rows: List<WebRow>): WebStep = when (key) {
    WebKey.LEFT -> WebStep(WebMenu(button = WebButton.entries[(button.ordinal - 1).coerceAtLeast(0)]))
    WebKey.RIGHT -> WebStep(WebMenu(button = WebButton.entries[(button.ordinal + 1).coerceAtMost(WebButton.entries.lastIndex)]))
    WebKey.UP, WebKey.BACK -> WebStep(WebMenu())
    WebKey.DOWN -> WebStep(menu)
    WebKey.OK -> when (button) {
        WebButton.PLAY -> WebStep(menu, WebAction.Toggle)
        WebButton.MUTE -> WebStep(menu, WebAction.ToggleMute)
        WebButton.STEP_BACK -> WebStep(menu, WebAction.Seek(-1))
        WebButton.STEP_FORWARD -> WebStep(menu, WebAction.Seek(1))
        WebButton.SUBTITLES -> WebStep(menu.copy(row = WebRow.SUBTITLES.takeIf { it in rows } ?: rows.first()))
        WebButton.SETTINGS -> WebStep(menu.copy(row = rows.first()))
        WebButton.SOURCES -> WebStep(menu, WebAction.ChooseSource)
    }
}

private fun panelKey(menu: WebMenu, row: WebRow, key: WebKey, rows: List<WebRow>): WebStep {
    // The subtitle row can disappear while the panel is open.
    val index = rows.indexOf(row).coerceAtLeast(0)
    val current = rows[index]
    val change = { delta: Int ->
        WebStep(menu.copy(row = current), if (current == WebRow.SOURCE) WebAction.None else WebAction.Change(current, delta))
    }
    return when (key) {
        WebKey.UP -> WebStep(menu.copy(row = rows[(index - 1).coerceAtLeast(0)]))
        WebKey.DOWN -> WebStep(menu.copy(row = rows[(index + 1).coerceAtMost(rows.lastIndex)]))
        WebKey.BACK -> WebStep(menu.copy(row = null))
        WebKey.LEFT -> change(-1)
        WebKey.RIGHT -> change(1)
        WebKey.OK -> if (current == WebRow.SOURCE) WebStep(menu.copy(row = current), WebAction.ChooseSource) else change(1)
    }
}
