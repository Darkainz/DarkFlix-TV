package com.darkflix.tv.desktop.system

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class AppIconTest {
    @Test
    fun `reads the pictures of the icon the installer uses`() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        for (pixels in listOf(64, 256)) assertArrayEquals(png, iconImage(pixels).copyOf(4))
    }
}
