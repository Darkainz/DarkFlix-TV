package com.darkflix.tv.core

/** One small file of saved settings. Each platform brings its own; Android uses [SharedPreferencesFile]. */
interface SettingsFile {
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean

    /** Applies every change made in [changes] together. */
    fun edit(changes: Editor.() -> Unit)

    interface Editor {
        fun putString(key: String, value: String)
        fun putBoolean(key: String, value: Boolean)
        fun remove(key: String)
    }
}
