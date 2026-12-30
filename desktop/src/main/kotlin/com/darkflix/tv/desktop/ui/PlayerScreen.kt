package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import com.darkflix.tv.desktop.system.ScreenAwake
import com.darkflix.tv.playback.TrackOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.playback.DesktopPlayerViewModel
import com.darkflix.tv.desktop.playback.LoopbackRelay
import com.darkflix.tv.desktop.playback.NucleusEngine
import com.darkflix.tv.desktop.web.WebControl
import com.darkflix.tv.desktop.system.WebRuntime
import com.darkflix.tv.desktop.web.WebFailure
import com.darkflix.tv.desktop.web.WebReader
import com.darkflix.tv.desktop.web.WebSession
import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.VideoFit
import com.darkflix.tv.playback.key
import com.darkflix.tv.playback.sameAs
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.player.PlayerIcons
import com.darkflix.tv.ui.player.PlayerUiState
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Umbra
import dev.nucleusframework.mediaplayer.SubtitleTrack
import dev.nucleusframework.mediaplayer.TrackType
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerSurface
import dev.nucleusframework.mediaplayer.rememberVideoPlayerState
import java.io.File
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay

/** What the screen needs from the window it is in. */
interface PlayerWindow {
    val isFullscreen: Boolean
    val isMinimized: Boolean
    fun setFullscreen(on: Boolean)
}

