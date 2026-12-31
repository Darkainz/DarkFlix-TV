package com.darkflix.tv.download

import com.darkflix.tv.core.SettingsFile

/**
 * Remembers the last language track the user explicitly chose in the download dialog, so the next
 * download preselects it. Nothing is chosen automatically before the first explicit pick.
 */
class DownloadLanguagePreference(private val file: SettingsFile? = null) {
    private var cached: String? = file?.getString(KEY_LANGUAGE, null)?.trim()?.takeIf { it.isNotEmpty() }

    /** Last chosen language label ("VOSTFR", "VF"...), or null when the user never picked one. */
    val language: String? get() = cached

    fun remember(language: String?) {
        val clean = language?.trim()?.takeIf { it.isNotEmpty() } ?: return
        cached = clean
        file?.edit { putString(KEY_LANGUAGE, clean) }
    }

    companion object {
        /** Name of the saved file on every platform. */
        const val FILE_NAME = "download_preferences"

        private const val KEY_LANGUAGE = "language"
    }
}
