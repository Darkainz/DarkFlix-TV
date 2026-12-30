package com.darkflix.tv.desktop.system

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32

/**
 * Keeps the display on while a video plays: the native player asks Windows for nothing, and a film watched
 * without touching the mouse would be blanked. To be called from the same thread each time (the UI's).
 */
object ScreenAwake {
    private const val CONTINUOUS = -0x80000000
    private const val SYSTEM_REQUIRED = 0x00000001
    private const val DISPLAY_REQUIRED = 0x00000002

    fun flags(on: Boolean): Int = if (on) CONTINUOUS or SYSTEM_REQUIRED or DISPLAY_REQUIRED else CONTINUOUS

    /** Returns the state in force before the call, or 0 where there is none to set. */
    fun set(on: Boolean): Int =
        if (Platform.isWindows()) Kernel32.INSTANCE.SetThreadExecutionState(flags(on)) else 0
}
