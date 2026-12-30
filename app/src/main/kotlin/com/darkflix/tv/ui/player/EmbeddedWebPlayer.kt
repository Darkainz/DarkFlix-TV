package com.darkflix.tv.ui.player

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import com.darkflix.tv.core.AppStrings
import androidx.activity.compose.BackHandler
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.KeyEvent
import android.content.Context
import android.net.http.SslError
import android.os.Message
import android.webkit.SslErrorHandler
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.playback.EmbedRemote
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.EmbedLanguage
import com.darkflix.tv.playback.VideoFit
import com.darkflix.tv.playback.SEEK_STEPS_SECONDS
import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.playback.EmbedTracks
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.EmbedResume
import androidx.webkit.JavaScriptReplyProxy
import android.os.SystemClock
import android.view.View
import android.view.ViewConfiguration
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.media.AudioManager
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.playback.AdBlockCounter
import com.darkflix.tv.playback.AdBlocker
import com.darkflix.tv.playback.DeadLink
import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.EmbedHardening
import com.darkflix.tv.playback.StreamCapturer
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Mist
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** Why an embedded page could not be shown. */
enum class EmbedFailure(private val messageKey: TextKey) {
    TIMEOUT(Texts.embed_timeout),
    RENDERER_GONE(Texts.embed_renderer_gone),
    REFUSED(Texts.embed_refused),
    LOAD_ERROR(Texts.embed_load_error),
    REDIRECTED(Texts.embed_redirected),
    ;

    val message: String get() = AppStrings.get(messageKey)
}

