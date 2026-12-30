package com.darkflix.tv.desktop.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsTest {
    @Test
    fun theControlsLeaveOnlyAMovingPictureAndNeverFromUnderThePointer() {
        assertTrue(barsMayHide(playing = true, pointerOnBars = false, panelOpen = false))
        assertFalse(barsMayHide(playing = false, pointerOnBars = false, panelOpen = false))
        assertFalse(barsMayHide(playing = true, pointerOnBars = true, panelOpen = false))
    }

    /** Left registered, a list would keep the controls up and the sources panel's keys for itself. */
    @Test
    fun aListThatClosesNoLongerHoldsTheControlsOrTheKeys() {
        val open = mutableStateOf(false)
        val menus = mutableListOf<() -> Unit>()
        val close = { open.value = false }
        val scene = ImageComposeScene(10, 10) {
            ReportOpenMenu(open.value, close) { menu, shown -> if (shown) menus.add(menu) else menus.remove(menu) }
        }
        try {
            var frame = 0L
            repeat(2) {
                open.value = true
                scene.render(frame++ * FRAME_NANOS)
                assertEquals(1, menus.size)

                open.value = false
                scene.render(frame++ * FRAME_NANOS)
                assertEquals(0, menus.size)
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun theControlsStayWhileTheSourcesPanelIsOpen() {
        assertFalse(barsMayHide(playing = true, pointerOnBars = false, panelOpen = true))
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
    }
}
