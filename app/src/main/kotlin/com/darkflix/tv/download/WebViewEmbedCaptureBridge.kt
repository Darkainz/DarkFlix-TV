package com.darkflix.tv.download

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.darkflix.tv.playback.AdBlocker
import com.darkflix.tv.playback.EmbedHardening
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Android [EmbedCaptureBridge]: loads a WEB_EMBED page in a tiny invisible (alpha=0, 4x4 px) WebView,
 * watches its network requests and verifies candidate HLS/DASH manifests over HTTP before returning
 * them to [DownloadRepository]. Never displays anything in the download menu.
 *
 * Lifetime and load bounds:
 * - at most [maxConcurrent] WebViews exist across the whole app (shared semaphore on this singleton);
 * - each page lives at most [pageTimeoutMillis] and stops on the first verified master playlist;
 * - cancellation of the calling coroutine destroys the WebView and cancels its HTTP checks on the main thread.
 */
class WebViewEmbedCaptureBridge(
    context: Context,
    httpClient: OkHttpClient,
    private val maxConcurrent: Int = 4,
    private val pageTimeoutMillis: Long = DEFAULT_PAGE_TIMEOUT_MILLIS,
) : EmbedCaptureBridge {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val semaphore = Semaphore(maxConcurrent)
    private val verifyClient = httpClient.newBuilder()
        .cache(null)
        .callTimeout(VERIFY_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .connectTimeout(3_000L, TimeUnit.MILLISECONDS)
        .readTimeout(VERIFY_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .build()

    @Volatile
    private var foregroundActivity: Activity? = null

    init {
        (appContext as? Application)?.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) {
                    foregroundActivity = activity
                }
                override fun onActivityResumed(activity: Activity) {
                    foregroundActivity = activity
                }
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) {
                    if (foregroundActivity === activity) foregroundActivity = null
                }
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) {
                    if (foregroundActivity === activity) foregroundActivity = null
                }
            },
        )
    }

    override suspend fun capture(source: StreamSource): List<StreamSource> = semaphore.withPermit {
        suspendCancellableCoroutine { continuation ->
            val session = Session(source, continuation)
            continuation.invokeOnCancellation { session.cancel() }
            mainHandler.post { session.start() }
        }
    }

    private data class VerifiedManifest(
        val url: String,
        val kind: StreamKind,
        val headers: Map<String, String>,
        val isMaster: Boolean,
    )

    private inner class Session(
        private val source: StreamSource,
        private val continuation: CancellableContinuation<List<StreamSource>>,
    ) {
        private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var webView: WebView? = null
        private var collector: EmbedRequestCollector? = null
        private var cleaned = false
        private var rendererGone = false
        private var userAgent: String = ""
        private var verifying = 0
        private val attempted = linkedSetOf<String>()
        private val masters = linkedMapOf<String, VerifiedManifest>()
        private val fallbacks = linkedMapOf<String, VerifiedManifest>()
        private var fallbackScheduled = false

        private val timeoutRunnable = Runnable { finishNow() }
        private val fallbackRunnable = Runnable {
            fallbackScheduled = false
            if (masters.isEmpty()) finishNow()
        }

        @SuppressLint("SetJavaScriptEnabled")
        fun start() {
            if (cleaned || !continuation.isActive) {
                cleanup()
                return
            }
            try {
                val activity = foregroundActivity
                val view = if (activity != null) WebView(activity) else WebView(appContext)
                webView = view
                view.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    userAgentString = EmbedHardening.browserUserAgent(userAgentString)
                }
                userAgent = view.settings.userAgentString.orEmpty()
                collector = EmbedRequestCollector(embedUrl = source.url, userAgent = userAgent)
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(view, true)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    listOf(
                        EmbedHardening.POPUP_GUARD_SCRIPT,
                        EmbedHardening.FRAME_OVERLAY_SCRIPT,
                        EmbedHardening.FRAME_AUTOPLAY_SCRIPT,
                        MUTE_MEDIA_SCRIPT,
                    ).forEach { script -> WebViewCompat.addDocumentStartJavaScript(view, script, setOf("*")) }
                }
                view.webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(
                        view: WebView,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: android.os.Message,
                    ): Boolean = false
                }
                view.webViewClient = CaptureClient()
                if (activity != null) {
                    val root = activity.findViewById<ViewGroup>(android.R.id.content)
                    if (root != null) {
                        view.alpha = 0f
                        view.isFocusable = false
                        view.isFocusableInTouchMode = false
                        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        view.visibility = View.VISIBLE
                        root.addView(view, FrameLayout.LayoutParams(4, 4, Gravity.TOP or Gravity.START))
                    }
                }
                mainHandler.postDelayed(timeoutRunnable, pageTimeoutMillis)
                view.loadUrl(source.url)
            } catch (_: Exception) {
                finishNow()
            }
        }

        fun cancel() {
            mainHandler.post { cleanup() }
        }

        private inner class CaptureClient : WebViewClient() {
            private var allowedHosts = StreamMedia.embedNavigationHosts(source.url, source.navigationAllowedHosts)
            private var mirrors = 0
            private var pageShown = false

            private fun followMirror(target: String) {
                val host = StreamMedia.mirrorHost(source.url, target) ?: return
                if (host in allowedHosts || mirrors >= MAX_MIRRORS) return
                mirrors++
                allowedHosts = allowedHosts + host
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (url != "about:blank") pageShown = true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (request.isForMainFrame) followMirror(target)
                return !StreamMedia.isEmbedNavigationAllowed(allowedHosts, target)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (url != "about:blank" && !StreamMedia.isEmbedNavigationAllowed(allowedHosts, url)) {
                    view.stopLoading()
                    return
                }
                if (url != "about:blank") {
                    view.evaluateJavascript(EmbedHardening.POPUP_GUARD_SCRIPT, null)
                    view.evaluateJavascript(EmbedHardening.OVERLAY_CLEANER_SCRIPT, null)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url == "about:blank" || cleaned) return
                pageShown = true
                view.evaluateJavascript(EmbedHardening.POPUP_GUARD_SCRIPT, null)
                view.evaluateJavascript(EmbedHardening.FRAME_AUTOPLAY_SCRIPT, null)
                view.evaluateJavascript(MUTE_MEDIA_SCRIPT, null)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError,
            ) {
                if (request.isForMainFrame && !pageShown) finishNow()
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (!pageShown && StreamMedia.isEmbedNavigationAllowed(allowedHosts, error.url)) finishNow()
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                rendererGone = true
                finishNow()
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (AdBlocker.shouldBlock(url) || isMediaSegment(url)) return emptyResponse()
                val headers = request.requestHeaders ?: emptyMap()
                mainHandler.post {
                    if (cleaned) return@post
                    collector?.onRequest(url, headers)
                    pumpVerification()
                }
                return null
            }
        }

        private fun pumpVerification() {
            if (cleaned) return
            val currentCollector = collector ?: return
            while (verifying < MAX_CONCURRENT_VERIFICATIONS && attempted.size < MAX_VERIFY_ATTEMPTS) {
                val next = currentCollector.candidates().firstOrNull { it.url !in attempted } ?: break
                attempted += next.url
                verifying++
                ioScope.launch {
                    val verified = verifyManifest(next)
                    mainHandler.post { onVerified(verified) }
                }
            }
        }

        private fun onVerified(verified: VerifiedManifest?) {
            if (cleaned) return
            verifying = (verifying - 1).coerceAtLeast(0)
            if (verified != null && EmbedRequestCollector.isPublicStreamUrl(verified.url)) {
                if (verified.isMaster) {
                    masters[verified.url] = verified
                    // A master playlist already carries all heights: return immediately and free the WebView.
                    finishNow()
                    return
                } else if (verified.kind == StreamKind.HLS) {
                    if (fallbacks.size < MAX_FALLBACK_PLAYLISTS) fallbacks[verified.url] = verified
                    if (!fallbackScheduled) {
                        fallbackScheduled = true
                        mainHandler.postDelayed(fallbackRunnable, MEDIA_PLAYLIST_GRACE_MILLIS)
                    }
                }
            }
            pumpVerification()
        }

        private fun isMediaSegment(url: String): Boolean {
            val path = runCatching { java.net.URI(url).path.orEmpty().lowercase() }.getOrDefault("")
            return path.endsWith(".ts") || path.endsWith(".m4s")
        }

        private suspend fun verifyManifest(candidate: EmbedManifestCandidate, depth: Int = 0): VerifiedManifest? =
            suspendCancellableCoroutine { continuation ->
                val cookie = runCatching { CookieManager.getInstance().getCookie(candidate.url) }.getOrNull()
                val effectiveHeaders = if (!cookie.isNullOrBlank()) candidate.headers + ("Cookie" to cookie) else candidate.headers
                val request = try {
                    Request.Builder()
                        .url(candidate.url)
                        .apply {
                            effectiveHeaders.forEach { (name, value) -> header(name, value) }
                            header("Accept", "*/*")
                        }
                        .build()
                } catch (_: Exception) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                val call = verifyClient.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val parsed = try {
                            response.use { resp ->
                                if (!resp.isSuccessful) null else readCapped(resp)?.let { text ->
                                    val direct = classify(candidate.copy(headers = effectiveHeaders), text)
                                    if (direct != null || depth >= 1) direct else {
                                        val inner = EMBEDDED_M3U8.find(text)?.value
                                            ?.replace("\\/", "/")
                                            ?.takeIf { it.startsWith("https://") && it != candidate.url }
                                        if (inner != null) {
                                            ioScope.launch {
                                                val nested = verifyManifest(candidate.copy(url = inner, kindHint = StreamKind.HLS, headers = effectiveHeaders), depth + 1)
                                                if (continuation.isActive) continuation.resume(nested)
                                            }
                                            return@let null
                                        } else null
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            null
                        }
                        if (continuation.isActive) continuation.resume(parsed)
                    }
                })
            }

        private fun readCapped(response: Response): String? {
            val body = response.body ?: return null
            val source = body.source()
            source.request(MAX_MANIFEST_BYTES)
            val count = minOf(source.buffer.size, MAX_MANIFEST_BYTES)
            val bytes = source.buffer.clone().readByteArray(count)
            return String(bytes, StandardCharsets.UTF_8)
        }

        private fun classify(candidate: EmbedManifestCandidate, text: String): VerifiedManifest? {
            if (text.contains("#EXTM3U", ignoreCase = true)) {
                val info = ManifestParsing.hls(text)
                val master = text.contains("#EXT-X-STREAM-INF", ignoreCase = true)
                if (!master && info.height == 0 && !text.contains("#EXTINF")) return null
                return VerifiedManifest(candidate.url, StreamKind.HLS, candidate.headers, master)
            }
            if (DASH_ROOT.containsMatchIn(text)) {
                return VerifiedManifest(candidate.url, StreamKind.DASH, candidate.headers, isMaster = true)
            }
            return null
        }

        private fun finishNow() {
            if (cleaned) return
            val chosenManifests = (if (masters.isNotEmpty()) masters.values.toList() + fallbacks.values else fallbacks.values.toList())
                .distinctBy { it.url }
            val subtitles = collector?.subtitleSnapshot().orEmpty()
            val result = chosenManifests
                .filter { StreamMedia.isAllowedUrl(it.url, it.kind) && EmbedRequestCollector.isPublicStreamUrl(it.url) }
                .mapIndexed { index, item ->
                    source.copy(
                        id = "${source.id}:cap:$index",
                        url = item.url,
                        kind = item.kind,
                        qualityLabel = source.qualityLabel,
                        language = source.language,
                        subtitles = (source.subtitles + subtitles).distinctBy { it.url },
                        headers = item.headers,
                        resolverKey = null,
                        unavailabilityReason = null,
                        unresolved = null,
                        navigationAllowedHosts = emptySet(),
                    )
                }
            Log.d(TAG, "capture finished host=${runCatching { java.net.URI(source.url).host }.getOrNull()} count=${result.size} seenCandidates=${collector?.candidates()?.size ?: 0} attempted=${attempted.size} rendererGone=$rendererGone")
            cleanup()
            if (continuation.isActive) continuation.resume(result)
        }

        private fun cleanup() {
            if (cleaned) return
            cleaned = true
            mainHandler.removeCallbacks(timeoutRunnable)
            mainHandler.removeCallbacks(fallbackRunnable)
            ioScope.cancel()
            val view = webView
            webView = null
            if (view != null) {
                runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                if (!rendererGone) {
                    runCatching { view.stopLoading() }
                    runCatching { view.loadUrl("about:blank") }
                }
                runCatching { view.webChromeClient = null }
                runCatching { view.destroy() }
            }
        }

        private fun emptyResponse(): WebResourceResponse = WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0)),
        )
    }

    companion object {
        const val DEFAULT_PAGE_TIMEOUT_MILLIS = 7_500L
        private const val VERIFY_TIMEOUT_MILLIS = 4_000L
        private const val MEDIA_PLAYLIST_GRACE_MILLIS = 1_500L
        private const val MAX_CONCURRENT_VERIFICATIONS = 4
        private const val MAX_VERIFY_ATTEMPTS = 16
        private const val MAX_FALLBACK_PLAYLISTS = 4
        private const val MAX_MIRRORS = 3
        private const val MAX_MANIFEST_BYTES = 512L * 1024L
        private const val TAG = "DarkFlixCapture"
        private val DASH_ROOT = Regex("""<(?:[A-Za-z0-9_]+:)?MPD(?:\s|>)""")
        private val EMBEDDED_M3U8 = Regex("""https?:\\?/\\?/[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?""")
        private val MUTE_MEDIA_SCRIPT = """
            (() => {
              const mute = () => document.querySelectorAll('video,audio').forEach(v => {
                try { v.muted = true; v.volume = 0; } catch (e) {}
              });
              mute();
              if (!window.__dfxMuteTimer) window.__dfxMuteTimer = setInterval(mute, 800);
            })();
        """.trimIndent()
    }
}
