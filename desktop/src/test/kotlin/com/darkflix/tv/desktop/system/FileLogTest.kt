package com.darkflix.tv.desktop.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `keeps lines and crashes, and starts a new file past its size`() {
        val file = File(folder.root, "logs/darkflix.log")
        val log = FileLog(file, maxBytes = 2_000)
        log.info("Tag", "hello")
        log.error("Crash", IllegalStateException("boom"))
        val text = file.readText()
        assertTrue(text.contains("I Tag: hello"))
        assertTrue(text.contains("IllegalStateException: boom"))
        repeat(100) { log.warn("Tag", "line $it") }
        assertTrue(file.length() <= 2_100)
        assertTrue(File(file.parentFile, "darkflix.log.1").exists())
        assertEquals(2, file.parentFile.listFiles()!!.size)
    }

    @Test
    fun `a folder that cannot be written is not a crash`() {
        val blocked = folder.newFile("taken")
        FileLog(File(blocked, "darkflix.log")).info("Tag", "nowhere")
    }
}