/**
 * Plays a [com.darkflix.tv.provider.StreamKind.WEB_EMBED] source in a WebView.
 *
 * - Navigation stays on the embed host (and its subdomains), https only: links to other sites,
 *   pop-ups and redirects elsewhere are ignored. A redirect of the page itself before anything is shown is reported
 *   as a failure, since nothing would ever show. A blocked main-frame navigation from a "Redirecting..." interstitial
 *   is also reported as a failure.
 * - The WebView is destroyed when this composable leaves (stopLoading, about:blank, destroy).
 * - When [adBlockEnabled] is true, every request to a host of [AdBlocker] (page, scripts, frames,
 *   images, XHR) gets an empty response. Blocked URLs are never logged; only a count is kept in
 *   memory and shown as a discreet hint.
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
    adBlockEnabled: Boolean = true,
    /** Title and episode shown on DarkFlix's own bar once the remote drives the page's video. */
    title: String = "",
    season: Season? = null,
    episode: Episode? = null,
    playerSettings: PlayerSettings = PlayerSettings(),
    onSettings: ((PlayerSettings) -> PlayerSettings) -> Unit = {},
    /** The viewer asks for the sources panel: DarkFlix's bar, the floating button, or Menu / a long OK. */
    onOpenSources: () -> Unit = {},
    /** The sources panel is over the page: it keeps the keys, and the page takes them back when it closes. */
    sourcesOpen: Boolean = false,
    /** Told the servers the page offers itself, and used to choose one. */
    pageServers: PageServers? = null,
    /** Kept by the caller across a reload of the same video. */
    resume: WebResume = remember { WebResume() },
    /** Told when the player's bar is being navigated (a button or the settings panel is selected). */
    onPanelOpen: (Boolean) -> Unit = {},
    /** When set, the first HLS manifest the page asks for is reported here so it can be played natively. */
    onStreamCaptured: ((CapturedStream) -> Unit)? = null,
    /**
     * Touch device (phone, tablet): the page's own controls drive the video, so DarkFlix's remote bar and
     * key handling are off, and the page's full-screen requests are honoured.
     */
    touchMode: Boolean = false,
    /**
     * "Lecture auto": called when the page loaded but the title's own video never played and the viewer
     * touched nothing: [SILENT_EMBED_TIMEOUT_MS] later when the page shows nothing (and nothing is audible),
     * [HELD_EMBED_TIMEOUT_MS] later when it shows only an advert or a player held behind a check. Null never
     * gives up on a page.
     */
    onSilent: ((stillSilent: () -> Boolean) -> Unit)? = null,
    /** Called once when the page's video has played long enough to count as working. */
    onVideoPlayed: () -> Unit = {},
    /**
     * Where the title's own video is, about twice a second, once it is where it should start: never an
     * advert, nor the start of the page before the resume seek lands.
     */
    onPosition: (EmbedPlayback) -> Unit = {},
    /** Shortest video that can be the title itself (see [EmbedPlayback.contentMinDurationMs]). */
    contentMinDurationMs: Long = EmbedPlayback.FULL_LENGTH_MS,
) {
    val currentOnSilent by rememberUpdatedState(onSilent)
    val currentOnVideoPlayed by rememberUpdatedState(onVideoPlayed)
    val currentOnStreamCaptured by rememberUpdatedState(onStreamCaptured)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnFailure by rememberUpdatedState(onFailure)
    val currentAdBlockEnabled by rememberUpdatedState(adBlockEnabled)
    val blockedCounter = remember(url) { AdBlockCounter() }
    var blockedCount by remember(url) { mutableIntStateOf(0) }
    var pageLoaded by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf<EmbedFailure?>(null) }
    val allowed = remember(url, allowedNavigationHosts) {
        StreamMedia.isAllowedEmbedSource(url, allowedNavigationHosts)
    }
    val navigationHosts = remember(url, allowedNavigationHosts) {
        StreamMedia.embedNavigationHosts(url, allowedNavigationHosts)
    }
    val holder = remember(url) { WebViewHolder() }
    var customView by remember(url) { mutableStateOf<View?>(null) }
    var customViewCallback by remember(url) { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    // Back leaves the page's full-screen video first, then the player.
    BackHandler(enabled = customView != null) {
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
    }
    val remote = remember(url) { WebRemote(resume, EmbedLanguage.supports(url)) }
    remote.contentMinDurationMs = contentMinDurationMs
    SideEffect {
        remote.onSettings = onSettings
        remote.onOpenSources = onOpenSources
        remote.onPosition = onPosition
        remote.apply(playerSettings)
    }
    val panelOpen = remote.menu != WebMenu()
    val currentOnPanelOpen by rememberUpdatedState(onPanelOpen)
    LaunchedEffect(panelOpen) { currentOnPanelOpen(panelOpen) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentSourcesOpen by rememberUpdatedState(sourcesOpen)
    if (pageServers != null) {
        LaunchedEffect(remote, pageServers) {
            snapshotFlow { remote.servers }.collect { pageServers.bind(it, remote::selectServer) }
        }
        DisposableEffect(remote, pageServers) { onDispose { pageServers.clear() } }
    }
    // A WebView keeps every key it gets: it has to give the focus up while the panel is open.
    DisposableEffect(sourcesOpen, holder) {
        if (sourcesOpen) holder.webView?.takesFocus(false)
        onDispose {
            if (!sourcesOpen) return@onDispose
            val view = holder.webView ?: return@onDispose
            view.takesFocus(true)
            // Asked once the panel is gone, or its removal would take the focus again.
            view.post { view.requestFocus() }
        }
    }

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

    val audioManager = LocalContext.current.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val watchSilence = onSilent != null
    LaunchedEffect(url, pageLoaded, watchSilence) {
        // Without the frame script no video is ever reported: silence would then prove nothing.
        if (!watchSilence || !pageLoaded || !remote.canSeeVideo) return@LaunchedEffect
        // Restarted on each return to the foreground: time spent in the background does not count.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = SystemClock.elapsedRealtime()
            // When a video first showed, as seen by the checks below.
            var videoAt = if (remote.sawVideo) start else 0L
            // A page that itself says its file is gone, twice in a row, has nothing to be waited for.
            var goneSeen = 0
            // A page showing a video may be running an advert before the film: it is given longer, and a video
            // that shows up late (even while the next source is prepared) still earns a fair wait of its own.
            val silent = {
                val now = SystemClock.elapsedRealtime()
                if (remote.sawVideo && videoAt == 0L) videoAt = now
                val deadline = if (videoAt == 0L && goneSeen >= 2) {
                    start
                } else if (videoAt == 0L) {
                    start + SILENT_EMBED_TIMEOUT_MS
                } else {
                    maxOf(start + HELD_EMBED_TIMEOUT_MS, videoAt + SILENT_EMBED_TIMEOUT_MS)
                }
                now >= deadline &&
                    EmbedPlayback.isStuck(
                        failed = failed != null,
                        viewerActed = remote.viewerActed,
                        fullLengthPlayed = remote.fullLengthPlayed,
                        sawVideo = remote.sawVideo,
                        soundPlaying = audioManager?.isMusicActive == true,
                    )
            }
            // Asked at most once per wait: when nothing shows (the page may then show a video and be kept),
            // and when only an advert or a held player shows.
            var askedWithVideo: Boolean? = null
            while (askedWithVideo != true) {
                delay(1_000L)
                if (!remote.sawVideo) {
                    holder.webView?.evaluateJavascript(DeadLink.SHOWN_TEXT_SCRIPT) { shown ->
                        // Handed back as a quoted string: its line breaks are escaped.
                        goneSeen = if (DeadLink.saysGone(shown.orEmpty().replace("\\n", " "))) goneSeen + 1 else 0
                    }
                }
                val stuck = silent() // also notes when a video first shows
                if (askedWithVideo == remote.sawVideo || !stuck) continue
                askedWithVideo = remote.sawVideo
                currentOnSilent?.invoke(silent)
            }
        }
    }
    LaunchedEffect(url) {
        var playedMs = 0L
        // Only a full-length video counts: adverts loop for minutes and would make a page that never shows
        // the film look like one that plays.
        while (playedMs < EMBED_SUCCESS_AFTER_MS) {
            delay(1_000L)
            val playback = remote.playback
            if (playback != null && playback.isPlaying && playback.isContent(remote.contentMinDurationMs)) playedMs += 1_000L
        }
        currentOnVideoPlayed()
    }

    // Any touch of the page, its full-screen view included, seen before the page takes it.
    var touches by remember { mutableIntStateOf(0) }
    val watchTouches = if (!touchMode) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touches++
        }
    }
    Box(modifier.fillMaxSize().background(DfxBackground).then(watchTouches)) {
        // Once the renderer is gone (or the page refused), the WebView leaves the composition and is destroyed.
        if (allowed && failed != EmbedFailure.RENDERER_GONE) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    RemoteWebView(context, remote, touchMode).apply {
                        // Without explicit MATCH_PARENT the view gets WRAP_CONTENT, and Chromium then resolves
                        // every CSS 100% / 100vh height to 0: full-height player iframes become invisible.
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        holder.webView = this
                        configure(cleanOverlays = currentAdBlockEnabled, touchMode = touchMode)
                        isFocusable = true
                        remote.attach(this)
                        // A viewer working the page (its play button, a server list) is not to be skipped.
                        setOnTouchListener { _, _ ->
                            remote.viewerActed = true
                            false
                        }
                        setOnKeyListener { _, keyCode, event ->
                            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                                currentOnBack()
                                true
                            } else {
                                keyCode == KeyEvent.KEYCODE_BACK
                            }
                        }
                        webChromeClient = if (touchMode) {
                            FullscreenChromeClient(
                                onShow = { view, callback ->
                                    customView = view
                                    customViewCallback = callback
                                },
                                onHide = {
                                    customView = null
                                    customViewCallback = null
                                },
                            )
                        } else {
                            NoPopupChromeClient()
                        }
                        webViewClient = RestrictedClient(
                            capturer = if (currentOnStreamCaptured != null) StreamCapturer(url, settings.userAgentString) else null,
                            onStreamCaptured = { found -> currentOnStreamCaptured?.invoke(found) },
                            pageUrl = url,
                            navigationHosts = navigationHosts,
                            adBlockEnabled = { currentAdBlockEnabled },
                            onAdBlocked = { blockedCount = blockedCounter.increment() },
                            onLoaded = { pageLoaded = true },
                            onLoadError = {
                                if (failed == null) {
                                    failed = EmbedFailure.LOAD_ERROR
                                    currentOnFailure(EmbedFailure.LOAD_ERROR)
                                }
                            },
                            onRedirectedAway = {
                                if (failed == null) {
                                    failed = EmbedFailure.REDIRECTED
                                    currentOnFailure(EmbedFailure.REDIRECTED)
                                }
                            },
                            onRendererGone = {
                                holder.rendererGone = true
                                failed = EmbedFailure.RENDERER_GONE
                                currentOnFailure(EmbedFailure.RENDERER_GONE)
                            },
                        )
                        loadUrl(url, headers)
                        if (currentSourcesOpen) takesFocus(false) else requestFocus()
                    }
                },
                onRelease = { holder.destroy() },
            )
        }
        if (allowed && !pageLoaded && failed == null) {
            Box(Modifier.fillMaxSize().background(DfxBackground.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                DarkFlixLoadingIndicator(label = stringResource(R.string.embed_loading), tint = Ember)
            }
        }
        customView?.let { video ->
            AndroidView(
                modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black),
                factory = {
                    (video.parent as? ViewGroup)?.removeView(video)
                    video
                },
            )
        }
        if (!sourcesOpen) {
            if (touchMode) {
                // At the side, halfway up: web players keep their own controls along the top and the bottom.
                FadingSourcesButton(touches, onOpenSources, Modifier.align(Alignment.CenterEnd))
            } else {
                WebRemoteBar(remote, title, season, episode, Modifier.align(Alignment.BottomCenter))
                if (pageLoaded) NoVideoHint(remote, Modifier.align(Alignment.TopCenter))
            }
        }
        if (allowed && adBlockEnabled) AdBlockHint(count = blockedCount, modifier = Modifier.align(Alignment.TopEnd))
    }
}