/**
 * Plays a session: natively when the source gives a stream (or its page's stream could be captured), else
 * in the page of the web reader. The controls are drawn over the native video; nothing is drawn over the
 * page, which Windows puts above anything of ours.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    container: DesktopContainer,
    entry: Entry,
    sessionKey: String,
    keys: BackKeys,
    window: PlayerWindow,
    onBack: () -> Unit,
    onChooseSource: (PlaybackRequest?) -> Unit,
) {
    val viewModel = entryViewModel(entry) {
        val scope = MainScope()
        DesktopPlayerViewModel(sessionKey, container, NucleusEngine(scope), LoopbackRelay(container.httpClient), scope)
    }
    val state by viewModel.state.collectAsState()
    val request = state.request
    val engine = viewModel.engine as NucleusEngine
    val playerState = rememberVideoPlayerState()
    DisposableEffect(viewModel, playerState) {
        engine.bind(playerState)
        viewModel.onSubtitleSelected = { engine.setSubtitle(it?.let { track -> SubtitleTrack(track.label, track.language, track.url) }) }
        viewModel.attach()
        onDispose {
            viewModel.detach()
            engine.unbind(playerState)
        }
    }
    // However the player is left, the window gets its bar back.
    DisposableEffect(Unit) { onDispose { window.setFullscreen(false) } }

    var help by remember { mutableStateOf(false) }
    var sourcesOpen by remember { mutableStateOf(false) }
    // How to close each list now open, so that Escape closes it instead of leaving the player.
    val openMenus = remember { mutableStateListOf<() -> Unit>() }
    /** Label of the control under the pointer over a web page, where a tooltip would be hidden. */
    var hovered by remember { mutableStateOf("") }
    var barsShown by remember { mutableStateOf(true) }
    var moves by remember { mutableStateOf(0) }
    var overTop by remember { mutableStateOf(false) }
    var overBottom by remember { mutableStateOf(false) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    // The web reader of the current page, if any: keys then go to the page's own video.
    val web = remember { WebHolder() }
    web.onMoved = { moves++ }
    val playing = state.error == null && if (state.isEmbed) web.playing else state.isPlaying
    // In a window as in full screen: a playing video is left alone once the pointer rests off the controls.
    val mayHide = barsMayHide(playing, pointerOnBars = overTop || overBottom)
    LaunchedEffect(moves, window.isFullscreen, mayHide) {
        barsShown = true
        if (mayHide) {
            delay(BARS_HIDE_MS)
            barsShown = false
        }
    }
    // A web page keeps the display on by itself; the native player does not.
    val watching = !state.isEmbed && playing && !window.isMinimized
    DisposableEffect(watching) {
        if (watching) ScreenAwake.set(true)
        onDispose { if (watching) ScreenAwake.set(false) }
    }

    LaunchedEffect(window.isMinimized) {
        if (window.isMinimized) {
            viewModel.onStop()
            web.session?.pause(web.events)
        } else {
            viewModel.onStart()
        }
    }
    val step = container.playerPreferences.settings.value.seekStepSeconds * 1_000L

    fun leave() {
        if (window.isFullscreen) window.setFullscreen(false)
        onBack()
    }

    fun run(command: PlayerCommand) {
        moves++
        val page = web.session
        when (command) {
            PlayerCommand.TOGGLE -> if (state.isEmbed) page?.toggle(web.events) else viewModel.togglePlayPause()
            PlayerCommand.BACK_STEP -> if (state.isEmbed) page?.seek(-step, web.events) else viewModel.seekBy(-step)
            PlayerCommand.FORWARD_STEP -> if (state.isEmbed) page?.seek(step, web.events) else viewModel.seekBy(step)
            PlayerCommand.MUTE -> {
                viewModel.toggleMute()
                page?.mute(viewModel.state.value.isMuted, web.events)
            }
            PlayerCommand.FULLSCREEN -> window.setFullscreen(!window.isFullscreen)
            PlayerCommand.NEXT_EPISODE -> if (state.hasNext) viewModel.changeEpisode(EpisodeDirection.NEXT)
            PlayerCommand.HELP -> {
                help = !help
                if (help) sourcesOpen = false
            }
            PlayerCommand.ESCAPE -> when (escapeStep(sourcesOpen, window.isFullscreen, help)) {
                EscapeStep.CLOSE_SOURCES -> sourcesOpen = false
                EscapeStep.LEAVE_FULLSCREEN -> window.setFullscreen(false)
                EscapeStep.CLOSE_HELP -> help = false
                EscapeStep.LEAVE -> leave()
            }
        }
    }
    DisposableEffect(keys) {
        // While a list of choices is open the keys are its own: Escape closes it, not the player.
        keys.player = { event ->
            val command = shortcutFor(event)
            when {
                openMenus.isEmpty() -> command?.let { run(it); true } == true
                // The other keys belong to the list.
                command == PlayerCommand.ESCAPE -> { openMenus.toList().forEach { close -> close() }; true }
                else -> false
            }
        }
        onDispose { keys.player = null }
    }
    web.onKey = { key -> shortcutForPageKey(key)?.let(::run) }

    if (request == null) {
        Message(
            AppStrings.get(Texts.player_session_expired), AppStrings.get(Texts.player_session_expired_message),
            action = AppStrings.get(Texts.back), onAction = ::leave,
        )
        return
    }

    fun toggleSources() {
        sourcesOpen = !sourcesOpen
        if (sourcesOpen) help = false
    }

    val showBars = barsShown || sourcesOpen || help || openMenus.isNotEmpty()
    // Over the video itself; a web page is above anything drawn here, and an error needs the room anyway.
    val overlaid = !state.isEmbed && state.error == null
    // A tooltip is drawn over the video, but a web page is a window of its own above the app's drawing.
    val onHover: ((String) -> Unit)? = if (state.isEmbed) ({ label: String -> hovered = label }) else null
    val fit = container.playerPreferences.settings.collectAsState().value.videoFit
    val topControls: @Composable (Modifier) -> Unit = { modifier ->
        Hoverable(modifier, onOver = { overTop = it }) {
            TopBar(request, onHover, onBack = ::leave, onHelp = { run(PlayerCommand.HELP) })
        }
    }
    // What is said about the playback stays; only the controls come and go.
    val bottomControls: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.fillMaxWidth()) {
            state.notice?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Bone, modifier = Modifier.background(if (overlaid) Scrim else Color.Transparent).padding(horizontal = 20.dp, vertical = 4.dp)) }
            state.countdownSeconds?.let {
                Row(Modifier.background(if (overlaid) Scrim else Color.Transparent).padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(AppStrings.get(Texts.pc_next_in, it), style = MaterialTheme.typography.titleMedium, color = Ember)
                    PillButton(AppStrings.get(Texts.pc_next_episode), { viewModel.changeEpisode(EpisodeDirection.NEXT) }, primary = true)
                    PillButton(AppStrings.get(Texts.pc_cancel), viewModel::cancelCountdown)
                }
            }
            if (showBars) {
                Hoverable(Modifier.background(if (overlaid) Scrim else Color.Transparent), onOver = { overBottom = it }) {
                    BottomBar(
                        viewModel, playerState, state,
                        playing = playing,
                        fit = fit,
                        onFit = { chosen -> container.playerPreferences.update { it.copy(videoFit = chosen) } },
                        fullscreen = window.isFullscreen,
                        step = (step / 1_000L).toInt(),
                        hovered = hovered,
                        onHover = onHover,
                        onMenu = { close, open -> if (open) openMenus.add(close) else openMenus.remove(close) },
                        onSources = ::toggleSources,
                        run = ::run,
                    )
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Color.Black).onPointerEvent(PointerEventType.Move) {
        // Compose also sends a move after a new layout: only a pointer that changed place counts.
        val at = it.changes.first().position
        if (at != pointer) {
            pointer = at
            moves++
        }
    }) {
        if (showBars && !overlaid) topControls(Modifier)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val error = state.error
                when {
                    error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(error.message, style = MaterialTheme.typography.titleMedium, color = Bone)
                        if (error.busy) Loading()
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton(AppStrings.get(Texts.retry), viewModel::retry, primary = true)
                            if (error.canTryNextSource) PillButton(AppStrings.get(Texts.pc_next_source), viewModel::nextSource)
                            PillButton(AppStrings.get(Texts.pc_choose_source), { toggleSources() })
                        }
                    }
                    state.isEmbed -> key(request.source.key, request.episode?.id) {
                        WebPage(container, viewModel, request, web, Modifier.fillMaxSize())
                    }
                    else -> {
                        // Zoomed, the picture is larger than its place and must not cover the controls.
                        VideoPlayerSurface(playerState, Modifier.fillMaxSize().clipToBounds(), contentScale = fit.scale)
                        if (state.isBuffering) Loading(AppStrings.get(Texts.player_loading_stream))
                    }
                }
                if (overlaid) {
                    if (showBars) topControls(Modifier.align(Alignment.TopCenter).background(Scrim))
                    bottomControls(Modifier.align(Alignment.BottomCenter))
                }
            }
            if (help) ShortcutList { help = false }
            if (sourcesOpen) {
                SourcePanel(request, state.switchingSource, viewModel::switchSource, onAll = { onChooseSource(request) }) {
                    sourcesOpen = false
                }
            }
        }
        if (!overlaid) bottomControls(Modifier)
    }
}

