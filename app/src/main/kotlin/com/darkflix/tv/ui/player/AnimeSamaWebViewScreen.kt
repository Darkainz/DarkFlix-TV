package com.darkflix.tv.ui.player

import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebSettings
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import kotlinx.coroutines.delay
import java.net.URI

@Composable
fun AnimeSamaWebViewScreen(
    url: String,
    onBack: () -> Unit,
) {
    var pageLoaded by remember { mutableStateOf(false) }
    var noVideo by remember { mutableStateOf(false) }
    val allowedHost = runCatching { URI(url).host?.lowercase() }.getOrNull()

    LaunchedEffect(url, pageLoaded) {
        if (pageLoaded) return@LaunchedEffect
        delay(12_000)
        if (!pageLoaded) {
            noVideo = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                WebView(viewContext).apply {
                    isFocusable = true
                    requestFocus()
                    setOnKeyListener { _, keyCode, event ->
                        if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                        when (keyCode) {
                            KeyEvent.KEYCODE_BACK -> {
                                onBack()
                                true
                            }
                            else -> false
                        }
                    }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            webView: WebView,
                            request: WebResourceRequest,
                        ): Boolean {
                            val scheme = request.url.scheme?.lowercase()
                            val host = request.url.host?.lowercase()
                            if (scheme != "https" || host.isNullOrBlank()) return true
                            val allowedEmbed = host.endsWith(".anime-sama.tv") ||
                                host.endsWith(".ansembed.net") ||
                                host.endsWith(".vidmoly.net") ||
                                host.endsWith(".vidmoly.to") ||
                                host.endsWith(".uqload.co") ||
                                host.endsWith(".uqload.io")
                            return host != allowedHost && !allowedEmbed
                        }

                        override fun onPageFinished(view: WebView, finishedUrl: String) {
                            pageLoaded = true
                            view.evaluateJavascript(
                                """
                                (() => {
                                  const videos = [...document.querySelectorAll('video')];
                                  videos.forEach(video => {
                                    video.muted = false;
                                    video.autoplay = true;
                                    const playPromise = video.play();
                                    if (playPromise && playPromise.catch) playPromise.catch(() => {});
                                  });
                                  return videos.length ? 'video-found' : 'waiting';
                                })();
                                """.trimIndent(),
                                null,
                            )
                            view.postDelayed({
                                view.evaluateJavascript(
                                    """
                                    (() => {
                                      const videos = [...document.querySelectorAll('video')];
                                      videos.forEach(video => {
                                        video.muted = false;
                                        video.autoplay = true;
                                        if (video.paused) {
                                          const playPromise = video.play();
                                          if (playPromise && playPromise.catch) playPromise.catch(() => {});
                                        }
                                      });
                                    })();
                                    """.trimIndent(),
                                    null,
                                )
                            }, 1_500)
                            view.evaluateJavascript(
                                """
                                (() => {
                                  const video = document.querySelector('video');
                                  const source = video ? video.currentSrc || video.src || '' : '';
                                  if (source) return 'video:' + source;
                                  const text = (document.body?.innerText || '').trim();
                                  const visible = [...document.querySelectorAll('*')]
                                    .some(el => {
                                      const s = getComputedStyle(el);
                                      const r = el.getBoundingClientRect();
                                      return s.display !== 'none' && s.visibility !== 'hidden' && r.width > 40 && r.height > 40;
                                    });
                                  return visible ? 'page' : 'blank';
                                })();
                                """.trimIndent(),
                            ) { result ->
                                val normalized = result.trim('"')
                                if (normalized.startsWith("video:")) {
                                    noVideo = false
                                } else if (normalized == "blank") {
                                    noVideo = true
                                }
                            }
                        }
                    }
                    webChromeClient = WebChromeClient()
                    loadUrl(url)
                }
            },
        )

        if (!pageLoaded && !noVideo) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB3090A0C)),
                contentAlignment = Alignment.Center,
            ) {
                DarkFlixLoadingIndicator(label = "Chargement du lecteur…")
            }
        }

        if (noVideo) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD1090A0C)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(DarkFlixSurface)
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (pageLoaded) {
                            "Aucun flux vidéo détecté"
                        } else {
                            "Le lecteur ne répond pas"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = DarkFlixTextPrimary,
                    )
                    Text(
                        text = if (pageLoaded) {
                            "Le lecteur affiche une page vide ou aucune vidéo détectable."
                        } else {
                            "La page du lecteur n’a pas fini de charger. Essayez un autre lecteur."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = DarkFlixTextPrimary,
                    )
                    Button(
                        onClick = onBack,
                        colors = ButtonDefaults.colors(
                            containerColor = DarkFlixPrimary,
                            contentColor = DarkFlixBackground,
                        ),
                    ) {
                        Text("Choisir un autre lecteur")
                    }
                }
            }
        }
    }
}
