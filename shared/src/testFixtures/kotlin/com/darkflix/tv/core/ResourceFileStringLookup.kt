package com.darkflix.tv.core

import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * JVM unit tests have no Android resources: this reads the default (French) `res/values/strings.xml`
 * so code using [AppStrings] gets the same texts as on a French device. [AppStrings] loads it by name
 * when no lookup was installed, so tests need no set-up.
 */
class ResourceFileStringLookup(
    file: File = File(MODULE_RES),
) : StringLookup {
    private val strings = mutableMapOf<String, String>()
    private val plurals = mutableMapOf<String, Map<String, String>>()

    init {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = document.documentElement
        root.childElements("string").forEach { strings[it.getAttribute("name")] = unescape(it.textContent) }
        root.childElements("plurals").forEach { plural ->
            plurals[plural.getAttribute("name")] = plural.childElements("item")
                .associate { it.getAttribute("quantity") to unescape(it.textContent) }
        }
    }

    override fun get(key: TextKey, args: Array<out Any>): String {
        val text = strings[key.name] ?: error("Missing string resource ${key.name}")
        return if (args.isEmpty()) text else String.format(Locale.FRENCH, text, *args)
    }

    override fun plural(key: PluralKey, count: Int, args: Array<out Any>): String {
        val items = plurals[key.name] ?: error("Missing plurals resource ${key.name}")
        // French: 0 and 1 are "one".
        val text = items[if (count <= 1) "one" else "other"] ?: items.getValue("other")
        return String.format(Locale.FRENCH, text, *args)
    }

    private fun Element.childElements(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }.filter { it.parentNode == this }
    }

    private companion object {
        /** The app's French texts, seen from either module: Gradle runs unit tests from the module directory. */
        const val MODULE_RES = "../app/src/main/res/values/strings.xml"

        /** Android's string escapes: surrounding quotes, \' \" \n \t \@ \? and \\. */
        fun unescape(raw: String): String {
            val text = raw.trim().let { if (it.length >= 2 && it.startsWith('"') && it.endsWith('"')) it.substring(1, it.length - 1) else it }
            val out = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\\' && i + 1 < text.length) {
                    when (val next = text[i + 1]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        else -> out.append(next)
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }
    }
}
