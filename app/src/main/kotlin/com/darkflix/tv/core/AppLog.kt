package com.darkflix.tv.core

/** Where diagnostics go. Each platform installs its own; until then they are dropped. */
object AppLog {
    interface Sink {
        fun info(tag: String, message: String)
        fun warn(tag: String, message: String)
    }

    @Volatile
    private var sink: Sink? = null

    fun install(sink: Sink?) {
        this.sink = sink
    }

    fun info(tag: String, message: String) {
        sink?.info(tag, message)
    }

    fun warn(tag: String, message: String) {
        sink?.warn(tag, message)
    }
}
