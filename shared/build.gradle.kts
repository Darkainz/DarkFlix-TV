import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

// Everything the Android app and the future desktop app have in common: sources, search, library,
// settings, playback rules and view models. Plain Kotlin on the JVM: no Android class in here.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-library`
    `java-test-fixtures`
}

kotlin {
    jvmToolchain(17)
}

/**
 * Lists the texts of the app's `strings.xml` as Kotlin keys, so shared code can name a text without
 * Android's `R`. The app maps each key to its resource (see its `GenerateTextIds`).
 */
abstract class GenerateTextKeys : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val strings: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(strings.get().asFile).documentElement
        fun keys(holder: String, type: String, tag: String): String {
            val nodes = root.getElementsByTagName(tag)
            val names = (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("name") }
            return "object $holder {\n" + names.joinToString("") { "    val `$it` = $type(\"$it\")\n" } + "}\n"
        }
        val folder = outputDir.get().asFile.resolve("com/darkflix/tv/core").apply { mkdirs() }
        folder.resolve("Texts.kt").writeText(
            "package com.darkflix.tv.core\n\n" + keys("Texts", "TextKey", "string") + "\n" + keys("Plurals", "PluralKey", "plurals"),
        )
    }
}

val textKeys = tasks.register<GenerateTextKeys>("generateTextKeys") {
    strings.set(layout.projectDirectory.file("../app/src/main/res/values/strings.xml"))
    outputDir.set(layout.buildDirectory.dir("generated/textKeys"))
}
kotlin.sourceSets.main { kotlin.srcDir(textKeys) }

tasks.test {
    // The French texts the tests read (see ResourceFileStringLookup).
    inputs.file("../app/src/main/res/values/strings.xml").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(libs.androidx.lifecycle.viewmodel)
    api(libs.room.common)
    implementation(libs.okhttp.dns.over.https)
    implementation(libs.jsoup)

    testFixturesImplementation(libs.junit)
    testFixturesImplementation(libs.kotlinx.coroutines.test)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
