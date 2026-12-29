package com.darkflix.tv.desktop.system

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/**
 * Whether the Microsoft Edge WebView2 runtime, which the web readers need, is installed. Windows 11 ships it.
 * Read from the registry values Microsoft documents for this.
 */
object WebRuntime {
    data class Key(val machine: Boolean, val path: String)

    private const val CLIENT = "Microsoft\\EdgeUpdate\\Clients\\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}"
    private val keys = listOf(
        Key(machine = true, path = "SOFTWARE\\WOW6432Node\\$CLIENT"),
        Key(machine = true, path = "SOFTWARE\\$CLIENT"),
        Key(machine = false, path = "Software\\$CLIENT"),
    )

    val installed: Boolean by lazy { !Platform.isWindows() || present(::read) }

    fun present(version: (Key) -> String?): Boolean =
        keys.any { key -> version(key).let { !it.isNullOrBlank() && it != "0.0.0.0" } }

    private fun read(key: Key): String? = runCatching {
        val root = if (key.machine) WinReg.HKEY_LOCAL_MACHINE else WinReg.HKEY_CURRENT_USER
        Advapi32Util.registryGetStringValue(root, key.path, "pv")
    }.getOrNull()
}
