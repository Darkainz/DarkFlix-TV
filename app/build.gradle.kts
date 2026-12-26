import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.darkflix.tv"
    compileSdk = 36

    testOptions {
        // android.util.Log and similar calls return defaults in JVM tests instead of throwing.
        unitTests.isReturnDefaultValues = true
    }

    defaultConfig {
        applicationId = "com.darkflix.tv"
        minSdk = 23
        targetSdk = 36
        versionCode = 9
        versionName = "0.3.7"
    }

    buildTypes {
        release {
            // R8: Compose runs several times faster optimised than as plain debug bytecode on a TV SoC.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // Writes res/xml/locales_config (fr, en) from the translated resources and links it from the
        // manifest: Android 13+ lists the app in "App languages". The default language is in resources.properties.
        generateLocaleConfig = true
    }
    // The language is chosen inside the app: every translation must stay in the APK/bundle.
    bundle {
        language {
            enableSplit = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = false
        shaders = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

/**
 * Lists the texts of `strings.xml` as Kotlin keys, so code meant to be shared with the desktop app can
 * name a text without Android's `R`. The second file gives each key its Android resource.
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
        fun names(tag: String): List<String> {
            val nodes = root.getElementsByTagName(tag)
            return (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("name") }
        }
        val texts = names("string")
        val plurals = names("plurals")
        val folder = outputDir.get().asFile.resolve("com/darkflix/tv/core").apply { mkdirs() }

        fun keys(holder: String, type: String, all: List<String>) =
            "object $holder {\n" + all.joinToString("") { "    val `$it` = $type(\"$it\")\n" } + "}\n"
        folder.resolve("Texts.kt").writeText(
            "package com.darkflix.tv.core\n\n" + keys("Texts", "TextKey", texts) + "\n" + keys("Plurals", "PluralKey", plurals),
        )

        fun ids(name: String, key: String, holder: String, resources: String, all: List<String>) =
            "internal val $name: Map<$key, Int> = mapOf(\n" +
                all.joinToString("") { "    $holder.`$it` to R.$resources.`$it`,\n" } + ")\n"
        folder.resolve("AndroidTextIds.kt").writeText(
            "package com.darkflix.tv.core\n\nimport com.darkflix.tv.R\n\n" +
                ids("androidTextIds", "TextKey", "Texts", "string", texts) + "\n" +
                ids("androidPluralIds", "PluralKey", "Plurals", "plurals", plurals),
        )
    }
}

androidComponents {
    onVariants { variant ->
        val textKeys = tasks.register<GenerateTextKeys>("generate${variant.name.replaceFirstChar(Char::uppercase)}TextKeys") {
            strings.set(layout.projectDirectory.file("src/main/res/values/strings.xml"))
        }
        variant.sources.kotlin!!.addGeneratedSourceDirectory(textKeys, GenerateTextKeys::outputDir)
    }
}

ksp {
    // Versioned Room schemas: required to write and test migrations from version 1 onwards.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // Compose core & TV Material3
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.tv.material)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Navigation 3
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dns.over.https)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation(libs.media3.effect)
    implementation(libs.jsoup)
    implementation(libs.androidx.webkit)
    implementation(libs.coil.compose)

    // Unit tests
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
