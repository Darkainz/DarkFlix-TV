package com.darkflix.tv.ui.player

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.R
import com.darkflix.tv.core.AppLog
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixDialog
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Mist
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.net.URI

/**
 * The site's own check, shown to the viewer, who passes it. When it does not load, or when its result was
 * refused ([error]), its page gives way to the message and "Réessayer" takes the focus: a new check only
 * starts when the viewer asks for it.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ManualVerificationDialog(
    source: StreamSource,
    error: String?,
    onVerified: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spec = source.manualVerification ?: return
    val keyModule = spec.siteKeyModuleUrl ?: return
    val currentOnVerified by rememberUpdatedState(onVerified)
    var widgetError by remember(spec) { mutableStateOf(false) }
    var widgetShown by remember(spec) { mutableStateOf(false) }
    var onBack by remember { mutableStateOf(false) }
    val failed = widgetError || error != null
    val page = remember(spec) { VerificationPage() }
    val retryFocus = remember { FocusRequester() }

    DarkFlixDialog(title = stringResource(R.string.source_verification_title), onDismiss = onDismiss) {
        // A phone held sideways is not high enough for all of it.
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(FOCUS_GLOW),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.source_verification_message, source.label),
                style = MaterialTheme.typography.bodyMedium,
                color = Mist,
            )
            (if (widgetError) stringResource(R.string.source_verification_widget_error) else error)?.let {
                Text(it, color = DfxErrorText, style = MaterialTheme.typography.bodyMedium)
            }
            if (!failed) {
                if (!LocalView.current.isInTouchMode) {
                    Text(
                        stringResource(R.string.source_verification_pointer_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Mist,
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(WIDGET_HEIGHT).clip(RoundedCornerShape(12.dp)),
                    factory = { context ->
                        PointerWebView(context).apply {
                            page.webView = this
                            val bridge = VerificationBridge(
                                onShown = { post { widgetShown = true } },
                                onToken = { token -> post { if (page.webView === this) currentOnVerified(token) } },
                                onError = { post { if (page.webView === this) widgetError = true } },
                            )
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webChromeClient = WebChromeClient()
                            webViewClient = verificationWebClient(
                                portalUrl = spec.portalUrl,
                                onError = { widgetError = true },
                                onRendererGone = {
                                    page.rendererGone = true
                                    widgetError = true
                                },
                            )
                            addJavascriptInterface(bridge, BRIDGE_NAME)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            loadDataWithBaseURL(
                                spec.portalUrl,
                                challengeHtml(keyModule, spec.siteKeyExport, spec.action),
                                "text/html",
                                "UTF-8",
                                null,
                            )
                            requestFocus()
                        }
                    },
                    onRelease = { page.destroy() },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap)) {
                if (failed) {
                    DarkFlixButton(
                        text = stringResource(R.string.retry),
                        onClick = onRetry,
                        modifier = Modifier.focusRequester(retryFocus),
                        style = DarkFlixButtonStyle.Primary,
                    )
                }
                DarkFlixButton(
                    text = stringResource(R.string.back),
                    onClick = onDismiss,
                    modifier = Modifier.onFocusChanged { onBack = it.hasFocus },
                )
            }
        }
        LaunchedEffect(failed) { if (failed) retryFocus.requestFocusSafely() }
        // The page was not attached yet when it was made: the arrows reach it only from now on. A viewer who
        // has gone to "Retour" in the meantime stays there.
        LaunchedEffect(widgetShown) { if (widgetShown && !onBack) page.webView?.requestFocus() }
        // A page that hangs, or a WebView too old to read it, reports nothing by itself.
        LaunchedEffect(spec, failed) {
            if (failed) return@LaunchedEffect
            delay(WIDGET_TIMEOUT_MS)
            if (!widgetShown) widgetError = true
        }
    }
}

private val WIDGET_HEIGHT = 220.dp

/** Room for the glow of a focused button, which the scrolling column would cut. */
private val FOCUS_GLOW = 8.dp
private const val WIDGET_TIMEOUT_MS = 30_000L
private const val TAG = "ManualVerification"
private const val BRIDGE_NAME = "DarkFlixVerification"

