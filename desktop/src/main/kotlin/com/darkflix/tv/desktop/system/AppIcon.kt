package com.darkflix.tv.desktop.system

import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun iconFile(): ByteArray = object {}.javaClass.getResourceAsStream("/darkflix.ico")!!.use { it.readBytes() }

/** The picture of darkflix.ico which is [pixels] wide, in the PNG form the file keeps it in. */
fun iconImage(pixels: Int): ByteArray {
    val bytes = iconFile()
    val icon = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    // Six bytes of header, then sixteen per picture: width first (0 means 256), length at 8, offset at 12.
    val entry = (0 until icon.getShort(4).toInt()).map { 6 + 16 * it }
        .first { (bytes[it].toInt() and 0xFF) == pixels % 256 }
    val offset = icon.getInt(entry + 12)
    return bytes.copyOfRange(offset, offset + icon.getInt(entry + 8))
}

/**
 * Gives the window [handle] the app's icon, for its taskbar button and the Alt+Tab list: without it Windows
 * shows Java's. The icon file is written into [directory], which Windows loads it from.
 */
fun setWindowIcons(handle: Long, directory: File) {
    if (handle == 0L) return
    directory.mkdirs()
    val file = File(directory, "darkflix.ico").apply { writeBytes(iconFile()) }
    val user32 = User32.INSTANCE
    // The small icon (wParam 0) and the big one (1), each at the size Windows asks for.
    for ((kind, metric) in listOf(0L to SM_CXSMICON, 1L to SM_CXICON)) {
        val size = user32.GetSystemMetrics(metric)
        val icon = user32.LoadImage(null, file.absolutePath, IMAGE_ICON, size, size, LR_LOADFROMFILE) ?: continue
        user32.SendMessage(HWND(Pointer(handle)), WM_SETICON, WPARAM(kind), LPARAM(Pointer.nativeValue(icon.pointer)))
    }
}

private const val SM_CXICON = 11
private const val SM_CXSMICON = 49
private const val IMAGE_ICON = 1
private const val LR_LOADFROMFILE = 0x0010
private const val WM_SETICON = 0x0080
