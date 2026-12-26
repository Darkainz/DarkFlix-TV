package com.darkflix.tv.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLogTest {
    @After
    fun tearDown() = AppLog.install(null)

    @Test
    fun `lines reach the installed sink and are dropped without one`() {
        val lines = mutableListOf<String>()
        AppLog.info("t", "dropped")

        AppLog.install(object : AppLog.Sink {
            override fun info(tag: String, message: String) {
                lines += "I $tag $message"
            }

            override fun warn(tag: String, message: String) {
                lines += "W $tag $message"
            }
        })
        AppLog.info("t", "one")
        AppLog.warn("t", "two")

        assertEquals(listOf("I t one", "W t two"), lines)
    }
}