/**
 * A WebView hands key events straight to the page, past [View.setOnKeyListener]: the remote has to take
 * them here, before Chromium does.
 */
private class RemoteWebView(
    context: Context,
    private val remote: WebRemote,
    private val touchMode: Boolean,
) : WebView(context) {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // With no video under the remote there is no bar: Menu opens the sources.
        if (!touchMode && event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_UP) remote.openSources()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(event.keyCode) &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            remote.viewerActed = true
        }
        if (!touchMode && remote.handleKey(event.keyCode, event)) return true
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (!touchMode && ok && !remote.controlsVideo()) return pressOk(event)
        return super.dispatchKeyEvent(event)
    }

    private var okDown = false
    private var okHeld = false

    /**
     * The viewer's OK while no video is under the remote: a control of the page that has the focus gets it as
     * usual; otherwise the middle of the page is tapped, as a finger would, since a D-pad cannot reach a play
     * button or a "click to verify you are human" check that is not focusable. Only ever on the viewer's press.
     * A held OK opens the sources instead, for the remotes that have no Menu key.
     */
    private fun pressOk(event: KeyEvent): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    okDown = true
                    okHeld = false
                } else if (event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) {
                    okHeld = true
                }
            }
            KeyEvent.ACTION_UP -> if (okDown) {
                okDown = false
                // Opened on release: a panel opened under a held key would take the release as a press.
                if (okHeld) {
                    remote.openSources()
                    return true
                }
                val keyCode = event.keyCode
                evaluateJavascript(EmbedHardening.FOCUSED_CONTROL_SCRIPT) { focused ->
                    if (focused == "true") {
                        super@RemoteWebView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                        super@RemoteWebView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                    } else {
                        tapMiddle()
                    }
                }
            }
        }
        return true
    }

    private fun tapMiddle() {
        if (width == 0 || height == 0) return
        val x = width / 2f
        val y = height / 2f
        val downAt = SystemClock.uptimeMillis()
        val touch = { action: Int ->
            val motion = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)
            motion.source = InputDevice.SOURCE_TOUCHSCREEN
            dispatchTouchEvent(motion)
            motion.recycle()
        }
        touch(MotionEvent.ACTION_DOWN)
        postDelayed({ touch(MotionEvent.ACTION_UP) }, TAP_MS)
    }
}

