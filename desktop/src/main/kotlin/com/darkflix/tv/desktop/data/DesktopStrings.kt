package com.darkflix.tv.desktop.data

import com.darkflix.tv.core.AppLanguage
import com.darkflix.tv.core.ContentLanguage
import com.darkflix.tv.core.LanguageRules
import com.darkflix.tv.core.PluralKey
import com.darkflix.tv.core.SettingsFile
import com.darkflix.tv.core.StringLookup
import com.darkflix.tv.core.TextKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.w3c.dom.Element
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The texts of one `strings.xml` of the Android app. */
class TextTable(xml: String) {
    val strings = mutableMapOf<String, String>()
    val plurals = mutableMapOf<String, Map<String, String>>()

    init {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream()).documentElement
        root.children("string").forEach { strings[it.getAttribute("name")] = unescape(it.textContent) }
        root.children("plurals").forEach { plural ->
            plurals[plural.getAttribute("name")] =
                plural.children("item").associate { it.getAttribute("quantity") to unescape(it.textContent) }
        }
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }.filter { it.parentNode == this }
    }

    private companion object {
        /** Android's string escapes: surrounding quotes, \' \" \n \t \@ \? and \\. */
        fun unescape(raw: String): String {
            val trimmed = raw.trim()
            val text = if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed
            }
            return Regex("""\\(.)""").replace(text) {
                when (val next = it.groupValues[1]) {
                    "n" -> "\n"
                    "t" -> "\t"
                    else -> next
                }
            }
        }
    }
}

/** The app language on the PC: the saved choice and the texts that go with it. */
class DesktopLanguage(
    private val file: SettingsFile,
    private val deviceTag: String = Locale.getDefault().toLanguageTag(),
) : StringLookup {
    private val tables = mapOf(
        AppLanguage.FRENCH to table("fr"),
        AppLanguage.ENGLISH to table("en"),
    )
    private val state = MutableStateFlow(AppLanguage.fromStored(file.getString(KEY, null)) ?: AppLanguage.DEFAULT)

    val language: StateFlow<AppLanguage> = state.asStateFlow()

    fun set(language: AppLanguage) {
        file.edit { putString(KEY, AppLanguage.stored(language)) }
        state.value = language
    }

    /** Metadata language, read by the providers on every request. */
    fun content(): ContentLanguage = LanguageRules.content(state.value, listOf(deviceTag))

    private fun effective() = LanguageRules.effective(state.value, listOf(deviceTag))

    override fun locale(): Locale = Locale.forLanguageTag(effective().tag!!)

    override fun get(key: TextKey, args: Array<out Any>): String {
        val text = tables.getValue(effective()).strings[key.name] ?: tables.getValue(AppLanguage.FRENCH).strings.getValue(key.name)
        return if (args.isEmpty()) text else String.format(locale(), text, *args)
    }

    override fun plural(key: PluralKey, count: Int, args: Array<out Any>): String {
        val language = effective()
        val items = tables.getValue(language).plurals.getValue(key.name)
        // French counts 0 as "one"; English does not.
        val one = if (language == AppLanguage.FRENCH) count <= 1 else count == 1
        val text = items[if (one) "one" else "other"] ?: items.getValue("other")
        return String.format(locale(), text, *args)
    }

    private fun table(name: String) =
        TextTable(checkNotNull(javaClass.getResource("/strings/$name.xml")) { "Missing texts: $name" }.readText())

    private companion object {
        const val KEY = "language"
    }
}
