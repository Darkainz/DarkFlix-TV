package com.darkflix.tv.desktop.data

import com.darkflix.tv.core.SettingsFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * [SettingsFile] kept as one small JSON file. A change is written to a second file that then replaces
 * the first, so a crash in the middle leaves the previous settings.
 */
class JsonSettingsFile(private val file: File) : SettingsFile {
    private val lock = Any()
    private var values: Map<String, JsonPrimitive> = read()

    private fun read(): Map<String, JsonPrimitive> = runCatching {
        (Json.parseToJsonElement(file.readText()) as JsonObject).mapValues { it.value as JsonPrimitive }
    }.getOrDefault(emptyMap())

    private fun value(key: String) = synchronized(lock) { values[key] }

    override fun getString(key: String, default: String?): String? = value(key)?.takeIf { it.isString }?.content ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = value(key)?.booleanOrNull ?: default
    override fun getInt(key: String, default: Int): Int = value(key)?.intOrNull ?: default
    override fun getFloat(key: String, default: Float): Float = value(key)?.floatOrNull ?: default
    override fun keys(): Set<String> = synchronized(lock) { values.keys.toSet() }

    override fun edit(changes: SettingsFile.Editor.() -> Unit) = synchronized(lock) {
        val removed = mutableSetOf<String>()
        val added = mutableMapOf<String, JsonPrimitive>()
        var cleared = false
        object : SettingsFile.Editor {
            override fun putString(key: String, value: String) { added[key] = JsonPrimitive(value) }
            override fun putBoolean(key: String, value: Boolean) { added[key] = JsonPrimitive(value) }
            override fun putInt(key: String, value: Int) { added[key] = JsonPrimitive(value) }
            override fun putFloat(key: String, value: Float) { added[key] = JsonPrimitive(value) }
            override fun remove(key: String) { removed += key }
            override fun clear() { cleared = true }
        }.changes()
        val next = (if (cleared) emptyMap() else values) - removed + added
        write(next)
        values = next
    }

    private fun write(next: Map<String, JsonPrimitive>) {
        file.parentFile.mkdirs()
        val temporary = File(file.path + ".tmp")
        temporary.writeText(JsonObject(next).toString())
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
