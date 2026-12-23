package com.darkflix.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The English resources must offer every French text, with the same placeholders. */
class TranslationParityTest {
    private fun texts(folder: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml")).documentElement
        val out = mutableMapOf<String, String>()
        fun children(parent: Element, tag: String) = parent.getElementsByTagName(tag).let { nodes ->
            (0 until nodes.length).map { nodes.item(it) as Element }.filter { it.parentNode == parent }
        }
        children(root, "string")
            .filter { it.getAttribute("translatable") != "false" }
            .forEach { out[it.getAttribute("name")] = it.textContent }
        children(root, "plurals").forEach { plural ->
            children(plural, "item").forEach { out["${plural.getAttribute("name")}#${it.getAttribute("quantity")}"] = it.textContent }
        }
        return out
    }

    private fun placeholders(text: String): List<String> =
        Regex("""%\d+\$[sdf.0-9]*[sdf]""").findAll(text).map { it.value }.sorted().toList()

    @Test
    fun `English has the same texts and placeholders as French`() {
        val french = texts("values")
        val english = texts("values-en")
        assertEquals(french.keys, english.keys)
        val mismatches = french.filter { (key, text) -> placeholders(text) != placeholders(english.getValue(key)) }.keys
        assertTrue("placeholders differ: $mismatches", mismatches.isEmpty())
    }
}