/** [content], saying whether the pointer is over it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Hoverable(modifier: Modifier, onOver: (Boolean) -> Unit, content: @Composable () -> Unit) {
    // Removed under the pointer, it is never told that the pointer left.
    DisposableEffect(Unit) { onDispose { onOver(false) } }
    Box(
        modifier.onPointerEvent(PointerEventType.Enter) { onOver(true) }
            .onPointerEvent(PointerEventType.Exit) { onOver(false) },
    ) { content() }
}

/** The page being shown and how to reach it. */
private class WebHolder {
    val control = WebControl()
    var session: WebSession? = null
    var onKey: (String) -> Unit = {}
    var onCaptured: (CapturedStream) -> Unit = {}
    var onPosition: (EmbedPlayback) -> Unit = {}
    var onPlayed: () -> Unit = {}
    var onMoved: () -> Unit = {}
    var playing by mutableStateOf(false)

    val events = object : WebSession.Events {
        override fun captured(stream: CapturedStream) = onCaptured(stream)
        override fun position(playback: EmbedPlayback) {
            playing = playback.isPlaying
            onPosition(playback)
        }
        override fun moved() = onMoved()
        override fun played() = onPlayed()
        override fun key(key: String) = onKey(key)
        override fun command(frame: String, command: String) = control.send(frame, command)
    }
}