/** What a reload of the same video (another subtitle language) must not lose. */
class WebResume {
    var positionMs = 0L
    var speed = 1f

    /** True from the reload until the video plays again. */
    var reloading = false
}

/**
 * D-pad control of the video inside the page (see [EmbedRemote]) and of DarkFlix's bar over it. While no
 * video has started, keys go to the page, which may need them for its own play button or check.
 */
private class WebRemote(private val resume: WebResume, val languageSupported: Boolean) {
    var playback by mutableStateOf<EmbedPlayback?>(null)
        private set
    var tracks by mutableStateOf(EmbedTracks())
        private set
    var audios by mutableStateOf(EmbedTracks())
        private set
    var qualities by mutableStateOf(EmbedTracks())
        private set
    var servers by mutableStateOf(EmbedTracks())
        private set

    /** Takes the video back to [WebResume.positionMs]: the saved progress, or where a reload left it. */
    private val resumer = EmbedResume(resume.positionMs)
    var onPosition: (EmbedPlayback) -> Unit = {}
    var menu by mutableStateOf(WebMenu())
        private set
    var speed by mutableStateOf(resume.speed)
        private set
    var muted by mutableStateOf(false)
        private set

    /** Bumped by every handled key, so the bar shows again. */
    var keyPresses by mutableIntStateOf(0)
        private set

    /** Counts accepted reports: identical paused ones do not change [playback]. */
    var reports by mutableIntStateOf(0)
        private set

    var settings by mutableStateOf(PlayerSettings())
        private set
    var onSettings: ((PlayerSettings) -> PlayerSettings) -> Unit = {}
    var onOpenSources: () -> Unit = {}

    /** The frame that listed [servers]: the one a server is chosen in. */
    private var serverFrame: JavaScriptReplyProxy? = null

    fun openSources() {
        menu = WebMenu()
        onOpenSources()
    }

    /** The page's own server command, the same from the bar and from the sources panel. */
    fun selectServer(index: Int) {
        val target = serverFrame ?: return
        if (index !in servers.labels.indices) return
        servers = servers.copy(active = index)
        target.postMessage(EmbedRemote.server(index))
    }

    /** The frame script is installed, so a playing video would be reported. */
    var canSeeVideo = false
        private set

    /** A video was reported at least once, even if it has stopped reporting since. */
    var sawVideo = false
        private set

    /** A full-length video played, not only an advert or a player waiting behind a check. */
    var fullLengthPlayed = false
        private set

    /** Shortest video that can be the title itself. */
    var contentMinDurationMs = EmbedPlayback.FULL_LENGTH_MS

    /** The viewer pressed a key or touched the page. */
    var viewerActed = false

    private var frame: JavaScriptReplyProxy? = null
    private var lastReportAt = 0L
    private var swallowBackUp = false
    private var openSourcesOnRelease = false

    fun apply(next: PlayerSettings) {
        if (next.videoFit != settings.videoFit) frame?.postMessage(EmbedRemote.fit(next.videoFit.css))
        settings = next
    }

