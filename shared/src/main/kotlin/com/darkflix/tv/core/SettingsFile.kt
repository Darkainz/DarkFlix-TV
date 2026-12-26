package com.darkflix.tv.core

/** One small file of saved settings. Each platform brings its own; Android uses [SharedPreferencesFile]. */
interface SettingsFile {
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getInt(key: String, default: Int): Int
    fun getFloat(key: String, default: Float): Float

    /** The keys that currently hold a value. */
    fun keys(): Set<String>

    /** Applies every change made in [changes] together. */
    fun edit(changes: Editor.() -> Unit)

    interface Editor {
        fun putString(key: String, value: String)
        fun putBoolean(key: String, value: Boolean)
        fun putInt(key: String, value: Int)
        fun putFloat(key: String, value: Float)
        fun remove(key: String)

        /** Empties the file; values put in the same edit are kept. */
        fun clear()
    }
}
