package com.liliwatch.tv.ui.player

import android.net.Uri
import android.view.KeyEvent
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun Media3PlayerScreen(
    onBack: () -> Unit,
    streamUrl: String,
    animeTitle: String? = null,
    seasonTitle: String? = null,
    episodeNumber: Int? = null,
    onPreviousEpisode: (() -> Unit)? = null,
    onNextEpisode: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var playbackError by remember { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var settingsVisible by remember { mutableStateOf(false) }
    var controlsInteraction by remember { mutableIntStateOf(0) }
    var vividMode by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var resolutionLabel by remember { mutableStateOf("Détection…") }
    var selectedResolution by remember { mutableStateOf("Auto") }
    var availableResolutions by remember { mutableStateOf<List<VideoQuality>>(emptyList()) }
    var availableAudioTracks by remember { mutableStateOf<List<AudioTrackOption>>(emptyList()) }
    var selectedAudioTrack by remember { mutableStateOf<String?>(null) }
    var resolutionMessage by remember { mutableStateOf<String?>(null) }
    var selectedSpeed by remember(streamUrl) { mutableStateOf(1f) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var isEnded by remember { mutableStateOf(false) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val playFocusRequester = remember { FocusRequester() }
    val settingsButtonFocusRequester = remember { FocusRequester() }
    val settingsContentFocusRequester = remember { FocusRequester() }
    val loadingTransition = rememberInfiniteTransition(label = "player-buffering")
    val loadingRotation by loadingTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
        label = "player-buffering-rotation",
    )

    val player = remember(streamUrl) {
        ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    isEnded = playbackState == Player.STATE_ENDED
                    if (playbackState == Player.STATE_READY) {
                        durationMs = duration.coerceAtLeast(0L)
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onTracksChanged(tracks: Tracks) {
                    availableResolutions = videoQualities(tracks)
                    availableAudioTracks = audioTrackOptions(tracks)
                    selectedAudioTrack = availableAudioTracks.firstOrNull { it.selected }?.label
                    tracks.selectedVideoHeight()?.let { height ->
                        resolutionLabel = "${height}p"
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.height > 0) resolutionLabel = "${videoSize.height}p"
                }

                override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                    selectedSpeed = playbackParameters.speed
                }

                override fun onPlayerError(error: PlaybackException) {
                    isBuffering = false
                    playbackError = "Impossible de lire ce flux vidéo."
                }
            })
            setMediaItem(MediaItem.fromUri(Uri.parse(streamUrl)))
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(player) {
        val window = (context as? android.app.Activity)?.window
        val previousKeepScreenOn =
            window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        onDispose {
            if (previousKeepScreenOn == false) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            controller?.show(WindowInsetsCompat.Type.systemBars())
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            delay(500)
        }
    }

    LaunchedEffect(controlsVisible, controlsInteraction, settingsVisible) {
        if (controlsVisible && !settingsVisible) {
            delay(6_000)
            controlsVisible = false
        }
    }

    LaunchedEffect(controlsVisible, settingsVisible) {
        when {
            settingsVisible -> settingsContentFocusRequester.requestFocus()
            controlsVisible -> playFocusRequester.requestFocus()
            else -> playerView?.requestFocus()
        }
    }

    fun revealControls() {
        controlsVisible = true
        controlsInteraction++
    }

    val mediaPlayer = player
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlayerBackground)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown ||
                    event.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_BACK
                ) {
                    return@onKeyEvent false
                }
                if (settingsVisible) settingsVisible = false else onBack()
                true
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize().background(PlayerBackground),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    playerView = this
                    this.player = mediaPlayer
                    useController = false
                    setShutterBackgroundColor(PlayerBackground.toArgb())
                    keepScreenOn = true
                    isFocusable = true
                    requestFocus()
                    setOnKeyListener { _, keyCode, event ->
                        if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                                mediaPlayer.playWhenReady = !mediaPlayer.isPlaying
                                revealControls()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                                mediaPlayer.seekTo((mediaPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                revealControls()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                                mediaPlayer.seekTo(
                                    (mediaPlayer.currentPosition + 30_000L)
                                        .coerceAtMost(mediaPlayer.duration.coerceAtLeast(0L)),
                                )
                                revealControls()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                revealControls()
                                true
                            }
                            KeyEvent.KEYCODE_BACK -> {
                                if (settingsVisible) settingsVisible = false else onBack()
                                true
                            }
                            else -> false
                        }
                    }
                }
            },
            update = {
                playerView = it
                it.player = mediaPlayer
            },
        )

        if (vividMode) {
            Box(Modifier.fillMaxSize().background(Color(0x14FFB35C)))
        }

        if (controlsVisible || settingsVisible) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(190.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                PlayerBackground.copy(alpha = 0.72f),
                                PlayerBackground.copy(alpha = 0.28f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                PlayerBackground.copy(alpha = 0.24f),
                                PlayerBackground.copy(alpha = 0.52f),
                            ),
                        ),
                    ),
            )
        }

        AnimatedVisibility(
            visible = controlsVisible || settingsVisible || isBuffering || playbackError != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            PlayerHeader(
                animeTitle = animeTitle,
                seasonTitle = seasonTitle,
                episodeNumber = episodeNumber,
                isPaused = !isPlaying && !isBuffering && !isEnded && playbackError == null,
            )
        }

        if (isBuffering && playbackError == null) {
            BufferingOverlay(rotation = loadingRotation)
        }

        if (isEnded) {
            Box(
                Modifier.fillMaxSize().background(PlayerBackground.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                RecoveryAction(
                    title = "Lecture terminée",
                    message = "Relancer cet épisode ?",
                    primaryLabel = "Rejouer",
                    secondaryLabel = "Retour",
                    onPrimary = {
                        isEnded = false
                        playbackError = null
                        player.seekTo(0L)
                        player.prepare()
                        player.playWhenReady = true
                        revealControls()
                    },
                    onSecondary = onBack,
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !settingsVisible && !isEnded && playbackError == null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 5 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 6 },
        ) {
            PlaybackControls(
                positionMs = positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
                resolutionLabel = resolutionLabel,
                selectedResolution = selectedResolution,
                onSeekTo = player::seekTo,
                onInteraction = { controlsInteraction++ },
                onPlayPause = {
                    player.playWhenReady = !player.isPlaying
                    revealControls()
                },
                onRewind = {
                    player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    revealControls()
                },
                onForward = {
                    player.seekTo(
                        (player.currentPosition + 30_000L)
                            .coerceAtMost(player.duration.coerceAtLeast(0L)),
                    )
                    revealControls()
                },
                onPrevious = onPreviousEpisode?.let { action -> { action(); revealControls() } },
                onNext = onNextEpisode?.let { action -> { action(); revealControls() } },
                onOpenSettings = {
                    revealControls()
                    settingsVisible = true
                },
                settingsFocusRequester = settingsButtonFocusRequester,
                playFocusRequester = playFocusRequester,
            )
        }

        if (settingsVisible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BACK
                        ) {
                            settingsVisible = false
                            true
                        } else {
                            false
                        }
                    },
            )
        }

        BoxWithConstraints(
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        ) {
            val panelWidth = minOf(420.dp, maxWidth * 0.92f)
            AnimatedVisibility(
                visible = settingsVisible,
                enter = slideInHorizontally(tween(220)) { it } + fadeIn(tween(180)),
                exit = slideOutHorizontally(tween(150)) { it } + fadeOut(tween(120)),
            ) {
                PlaybackSettingsPanel(
                    modifier = Modifier.width(panelWidth).fillMaxHeight(),
                    resolutionLabel = resolutionLabel,
                    selectedResolution = selectedResolution,
                    availableResolutions = availableResolutions,
                    availableAudioTracks = availableAudioTracks,
                    selectedAudioTrack = selectedAudioTrack,
                    selectedSpeed = selectedSpeed,
                    vividMode = vividMode,
                    resolutionMessage = resolutionMessage,
                    onClose = { settingsVisible = false },
                    onSpeedSelected = { speed ->
                        player.playbackParameters = PlaybackParameters(speed)
                        selectedSpeed = speed
                        controlsInteraction++
                    },
                    onVividToggle = {
                        vividMode = !vividMode
                        controlsInteraction++
                    },
                    onQualitySelected = { resolution ->
                        val changed = if (resolution == "Auto") {
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon()
                                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                .clearVideoSizeConstraints()
                                .build()
                            true
                        } else {
                            val quality = availableResolutions.firstOrNull { it.label == resolution }
                            quality != null && selectVideoQuality(player, quality.height)
                        }
                        if (changed) {
                            selectedResolution = resolution
                            resolutionMessage = null
                        } else {
                            resolutionMessage = "Cette résolution n’est plus disponible."
                        }
                        controlsInteraction++
                    },
                    onAudioTrackSelected = { audioTrack ->
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon()
                            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                            .setOverrideForType(
                                TrackSelectionOverride(audioTrack.group, audioTrack.trackIndex),
                            )
                            .build()
                        selectedAudioTrack = audioTrack.label
                        controlsInteraction++
                    },
                    onPreviousEpisode = onPreviousEpisode,
                    onNextEpisode = onNextEpisode,
                    focusRequester = settingsContentFocusRequester,
                )
            }
        }

        playbackError?.let { message ->
            Box(
                Modifier.fillMaxSize().background(PlayerBackground.copy(alpha = 0.76f)),
                contentAlignment = Alignment.Center,
            ) {
                RecoveryAction(
                    title = "Lecture interrompue",
                    message = message,
                    primaryLabel = "Réessayer",
                    secondaryLabel = "Retour aux lecteurs",
                    onPrimary = {
                        playbackError = null
                        isEnded = false
                        player.seekTo(0L)
                        player.prepare()
                        player.playWhenReady = true
                    },
                    onSecondary = onBack,
                )
            }
        }
    }
}

