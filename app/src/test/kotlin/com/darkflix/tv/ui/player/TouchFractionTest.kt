package com.darkflix.tv.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class TouchFractionTest {
    private val delta = 0.0001f

    @Test
    fun `a touch on the start and on the end of the track give 0 and 1`() {
        assertEquals(0f, touchFraction(x = 8f, width = 208f, inset = 8f), delta)
        assertEquals(1f, touchFraction(x = 200f, width = 208f, inset = 8f), delta)
    }

    @Test
    fun `the middle of the track is one half`() {
        assertEquals(0.5f, touchFraction(x = 104f, width = 208f, inset = 8f), delta)
    }

    @Test
    fun `a drag past either end stays inside the track`() {
        assertEquals(0f, touchFraction(x = -50f, width = 208f, inset = 8f), delta)
        assertEquals(1f, touchFraction(x = 900f, width = 208f, inset = 8f), delta)
    }
}
