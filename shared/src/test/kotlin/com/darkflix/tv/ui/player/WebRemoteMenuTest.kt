package com.darkflix.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebRemoteMenuTest {
    private val rows = listOf(WebRow.SPEED, WebRow.FIT, WebRow.STEP, WebRow.SOURCE)

    private fun press(vararg keys: WebKey): WebStep =
        keys.fold(WebStep(WebMenu())) { step, key -> webMenuKey(step.menu, key, rows)!! }

    @Test
    fun `with nothing selected the arrows seek and OK toggles`() {
        assertEquals(WebAction.Toggle, press(WebKey.OK).action)
        assertEquals(WebAction.Seek(-1), press(WebKey.LEFT).action)
        assertNull(webMenuKey(WebMenu(), WebKey.BACK, rows))
    }

    @Test
    fun `down selects the buttons, up and back leave them`() {
        assertEquals(WebButton.PLAY, press(WebKey.DOWN).menu.button)
        assertEquals(WebButton.MUTE, press(WebKey.DOWN, WebKey.RIGHT).menu.button)
        assertEquals(WebMenu(), press(WebKey.DOWN, WebKey.UP).menu)
        assertEquals(WebMenu(), press(WebKey.DOWN, WebKey.BACK).menu)
    }

    @Test
    fun `the last button opens the sources panel, apart from the settings`() {
        val toSources = arrayOf(WebKey.DOWN) + Array(WebButton.entries.size) { WebKey.RIGHT }
        assertEquals(WebButton.SOURCES, press(*toSources).menu.button)
        assertEquals(WebAction.ChooseSource, press(*toSources, WebKey.OK).action)
        assertNull(press(*toSources, WebKey.OK).menu.row)
    }

    @Test
    fun `the mute button toggles audio without opening settings`() {
        val mute = WebMenu(button = WebButton.MUTE)
        assertEquals(WebAction.ToggleMute, webMenuKey(mute, WebKey.OK, rows)!!.action)
    }

    @Test
    fun `the settings button opens the panel, which changes values and closes on back`() {
        val toSettings = arrayOf(WebKey.DOWN, WebKey.RIGHT, WebKey.RIGHT, WebKey.RIGHT, WebKey.RIGHT, WebKey.RIGHT, WebKey.OK)
        assertEquals(WebRow.SPEED, press(*toSettings).menu.row)
        assertEquals(WebAction.Change(WebRow.FIT, 1), press(*toSettings, WebKey.DOWN, WebKey.RIGHT).action)
        assertEquals(WebButton.SETTINGS, press(*toSettings, WebKey.BACK).menu.button)
        assertNull(press(*toSettings, WebKey.BACK).menu.row)
    }

    @Test
    fun `source is only chosen with OK`() {
        val source = WebMenu(WebButton.SETTINGS, WebRow.SOURCE)
        assertEquals(WebAction.None, webMenuKey(source, WebKey.RIGHT, rows)!!.action)
        assertEquals(WebAction.ChooseSource, webMenuKey(source, WebKey.OK, rows)!!.action)
    }

    @Test
    fun `subtitles opens on the first row when the page has no track`() {
        assertEquals(WebRow.SPEED, webMenuKey(WebMenu(button = WebButton.SUBTITLES), WebKey.OK, rows)!!.menu.row)
    }

    @Test
    fun `server and quality rows cycle when present in the active rows`() {
        val fullRows = listOf(WebRow.SERVER, WebRow.QUALITY, WebRow.SUBTITLES, WebRow.AUDIO, WebRow.SPEED, WebRow.SOURCE)
        val openSettings = arrayOf(WebKey.DOWN, WebKey.RIGHT, WebKey.RIGHT, WebKey.RIGHT, WebKey.RIGHT, WebKey.RIGHT, WebKey.OK)
        val opened = openSettings.fold(WebStep(WebMenu())) { step, key -> webMenuKey(step.menu, key, fullRows)!! }
        assertEquals(WebRow.SERVER, opened.menu.row)
        assertEquals(WebAction.Change(WebRow.SERVER, 1), webMenuKey(opened.menu, WebKey.RIGHT, fullRows)!!.action)
        val toQuality = webMenuKey(opened.menu, WebKey.DOWN, fullRows)!!
        assertEquals(WebRow.QUALITY, toQuality.menu.row)
        assertEquals(WebAction.Change(WebRow.QUALITY, -1), webMenuKey(toQuality.menu, WebKey.LEFT, fullRows)!!.action)
    }
}
