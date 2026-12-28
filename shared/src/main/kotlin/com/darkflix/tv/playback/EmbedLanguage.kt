package com.darkflix.tv.playback

import java.net.URI

/** Subtitle languages offered inside the web player, in the order they are cycled. */
val SUBTITLE_LANGUAGES = listOf("fr", "en", "es", "de", "it", "pt")

/**
 * The subtitle language some embeds take in their address (documented by each provider). Embeds that are
 * not listed offer no such parameter.
 */
object EmbedLanguage {

    private val PARAMETERS = mapOf(
        "vsembed.su" to "ds_lang",
        "vidfast.vc" to "sub",
        "embed.vidrift.net" to "sub",
        "bingeapi.st" to "sub_lang",
    )

    fun supports(url: String): Boolean = parameterFor(url) != null

    /** The language a press on the player's row leads to; with subtitles off, the first one only turns them on. */
    fun step(current: String?, enabled: Boolean, delta: Int): String {
        val index = SUBTITLE_LANGUAGES.indexOf(current)
        return when {
            index < 0 -> if (delta > 0) SUBTITLE_LANGUAGES.first() else SUBTITLE_LANGUAGES.last()
            !enabled -> SUBTITLE_LANGUAGES[index]
            else -> SUBTITLE_LANGUAGES[(index + delta).mod(SUBTITLE_LANGUAGES.size)]
        }
    }

    /** [url] asking for subtitles in [language]; unchanged when the embed takes none or [language] is null. */
    fun apply(url: String, language: String?): String {
        val parameter = parameterFor(url) ?: return url
        val code = language?.takeIf { it.length in 2..3 && it.all(Char::isLetter) } ?: return url
        val separator = if ('?' in url) '&' else '?'
        return "$url$separator$parameter=$code"
    }

    private fun parameterFor(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        PARAMETERS[host]?.let { return it }
        if (host.endsWith(".bingeapi.st") ||
            uri.rawQuery?.split('&')?.any { it == "sub_os=1" } == true
        ) {
            return "sub_lang"
        }
        return null
    }
}
