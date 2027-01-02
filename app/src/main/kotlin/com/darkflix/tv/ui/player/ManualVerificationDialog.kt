package com.darkflix.tv.ui.player

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.R
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import org.json.JSONObject
import java.net.URI

@Composable
internal fun ManualVerificationDialog(
    source: StreamSource,
    error: String?,
    onVerified: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val spec = source.manualVerification ?: return
    val context = LocalContext.current
    val currentOnVerified by rememberUpdatedState(onVerified)
    var webView by remember { mutableStateOf<WebView?>(null) }
    var widgetError by remember(source.id) { mutableStateOf(false) }
    val bridge = remember {
        VerificationBridge(
            onToken = { token -> webView?.post { currentOnVerified(token) } },
            onError = { webView?.post { widgetError = true } },
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .background(Glass08, RoundedCornerShape(20.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.source_verification_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.source_verification_message, source.label),
                style = MaterialTheme.typography.bodyMedium,
                color = Mist,
            )
            (error ?: if (widgetError) stringResource(R.string.source_verification_widget_error) else null)?.let {
                Text(it, color = Color(0xFFFF8A75), style = MaterialTheme.typography.bodySmall)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(Color(0xFF17151B), RoundedCornerShape(12.dp)),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    factory = {
                        WebView(context).apply {
                            webView = this
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webChromeClient = WebChromeClient()
                            webViewClient = verificationWebClient(spec.portalUrl, bridge)
                            addJavascriptInterface(bridge, "DarkFlixVerification")
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            loadDataWithBaseURL(
                                spec.portalUrl,
                                challengeHtml(spec.siteKeyModuleUrl, spec.action),
                                "text/html",
                                "UTF-8",
                                null,
                            )
                            requestFocus()
                        }
                    },
                )
            }
            if (widgetError) {
                DarkFlixButton(
                    text = stringResource(R.string.retry),
                    onClick = {
                        widgetError = false
                        webView?.loadDataWithBaseURL(
                            spec.portalUrl,
                            challengeHtml(spec.siteKeyModuleUrl, spec.action),
                            "text/html",
                            "UTF-8",
                            null,
                        )
                    },
                )
            }
            DarkFlixButton(
                text = stringResource(R.string.back),
                onClick = onDismiss,
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.let {
                it.removeJavascriptInterface("DarkFlixVerification")
                it.stopLoading()
                it.loadUrl("about:blank")
                it.webChromeClient = null
                it.webViewClient = WebViewClient()
                it.destroy()
            }
            webView = null
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun verificationWebClient(portalUrl: String, bridge: VerificationBridge): WebViewClient {
    val portalHost = runCatching { URI(portalUrl).host }.getOrNull()
    return object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val uri = request.url
            val host = uri.host
            val allowed = uri.scheme == "https" &&
                (host == portalHost || host == "challenges.cloudflare.com")
            if (!allowed) bridge.onError()
            return !allowed
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            bridge.onError()
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: android.webkit.WebResourceError,
        ) {
            if (request.isForMainFrame) bridge.onError()
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: android.webkit.WebResourceResponse,
        ) {
            if (request.isForMainFrame && errorResponse.statusCode >= 400) bridge.onError()
        }
    }
}

private fun challengeHtml(siteKeyModuleUrl: String, action: String): String {
    val module = JSONObject.quote(siteKeyModuleUrl)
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
            <script type="module">
              import { TURNSTILE_SITE_KEY } from $module;
              let attempts = 0;
              const render = () => {
                if (!window.turnstile) {
                  if (++attempts < 100) window.setTimeout(render, 100);
                  else window.DarkFlixVerification.onError();
                  return;
                }
                if (!TURNSTILE_SITE_KEY) {
                  window.DarkFlixVerification.onError();
                  return;
                }
                window.turnstile.render('#widget', {
                  sitekey: TURNSTILE_SITE_KEY,
                  action: $quotedAction,
                  theme: 'dark',
                  callback: token => window.DarkFlixVerification.onToken(token),
                  'error-callback': () => window.DarkFlixVerification.onError(),
                  'expired-callback': () => window.DarkFlixVerification.onError()
                });
              };
              render();
            </script>
          </body>
        </html>
    """.trimIndent()
}

private class VerificationBridge(
    private val onToken: (String) -> Unit,
    private val onError: () -> Unit,
) {
    @JavascriptInterface
    fun onToken(token: String) {
        if (token.length in 1..8192) onToken.invoke(token)
    }

    @JavascriptInterface
    fun onError() = onError.invoke()
}