@Composable
private fun PlaybackControls(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    resolutionLabel: String,
    selectedResolution: String,
    onSeekTo: (Long) -> Unit,
    onInteraction: () -> Unit,
    onPlayPause: () -> Unit,
    onRewind: () -> Unit,
    onForward: () -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onOpenSettings: () -> Unit,
    settingsFocusRequester: FocusRequester,
    playFocusRequester: FocusRequester,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 700.dp
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (maxWidth > 900.dp) 48.dp else 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text(
                    text = formatTime(positionMs),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 16.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = PlayerOnSurface,
                )
                PlaybackTimeline(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onSeekTo = onSeekTo,
                    onInteraction = onInteraction,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatDuration(durationMs),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 16.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = PlayerMuted,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 48.dp else 56.dp),
            ) {
                if (!compact) {
                    Text(
                        text = "D-pad · OK pour contrôler",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = PlayerMuted,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(190.dp),
                    )
                }
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onPrevious != null) {
                        PlayerIconButton(
                            glyph = "◀|",
                            label = "Épisode précédent",
                            compact = compact,
                            onFocused = onInteraction,
                            onClick = onPrevious,
                        )
                    } else {
                        Spacer(Modifier.size(if (compact) 34.dp else 42.dp))
                    }
                    PlayerIconButton(
                        glyph = "−10",
                        label = "Reculer de 10 secondes",
                        compact = compact,
                        onFocused = onInteraction,
                        onClick = onRewind,
                    )
                    PlayerIconButton(
                        glyph = if (isPlaying) "Ⅱ" else "▶",
                        label = if (isPlaying) "Pause" else "Lecture",
                        primary = true,
                        compact = compact,
                        modifier = Modifier.focusRequester(playFocusRequester),
                        onFocused = onInteraction,
                        onClick = onPlayPause,
                    )
                    PlayerIconButton(
                        glyph = "+30",
                        label = "Avancer de 30 secondes",
                        compact = compact,
                        onFocused = onInteraction,
                        onClick = onForward,
                    )
                    if (onNext != null) {
                        PlayerIconButton(
                            glyph = "|▶",
                            label = "Épisode suivant",
                            compact = compact,
                            onFocused = onInteraction,
                            onClick = onNext,
                        )
                    } else {
                        Spacer(Modifier.size(if (compact) 34.dp else 42.dp))
                    }
                }
                Button(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(if (compact) 42.dp else 48.dp)
                        .focusRequester(settingsFocusRequester)
                        .onFocusChanged { if (it.isFocused) onInteraction() },
                    onClick = onOpenSettings,
                    shape = ButtonDefaults.shape(shape = CircleShape),
                    colors = ButtonDefaults.colors(
                        containerColor = PlayerSurfaceContainer,
                        contentColor = PlayerOnSurface,
                        focusedContainerColor = PlayerSurfaceHigh,
                        focusedContentColor = PlayerOnSurface,
                    ),
                    border = ButtonDefaults.border(
                        focusedBorder = Border(
                            border = BorderStroke(2.dp, PlayerSecondary),
                            shape = CircleShape,
                        ),
                    ),
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = "Réglages", modifier = Modifier.size(22.dp))
                }
            }
            Text(
                text = "$resolutionLabel · $selectedResolution",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = PlayerMuted,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

@Composable
private fun PlaybackTimeline(
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || durationMs <= 0L) {
                    return@onKeyEvent false
                }
                val stepMs = (durationMs / 100).coerceAtLeast(5_000L)
                val target = when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> (positionMs - stepMs).coerceAtLeast(0L)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> (positionMs + stepMs).coerceAtMost(durationMs)
                    else -> return@onKeyEvent false
                }
                onSeekTo(target)
                onInteraction()
                true
            }
            .then(if (focused) Modifier.border(2.dp, PlayerSecondary, RoundedCornerShape(8.dp)) else Modifier),
    ) {
        val inset = 8.dp.toPx()
        val trackHeight = if (focused) 8.dp.toPx() else 6.dp.toPx()
        val trackWidth = (size.width - inset * 2).coerceAtLeast(0f)
        val progress = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        } else {
            0f
        }
        val progressWidth = trackWidth * progress
        val trackTop = (size.height - trackHeight) / 2
        drawRoundRect(
            color = PlayerSurfaceHigh,
            topLeft = Offset(inset, trackTop),
            size = Size(trackWidth, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2),
        )
        if (progressWidth > 0f) {
            drawRoundRect(
                color = PlayerPrimary,
                topLeft = Offset(inset, trackTop),
                size = Size(progressWidth, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2),
            )
        }
        drawCircle(
            color = if (focused) PlayerSecondary else PlayerPrimary,
            radius = if (focused) 9.dp.toPx() else 6.dp.toPx(),
            center = Offset(inset + progressWidth, size.height / 2),
        )
    }
}

