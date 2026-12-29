package com.darkflix.tv.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeCheckTest {

    private fun check(old: Long, new: Long, position: Long) = ResumeCheck.check(old, new, position)

    @Test
    fun `resume check verdicts`() {
        val hour = 3_600_000L
        assertEquals(ResumeVerdict.SAME, check(hour, hour, 60_000L))
        // Unknown says nothing.
        assertEquals(ResumeVerdict.SAME, check(0L, 600_000L, 1_800_000L))
        assertEquals(ResumeVerdict.SAME, check(hour, 0L, 1_800_000L))
        // Past the end, or within its last ten seconds.
        assertEquals(ResumeVerdict.BEYOND_END, check(hour, 600_000L, 1_800_000L))
        assertEquals(ResumeVerdict.BEYOND_END, check(hour, hour, hour - 9_999L))
        assertEquals(ResumeVerdict.SAME, check(hour, hour, hour - 10_000L))
        // 90 s of difference are credits and adverts; 5 % of a long film is more than that.
        assertEquals(ResumeVerdict.SAME, check(1_200_000L, 1_290_000L, 60_000L))
        assertEquals(ResumeVerdict.DIFFERENT_LENGTH, check(1_200_000L, 1_290_001L, 60_000L))
        assertEquals(ResumeVerdict.SAME, check(2 * hour, 2 * hour - 360_000L, 60_000L))
        assertEquals(ResumeVerdict.DIFFERENT_LENGTH, check(2 * hour, 2 * hour - 360_001L, 60_000L))
    }
}