@Composable
private fun WebPage(
    container: DesktopContainer,
    viewModel: DesktopPlayerViewModel,
    request: PlaybackRequest,
    web: WebHolder,
    modifier: Modifier,
) {
    val blockAds = container.playerPreferences.settings.value.adBlockEnabled
    val capture = viewModel.canCapture(request.source)
    val session = remember {
        val runtime = request.episode?.durationMinutes ?: request.media.runtimeMinutes
        WebSession(
            request.source.url, DesktopPlayerViewModel.USER_AGENT, viewModel.embedStartPositionMs(),
            EmbedPlayback.contentMinDurationMs(runtime, request.episode != null), System::currentTimeMillis,
        )
    }
    DisposableEffect(session) {
        web.session = session
        onDispose {
            web.session = null
            web.playing = false
            web.control.send = { _, _ -> }
        }
    }
    web.onCaptured = viewModel::playCaptured
    // A new page plays with sound: it is told the viewer's mute as soon as it has a video to take it.
    var muteSent by remember(session) { mutableStateOf(false) }
    web.onPosition = {
        if (!muteSent) muteSent = !viewModel.state.value.isMuted || session.mute(true, web.events)
        viewModel.reportEmbedPosition(request, it)
    }
    web.onPlayed = viewModel::recordEmbedSuccess
    if (!WebRuntime.installed) {
        LaunchedEffect(request.source.url) { viewModel.reportEmbedFailure(AppStrings.get(Texts.pc_webview_missing), sourceAtFault = false) }
        return
    }
    WebReader(
        source = request.source,
        blockAds = blockAds,
        capture = capture,
        dataDirectory = File(container.directory, "webview"),
        control = web.control,
        session = { session },
        events = web.events,
        onFailure = {
            viewModel.reportEmbedFailure(AppStrings.get(if (it == WebFailure.REFUSED) Texts.embed_refused else Texts.embed_timeout))
        },
        onSilent = { viewModel.skipSilentEmbed(it) },
        modifier = modifier,
    )
}

@Composable
private fun TopBar(request: PlaybackRequest, onHover: ((String) -> Unit)?, onBack: () -> Unit, onHelp: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ControlButton(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.get(Texts.back), onBack, onHover)
        Column(Modifier.weight(1f)) {
            Text(request.media.title, style = MaterialTheme.typography.titleMedium, color = Bone, maxLines = 1)
            val facts = listOfNotNull(
                PlaybackFormatting.episodeHeadline(request.season, request.episode).takeIf { it.isNotBlank() },
                request.source.label,
                PlaybackFormatting.languageLabel(request.source.language),
            )
            Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 1)
        }
        ControlButton(PlayerIcons.Keyboard, AppStrings.get(Texts.pc_shortcuts), onHelp, onHover)
    }
}

/**
 * The controls of a web player. A web page only takes play, the seek steps and mute, so only those are
 * offered with the episodes, the sources and full screen.
 */
