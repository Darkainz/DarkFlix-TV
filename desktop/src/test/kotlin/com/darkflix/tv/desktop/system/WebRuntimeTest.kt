package com.darkflix.tv.desktop.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRuntimeTest {
    @Test
    fun `is there when any of Microsoft's keys gives a version`() {
        assertTrue(WebRuntime.present { key -> if (key.machine) null else "141.0.3537.57" })
    }

    @Test
    fun `is missing without a version, or with the one left by an uninstall`() {
        assertFalse(WebRuntime.present { null })
        assertFalse(WebRuntime.present { "0.0.0.0" })
        assertFalse(WebRuntime.present { "" })
    }
}
