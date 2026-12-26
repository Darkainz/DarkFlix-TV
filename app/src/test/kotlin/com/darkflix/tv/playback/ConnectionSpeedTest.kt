package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionSpeedTest {
    private var stored = 0L
    private val speed = ConnectionSpeed(load = { stored }, save = { stored = it })

    @Test
    fun `nothing is assumed before a reliable measure`() {
        assertNull(speed.initial())
        speed.onMeasured(bytes = 850_000, estimateBps = 5_000_000)
        assertNull(speed.initial())
    }

    @Test
    fun `the last reliable speed gives the next starting point, with some caution`() {
        speed.onMeasured(bytes = 6_600_000, estimateBps = 12_000_000)
        speed.onMeasured(bytes = 10_600_000, estimateBps = 22_000_000)
        assertEquals(15_400_000L, speed.initial())
        speed.onMeasured(bytes = 10_600_000, estimateBps = 4_000_000)
        assertEquals(2_800_000L, speed.initial())
    }

    @Test
    fun `1080p is reached on a line that carries it, but only opens on one that carries it with ease`() {
        val announced1080p = 7_950_000
        // Speeds seen on a TV, the first while it was playing the small files of the 480p.
        assertTrue(10_366_000 * ConnectionSpeed.BANDWIDTH_FRACTION >= announced1080p)
        stored = 10_366_000
        assertTrue(speed.initial()!! * ConnectionSpeed.BANDWIDTH_FRACTION < announced1080p)
        stored = 22_000_000
        assertTrue(speed.initial()!! * ConnectionSpeed.BANDWIDTH_FRACTION >= announced1080p)
    }

    @Test
    fun `an absurd speed is kept within bounds`() {
        stored = 177_000_000
        assertEquals(ConnectionSpeed.MAX_BPS, speed.initial())
        stored = 1_000
        assertEquals(ConnectionSpeed.MIN_BPS, speed.initial())
    }
}
