package com.darkflix.tv.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RowScrollTest {
    @Test
    fun `an arrow moves most of the visible width`() {
        assertEquals(800f, rowPageScroll(1000), 0.01f)
    }

    @Test
    fun `shift and the wheel move the row the way the wheel turns`() {
        assertEquals(150f, shiftWheelScroll(deltaX = 0f, deltaY = 1f, viewportWidth = 1000), 0.01f)
        assertEquals(-150f, shiftWheelScroll(deltaX = 0f, deltaY = -1f, viewportWidth = 1000), 0.01f)
    }

    @Test
    fun `a wheel already turned sideways is not lost`() {
        assertEquals(150f, shiftWheelScroll(deltaX = 1f, deltaY = 0f, viewportWidth = 1000), 0.01f)
    }
}
