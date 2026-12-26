package com.darkflix.tv.desktop.data

import com.darkflix.tv.core.AppLanguage
import com.darkflix.tv.core.KeySecretBox
import com.darkflix.tv.core.Plurals
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopDataTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `settings are read back by a new instance`() {
        val file = File(folder.root, "settings.json")
        JsonSettingsFile(file).edit {
            putString("name", "value")
            putBoolean("on", true)
            putInt("count", 3)
            putFloat("speed", 1.5f)
        }
        val read = JsonSettingsFile(file)
        assertEquals("value", read.getString("name", null))
        assertEquals(true, read.getBoolean("on", false))
        assertEquals(3, read.getInt("count", 0))
        assertEquals(1.5f, read.getFloat("speed", 0f))
        read.edit {
            clear()
            putString("kept", "yes")
        }
        assertEquals(setOf("kept"), JsonSettingsFile(file).keys())
    }

    @Test
    fun `a damaged settings file starts empty`() {
        val file = folder.newFile("broken.json").apply { writeText("{ not json") }
        assertEquals(emptySet<String>(), JsonSettingsFile(file).keys())
    }

    @Test
    fun `secrets survive a restart and the key is not stored in clear`() {
        val file = File(folder.root, "secrets.key")
        // Stands in for Windows' protection, which only exists on Windows.
        fun key() = WindowsSecretKey(file, protect = ::flip, unprotect = ::flip)
        val sealed = KeySecretBox(key()::get).seal("token")
        assertEquals("token", KeySecretBox(key()::get).open(sealed))
        assertFalse(file.readBytes().contentEquals(key().get().encoded))
    }

    @Test
    fun `texts follow the chosen language`() {
        val language = DesktopLanguage(JsonSettingsFile(File(folder.root, "language.json")), deviceTag = "de-DE")
        assertEquals("Accueil", language.get(Texts.nav_home, emptyArray()))
        language.set(AppLanguage.ENGLISH)
        assertEquals("Home", language.get(Texts.nav_home, emptyArray()))
        assertEquals("1 source", language.plural(Plurals.search_source_count, 1, arrayOf(1)))
        assertEquals("2 sources", language.plural(Plurals.search_source_count, 2, arrayOf(2)))
    }

    @Test
    fun `favorites are kept in the database`() = runBlocking {
        val file = File(folder.root, "library.db")
        val media = Media(id = "m1", title = "Titre", type = MediaType.MOVIE)
        val first = openDatabase<LibraryDatabase>(file)
        LibraryRepository(first.libraryDao()).toggleFavorite(media)
        first.close()
        val second = openDatabase<LibraryDatabase>(file)
        assertEquals(listOf("m1"), LibraryRepository(second.libraryDao()).favorites.first().map { it.id })
        second.close()
    }

    private fun flip(bytes: ByteArray) = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }
}
