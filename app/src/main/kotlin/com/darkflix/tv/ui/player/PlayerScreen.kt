package com.darkflix.tv.ui.player

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.ui.theme.isTv
import com.darkflix.tv.ui.theme.LocalFormFactor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.content.pm.ActivityInfo
import android.app.Activity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.darkflix.tv.playback.EmbedLanguage
import com.darkflix.tv.playback.VideoFit
import com.darkflix.tv.playback.key
import com.darkflix.tv.playback.sameAs
import androidx.media3.ui.AspectRatioFrameLayout
import android.media.audiofx.LoudnessEnhancer
import com.darkflix.tv.core.appContainer
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.activeAt
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.delay

/**
 * Full-screen player for the session [sessionKey] of [com.darkflix.tv.playback.PlaybackSessionStore].
 * Handles resume, progress saving, tracks, next episode. Another source is picked in the sources panel,
 * over the player; [onChooseSource] sends the user back to the source picker when there is no session to
 * play (after process death).
 *
 * [onEpisodeChanged] is called with the new season and episode ids when the user moves to another
 * episode; the host must then replace this screen (the new one starts from the replaced session). When
 * it is left at its default the new episode is played in place.
 *
 * CONTRACT: this signature is wired by the navigation. Keep it.
 */
@Composable
fun PlayerScreen(
    sessionKey: String,
    onBack: () -> Unit,
    onChooseSource: () -> Unit,
    onEpisodeChanged: (String, String?) -> Unit = NoEpisodeChange,
) {
    val container = appContainer()
    val context = LocalContext.current
    val viewModel: PlayerViewModel = viewModel(
        key = "player:$sessionKey",
        factory = PlayerViewModel.factory(context, sessionKey, container, onEpisodeChanged.takeUnless { it === NoEpisodeChange }),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()

    // The view model may outlive this screen (navigation without per-entry stores): the player is
    // released whenever the screen leaves, and rebuilt at the same position if it comes back.
    DisposableEffect(viewModel) {
        viewModel.attach()
        onDispose { viewModel.detach() }
    }
    PauseOnStop(viewModel)
    FullScreenWindow()

    var sourcesVisible by remember { mutableStateOf(false) }
    val pageServers = remember { PageServers() }
    fun openSources() {
        sourcesVisible = true
        viewModel.loadSources()
    }

    if (state.request == null) {
        MissingSession(onChooseSource = onChooseSource, onBack = onBack)
        return
    }
    Box(Modifier.fillMaxSize()) {
        if (state.isEmbed) {
            EmbedContent(state, viewModel, onBack, sourcesVisible, ::openSources, pageServers)
        } else {
            NativePlayerContent(state, player, viewModel, onBack, sourcesVisible, ::openSources) { sourcesVisible = false }
        }
        if (sourcesVisible) {
            SourcesOverlay(state, pageServers, viewModel, onClose = { sourcesVisible = false })
        }
    }
}

/** What is said over the video once the panel is gone, a source still being prepared included. */
@Composable
private fun noticeOverVideo(state: PlayerUiState): String? =
    state.notice ?: state.switchingSource?.let { stringResource(R.string.preparing) }

/** The sources panel over either player, on its right side; a tap on the rest of the picture closes it. */
@Composable
private fun SourcesOverlay(
    state: PlayerUiState,
    pageServers: PageServers,
    viewModel: PlayerViewModel,
    onClose: () -> Unit,
) {
    val request = state.request ?: return
    val current = request.source
    val episode = request.episode?.id
    val openedOnEpisode = remember { episode }
    val endedAtOpen = remember { state.isEnded }
    /** The source playing when the viewer last asked for another one. */
    var askedFrom by remember { mutableStateOf<String?>(null) }
    // The panel goes once what the viewer asked for plays, or with the episode it lists. A source that fails
    // to be prepared, or the player moving on by itself before any choice, leaves it open.
    LaunchedEffect(episode, current.key, state.isEnded) {
        val moved = askedFrom != null && current.key != askedFrom
        if ((state.isEnded && !endedAtOpen) || episode != openedOnEpisode || moved) onClose()
    }
    // The source already playing needs nothing but the panel gone, or another try when it just failed. Either
    // way a choice or an episode still being prepared is dropped.
    fun pick(source: StreamSource) {
        if (source.sameAs(current)) {
            if (state.error != null) viewModel.retry() else viewModel.stayOnSource()
            onClose()
        } else {
            askedFrom = current.key
            viewModel.switchSource(source)
        }
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // The remote's play key still works while the focus is in the panel.
            .onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                val playKey = code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY ||
                    code == KeyEvent.KEYCODE_MEDIA_PAUSE
                if (!playKey || state.isEmbed) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) viewModel.togglePlayPause()
                true
            },
    ) {
        val panelWidth = minOf(420.dp, maxWidth * 0.92f)
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .pointerInput(Unit) { detectTapGestures { onClose() } },
        )
        SourcePanel(
            state = SourcePanelState(
                groups = state.sourceGroups,
                searching = state.searchingSources,
                previous = state.previousSource,
                switching = state.switchingSource,
                notice = state.notice,
                web = state.isEmbed,
                servers = pageServers.list,
            ),
            onAuto = { providerId ->
                val auto = state.sourceGroups.firstOrNull { it.providerId == providerId }?.auto
                if (auto != null && auto.sameAs(current) && state.error == null) {
                    viewModel.stayOnSource()
                    onClose()
                } else {
                    askedFrom = current.key
                    viewModel.switchProviderAuto(providerId)
                }
            },
            onPick = ::pick,
            onBack = {
                askedFrom = current.key
                viewModel.switchBack()
            },
            onServer = pageServers::select,
            onRetry = viewModel::loadSources,
            onClose = onClose,
            modifier = Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight(),
        )
    }
}

