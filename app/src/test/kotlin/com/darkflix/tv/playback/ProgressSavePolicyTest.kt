package com.darkflix.tv.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressSavePolicyTest {

    private val duration = 1_200_000L

    @Test
    fun `saves every ten seconds while playing, never on the first tick`() {
        val policy = ProgressSavePolicy()
        assertFalse(policy.shouldSaveOnTick(nowMs = 0, isPlaying = true, positionMs = 0, durationMs = duration))
        assertFalse(policy.shouldSaveOnTick(nowMs = 9_999, isPlaying = true, positionMs = 9_999, durationMs = duration))
        assertTrue(policy.shouldSaveOnTick(nowMs = 10_000, isPlaying = true, positionMs = 10_000, durationMs = duration))
        policy.markSaved(10_000, 10_000)
        assertFalse(policy.shouldSaveOnTick(nowMs = 15_000, isPlaying = true, positionMs = 15_000, durationMs = duration))
        assertTrue(policy.shouldSaveOnTick(nowMs = 20_000, isPlaying = true, positionMs = 20_000, durationMs = duration))
    }

    @Test
    fun `never saves while paused or with an unknown duration`() {
        val policy = ProgressSavePolicy()
        policy.markSaved(0, 0)
        assertFalse(policy.shouldSaveOnTick(nowMs = 60_000, isPlaying = false, positionMs = 5_000, durationMs = duration))
        assertFalse(policy.shouldSaveOnTick(nowMs = 60_000, isPlaying = true, positionMs = 5_000, durationMs = Long.MIN_VALUE + 1))
        assertFalse(policy.shouldSaveForced(positionMs = 5_000, durationMs = 0))
    }

    @Test
    fun `forced save skips a position already written`() {
        val policy = ProgressSavePolicy()
        assertTrue(policy.shouldSaveForced(positionMs = 42_000, durationMs = duration))
        policy.markSaved(1, 42_000)
        assertFalse(policy.shouldSaveForced(positionMs = 42_000, durationMs = duration))
        assertTrue(policy.shouldSaveForced(positionMs = 43_000, durationMs = duration))
    }

    @Test
    fun `reset starts a new interval`() {
        val policy = ProgressSavePolicy()
        policy.markSaved(0, 10_000)
        policy.reset()
        assertTrue(policy.shouldSaveForced(positionMs = 10_000, durationMs = duration))
        assertFalse(policy.shouldSaveOnTick(nowMs = 50_000, isPlaying = true, positionMs = 10_000, durationMs = duration))
    }
}
