package com.darkflix.tv.core

import java.util.Locale
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/** Reads string resources in the app language. */
interface StringLookup {
    fun get(@StringRes id: Int, args: Array<out Any>): String
    fun plural(@PluralsRes id: Int, count: Int, args: Array<out Any>): String

    /** Locale of the texts, for names of languages and numbers. */
    fun locale(): Locale = Locale.FRENCH
}

/**
 * Text for code that has no Compose context: ViewModels, playback errors, provider labels.
 * Composables use `stringResource` instead. The app installs a lookup that follows the language chosen
 * in Settings ([AppLanguageStore]); JVM tests install one reading `res/values/strings.xml`.
 */
object AppStrings {
    @Volatile
    private var lookup: StringLookup? = null

    fun install(lookup: StringLookup) {
        this.lookup = lookup
    }

    fun get(@StringRes id: Int, vararg args: Any): String = current().get(id, args)

    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String = current().plural(id, count, args)

    /** Locale of the app language ("fr" or "en"). */
    fun locale(): Locale = current().locale()

    /**
     * The installed lookup. The app installs one before anything else runs; only JVM unit tests get
     * here without one, and they provide [TEST_LOOKUP] (French, read from `res/values/strings.xml`).
     */
    private fun current(): StringLookup = lookup ?: synchronized(this) {
        lookup ?: (Class.forName(TEST_LOOKUP).getDeclaredConstructor().newInstance() as StringLookup)
            .also { lookup = it }
    }

    private const val TEST_LOOKUP = "com.darkflix.tv.core.ResourceFileStringLookup"
}
