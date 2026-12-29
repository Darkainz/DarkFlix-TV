package com.darkflix.tv.desktop.system

import com.darkflix.tv.core.AppLog
import java.io.File
import java.time.LocalDateTime

/**
 * The installed app has no console: its diagnostics and crashes go to this file, so a problem can be
 * reported. One older file is kept.
 */
class FileLog(private val file: File, private val maxBytes: Long = 1_000_000) : AppLog.Sink {
    override fun info(tag: String, message: String) = write("I $tag: $message")

    override fun warn(tag: String, message: String) = write("W $tag: $message")

    fun error(tag: String, error: Throwable) = write("E $tag: ${error.stackTraceToString().trimEnd()}")

    @Synchronized
    private fun write(line: String) {
        runCatching {
            file.parentFile.mkdirs()
            if (file.length() > maxBytes) {
                val old = File(file.path + ".1")
                old.delete()
                file.renameTo(old)
            }
            file.appendText("${LocalDateTime.now()} $line\n")
        }
    }
}
