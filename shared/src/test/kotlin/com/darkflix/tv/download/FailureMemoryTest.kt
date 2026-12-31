package com.darkflix.tv.download

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.concurrent.thread

class FailureMemoryTest {
    /** Downloads of one title fail and are retried on several threads at once: none may be forgotten. */
    @Test
    fun `failures remembered concurrently are all kept`() {
        repeat(20) {
            val memory = FailureMemory(clock = { 0L })
            List(8) { worker ->
                thread { repeat(100) { i -> memory.remember("show", "r$worker-$i", null) } }
            }.forEach { it.join() }
            assertEquals(800, memory.recent("show").size)
        }
    }
}