@Composable
private fun BottomBar(
    viewModel: DesktopPlayerViewModel,
    playerState: VideoPlayerState,
    state: PlayerUiState,
    playing: Boolean,
    fit: VideoFit,
    onFit: (VideoFit) -> Unit,
    fullscreen: Boolean,
    step: Int,
    hovered: String,
    onHover: ((String) -> Unit)?,
    onMenu: (close: () -> Unit, open: Boolean) -> Unit,
    onSources: () -> Unit,
    run: (PlayerCommand) -> Unit,
) {
    val subtitles by viewModel.subtitles.collectAsState()
    val subtitle by viewModel.subtitle.collectAsState()
    val volume by viewModel.volume.collectAsState()
    val audios by viewModel.audios.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!state.isEmbed) {
            var dragged by remember { mutableFloatStateOf(-1f) }
            // Held off the bar, the slider must not leave from under the drag: it counts as an open menu.
            val dragging = dragged >= 0f
            DisposableEffect(dragging) {
                val release: () -> Unit = {}
                if (dragging) onMenu(release, true)
                onDispose { if (dragging) onMenu(release, false) }
            }
            val duration = state.durationMs.coerceAtLeast(1L).toFloat()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(PlaybackFormatting.formatTime(state.positionMs), style = MaterialTheme.typography.labelMedium, color = Bone)
                Slider(
                    // Nothing to aim at before the length is known: a click would lose the resume position.
                    enabled = state.durationMs > 0L,
                    value = when {
                        dragged >= 0f -> dragged
                        state.durationMs > 0L -> (state.positionMs / duration).coerceIn(0f, 1f)
                        else -> 0f
                    },
                    onValueChange = { dragged = it },
                    onValueChangeFinished = {
                        if (dragged >= 0f) viewModel.seekTo((dragged * duration).toLong())
                        dragged = -1f
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(PlaybackFormatting.formatDuration(state.durationMs), style = MaterialTheme.typography.labelMedium, color = Bone)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!state.isEmbed && state.isEnded) {
                ControlButton(Icons.Filled.Refresh, AppStrings.get(Texts.pc_play_again), viewModel::replay, onHover)
            } else {
                ControlButton(
                    if (playing) PlayerIcons.Pause else PlayerIcons.Play,
                    AppStrings.get(if (playing) Texts.pause else Texts.play_start),
                    { run(PlayerCommand.TOGGLE) }, onHover,
                )
            }
            ControlButton(
                PlayerIcons.Replay, AppStrings.get(Texts.player_rewind_seconds, step),
                { run(PlayerCommand.BACK_STEP) }, onHover, inside = step.toString(),
            )
            ControlButton(
                PlayerIcons.Forward, AppStrings.get(Texts.player_forward_seconds, step),
                { run(PlayerCommand.FORWARD_STEP) }, onHover, inside = step.toString(),
            )
            if (state.hasPrevious) {
                ControlButton(PlayerIcons.Previous, AppStrings.get(Texts.pc_previous_episode), {
                    viewModel.changeEpisode(EpisodeDirection.PREVIOUS)
                }, onHover)
            }
            if (state.hasNext) {
                ControlButton(PlayerIcons.Next, AppStrings.get(Texts.pc_next_episode), {
                    viewModel.changeEpisode(EpisodeDirection.NEXT)
                }, onHover)
            }
            if (state.episodeBusy) Loading()
            ControlButton(
                if (state.isMuted) PlayerIcons.VolumeOff else PlayerIcons.Volume,
                AppStrings.get(if (state.isMuted) Texts.player_unmute else Texts.player_mute),
                { run(PlayerCommand.MUTE) }, onHover,
            )
            if (!state.isEmbed) {
                val label = AppStrings.get(Texts.pc_volume)
                Slider(
                    value = if (state.isMuted) 0f else volume,
                    onValueChange = viewModel::setVolume,
                    modifier = Modifier.width(110.dp).semantics { contentDescription = label },
                )
            }
            Text(hovered.takeIf { onHover != null }.orEmpty(), style = MaterialTheme.typography.labelMedium, color = Mist, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 8.dp))
            if (!state.isEmbed) {
                if (subtitles.isNotEmpty()) {
                    val off = MenuChoice(AppStrings.get(Texts.player_subtitles_off), subtitle == null) { viewModel.chooseSubtitle(null) }
                    MenuButton(
                        PlayerIcons.Subtitles, AppStrings.get(Texts.settings_subtitles),
                        listOf(off) + subtitles.map { track ->
                            MenuChoice(track.label, track == subtitle) { viewModel.chooseSubtitle(track) }
                        },
                        onMenu,
                    )
                }
                // The tracks of a playlist come from the relay, which serves one at a time; a file's come from the player.
                val fallback = AppStrings.get(Texts.player_audio_track)
                val audio = if (audios.options.isNotEmpty()) {
                    audios.options.map { option -> MenuChoice(option.name, option.name == audios.selected) { viewModel.selectAudio(option) } }
                } else {
                    playerState.tracks.filter { it.type == TrackType.AUDIO }.mapIndexed { index, track ->
                        val name = track.label.orEmpty().ifBlank {
                            PlaybackFormatting.languageLabel(track.language) ?: "$fallback ${index + 1}"
                        }
                        MenuChoice(name, track.selected) { playerState.selectTrack(track) }
                    }
                }
                if (state.error == null && audio.size > 1) MenuButton(PlayerIcons.AudioTrack, fallback, audio, onMenu)
                if (state.error == null && state.qualities.size > 1) {
                    val auto = MenuChoice(AppStrings.get(Texts.quality_auto), state.selectedQuality == null) { viewModel.selectQuality(null) }
                    MenuButton(
                        Icons.Filled.Settings, AppStrings.get(Texts.player_video_quality),
                        listOf(auto) + state.qualities.map { height ->
                            MenuChoice(TrackOptions.qualityLabel(height), height == state.selectedQuality) { viewModel.selectQuality(height) }
                        },
                        onMenu,
                    )
                }
                MenuButton(
                    PlayerIcons.PictureFit, AppStrings.get(Texts.player_image_format),
                    VideoFit.entries.map { choice -> MenuChoice(choice.label, choice == fit) { onFit(choice) } },
                    onMenu,
                )
                MenuButton(
                    PlayerIcons.Speed, AppStrings.get(Texts.player_playback_speed),
                    SPEEDS.map { speed ->
                        MenuChoice(speed.toString().removeSuffix(".0") + "×", speed == state.speed) { viewModel.setSpeed(speed) }
                    },
                    onMenu,
                )
            }
            ControlButton(PlayerIcons.Sources, AppStrings.get(Texts.pc_choose_source), onSources, onHover)
            ControlButton(
                if (fullscreen) PlayerIcons.FullscreenExit else PlayerIcons.Fullscreen,
                AppStrings.get(if (fullscreen) Texts.pc_exit_fullscreen else Texts.pc_fullscreen),
                { run(PlayerCommand.FULLSCREEN) }, onHover,
            )
        }
    }
}

