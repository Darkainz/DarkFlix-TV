@file:OptIn(dev.nucleusframework.window.ExperimentalNucleusApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.darkflix.tv.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.ui.BackKeys
import com.darkflix.tv.desktop.ui.DarkFlixApp
import com.darkflix.tv.desktop.ui.DarkFlixTheme
import dev.nucleusframework.application.Window
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.tao.v2.rememberWindowStateWithBounds
import java.io.File

/** `%LOCALAPPDATA%\DarkFlix`, unless DARKFLIX_DATA_DIR names another folder (to try the app from scratch). */
private fun dataDirectory(): File =
    System.getenv("DARKFLIX_DATA_DIR")?.let(::File)
        ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "DarkFlix")

fun main(args: Array<String>) {
    nucleusApplication(args, enableSingleInstance = true) {
        val container = androidx.compose.runtime.remember { DesktopContainer(dataDirectory()) }
        setSingletonImageLoaderFactory { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.httpClient })) }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(container.directory, "cache/images"))
                        .maxSizeBytes(300L * 1024 * 1024)
                        .build()
                }
                .build()
        }
        val keys = androidx.compose.runtime.remember { BackKeys() }
        Window(
            onCloseRequest = ::exitApplication,
            title = "DarkFlix",
            state = rememberWindowStateWithBounds(initialSize = DpSize(1280.dp, 800.dp)),
            minSize = DpSize(1024.dp, 640.dp),
            onKeyEvent = keys::handle,
        ) {
            DarkFlixTheme { DarkFlixApp(container, keys) }
        }
    }
}
