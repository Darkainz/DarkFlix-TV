package com.darkflix.tv.desktop.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.StreamSource
import dev.nucleusframework.webview.request.RequestInterceptor
import dev.nucleusframework.webview.request.WebRequestInterceptResult
import dev.nucleusframework.webview.web.LoadingState
import dev.nucleusframework.webview.web.WebView
import dev.nucleusframework.webview.web.rememberWebViewNavigator
import dev.nucleusframework.webview.web.rememberWebViewState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** A reason the page is not shown or cannot be used. */
enum class WebFailure { REFUSED, TIMEOUT }

/** Sends a player command to the frame of the page that holds the video. */
class WebControl {
    var send: (frame: String, command: String) -> Unit = { _, _ -> }
}

/**
 * The page of a web source in the window. It stays on its own hosts, gets [WebScripts] before its own
 * scripts and is read a few times a second.
 */
@Composable
fun WebReader(
    source: StreamSource,
    blockAds: Boolean,
    capture: Boolean,
    dataDirectory: File,
    control: WebControl,
    session: () -> WebSession,
    events: WebSession.Events,
    /** The app's sources panel is open: the page then hands over the arrows and Enter. */
    panelOpen: Boolean,
    onFailure: (WebFailure) -> Unit,
    onSilent: (stillSilent: () -> Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberWebViewState("about:blank")
    remember(state) {
        state.webSettings.desktopWebSettings.apply {
            initScript = WebScripts.forPage(blockAds, capture)
            this.dataDirectory = dataDirectory.absolutePath
            autoplayWithoutUserInteraction = true
            enableDevtools = false
            enableClipboard = false
        }
    }
    val allowed = source.navigationAllowedHosts.ifEmpty { setOfNotNull(StreamMedia.hostOf(source.url)) }
    val interceptor = remember(source.url) {
        object : RequestInterceptor {
            override fun onInterceptUrlRequest(
                request: dev.nucleusframework.webview.request.WebRequest,
                navigator: dev.nucleusframework.webview.web.WebViewNavigator,
            ): WebRequestInterceptResult =
                if (request.url.startsWith("about:") || StreamMedia.isEmbedNavigationAllowed(allowed, request.url)) {
                    WebRequestInterceptResult.Allow
                } else {
                    WebRequestInterceptResult.Reject
                }
        }
    }
    val navigator = rememberWebViewNavigator(rememberCoroutineScope(), interceptor)
    val fail by rememberUpdatedState(onFailure)
    val silent by rememberUpdatedState(onSilent)
    val panel by rememberUpdatedState(panelOpen)

    WebView(state, modifier, navigator)

    // Told at once, so that the first arrow is the panel's.
    var toldPanel by remember { mutableStateOf(false) }
    LaunchedEffect(panelOpen) {
        if (panelOpen || toldPanel) navigator.evaluateJavaScript(panelScript(panelOpen))
        toldPanel = panelOpen
    }

    LaunchedEffect(source.url) {
        control.send = { frame, command ->
            navigator.evaluateJavaScript(
                "window.__dfxSend && window.__dfxSend(${JsonPrimitive(frame)}, ${JsonPrimitive(command)})",
            )
        }
        if (!StreamMedia.isAllowedEmbedSource(source.url, source.navigationAllowedHosts)) {
            fail(WebFailure.REFUSED)
            return@LaunchedEffect
        }
        // The view takes a moment to exist: an address given before that is lost.
        delay(VIEW_DELAY_MS)
        navigator.loadUrl(source.url, source.headers)
        launch {
            delay(LOAD_TIMEOUT_MS)
            if (state.loadingState !is LoadingState.Finished) fail(WebFailure.TIMEOUT)
        }
        while (true) {
            delay(POLL_MS)
            // Said again while it is open: a page loaded meanwhile does not know it.
            if (panel) navigator.evaluateJavaScript(panelScript(true))
            navigator.evaluateJavaScript("window.__dfxTake ? window.__dfxTake() : '[]'") { result ->
                session().take(unquote(result), events)
            }
            val page = session()
            if (page.silent()) silent(page::stillSilent)
        }
    }
}

private fun panelScript(open: Boolean) = "window.__dfxPanel && window.__dfxPanel($open)"

/** The web view answers with the result as JSON: a string comes back quoted. */
internal fun unquote(result: String): String {
    val element = runCatching { Json.parseToJsonElement(result) }.getOrNull()
    return if (element is JsonPrimitive && element.isString) element.content else result
}

private const val VIEW_DELAY_MS = 800L
private const val POLL_MS = 300L
private const val LOAD_TIMEOUT_MS = 20_000L