    fun attach(view: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            return
        }
        WebViewCompat.addWebMessageListener(view, EmbedRemote.OBJECT_NAME, setOf("*")) { _, message, _, _, reply ->
            val pageTracks = EmbedRemote.parseTracks(message.data)
            if (pageTracks != null) {
                if (reply == frame) tracks = pageTracks
                return@addWebMessageListener
            }
            val pageAudios = EmbedRemote.parseAudios(message.data)
            if (pageAudios != null) {
                if (reply == frame) audios = pageAudios
                return@addWebMessageListener
            }
            val pageQualities = EmbedRemote.parseQualities(message.data)
            if (pageQualities != null) {
                if (reply == frame) qualities = pageQualities
                return@addWebMessageListener
            }
            val pageServers = EmbedRemote.parseServers(message.data)
            if (pageServers != null) {
                if (reply == frame) {
                    servers = pageServers
                    serverFrame = reply
                }
                return@addWebMessageListener
            }
            val report = EmbedRemote.parse(message.data) ?: return@addWebMessageListener
            // A video waiting at its start for a click is a video too: the page is not silent.
            if (report.durationMs > 0) sawVideo = true
            if (report.isPlaying && report.isContent(contentMinDurationMs) && report.positionMs > 0) fullLengthPlayed = true
            val now = SystemClock.elapsedRealtime()
            // Several frames can hold a video: keep the longest one while it still reports.
            val current = playback
            val selects = reply != frame && report.positionMs > 0 &&
                (
                    current == null || now - lastReportAt > STALE_REPORT_MS ||
                        (current.durationMs < SHORT_VIDEO_MS && report.durationMs > current.durationMs)
                    )
            if (reply == frame || selects) {
                if (selects) {
                    tracks = EmbedTracks()
                    audios = EmbedTracks()
                    qualities = EmbedTracks()
                    servers = EmbedTracks()
                    resume.reloading = false
                    reply.postMessage(if (muted) EmbedRemote.MUTE else EmbedRemote.UNMUTE)
                    reply.postMessage(EmbedRemote.fit(settings.videoFit.css))
                    reply.postMessage(EmbedRemote.rate(speed))
                }
                frame = reply
                lastReportAt = now
                playback = report
                // Asked on every report, not only when the frame is chosen: an advert may play first in the
                // very frame that then plays the title.
                resumer.seekFor(report, now, contentMinDurationMs)?.let { reply.postMessage(EmbedRemote.seek(it)) }
                resumer.keep(report, now)?.let { position ->
                    resume.positionMs = position
                    // An advert's position is not the title's.
                    if (report.isContent(contentMinDurationMs)) onPosition(report.copy(positionMs = position))
                }
                reports++
            }
        }
        WebViewCompat.addDocumentStartJavaScript(view, EmbedRemote.SCRIPT, setOf("*"))
        canSeeVideo = true
    }

    /** A frame's video is reporting: the remote drives it rather than the page. */
    fun controlsVideo(): Boolean = frame != null && SystemClock.elapsedRealtime() - lastReportAt <= STALE_REPORT_MS

    /** The frame stopped reporting: its state is no longer shown. */
    fun expire() {
        frame = null
        playback = null
        menu = WebMenu()
    }

    /** The bar hid: the next arrow seeks again. */
    fun closeMenu() {
        menu = WebMenu()
    }

    fun toggleMute() {
        muted = !muted
        frame?.postMessage(if (muted) EmbedRemote.MUTE else EmbedRemote.UNMUTE)
    }

    fun activeRows(): List<WebRow> = buildList {
        if (servers.labels.isNotEmpty()) add(WebRow.SERVER)
        if (qualities.labels.isNotEmpty()) add(WebRow.QUALITY)
        add(WebRow.SUBTITLES)
        add(WebRow.LANGUAGE)
        add(WebRow.AUDIO)
        add(WebRow.SPEED)
        add(WebRow.FIT)
        add(WebRow.STEP)
        add(WebRow.SOURCE)
    }

    fun handleKey(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && swallowBackUp) {
            swallowBackUp = false
            return true
        }
        val ok = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
        // Opened on release: the panel would otherwise take the release of this OK as a press on its line.
        if (ok && event.action == KeyEvent.ACTION_UP && openSourcesOnRelease) {
            openSourcesOnRelease = false
            openSources()
            return true
        }
        // A frame that stopped reporting (navigation, video removed) gives the keys back to the page.
        val target = frame?.takeIf { SystemClock.elapsedRealtime() - lastReportAt <= STALE_REPORT_MS } ?: return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val command = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> EmbedRemote.TOGGLE
            KeyEvent.KEYCODE_MEDIA_PLAY -> EmbedRemote.PLAY
            KeyEvent.KEYCODE_MEDIA_PAUSE -> EmbedRemote.PAUSE
            KeyEvent.KEYCODE_MEDIA_REWIND -> EmbedRemote.seek(-stepMs())
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> EmbedRemote.seek(stepMs())
            else -> null
        }
        if (command != null) {
            if (down) {
                keyPresses++
                if (command != EmbedRemote.TOGGLE || event.repeatCount == 0) target.postMessage(command)
            }
            return true
        }
        val key = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> WebKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> WebKey.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> WebKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> WebKey.RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> WebKey.OK
            KeyEvent.KEYCODE_BACK -> WebKey.BACK
            else -> return false
        }
        val step = webMenuKey(menu, key, activeRows()) ?: return false
        if (down) {
            if (key == WebKey.BACK) swallowBackUp = true
            keyPresses++
            menu = step.menu
            // A held OK must not repeat its action.
            if (key != WebKey.OK || event.repeatCount == 0) run(step.action, target)
        }
        return true
    }

    private fun stepMs() = settings.seekStepSeconds * 1000L

    private fun run(action: WebAction, target: JavaScriptReplyProxy) {
        when (action) {
            WebAction.None -> Unit
            WebAction.Toggle -> target.postMessage(EmbedRemote.TOGGLE)
            WebAction.ToggleMute -> toggleMute()
            is WebAction.Seek -> target.postMessage(EmbedRemote.seek(action.direction * stepMs()))
            WebAction.ChooseSource -> openSourcesOnRelease = true
            is WebAction.Change -> change(action.row, action.delta, target)
        }
    }

    private fun change(row: WebRow, delta: Int, target: JavaScriptReplyProxy) {
        when (row) {
            WebRow.SERVER -> if (servers.labels.size > 1) {
                selectServer(cycle(servers.labels.indices.toList(), servers.active, delta))
            }
            WebRow.QUALITY -> if (qualities.labels.size > 1) {
                val next = cycle(listOf(-1) + qualities.labels.indices, qualities.active, delta)
                qualities = qualities.copy(active = next)
                target.postMessage(EmbedRemote.quality(next))
            }
            WebRow.SPEED -> {
                speed = cycle(PLAYBACK_SPEEDS, speed, delta)
                resume.speed = speed
                target.postMessage(EmbedRemote.rate(speed))
            }
            WebRow.FIT -> onSettings { it.copy(videoFit = cycle(VideoFit.entries, it.videoFit, delta)) }
            WebRow.STEP -> onSettings { it.copy(seekStepSeconds = cycle(SEEK_STEPS_SECONDS, it.seekStepSeconds, delta)) }
            WebRow.SUBTITLES -> if (tracks.labels.isNotEmpty()) {
                val next = cycle(listOf(-1) + tracks.labels.indices, tracks.active, delta)
                tracks = tracks.copy(active = next)
                target.postMessage(EmbedRemote.track(next))
            }
            WebRow.LANGUAGE -> if (languageSupported) {
                onSettings {
                    it.copy(
                        preferredSubtitleLanguage = EmbedLanguage.step(it.preferredSubtitleLanguage, it.subtitlesEnabled, delta),
                        subtitlesEnabled = true,
                    )
                }
            }
            WebRow.AUDIO -> if (audios.labels.size > 1) {
                val next = cycle(audios.labels.indices.toList(), audios.active, delta)
                audios = audios.copy(active = next)
                target.postMessage(EmbedRemote.audio(next))
            }
            WebRow.SOURCE -> Unit
        }
    }
}

