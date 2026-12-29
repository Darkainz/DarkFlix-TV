// The Windows app (later macOS): its own screens over the shared logic.
import dev.nucleusframework.desktop.application.dsl.TargetFormat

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
// The Android app's version, unless a release passes its own: a beta is "-PdesktopVersion=0.3.8-beta.1".
val appVersion = providers.gradleProperty("desktopVersion").orNull
    ?: Regex("versionName = \"([^\"]+)\"")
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
    // The window's title bar and taskbar show the installer's icon.
    from("icons") { include("darkflix.ico") }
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
    implementation(libs.nucleus.updater)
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

    nativeDistributions {
        targetFormats(TargetFormat.Nsis)
        // Windows recognises an installed copy by this name: changing it would install a second app.
        packageName = "DarkFlix"
        appName = "DarkFlix"
        packageVersion = appVersion
        vendor = "DarkFlix"
        description = "DarkFlix for Windows"
        // Beyond the plugin's defaults: the player's loopback relay, and the window library's watchdog.
        modules("jdk.httpserver", "java.management")
        windows {
            iconFile.set(project.file("icons/darkflix.ico"))
            nsis {
                // Real pages for installing and uninstalling. No choice of folder: uninstalling erases it.
                oneClick = false
                allowToChangeInstallationDirectory = false
                license.set(rootProject.file("LICENSE"))
                includeScript.set(project.file("installer/darkflix.nsh"))
                multiLanguageInstaller = true
                installerLanguages = listOf("en_US", "fr_FR")
                perMachine = false
                allowElevation = false
                createDesktopShortcut = true
                createStartMenuShortcut = true
                runAfterFinish = true
                deleteAppDataOnUninstall = false
                installerIcon.set(project.file("icons/darkflix.ico"))
                installerHeader.set(project.file("installer/header.bmp"))
                installerSidebar.set(project.file("installer/sidebar.bmp"))
                uninstallerIcon.set(project.file("icons/darkflix.ico"))
            }
        }
    }
}
