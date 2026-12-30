package com.darkflix.tv.desktop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsTest {
    @Test
    fun theControlsLeaveOnlyAMovingPictureAndNeverFromUnderThePointer() {
        assertTrue(barsMayHide(playing = true, pointerOnBars = false))
        assertFalse(barsMayHide(playing = false, pointerOnBars = false))
        assertFalse(barsMayHide(playing = true, pointerOnBars = true))
    }
}
