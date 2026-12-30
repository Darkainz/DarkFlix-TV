package com.darkflix.tv.desktop.playback

import com.darkflix.tv.playback.PlaybackFormatting

/** What the player needs from [LoopbackRelay]: local addresses for the streams it is allowed to read. */
interface StreamRelay {
    /** Called, from any thread, when a host refused a stream even after the retries. */
    var onRefused: ((status: Int) -> Unit)?

    /** The largest picture a master playlist is served with, or null to let the player choose. */
    var maxHeight: Int?

    /** Called, from any thread, with the picture heights a master playlist offers, highest first. */
    var onQualities: ((List<Int>) -> Unit)?

    /** The audio track a master playlist is served with: by [audioName] if it has it, else by [audioLanguage]. */
    var audioName: String?
    var audioLanguage: String?

    /** Called, from any thread, with the audio tracks a master playlist offers and the name of the one served. */
    var onAudios: ((List<AudioOption>, String) -> Unit)?

    fun register(url: String, headers: Map<String, String>, hls: Boolean, allowPrivateOrigin: Boolean = false): String
    fun registerSubtitle(url: String, headers: Map<String, String>, allowPrivateOrigin: Boolean = false): String

    /** Forgets every address and changes the token. */
    fun clear()
}

/** An audio rendition of a stream; [isDefault] is the one a player takes on its own. */
data class AudioOption(val name: String, val language: String?, val isDefault: Boolean = false)

/** The track asked for: the one [picked] by name, else one in the [preferred] language; null to leave the player its own. */
fun pickAudio(available: List<AudioOption>, picked: String?, preferred: String?): AudioOption? {
    val named = available.firstOrNull { it.name == picked }
    if (named != null) return named
    val language = PlaybackFormatting.normalizeLanguage(preferred) ?: return null
    val matches = available.filter { PlaybackFormatting.normalizeLanguage(it.language) == language }
    // The default of a language is its main track: another one may be a commentary.
    return matches.firstOrNull { it.isDefault } ?: matches.firstOrNull()
}

/** The height played when at most [wanted] is asked: the best one within it, else the smallest there is. */
fun pickHeight(available: List<Int>, wanted: Int?): Int? =
    wanted?.let { limit -> available.filter { it <= limit }.maxOrNull() ?: available.minOrNull() }
