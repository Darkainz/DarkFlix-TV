package com.darkflix.tv.ui.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PointerPositionTest {
    private fun PointerPosition.moved(keyCode: Int) = moved(keyCode, step = 10f, width = 100, height = 50)

    @Test
    fun `each arrow moves the pointer its way`() {
        val from = PointerPosition(50f, 25f)
        assertEquals(PointerPosition(40f, 25f), from.moved(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PointerPosition(60f, 25f), from.moved(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(PointerPosition(50f, 15f), from.moved(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PointerPosition(50f, 35f), from.moved(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test
    fun `the pointer stops at the edge, then lets the key go`() {
        val edge = PointerPosition(50f, 45f).moved(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(PointerPosition(50f, 50f), edge)
        assertNull(edge?.moved(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test
    fun `any other key is not the pointer's`() {
        assertNull(PointerPosition(50f, 25f).moved(KeyEvent.KEYCODE_BACK))
    }
}