/** Default of [PlayerScreen]'s `onEpisodeChanged`: the host does not replace the screen. */
private val NoEpisodeChange: (String, String?) -> Unit = { _, _ -> }

@Composable
private fun PauseOnStop(viewModel: PlayerViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onStop()
            if (event == Lifecycle.Event.ON_START) viewModel.onStart()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** Keeps the screen on and hides the system bars while the player is shown. */
@Composable
private fun FullScreenWindow() {
    val context = LocalContext.current
    val view = LocalView.current
    val tv = LocalFormFactor.current.isTv
    DisposableEffect(context, view, tv) {
        val activity = context as? Activity
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // A phone plays in landscape: the orientation is locked while the player is shown, then released.
        if (!tv) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (!tv) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

@Composable
private fun MissingSession(onChooseSource: () -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().background(DfxBackground), contentAlignment = Alignment.Center) {
        PlayerDialog(
            title = stringResource(R.string.player_session_expired),
            message = stringResource(R.string.player_session_expired_message),
            actions = listOf(
                DialogAction(stringResource(R.string.choose_source), primary = true, onClick = onChooseSource),
                DialogAction(stringResource(R.string.back), onClick = onBack),
            ),
            firstActionModifier = Modifier.focusRequester(focus),
        )
    }
}

@Composable
private fun EmbedContent(
    state: PlayerUiState,
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    sourcesVisible: Boolean,
    onOpenSources: () -> Unit,
    pageServers: PageServers,
) {
    val source = state.request?.source ?: return
    val preferences = appContainer().playerPreferences
    val playerSettings by preferences.settings.collectAsStateWithLifecycle()
    val touch = !LocalFormFactor.current.isTv
    Box(Modifier.fillMaxSize().background(DfxBackground)) {
        // Keyed by source: "Source suivante" may bring another embed, which needs a fresh WebView.
        key(source.providerId, source.id, source.url) {
            val wanted = playerSettings.preferredSubtitleLanguage.takeIf { playerSettings.subtitlesEnabled }
            var language by remember { mutableStateOf(wanted) }
            // The page's video starts where the viewer left the title (or where the previous source was).
            val resume = remember { WebResume().apply { positionMs = viewModel.embedStartPositionMs() } }
            // Positions are credited only to the request this page was opened for.
            val owner = remember { state.request }
            var fallback by remember { mutableStateOf(wanted) }
            var panelOpen by remember { mutableStateOf(false) }
            // Reloading closes the player's panel, so the new language is applied once the user has left it.
            LaunchedEffect(wanted, panelOpen) {
                if (panelOpen || wanted == language) return@LaunchedEffect
                if (EmbedLanguage.apply(source.url, wanted) != EmbedLanguage.apply(source.url, language)) {
                    fallback = language
                    resume.reloading = true
                }
                language = wanted
            }
            val url = EmbedLanguage.apply(source.url, language)
            if (state.error == null) key(url) {
                EmbeddedWebPlayer(
                    url = url,
                    headers = source.headers,
                    resume = resume,
                    onPanelOpen = { panelOpen = it },
                    onBack = onBack,
                    title = state.request?.media?.title.orEmpty(),
                    season = state.request?.season,
                    episode = state.request?.episode,
                    onFailure = { failure ->
                        // A page that fails to come back in another language is not a dead source.
                        if (resume.reloading) {
                            resume.reloading = false
                            language = fallback
                        } else {
                            viewModel.reportEmbedFailure(failure.message)
                        }
                    },
                    allowedNavigationHosts = source.navigationAllowedHosts,
                    adBlockEnabled = playerSettings.adBlockEnabled,
                    playerSettings = playerSettings,
                    onSettings = preferences::update,
                    onOpenSources = onOpenSources,
                    sourcesOpen = sourcesVisible,
                    pageServers = pageServers,
                    touchMode = touch,
                    // The page's stream is played natively when it can be captured (and did not fail before).
                    // On a phone the source's own player stays on screen.
                    onStreamCaptured = if (!touch && viewModel.canCapture(source)) viewModel::playCaptured else null,
                    // Only "Lecture auto" moves on by itself, and not while a video that did play is reloading.
                    onSilent = if (state.request?.auto == true && !resume.reloading) viewModel::skipSilentEmbed else null,
                    onVideoPlayed = viewModel::recordEmbedSuccess,
                    onPosition = { playback -> viewModel.reportEmbedPosition(owner, playback) },
                    contentMinDurationMs = EmbedPlayback.contentMinDurationMs(
                        // An episode's own runtime first: a series' runtime is often missing or an average.
                        state.request?.episode?.durationMinutes ?: state.request?.media?.runtimeMinutes,
                        isEpisode = state.request?.episode != null,
                    ),
                )
            }
        }
        if (sourcesVisible) return@Box
        noticeOverVideo(state)?.let { notice ->
            NoticeBanner(notice, Modifier.align(Alignment.BottomCenter).padding(bottom = 200.dp))
        }
        state.error?.let { error ->
            ErrorOverlay(error = error, onRetry = viewModel::retry, onNextSource = viewModel::nextSource, onOpenSources = onOpenSources)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NativePlayerContent(
    state: PlayerUiState,
    player: ExoPlayer?,
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    sourcesVisible: Boolean,
    onOpenSources: () -> Unit,
    onCloseSources: () -> Unit,
) {
    var controlsVisible by remember { mutableStateOf(true) }
    val tvHint = LocalFormFactor.current.isTv
    var settingsVisible by remember { mutableStateOf(false) }
    var subtitlesFirst by remember { mutableStateOf(false) }
    // The panel reopens on the tab the viewer left it on.
    var settingsTab by remember { mutableStateOf(SettingsTab.SOURCE) }
    val preferences = appContainer().playerPreferences
    val playerSettings by preferences.settings.collectAsStateWithLifecycle()
    val stepMs = playerSettings.seekStepSeconds * 1000L
    VolumeBoost(player, playerSettings.volumeBoostDb)
    AudioEnhancementEffect(player, playerSettings.audioEnhancerMode, playerSettings.customAudioEnhancer)
    var interaction by remember { mutableIntStateOf(0) }
    var timelineFocused by remember { mutableStateOf(false) }
    // A seek from the bare video shows the controls with the timeline focused, so a held key keeps seeking.
    var timelineRequested by remember { mutableStateOf(false) }
    var timelineRequestId by remember { mutableIntStateOf(0) }
    var hintVisible by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val surfaceFocus = remember { FocusRequester() }
    val timelineFocus = remember { FocusRequester() }
    val sourcesFocus = remember { FocusRequester() }
    // Opened from its button: the focus goes back there when the panel closes.
    var returnToSources by remember { mutableStateOf(false) }
    // The settings or the sources panel.
    val panelOpen = settingsVisible || sourcesVisible
    val currentOnBack by rememberUpdatedState(onBack)
    val blockingOverlay = state.error != null || state.isEnded

    fun reveal(focusTimeline: Boolean = false) {
        controlsVisible = true
        interaction++
        if (focusTimeline) {
            timelineRequested = true
            timelineRequestId++
        }
    }

    fun openSources(fromButton: Boolean = false) {
        returnToSources = fromButton
        settingsVisible = false
        controlsVisible = true
        onOpenSources()
    }

    fun handleMediaKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
            viewModel.togglePlayPause()
            reveal()
            true
        }
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
            viewModel.seekBy(stepMs)
            reveal()
            true
        }
        KeyEvent.KEYCODE_MEDIA_REWIND -> {
            viewModel.seekBy(-stepMs)
            reveal()
            true
        }
        KeyEvent.KEYCODE_MEDIA_NEXT -> {
            if (state.hasNext) viewModel.changeEpisode(EpisodeDirection.NEXT)
            true
        }
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
            if (state.hasPrevious) viewModel.changeEpisode(EpisodeDirection.PREVIOUS)
            true
        }
        else -> false
    }

    fun handleKey(keyCode: Int, repeatCount: Int): Boolean {
        if (handleMediaKey(keyCode)) return true
        val key = playbackKeyFor(keyCode)
        val surface = focusSurface(panelOpen, controlsVisible, timelineFocused || timelineRequested, blockingOverlay)
        val action = playbackKeyAction(key, surface, panelOpen)
        if (action == null) {
            // Not ours: the focus system or the focused button handles it. Keys still keep the controls up.
            if (surface == PlaybackFocusSurface.VIDEO) reveal() else interaction++
            return false
        }
        when (action) {
            PlaybackKeyAction.TOGGLE_PLAYBACK -> {
                // A held OK must not flip playback on every repeat.
                if (repeatCount == 0) viewModel.togglePlayPause()
                reveal()
            }
            PlaybackKeyAction.SEEK_BACKWARD -> {
                viewModel.seekStep(-1, repeatCount, stepMs)
                reveal(focusTimeline = true)
            }
            PlaybackKeyAction.SEEK_FORWARD -> {
                viewModel.seekStep(1, repeatCount, stepMs)
                reveal(focusTimeline = true)
            }
            PlaybackKeyAction.SEEK_TIMELINE_BACKWARD,
            PlaybackKeyAction.SEEK_TIMELINE_FORWARD,
            -> {
                // Inert while the duration is unknown: let the focus move on.
                if (!PlaybackFormatting.isKnownDuration(state.durationMs)) return false
                val direction = if (action == PlaybackKeyAction.SEEK_TIMELINE_BACKWARD) -1 else 1
                viewModel.seekStep(direction, repeatCount, timelineStepMs(state.durationMs))
                interaction++
            }
            PlaybackKeyAction.REVEAL_CONTROLS -> reveal()
            PlaybackKeyAction.CLOSE_PANEL -> {
                settingsVisible = false
                onCloseSources()
                reveal()
            }
            PlaybackKeyAction.EXIT_PLAYER -> currentOnBack()
        }
        return true
    }

    LaunchedEffect(controlsVisible, interaction, panelOpen, state.isPlaying, state.isEnded, state.error) {
        val autoHide = PlaybackUiState(
            controlsVisible = controlsVisible,
            isPlaying = state.isPlaying,
            settingsVisible = panelOpen,
            isEnded = state.isEnded,
            hasError = state.error != null,
        )
        if (shouldAutoHideControls(autoHide)) {
            delay(CONTROLS_TIMEOUT_MS)
            controlsVisible = false
        }
    }
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            hintVisible = false
        } else {
            timelineFocused = false
            timelineRequested = false
            hintVisible = true
            delay(HINT_TIMEOUT_MS)
            hintVisible = false
        }
    }
    // An error or the end of playback takes over the screen: the panel must not stay open under it.
    LaunchedEffect(blockingOverlay) { if (blockingOverlay) settingsVisible = false }
    LaunchedEffect(controlsVisible, settingsVisible, sourcesVisible, blockingOverlay, timelineRequestId) {
        // The sources panel holds the focus itself.
        if (blockingOverlay || sourcesVisible) return@LaunchedEffect
        runCatching {
            when {
                settingsVisible -> settingsFocus.requestFocus()
                controlsVisible && returnToSources -> {
                    returnToSources = false
                    sourcesFocus.requestFocus()
                }
                controlsVisible && timelineRequested -> timelineFocus.requestFocus()
                controlsVisible -> playFocus.requestFocus()
                else -> surfaceFocus.requestFocus()
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(DfxBackground)
            // Touch: a tap on the picture shows or hides the controls (and closes the panel).
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        when {
                            settingsVisible -> settingsVisible = false
                            controlsVisible -> controlsVisible = false
                            else -> reveal()
                        }
                    },
                )
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                handleKey(event.nativeKeyEvent.keyCode, event.nativeKeyEvent.repeatCount)
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize().focusRequester(surfaceFocus),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    setShutterBackgroundColor(DfxBackground.toArgb())
                    keepScreenOn = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    // A zoomed picture overflows the screen: the subtitles stay inside what is visible.
                    findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
                        .addOnLayoutChangeListener { frame, _, _, _, _, _, _, _, _ ->
                            post {
                                subtitleView?.setPadding(
                                    maxOf(0, -frame.left),
                                    maxOf(0, -frame.top),
                                    maxOf(0, frame.right - width),
                                    maxOf(0, frame.bottom - height),
                                )
                            }
                        }
                }
            },
            update = { view ->
                view.player = player
                view.resizeMode = when (playerSettings.videoFit) {
                    VideoFit.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    VideoFit.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    VideoFit.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
            },
            onRelease = { view -> view.player = null },
        )

        val request = state.request
        val showChrome = controlsVisible || settingsVisible || blockingOverlay
        if (controlsVisible && !settingsVisible && !blockingOverlay) ChromeGradients()

        // Short waits, a seek's above all, pass without a word once the picture has shown.
        val loadingShown = rememberLoadingMessageShown(
            state.isBuffering,
            load = request?.let { it.episode?.id to it.source.key } ?: Unit,
            durationKnown = state.durationMs > 0L,
        )

        if (request != null) {
            AnimatedVisibility(
                visible = showChrome || loadingShown,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                PlayerTopBar(
                    sourceLabel = sourceLine(request.source),
                    onBack = {
                        if (settingsVisible) {
                            settingsVisible = false
                            reveal()
                        } else {
                            currentOnBack()
                        }
                    },
                )
            }
        }

        if (state.episodeBusy) {
            LoadingOverlay(stringResource(R.string.player_finding_episode))
        } else if (loadingShown && !blockingOverlay) {
            LoadingOverlay(stringResource(R.string.player_loading_stream))
        }

        AnimatedVisibility(
            visible = controlsVisible && !panelOpen && !blockingOverlay,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 5 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 6 },
        ) {
            TransportBar(
                state = state,
                title = state.request?.media?.title.orEmpty(),
                season = state.request?.season,
                episode = state.request?.episode,
                actions = TransportActions(
                    onPlayPause = {
                        viewModel.togglePlayPause()
                        reveal()
                    },
                    onSeekBy = {
                        viewModel.seekBy(it)
                        reveal()
                    },
                    onSeekToFraction = { fraction ->
                        if (PlaybackFormatting.isKnownDuration(state.durationMs)) {
                            viewModel.seekTo((state.durationMs * fraction).toLong())
                        }
                        interaction++
                    },
                    onTimelineFocusChanged = { focused ->
                        timelineFocused = focused
                        if (focused) timelineRequested = false
                    },
                    onPrevious = if (state.hasPrevious) ({ viewModel.changeEpisode(EpisodeDirection.PREVIOUS) }) else null,
                    onNext = if (state.hasNext) ({ viewModel.changeEpisode(EpisodeDirection.NEXT) }) else null,
                    onToggleMute = viewModel::toggleMute,
                    onOpenSettings = { subtitles ->
                        subtitlesFirst = subtitles
                        if (subtitles) settingsTab = SettingsTab.SUBTITLES
                        settingsVisible = true
                    },
                    onOpenSources = { openSources(fromButton = true) },
                    onInteraction = { interaction++ },
                    onSkipActive = {
                        state.request?.skipTimes?.activeAt(state.positionMs)?.let { skip ->
                            viewModel.seekTo(skip.endMs)
                            reveal()
                        }
                    },
                ),
                playFocusRequester = playFocus,
                timelineFocusRequester = timelineFocus,
                sourcesFocusRequester = sourcesFocus,
                stepSeconds = playerSettings.seekStepSeconds,
            )
        }

        AnimatedVisibility(
            // It speaks of the remote's keys: nothing for a touch screen.
            visible = tvHint && hintVisible && !controlsVisible && !panelOpen && !blockingOverlay,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(400)),
        ) {
            ControlsHint()
        }

        if (settingsVisible) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)))
        BoxWithConstraints(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
            val panelWidth = minOf(420.dp, maxWidth * 0.92f)
            AnimatedVisibility(
                visible = settingsVisible,
                enter = slideInHorizontally(tween(220)) { it } + fadeIn(tween(180)),
                exit = slideOutHorizontally(tween(150)) { it } + fadeOut(tween(120)),
            ) {
                TrackSettingsPanel(
                    state = state,
                    actions = TrackSettingsActions(
                        onSpeed = viewModel::setSpeed,
                        onQuality = viewModel::selectQuality,
                        onAudio = viewModel::selectAudio,
                        onSubtitle = viewModel::selectSubtitle,
                        onSettings = preferences::update,
                        onOpenSources = { openSources() },
                    ),
                    firstFocus = settingsFocus,
                    settings = playerSettings,
                    subtitlesFirst = subtitlesFirst,
                    tab = settingsTab,
                    onTab = { settingsTab = it },
                    capabilities = PlayerCapabilities.of(state, android.os.Build.VERSION.SDK_INT),
                    modifier = Modifier.width(panelWidth).fillMaxHeight(),
                )
            }
        }

        // Under the sources panel there is only the picture: the panel shows the notice itself.
        if (sourcesVisible) return@Box

        noticeOverVideo(state)?.let { notice ->
            NoticeBanner(notice, Modifier.align(Alignment.BottomCenter).padding(bottom = 200.dp))
        }

        val error = state.error
        when {
            error != null -> ErrorOverlay(
                error = error,
                onRetry = viewModel::retry,
                onNextSource = viewModel::nextSource,
                onOpenSources = { openSources() },
                onBackToPrevious = state.previousSource?.let { { viewModel.switchBack() } },
            )
            state.isEnded -> EndOverlay(
                countdownSeconds = state.countdownSeconds,
                hasNext = state.hasNext,
                onPlayNext = {
                    viewModel.cancelCountdown()
                    viewModel.changeEpisode(EpisodeDirection.NEXT)
                },
                onCancelCountdown = viewModel::cancelCountdown,
                onReplay = {
                    viewModel.replay()
                    reveal()
                },
                onBack = onBack,
            )
        }
    }
}

