package com.darkflix.tv.desktop.playback

/** What the player needs from [LoopbackRelay]: local addresses for the streams it is allowed to read. */
interface StreamRelay {
    /** Called, from any thread, when a host refused a stream even after the retries. */
    var onRefused: ((status: Int) -> Unit)?

    fun register(url: String, headers: Map<String, String>, hls: Boolean, allowPrivateOrigin: Boolean = false): String
    fun registerSubtitle(url: String, headers: Map<String, String>, allowPrivateOrigin: Boolean = false): String

    /** Forgets every address and changes the token. */
    fun clear()
}