/** The WebView of the check, and how to let go of it. */
private class VerificationPage {
    var webView: WebView? = null
    var rendererGone = false

    fun destroy() {
        val view = webView ?: return
        webView = null
        (view.parent as? ViewGroup)?.removeView(view)
        if (!rendererGone) {
            // A dead renderer must not be used any more: only destroy() is allowed then.
            view.removeJavascriptInterface(BRIDGE_NAME)
            view.stopLoading()
            view.loadUrl("about:blank")
        }
        view.webChromeClient = null
        view.destroy()
    }
}

private fun verificationWebClient(
    portalUrl: String,
    onError: () -> Unit,
    onRendererGone: () -> Unit,
): WebViewClient {
    val portalHost = runCatching { URI(portalUrl).host }.getOrNull()
    return object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val uri = request.url
            val host = uri.host
            // Anything else, such as the "Help" link of the check, is ignored: the check goes on.
            return uri.scheme != "https" || (host != portalHost && host != "challenges.cloudflare.com")
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            onError()
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: android.webkit.WebResourceError,
        ) {
            if (request.isForMainFrame) onError()
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: android.webkit.WebResourceResponse,
        ) {
            if (request.isForMainFrame && errorResponse.statusCode >= 400) onError()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRendererGone()
            // true: the app handled it (the WebView is removed and destroyed), so the process survives.
            return true
        }
    }
}

private fun challengeHtml(siteKeyModuleUrl: String, siteKeyExport: String, action: String): String {
    val module = JSONObject.quote(siteKeyModuleUrl)
    val export = JSONObject.quote(siteKeyExport)
    val quotedAction = JSONObject.quote(action)
    return """
        <!doctype html>
        <html>
          <head>
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              html, body { margin: 0; background: #17151b; color: #eee8df; font: 16px sans-serif; }
              body { min-height: 210px; display: grid; place-items: center; }
              #widget { min-height: 70px; }
            </style>
            <script src="https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit" async defer></script>
          </head>
          <body>
            <div id="widget"></div>
            <script>
              const bridge = window.DarkFlixVerification;
              const fail = reason => bridge.onError(String(reason));
              const turnstileReady = attempts => new Promise((resolve, reject) => {
                const look = left => {
                  if (window.turnstile) resolve(window.turnstile);
                  else if (left > 0) window.setTimeout(() => look(left - 1), 100);
                  else reject(new Error('turnstile'));
                };
                look(attempts);
              });
              // Imported from code, not declared: a module that does not load is then reported.
              import($module).then(async keys => {
                const siteKey = keys[$export];
                if (!siteKey) throw new Error('site key');
                const turnstile = await turnstileReady(100);
                turnstile.render('#widget', {
                  sitekey: siteKey,
                  action: $quotedAction,
                  theme: 'dark',
                  callback: token => bridge.onToken(token),
                  'error-callback': fail,
                  'expired-callback': fail
                });
                bridge.onShown();
              }).catch(fail);
            </script>
          </body>
        </html>
    """.trimIndent()
}

private class VerificationBridge(
    private val onShown: () -> Unit,
    private val onToken: (String) -> Unit,
    private val onError: () -> Unit,
) {
    @JavascriptInterface
    fun onShown() = onShown.invoke()

    @JavascriptInterface
    fun onToken(token: String) {
        if (token.length in 1..8192) onToken.invoke(token)
    }

    @JavascriptInterface
    fun onError(reason: String) {
        // Cloudflare's error code, or what kept the page from loading: nothing else tells them apart.
        AppLog.warn(TAG, "Verification widget failed: ${reason.take(200)}")
        onError.invoke()
    }
}