/** Raises the native player's output above the stream's own level, while it is on screen. */
@OptIn(UnstableApi::class)
@Composable
private fun VolumeBoost(player: ExoPlayer?, gainDb: Int) {
    DisposableEffect(player, gainDb) {
        if (player == null || gainDb <= 0) return@DisposableEffect onDispose {}
        // Not every TV offers the effect: without it, playback goes on at its normal level.
        fun enhance(sessionId: Int): LoudnessEnhancer? = sessionId.takeIf { it != C.AUDIO_SESSION_ID_UNSET }?.let {
            runCatching {
                LoudnessEnhancer(it).apply {
                    setTargetGain(gainDb * 100)
                    enabled = true
                }
            }.getOrNull()
        }
        var enhancer = enhance(player.audioSessionId)
        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                enhancer?.release()
                enhancer = enhance(audioSessionId)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            enhancer?.release()
        }
    }
}

@Composable
private fun ChromeGradients() {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(0.15f).background(
                Brush.verticalGradient(listOf(DfxBackground.copy(alpha = 0.75f), DfxBackground.copy(alpha = 0.28f), Color.Transparent)),
            ),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.55f).background(
                Brush.verticalGradient(listOf(Color.Transparent, DfxBackground.copy(alpha = 0.65f), DfxBackground.copy(alpha = 0.92f))),
            ),
        )
    }
}