@Composable
private fun PlayerIconButton(
    glyph: String,
    label: String,
    primary: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val buttonSize = when {
        primary && compact -> 46.dp
        primary -> 56.dp
        compact -> 34.dp
        else -> 42.dp
    }
    Button(
        modifier = modifier
            .size(buttonSize)
            .semantics { contentDescription = label }
            .onFocusChanged { if (it.isFocused) onFocused() },
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) PlayerPrimary else PlayerSurfaceContainer,
            contentColor = if (primary) Color.White else PlayerMuted,
            focusedContainerColor = if (primary) PlayerPrimary else PlayerSurfaceHigh,
            focusedContentColor = PlayerOnSurface,
        ),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, PlayerSecondary),
                shape = CircleShape,
            ),
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        if (primary) {
            if (glyph == "▶") {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(if (compact) 22.dp else 26.dp),
                )
            } else {
                Canvas(Modifier.size(if (compact) 16.dp else 18.dp)) {
                    val barWidth = size.width * 0.28f
                    val gap = size.width * 0.18f
                    val left = (size.width - (barWidth * 2f + gap)) / 2f
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(left, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = CornerRadius(barWidth / 3),
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(left + barWidth + gap, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = CornerRadius(barWidth / 3),
                    )
                }
            }
        } else {
            Text(
                text = glyph,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = if (compact) 12.sp else 14.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlayerHeader(
    animeTitle: String?,
    seasonTitle: String?,
    episodeNumber: Int?,
    isPaused: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(PlayerPrimary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Text(
                    text = "LILIWATCH",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        letterSpacing = 2.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = PlayerSecondary,
                )
            }
            if (!animeTitle.isNullOrBlank()) {
                Text(
                    text = animeTitle.uppercase(),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 28.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = PlayerOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val episodeMetadata = listOfNotNull(
                seasonTitle?.takeIf { it.isNotBlank() },
                episodeNumber?.let { "Épisode $it" },
            ).joinToString(" · ")
            if (episodeMetadata.isNotBlank()) {
                Text(
                    text = episodeMetadata,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                    color = PlayerMuted,
                )
            }
        }
        if (isPaused) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(PlayerSurface.copy(alpha = 0.9f))
                    .border(1.dp, PlayerOutline, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(PlayerSecondary))
                Text("En pause", style = MaterialTheme.typography.labelMedium, color = PlayerOnSurface)
            }
        }
    }
}