/**
 * An icon that says what it does: in a tooltip, or through [onHover] where a tooltip could not be seen.
 * [inside] is written in the middle of the icon.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    onHover: ((String) -> Unit)?,
    inside: String? = null,
) {
    val button = @Composable {
        Pressable(onClick) { active ->
            if (onHover != null) {
                DisposableEffect(active, label) {
                    if (active) onHover(label)
                    onDispose { if (active) onHover("") }
                }
            }
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(if (active) Glass15 else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = label, tint = Bone, modifier = Modifier.size(if (inside == null) 22.dp else 30.dp))
                if (inside != null) Text(inside, style = MaterialTheme.typography.labelSmall, color = Bone)
            }
        }
    }
    if (onHover != null) {
        button()
    } else {
        TooltipArea(
            tooltip = {
                Text(
                    label, style = MaterialTheme.typography.labelMedium, color = Bone,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Umbra).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            },
            tooltipPlacement = TooltipPlacement.ComponentRect(
                anchor = Alignment.TopCenter, alignment = Alignment.TopCenter, offset = DpOffset(0.dp, (-6).dp),
            ),
            content = button,
        )
    }
}

private class MenuChoice(val label: String, val selected: Boolean, val pick: () -> Unit)

/** A button opening a list of choices. Not for a web page, above which no list can be drawn. */
@Composable
private fun MenuButton(icon: ImageVector, label: String, choices: List<MenuChoice>, onMenu: (close: () -> Unit, open: Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // The bars must not hide, and take the list with them, while it is open.
    val close = remember { { open = false } }
    DisposableEffect(open) {
        if (open) onMenu(close, true)
        onDispose { if (open) onMenu(close, false) }
    }
    Box {
        ControlButton(icon, label, { open = true }, onHover = null)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.label, style = MaterialTheme.typography.bodyMedium, color = if (choice.selected) Ember else Bone) },
                    onClick = {
                        choice.pick()
                        open = false
                    },
                    trailingIcon = if (choice.selected) {
                        { Icon(Icons.Filled.Check, contentDescription = null, tint = Ember) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** The sources of the title, beside the video: the current one first, a click switches to another. */
@Composable
private fun SourcePanel(
    request: PlaybackRequest,
    switching: String?,
    onSwitch: (StreamSource) -> Unit,
    onAll: () -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.width(320.dp).fillMaxHeight().background(Glass08).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(AppStrings.get(Texts.pc_choose_source), style = MaterialTheme.typography.titleMedium, color = Bone, modifier = Modifier.weight(1f))
            Pressable(onClose) { active ->
                Icon(Icons.Filled.Close, contentDescription = AppStrings.get(Texts.pc_cancel), tint = if (active) Ember else Bone)
            }
        }
        val scroll = rememberScrollState()
        Column(Modifier.weight(1f).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Kept in the order first shown: a switch moves entries in the request, and the list must not jump.
            val order = remember { mutableListOf<String>() }
            val listed = listOf(request.source) + request.alternatives.filterNot { it.sameAs(request.source) }
            listed.forEach { if (it.key !in order) order.add(it.key) }
            val sources = listed.sortedBy { order.indexOf(it.key) }
            sources.forEach { source ->
                val current = source.sameAs(request.source)
                Pressable({ if (!current && source.isPlayable) onSwitch(source) }, Modifier.fillMaxWidth()) { active ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) Glass15 else Glass08)
                            .border(1.dp, if (current) Ember else Color.Transparent, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(source.label, style = MaterialTheme.typography.bodyMedium, color = if (source.isPlayable) Bone else Mist)
                            val details = source.unavailabilityReason?.takeIf { it.isNotBlank() }
                                ?: listOfNotNull(source.qualityLabel, PlaybackFormatting.languageLabel(source.language)).joinToString(" · ")
                            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = Mist)
                        }
                        if (switching == source.key) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = Ember, strokeWidth = 2.dp)
                        } else if (current) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = Ember, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        PillButton(AppStrings.get(Texts.pc_all_sources), onAll)
    }
}

@Composable
private fun ShortcutList(onClose: () -> Unit) {
    Column(Modifier.width(320.dp).fillMaxHeight().background(Glass15).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(AppStrings.get(Texts.pc_shortcuts_title), style = MaterialTheme.typography.titleMedium, color = Bone)
        val lines: List<TextKey> = listOf(
            Texts.pc_shortcut_play, Texts.pc_shortcut_seek, Texts.pc_shortcut_fullscreen, Texts.pc_shortcut_mute,
            Texts.pc_shortcut_next, Texts.pc_shortcut_escape, Texts.pc_shortcut_help,
        )
        lines.forEach { Text(AppStrings.get(it), style = MaterialTheme.typography.bodyMedium, color = Mist) }
        PillButton(AppStrings.get(Texts.pc_cancel), onClose)
    }
}

private val VideoFit.scale: ContentScale
    get() = when (this) {
        VideoFit.FIT -> ContentScale.Fit
        VideoFit.ZOOM -> ContentScale.Crop
        VideoFit.STRETCH -> ContentScale.FillBounds
    }

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private const val BARS_HIDE_MS = 3_000L

/** Keeps the controls readable over a bright picture. */
private val Scrim = Color.Black.copy(alpha = 0.6f)