@Composable
private fun ErrorOverlay(
    error: PlayerErrorUi,
    onRetry: () -> Unit,
    onNextSource: () -> Unit,
    onOpenSources: () -> Unit,
    onBackToPrevious: (() -> Unit)? = null,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(error.message, error.busy) { if (!error.busy) runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().background(DfxBackground.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
        val actions = buildList {
            // A video too short: going back takes the place of another try.
            val back = onBackToPrevious?.takeIf { error.tooShort }
            if (back != null) add(DialogAction(stringResource(R.string.player_back_to_previous), primary = true, onClick = back))
            if (error.canTryNextSource) add(DialogAction(stringResource(R.string.next_source), primary = back == null, onClick = onNextSource))
            if (back == null) add(DialogAction(stringResource(R.string.retry), primary = !error.canTryNextSource, onClick = onRetry))
            add(DialogAction(stringResource(R.string.choose_other_source), onClick = onOpenSources))
        }
        PlayerDialog(
            title = stringResource(R.string.playback_interrupted),
            message = error.message,
            actions = actions,
            firstActionModifier = Modifier.focusRequester(focus),
            busyLabel = if (error.busy) stringResource(R.string.preparing_next_source) else null,
        )
    }
}

@Composable
private fun EndOverlay(
    countdownSeconds: Int?,
    hasNext: Boolean,
    onPlayNext: () -> Unit,
    onCancelCountdown: () -> Unit,
    onReplay: () -> Unit,
    onBack: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val counting = countdownSeconds != null
    LaunchedEffect(counting) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().background(DfxBackground.copy(alpha = 0.75f)), contentAlignment = Alignment.Center) {
        if (counting) {
            PlayerDialog(
                title = stringResource(R.string.next_episode_in, countdownSeconds),
                message = "",
                actions = listOf(
                    DialogAction(stringResource(R.string.play_now), primary = true, onClick = onPlayNext),
                    DialogAction(stringResource(R.string.cancel), onClick = onCancelCountdown),
                ),
                firstActionModifier = Modifier.focusRequester(focus),
            )
        } else {
            PlayerDialog(
                title = stringResource(R.string.playback_finished),
                message = "",
                actions = buildList {
                    if (hasNext) add(DialogAction(stringResource(R.string.next_episode), primary = true, onClick = onPlayNext))
                    add(DialogAction(stringResource(R.string.replay), primary = !hasNext, onClick = onReplay))
                    add(DialogAction(stringResource(R.string.back), onClick = onBack))
                },
                firstActionModifier = Modifier.focusRequester(focus),
            )
        }
    }
}

private fun sourceLine(source: StreamSource): String =
    listOfNotNull(
        source.label.takeIf { it.isNotBlank() },
        PlaybackFormatting.qualityNotInLabel(source.label, source.qualityLabel),
        PlaybackFormatting.languageLabel(source.language),
    ).joinToString(" · ")

private const val CONTROLS_TIMEOUT_MS = 6_000L

/** How long the "D-pad · OK pour contrôler" hint stays after the controls hide. */
private const val HINT_TIMEOUT_MS = 5_000L