@Composable
private fun BufferingOverlay(rotation: Float) {
    Box(
        Modifier.fillMaxSize().background(PlayerBackground.copy(alpha = 0.42f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Canvas(Modifier.size(58.dp).graphicsLayer { rotationZ = rotation }) {
                drawArc(
                    color = PlayerSurfaceHigh,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = 4.dp.toPx()),
                )
                drawArc(
                    color = PlayerPrimary,
                    startAngle = -90f,
                    sweepAngle = 250f,
                    useCenter = false,
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            Text(
                text = "Chargement du flux…",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                color = PlayerOnSurface,
            )
        }
    }
}

@Composable
private fun PlaybackSettingsPanel(
    modifier: Modifier,
    resolutionLabel: String,
    selectedResolution: String,
    availableResolutions: List<VideoQuality>,
    availableAudioTracks: List<AudioTrackOption>,
    selectedAudioTrack: String?,
    selectedSpeed: Float,
    vividMode: Boolean,
    resolutionMessage: String?,
    onClose: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onAudioTrackSelected: (AudioTrackOption) -> Unit,
    onVividToggle: () -> Unit,
    onQualitySelected: (String) -> Unit,
    onPreviousEpisode: (() -> Unit)?,
    onNextEpisode: (() -> Unit)?,
    focusRequester: FocusRequester,
) {
    Column(
        modifier
            .background(PlayerSurface)
            .border(
                BorderStroke(1.dp, PlayerOutline),
                RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
            )
            .padding(horizontal = 24.dp, vertical = 22.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "RÉGLAGES",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp),
                    color = PlayerSecondary,
                )
                Text(
                    "Lecture",
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp),
                    color = PlayerOnSurface,
                )
            }
            Button(
                onClick = onClose,
                modifier = Modifier.size(44.dp),
                shape = ButtonDefaults.shape(shape = CircleShape),
                colors = ButtonDefaults.colors(
                    containerColor = PlayerSurfaceContainer,
                    contentColor = PlayerMuted,
                    focusedContainerColor = PlayerSurfaceHigh,
                    focusedContentColor = PlayerOnSurface,
                ),
            ) {
                Text("×", fontSize = 24.sp)
            }
        }

        SettingsSection("Vitesse de lecture") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEachIndexed { index, speed ->
                    SettingsOption(
                        text = "${speed}x",
                        selected = selectedSpeed == speed,
                        modifier = Modifier
                            .weight(1f)
                            .then(if (index == 0) Modifier.focusRequester(focusRequester) else Modifier),
                        onClick = { onSpeedSelected(speed) },
                    )
                }
            }
        }

        if (availableAudioTracks.size > 1) {
            SettingsSection("Piste audio") {
                availableAudioTracks.forEach { track ->
                    SettingsOption(
                        text = track.label,
                        selected = selectedAudioTrack == track.label,
                        onClick = { onAudioTrackSelected(track) },
                    )
                }
            }
        }

        SettingsSection("Qualité vidéo") {
            SettingsOption(
                text = "Auto  ·  $resolutionLabel",
                selected = selectedResolution == "Auto",
                onClick = { onQualitySelected("Auto") },
            )
            availableResolutions.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { quality ->
                        SettingsOption(
                            text = quality.label,
                            selected = selectedResolution == quality.label,
                            modifier = Modifier.weight(1f),
                            onClick = { onQualitySelected(quality.label) },
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            resolutionMessage?.let {
                Text(it, color = PlayerErrorText, style = MaterialTheme.typography.bodySmall)
            }
            if (resolutionMessage == null && availableResolutions.size == 1) {
                Text(
                    "Ce flux ne propose qu’une résolution.",
                    color = PlayerMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        SettingsSection("Affichage") {
            SettingsOption(
                text = if (vividMode) "Vivid activé" else "Mode Vivid",
                selected = vividMode,
                onClick = onVividToggle,
            )
        }

        if (onPreviousEpisode != null || onNextEpisode != null) {
            SettingsSection("Épisodes") {
                onPreviousEpisode?.let {
                    SettingsOption("Épisode précédent", onClick = it)
                }
                onNextEpisode?.let {
                    SettingsOption("Épisode suivant", onClick = it)
                }
            }
        }

        Text(
            "Naviguer avec le D-pad · OK pour sélectionner · Retour pour fermer",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = PlayerMuted,
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp, fontSize = 12.sp),
            color = PlayerMuted,
        )
        content()
    }
}

@Composable
private fun SettingsOption(
    text: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        modifier = modifier.fillMaxWidth().height(46.dp),
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(8.dp)),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) PlayerSurfaceHigh else PlayerSurfaceContainer,
            contentColor = if (selected) PlayerOnSurface else PlayerMuted,
            focusedContainerColor = PlayerPrimary,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, PlayerSecondary),
                shape = RoundedCornerShape(8.dp),
            ),
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecoveryAction(
    title: String,
    message: String,
    primaryLabel: String,
    secondaryLabel: String,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
) {
    Column(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PlayerSurface)
            .border(BorderStroke(1.dp, PlayerOutline), RoundedCornerShape(16.dp))
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp), color = PlayerOnSurface)
        Text(message, style = MaterialTheme.typography.bodyLarge, color = PlayerMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PlayerActionButton(primaryLabel, primary = true, onClick = onPrimary)
            PlayerActionButton(secondaryLabel, onClick = onSecondary)
        }
    }
}

