// The Windows app (later macOS): its own screens over the shared logic.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.nucleus)
    alias(libs.plugins.ksp)
}

kotlin {
    jvmToolchain(17)
}

val appMain = "../app/src/main"
val appVersion = Regex("versionName = \"([^\"]+)\"")
    .find(layout.projectDirectory.file("../app/build.gradle.kts").asFile.readText())!!.groupValues[1]

// The palette and the player's icons are the Android app's own files, so the two apps cannot drift apart.
val sharedSources = tasks.register<Sync>("sharedSources") {
    from("$appMain/kotlin/com/darkflix/tv/ui/theme") { include("Color.kt") }
    from("$appMain/kotlin/com/darkflix/tv/ui/player") { include("PlayerIcons.kt") }
    into(layout.buildDirectory.dir("sharedSources"))
}
kotlin.sourceSets.main { kotlin.srcDir(sharedSources) }

// The app's texts and fonts, read from where the Android app keeps them.
tasks.processResources {
    from("$appMain/res/values/strings.xml") { into("strings"); rename { "fr.xml" } }
    from("$appMain/res/values-en/strings.xml") { into("strings"); rename { "en.xml" } }
    from("$appMain/res/font") { into("fonts") }
    val version = appVersion
    inputs.property("version", version)
    filesMatching("version.txt") { expand("version" to version) }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.desktop.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.nucleus.application)
    // Playback: Media Foundation for the video, WebView2 for the web readers.
    implementation(libs.nucleus.media.player)
    implementation(libs.nucleus.webview)
    // The view models run their work on the main dispatcher, which is Swing's here.
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.coil3.compose)
    implementation(libs.coil3.network.okhttp)
    implementation(libs.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.jna.platform)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

ksp {
    arg("room.generateKotlin", "true")
}

nucleus.application {
    mainClass = "com.darkflix.tv.desktop.MainKt"
}