private fun <T> cycle(values: List<T>, current: T, delta: Int): T =
    values[(values.indexOf(current) + delta).mod(values.size)]

/** DarkFlix's bar over the web video: shown after a key, while paused and while its menu is open. */
@Composable
private fun WebRemoteBar(
    remote: WebRemote,
    title: String,
    season: Season?,
    episode: Episode?,
    modifier: Modifier = Modifier,
) {
    var recentlyUsed by remember(remote) { mutableStateOf(false) }
    LaunchedEffect(remote, remote.keyPresses) {
        if (remote.keyPresses > 0) {
            recentlyUsed = true
            delay(if (remote.menu == WebMenu()) REMOTE_BAR_VISIBLE_MS else MENU_VISIBLE_MS)
            recentlyUsed = false
            remote.closeMenu()
        }
    }
    LaunchedEffect(remote, remote.reports) {
        delay(STALE_REPORT_MS)
        remote.expire()
    }
    val playback = remote.playback ?: return
    if (recentlyUsed || !playback.isPlaying) {
        RemoteTransportBar(
            playback = playback,
            isMuted = remote.muted,
            title = title,
            season = season,
            episode = episode,
            menu = remote.menu,
            rows = remote.activeRows(),
            values = { row ->
                when (row) {
                    WebRow.SERVER -> remote.servers.labels.getOrNull(remote.servers.active)
                    WebRow.QUALITY -> if (remote.qualities.labels.isEmpty()) {
                        null
                    } else {
                        remote.qualities.labels.getOrNull(remote.qualities.active) ?: AppStrings.get(Texts.quality_auto)
                    }
                    WebRow.SUBTITLES -> if (remote.tracks.labels.isEmpty()) {
                        null
                    } else {
                        remote.tracks.labels.getOrNull(remote.tracks.active) ?: AppStrings.get(Texts.player_subtitles_off)
                    }
                    WebRow.LANGUAGE -> when {
                        !remote.languageSupported -> null
                        !remote.settings.subtitlesEnabled -> AppStrings.get(Texts.player_subtitles_off)
                        else -> PlaybackFormatting.languageLabel(remote.settings.preferredSubtitleLanguage) ?: AppStrings.get(Texts.choice_default)
                    }
                    WebRow.AUDIO -> remote.audios.labels.takeIf { it.size > 1 }?.getOrNull(remote.audios.active)
                    WebRow.SPEED -> speedLabel(remote.speed)
                    WebRow.FIT -> remote.settings.videoFit.label
                    WebRow.STEP -> AppStrings.get(Texts.seconds_short, remote.settings.seekStepSeconds)
                    WebRow.SOURCE -> ""
                }
            },
            stepSeconds = remote.settings.seekStepSeconds,
            modifier = modifier,
        )
    }
}