@Composable
private fun PlayerActionButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(24.dp)),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) PlayerPrimary else PlayerSurfaceContainer,
            contentColor = Color.White,
            focusedContainerColor = PlayerPrimary,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, PlayerSecondary),
                shape = RoundedCornerShape(24.dp),
            ),
        ),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

private val PlayerBackground = Color(0xFF08090D)
private val PlayerSurface = Color(0xFF141620)
private val PlayerSurfaceContainer = Color(0xFF191B25)
private val PlayerSurfaceHigh = Color(0xFF2E303B)
private val PlayerPrimary = Color(0xFF7950F2)
private val PlayerSecondary = Color(0xFFCDBDFF)
private val PlayerOnSurface = Color(0xFFF5F5F7)
private val PlayerMuted = Color(0xFFA5A7B3)
private val PlayerOutline = Color(0xFF2E303B)
private val PlayerErrorText = Color(0xFFFFDAD8)

private data class VideoQuality(val height: Int) {
    val label: String
        get() = "${height}p"
}

private data class AudioTrackOption(
    val group: TrackGroup,
    val trackIndex: Int,
    val label: String,
    val selected: Boolean,
)

private fun audioTrackOptions(tracks: Tracks): List<AudioTrackOption> =
    tracks.groups
        .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
        .flatMap { group ->
            (0 until group.length).mapNotNull { trackIndex ->
                if (!group.isTrackSupported(trackIndex)) return@mapNotNull null
                val format = group.getTrackFormat(trackIndex)
                val label = format.label
                    ?.takeIf { it.isNotBlank() }
                    ?: format.language
                        ?.takeIf { it.isNotBlank() && it != "und" }
                    ?: "Piste audio ${trackIndex + 1}"
                AudioTrackOption(
                    group = group.mediaTrackGroup,
                    trackIndex = trackIndex,
                    label = label,
                    selected = group.isTrackSelected(trackIndex),
                )
            }
        }

