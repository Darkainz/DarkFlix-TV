package com.darkflix.tv.core

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Stands in for lint's unused-resource check on texts, see `lint.xml`; the Windows app reads them too. */
class TextUsageTest {
    @Test
    fun `every text is used by the code or a resource`() {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/values/strings.xml")).documentElement
        val declared = listOf("string", "plurals").flatMap { tag ->
            val nodes = root.getElementsByTagName(tag)
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("name") }
        }
        val used = listOf("src/main", "../shared/src/main", "../desktop/src/main").asSequence().flatMap { File(it).walk() }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
            .flatMap { file -> REFERENCE.findAll(file.readText()).map { it.groupValues[1] } }
            .toSet()

        assertEquals(emptyList<String>(), declared.filterNot { it in used })
    }

    private companion object {
        /** `Texts.name`, `Plurals.name`, `R.string.name`, `R.plurals.name`, `@string/name`. */
        val REFERENCE = Regex("""(?:\bTexts\.|\bPlurals\.|R\.string\.|R\.plurals\.|@string/|@plurals/)`?(\w+)""")
    }
}