/**
 * Touch screens: the sources button floating over the page, as a finger cannot reach DarkFlix's remote bar.
 * It gets out of the way of the film after a few seconds; each new [touches] brings it back.
 */
@Composable
internal fun FadingSourcesButton(touches: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(touches) {
        visible = true
        delay(SOURCES_BUTTON_MS)
        visible = false
    }
    AnimatedVisibility(visible, modifier, enter = fadeIn(), exit = fadeOut()) { SourcesButton(onClick) }
}

private const val SOURCES_BUTTON_MS = 5_000L

@Composable
private fun SourcesButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.sources)
    Box(
        modifier
            .padding(8.dp)
            .size(48.dp)
            .clip(CircleShape)
            .background(DfxBackground.copy(alpha = 0.6f))
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(PlayerIcons.Sources, contentDescription = null, tint = DfxOnSurface, modifier = Modifier.size(24.dp))
    }
}

/** Says for a few seconds how to reach the sources from a page whose video the remote does not drive. */
@Composable
private fun NoVideoHint(remote: WebRemote, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(true) }
    // Derived: the video reports twice a second, and only its appearing or going matters here.
    val noVideo by remember(remote) { derivedStateOf { remote.playback == null } }
    LaunchedEffect(Unit) {
        delay(NO_VIDEO_HINT_MS)
        visible = false
    }
    if (visible && noVideo) {
        Text(
            text = stringResource(R.string.source_hint_web_tv),
            style = MaterialTheme.typography.labelMedium,
            color = DfxOnSurface,
            modifier = modifier
                .padding(16.dp)
                .clip(CircleShape)
                .background(DfxBackground.copy(alpha = 0.7f))
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/** A focused view keeps the keys: the page gives them up while something is drawn over it. */
private fun WebView.takesFocus(takes: Boolean) {
    isFocusable = takes
    isFocusableInTouchMode = takes
    if (!takes) clearFocus()
}

/** The servers the page under the player offers itself, for the sources panel. */
class PageServers {
    var list by mutableStateOf(EmbedTracks())
        private set
    private var choose: (Int) -> Unit = {}

    fun bind(servers: EmbedTracks, choose: (Int) -> Unit) {
        list = servers
        this.choose = choose
    }

    fun clear() = bind(EmbedTracks()) {}

    fun select(index: Int) = choose(index)
}

/** Discreet, non-focusable line "N publicités bloquées", hidden a few seconds after the last blocked request. */
@Composable
private fun AdBlockHint(count: Int, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(count) {
        if (count > 0) {
            visible = true
            delay(HINT_VISIBLE_MS)
            visible = false
        }
    }
    val text = AdBlockCounter.hint(count)
    if (visible && text != null) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = Mist,
            modifier = modifier.padding(16.dp),
        )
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
private fun WebView.configure(cleanOverlays: Boolean, touchMode: Boolean) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.setSupportMultipleWindows(false)
    settings.javaScriptCanOpenWindowsAutomatically = false
    // Embeds refuse or degrade for the "; wv" WebView marker: send what a browser would.
    settings.userAgentString = EmbedHardening.browserUserAgent(settings.userAgentString)
    // Embeds nest the real player in an iframe and their bot checks keep a cookie there; Android's WebView
    // refuses third-party cookies by default, a browser does not.
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(this@configure, true)
    }
    // The pop-up guard, the overlay cleaner and the autoplay also have to run inside the player's nested frames.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        val scripts = buildList {
            add(EmbedHardening.POPUP_GUARD_SCRIPT)
            if (cleanOverlays) add(EmbedHardening.FRAME_OVERLAY_SCRIPT)
            add(EmbedHardening.FRAME_AUTOPLAY_SCRIPT)
            if (touchMode) add(EmbedHardening.TOUCH_HOVER_SCRIPT)
        }
        scripts.forEach { WebViewCompat.addDocumentStartJavaScript(this, it, setOf("*")) }
    }
}

/** Refuses every window the page tries to open (pop-ups and pop-unders) and hides Chromium's gray play poster. */
private open class NoPopupChromeClient : WebChromeClient() {
    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean = false

    override fun getDefaultVideoPoster(): Bitmap = EMPTY_VIDEO_POSTER
}

/** Same refusal of pop-ups and gray poster, and the page's full-screen video (its own full-screen button) is shown by the host. */
private class FullscreenChromeClient(
    private val onShow: (View, CustomViewCallback) -> Unit,
    private val onHide: () -> Unit,
) : NoPopupChromeClient() {
    override fun onShowCustomView(view: View, callback: CustomViewCallback) = onShow(view, callback)

    override fun onHideCustomView() = onHide()
}