private fun videoQualities(tracks: Tracks): List<VideoQuality> =
    tracks.groups
        .filter { group -> group.type == C.TRACK_TYPE_VIDEO && group.isSupported }
        .flatMap { group ->
            (0 until group.length).mapNotNull { trackIndex ->
                if (!group.isTrackSupported(trackIndex)) null
                else group.getTrackFormat(trackIndex).height.takeIf { it > 0 }?.let(::VideoQuality)
            }
        }
        .distinctBy { it.height }
        .sortedByDescending { it.height }

private fun Tracks.selectedVideoHeight(): Int? =
    groups.firstNotNullOfOrNull { group ->
        if (group.type != C.TRACK_TYPE_VIDEO || !group.isSelected) {
            null
        } else {
            (0 until group.length)
                .firstOrNull(group::isTrackSelected)
                ?.let(group::getTrackFormat)
                ?.height
                ?.takeIf { it > 0 }
        }
    }

@OptIn(UnstableApi::class)
private fun selectVideoQuality(player: ExoPlayer, height: Int): Boolean {
    for (group in player.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO || !group.isSupported) continue
        for (trackIndex in 0 until group.length) {
            if (!group.isTrackSupported(trackIndex) ||
                group.getTrackFormat(trackIndex).height != height
            ) continue
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .clearVideoSizeConstraints()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                .build()
            return true
        }
    }
    return false
}

private fun formatTime(milliseconds: Long): String {
    if (milliseconds <= 0L) return "00:00"
    val seconds = (milliseconds / 1000).coerceAtLeast(0)
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val remainingSeconds = seconds % 60
    return if (hours > 0) {
        "%02d:%02d:%02d".format(hours, minutes, remainingSeconds)
    } else {
        "%02d:%02d".format(minutes, remainingSeconds)
    }
}

private fun formatDuration(milliseconds: Long): String =
    if (milliseconds <= 0L) "--:--" else formatTime(milliseconds)
