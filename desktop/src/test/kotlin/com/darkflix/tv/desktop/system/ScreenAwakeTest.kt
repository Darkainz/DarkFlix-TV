package com.darkflix.tv.desktop.system

import com.sun.jna.Platform
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class ScreenAwakeTest {
    @Test
    fun windowsKeepsTheDisplayRequiredWhileAskedAndNoLonger() {
        assumeTrue(Platform.isWindows())
        ScreenAwake.set(true)
        // Each call answers what was in force until then.
        assertEquals(ScreenAwake.flags(true), ScreenAwake.set(false))
        assertEquals(ScreenAwake.flags(false), ScreenAwake.set(false))
    }
}