private val EMPTY_VIDEO_POSTER: Bitmap by lazy {
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
}

private class RestrictedClient(
    private val capturer: StreamCapturer?,
    private val onStreamCaptured: (CapturedStream) -> Unit,
    private val pageUrl: String,
    navigationHosts: Set<String>,
    private val adBlockEnabled: () -> Boolean,
    private val onAdBlocked: () -> Unit,
    private val onLoaded: () -> Unit,
    private val onLoadError: () -> Unit,
    private val onRedirectedAway: () -> Unit,
    private val onRendererGone: () -> Unit,
) : WebViewClient() {
    private var pageShown = false

    /** Grows with the address the host serves its page from today. */
    private var allowedHosts = navigationHosts
    private var mirrors = 0

    /** A host that sends from one old address to the next, a dozen times, takes longer than the page may load. */
    private fun followMirror(target: String) {
        val host = StreamMedia.mirrorHost(pageUrl, target) ?: return
        if (host in allowedHosts || mirrors >= MAX_MIRRORS) return
        mirrors++
        allowedHosts = allowedHosts + host
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        if (url != "about:blank") pageShown = true
    }

    /** The page itself (not an image or a script) could not be loaded: DNS failure, refused connection... */
    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
        if (request.isForMainFrame) onLoadError()
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        // Once the page is showing, a bad certificate on one of its images or scripts is not a reason to drop it.
        if (!pageShown && StreamMedia.isEmbedNavigationAllowed(allowedHosts, error.url)) {
            // Keep certificate checks strict, but fail over instead of leaving a black embed.
            onLoadError()
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val target = request.url.toString()
        if (request.isForMainFrame) followMirror(target)
        // Before Android 7 a redirect cannot be told apart from another navigation: the timeout stays in charge.
        val redirect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && request.isRedirect
        if (StreamMedia.isDeadEndRedirect(allowedHosts, target, request.isForMainFrame, redirect, pageShown) ||
            StreamMedia.isBlockedRedirectInterstitial(view.title, allowedHosts, target, request.isForMainFrame)
        ) {
            view.post(onRedirectedAway)
        }
        return !StreamMedia.isEmbedNavigationAllowed(allowedHosts, target)
    }

    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
        if (url != "about:blank" && !StreamMedia.isEmbedNavigationAllowed(allowedHosts, url)) {
            view.stopLoading()
            return
        }
        // As early as the page allows: pages that test window.open run their check right away.
        if (url != "about:blank") view.evaluateJavascript(EmbedHardening.POPUP_GUARD_SCRIPT, null)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString()
        if (adBlockEnabled() && AdBlocker.shouldBlock(url)) {
            onAdBlocked()
            return emptyResponse()
        }
        // A manifest the page asks for is handed to the native player; the request itself goes through.
        capturer?.onRequest(url, request.requestHeaders)?.let { found -> view.post { onStreamCaptured(found) } }
        return null
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (url == "about:blank") return
        pageShown = true
        onLoaded()
        view.evaluateJavascript(EmbedHardening.POPUP_GUARD_SCRIPT, null)
        if (adBlockEnabled()) {
            view.evaluateJavascript(EmbedHardening.OVERLAY_CLEANER_SCRIPT, null)
            AdBlocker.hostOf(url)?.let(EmbedHardening::siteCssScript)?.let { view.evaluateJavascript(it, null) }
        }
        // Starts the page's own <video> when it exposes one; harmless otherwise.
        view.evaluateJavascript(AUTOPLAY_SCRIPT, null)
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onRendererGone()
        // true: the app handled it (the WebView is removed and destroyed), so the process survives.
        return true
    }
}

/** Empty answer for a blocked request: the page's script, frame or pixel simply loads nothing. */
private fun emptyResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

private const val DEFAULT_TIMEOUT_MS = 15_000L
private const val MAX_MIRRORS = 3

/**
 * Long enough for a page that checks the browser, shows an advert or waits to be clicked: pages that play
 * show their video 2 to 7 seconds after loading. Only "Lecture auto" waits on it, and a viewer who acts
 * on the page stops it.
 */
private const val NO_VIDEO_HINT_MS = 8_000L
private const val SILENT_EMBED_TIMEOUT_MS = 25_000L

/** How long "Lecture auto" waits on a page that shows a video but never plays the title itself. */
private const val HELD_EMBED_TIMEOUT_MS = 60_000L
private const val EMBED_SUCCESS_AFTER_MS = 10_000L
private const val HINT_VISIBLE_MS = 4_000L
private const val REMOTE_BAR_VISIBLE_MS = 4_000L
private const val STALE_REPORT_MS = 2_000L
private const val MENU_VISIBLE_MS = 8_000L
private const val SHORT_VIDEO_MS = EmbedPlayback.FULL_LENGTH_MS

/** How long the finger stays down when the remote's OK taps the page. */
private const val TAP_MS = 60L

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
