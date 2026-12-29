@file:OptIn(dev.nucleusframework.window.ExperimentalNucleusApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.darkflix.tv.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import com.darkflix.tv.core.AppLog
import com.darkflix.tv.desktop.ui.PlayerWindow
import com.darkflix.tv.desktop.web.AdFilterProxy
import com.darkflix.tv.playback.AdBlocker
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import dev.nucleusframework.window.tao.v2.WindowState
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.system.FileLog
import com.darkflix.tv.desktop.system.setWindowIcons
import com.darkflix.tv.desktop.ui.AppTitleBar
import com.darkflix.tv.desktop.ui.BackKeys
import com.darkflix.tv.desktop.ui.DarkFlixApp
import com.darkflix.tv.desktop.ui.DarkFlixTheme
import dev.nucleusframework.application.DecoratedWindow
import dev.nucleusframework.window.WindowScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.nucleusframework.application.nucleusApplication
import dev.nucleusframework.window.tao.v2.rememberWindowStateWithBounds
import java.io.File

/** `%LOCALAPPDATA%\DarkFlix`, unless DARKFLIX_DATA_DIR names another folder (to try the app from scratch). */
private fun dataDirectory(): File =
    System.getenv("DARKFLIX_DATA_DIR")?.let(::File)
        ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "DarkFlix")

/** Keeps what goes wrong, which an installed app has no console to show. */
private fun startLog() {
    val log = FileLog(File(dataDirectory(), "logs/darkflix.log"))
    AppLog.install(log)
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        log.error("Uncaught in ${thread.name}", error)
        previous?.uncaughtException(thread, error) ?: error.printStackTrace()
    }
}

fun main(args: Array<String>) {
    startLog()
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
                .crossfade(150)
                .build()
        }
        val keys = androidx.compose.runtime.remember { BackKeys() }
        androidx.compose.runtime.remember { startAdFilter(container) }
        androidx.compose.runtime.remember { container.updates.start() }
        val windowState = rememberWindowStateWithBounds(initialSize = DpSize(1280.dp, 800.dp))
        val playerWindow = androidx.compose.runtime.remember(windowState) { NucleusPlayerWindow(windowState) }
        DecoratedWindow(
            onCloseRequest = ::exitApplication,
            title = "DarkFlix",
            state = windowState,
            minSize = DpSize(1024.dp, 640.dp),
            onPreviewKeyEvent = { keys.player?.invoke(it) == true },
            onKeyEvent = keys::handle,
        ) {
            LaunchedEffect(Unit) {
                if (Platform.isWindows()) {
                    runCatching { setWindowIcons(nucleusWindow.unsafe.taoWindow?.nativeHandle ?: 0L, container.directory) }
                        .onFailure { AppLog.warn("DarkFlixDesktop", "Window icon: ${it.message}") }
                }
            }
            DarkFlixTheme {
                // No header over a full-screen video.
                val bar: (@Composable () -> Unit)? = if (state.isFullscreen) null else { { AppTitleBar() } }
                WindowScaffold(titleBar = bar) { DarkFlixApp(container, keys, playerWindow) }
            }
        }
    }
}

/**
 * The web view's startup arguments: no new windows, and every request through a local proxy which refuses
 * this computer and the local network to web pages, and blocks adverts while the setting asks for it. The
 * web view reads them once, when the first page opens, so this comes before the window.
 */
private fun startAdFilter(container: DesktopContainer) {
    if (!Platform.isWindows()) return
    val proxy = AdFilterProxy(AdBlocker::isBlockedHost) { container.playerPreferences.settings.value.adBlockEnabled }
    val filter = runCatching { proxy.start() }
        .onFailure { AppLog.warn("DarkFlixDesktop", "The ad filter could not start: ${it.message}") }
        .getOrNull()
        // Addresses of this computer go through the filter too.
        ?.let { " --proxy-server=127.0.0.1:$it --proxy-bypass-list=<-loopback> --force-webrtc-ip-handling-policy=disable_non_proxied_udp" }
    Kernel32.INSTANCE.SetEnvironmentVariable("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", "--block-new-web-contents" + filter.orEmpty())
}

private class NucleusPlayerWindow(private val state: WindowState) : PlayerWindow {
    private var before = WindowPlacement.Floating
    // The state cannot be read before the window is shown.
    override val isFullscreen: Boolean get() = state.isInitialized && state.placement == WindowPlacement.Fullscreen
    override val isMinimized: Boolean get() = state.isInitialized && state.isMinimized

    override fun setFullscreen(on: Boolean) {
        if (on == isFullscreen) return
        if (on) before = state.placement
        state.requestPlacement(if (on) WindowPlacement.Fullscreen else before)
    }
}
