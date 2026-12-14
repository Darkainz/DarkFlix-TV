package com.darkflix.tv.data.catalog

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnimeSamaRateLimiterTest {
    @Test
    fun spacesAndSerializesConcurrentCallers() = runTest {
        val limiter = AnimeSamaRateLimiter(minIntervalMillis = 3_000L, clock = { currentTime })
        val starts = mutableListOf<Long>()
        var running = 0
        var maxRunning = 0

        List(3) {
            async {
                limiter.serialized {
                    running++
                    maxRunning = maxOf(maxRunning, running)
                    starts += currentTime
                    running--
                }
            }
        }.awaitAll()

        assertEquals(1, maxRunning)
        assertEquals(3, starts.size)
        assertTrue(starts.zipWithNext().all { (a, b) -> b - a >= 3_000L })
    }
}
