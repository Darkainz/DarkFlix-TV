package com.darkflix.tv.ui.player

import android.annotation.SuppressLint
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import kotlinx.coroutines.delay

/** Why an embedded page could not be shown. */
enum class EmbedFailure(val message: String) {
    TIMEOUT("Le lecteur web ne répond pas. Essayez une autre source."),
    RENDERER_GONE("Le lecteur web s’est arrêté de façon inattendue."),
    REFUSED("Adresse du lecteur web refusée (hôte, protocole ou port non autorisé)."),
}

/**
 * Plays a [com.darkflix.tv.provider.StreamKind.WEB_EMBED] source in a WebView.
 *
 * - Navigation stays on the embed host (and its subdomains), https only: links to other sites,
 *   pop-ups and redirects elsewhere are ignored.
 * - The WebView is destroyed when this composable leaves (stopLoading, about:blank, destroy).
 * - A crashed or killed renderer ([WebViewClient.onRenderProcessGone]) is reported instead of
 *   crashing the app.
 * - [onFailure] is called when the page does not finish loading within [timeoutMs].
 *
 * The page's own controls drive playback; DarkFlix cannot read its position.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmbeddedWebPlayer(
    url: String,
    headers: Map<String, String>,
    onBack: () -> Unit,
    onFailure: (EmbedFailure) -> Unit,
    modifier: Modifier = Modifier,
    timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    allowedNavigationHosts: Set<String> = emptySet(),
) {
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnFailure by rememberUpdatedState(onFailure)
    var pageLoaded by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf<EmbedFailure?>(null) }
    val allowed = remember(url, allowedNavigationHosts) {
        StreamMedia.isAllowedEmbedSource(url, allowedNavigationHosts)
    }
    val navigationHosts = remember(url, allowedNavigationHosts) {
        StreamMedia.embedNavigationHosts(url, allowedNavigationHosts)
    }
    val holder = remember(url) { WebViewHolder() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, holder) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    holder.webView?.onPause()
                    holder.webView?.evaluateJavascript(
                        """document.querySelectorAll('video,audio').forEach(media => media.pause())""",
                        null,
                    )
                }
                Lifecycle.Event.ON_START -> holder.webView?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(url, allowed) {
        if (!allowed) {
            failed = EmbedFailure.REFUSED
            currentOnFailure(EmbedFailure.REFUSED)
            return@LaunchedEffect
        }
        delay(timeoutMs)
        if (!pageLoaded && failed == null) {
            failed = EmbedFailure.TIMEOUT
            currentOnFailure(EmbedFailure.TIMEOUT)
        }
    }

    Box(modifier.fillMaxSize().background(DfxBackground)) {
        // Once the renderer is gone (or the page refused), the WebView leaves the composition and is destroyed.
        if (allowed && failed != EmbedFailure.RENDERER_GONE) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        holder.webView = this
                        configure()
                        isFocusable = true
                        setOnKeyListener { _, keyCode, event ->
                            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                                currentOnBack()
                                true
                            } else {
                                keyCode == KeyEvent.KEYCODE_BACK
                            }
                        }
                        webChromeClient = WebChromeClient()
                        webViewClient = RestrictedClient(
                            allowedHosts = navigationHosts,
                            onLoaded = { pageLoaded = true },
                            onRendererGone = {
                                holder.rendererGone = true
                                failed = EmbedFailure.RENDERER_GONE
                                currentOnFailure(EmbedFailure.RENDERER_GONE)
                            },
                        )
                        loadUrl(url, headers)
                        requestFocus()
                    }
                },
                onRelease = { holder.destroy() },
            )
        }
        if (allowed && !pageLoaded && failed == null) {
            Box(Modifier.fillMaxSize().background(DfxBackground.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                DarkFlixLoadingIndicator(label = "Chargement du lecteur web…")
            }
        }
    }
}

/** Keeps the WebView reference so it can be torn down safely, even after a renderer crash. */
private class WebViewHolder {
    var webView: WebView? = null
    var rendererGone = false

    fun destroy() {
        val view = webView ?: return
        webView = null
        (view.parent as? ViewGroup)?.removeView(view)
        if (!rendererGone) {
            // A dead renderer must not be used any more: only destroy() is allowed then.
            view.stopLoading()
            view.loadUrl("about:blank")
        }
        view.webChromeClient = null
        view.destroy()
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configure() {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.setSupportMultipleWindows(false)
    settings.javaScriptCanOpenWindowsAutomatically = false
}

private class RestrictedClient(
    private val allowedHosts: Set<String>,
    private val onLoaded: () -> Unit,
    private val onRendererGone: () -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        !StreamMedia.isEmbedNavigationAllowed(allowedHosts, request.url.toString())

    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
        if (url != "about:blank" && !StreamMedia.isEmbedNavigationAllowed(allowedHosts, url)) {
            view.stopLoading()
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (url == "about:blank") return
        onLoaded()
        // Starts the page's own <video> when it exposes one; harmless otherwise.
        view.evaluateJavascript(AUTOPLAY_SCRIPT, null)
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onRendererGone()
        // true: the app handled it (the WebView is removed and destroyed), so the process survives.
        return true
    }
}

private const val DEFAULT_TIMEOUT_MS = 15_000L

private val AUTOPLAY_SCRIPT = """
    (() => {
      document.querySelectorAll('video').forEach(video => {
        if (video.paused) {
          const p = video.play();
          if (p && p.catch) p.catch(() => {});
        }
      });
    })();
""".trimIndent()
