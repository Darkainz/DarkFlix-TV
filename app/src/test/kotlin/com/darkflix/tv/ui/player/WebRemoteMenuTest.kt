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
}
