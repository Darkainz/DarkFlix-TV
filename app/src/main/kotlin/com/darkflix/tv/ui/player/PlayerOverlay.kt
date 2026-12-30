package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import com.darkflix.tv.core.Texts
import com.darkflix.tv.ui.theme.isTv
import com.darkflix.tv.ui.theme.LocalFormFactor
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import com.darkflix.tv.ui.components.touchTap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.PlaybackFormatting
import androidx.compose.ui.graphics.Brush
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.SkipKind
import com.darkflix.tv.playback.TrackOptions
import com.darkflix.tv.playback.activeAt
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.DarkFlixEyebrowStyle
import com.darkflix.tv.ui.theme.OnEmber
import androidx.tv.material3.LocalContentColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.CompositionLocalProvider

/** Top bar: the return action and, discreetly, the source being played. */
@Composable
internal fun PlayerTopBar(onBack: () -> Unit, sourceLabel: String? = null) {
    val phone = !LocalFormFactor.current.isTv
    val backLabel = stringResource(R.string.back)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = if (phone) 20.dp else 48.dp, vertical = if (phone) 12.dp else 28.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            modifier = Modifier.size(if (phone) 44.dp else 32.dp).semantics { contentDescription = backLabel }.touchTap(onClick = onBack),
            onClick = onBack,
            shape = ButtonDefaults.shape(shape = CircleShape),
            colors = ButtonDefaults.colors(
                containerColor = DfxSurfaceContainer,
                contentColor = DfxOnSurface,
                focusedContainerColor = DfxPrimary,
                focusedContentColor = OnEmber,
            ),
            border = ButtonDefaults.border(focusedBorder = Border(border = BorderStroke(2.dp, DfxFocus), shape = CircleShape)),
            contentPadding = PaddingValues(0.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.weight(1f))
        if (!sourceLabel.isNullOrBlank()) {
            Text(
                text = sourceLabel,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = DfxMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun playerEpisodeLabel(season: Season?, episode: Episode?): String {
    val seasonNumber = season?.number ?: episode?.seasonNumber
    return buildList {
        seasonNumber?.let { add(AppStrings.get(Texts.season_number, it)) }
        episode?.let {
            add(AppStrings.get(Texts.episode_number, it.number))
            if (it.title.isNotBlank() && !PlaybackFormatting.isGenericEpisodeTitle(it.title, it.number)) add(it.title.trim())
        }
    }.joinToString(" · ")
}

/** Episode line in Ember above the title, as on a film poster. */
@Composable
private fun CinemaTitle(title: String, season: Season?, episode: Episode?) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        playerEpisodeLabel(season, episode).takeIf(String::isNotBlank)?.let {
            Text(
                text = it.uppercase(),
                style = DarkFlixEyebrowStyle,
                color = DfxPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 30.sp),
            color = DfxOnSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Callbacks of the transport bar. Episode callbacks are null when there is no such episode.
 * [onTimelineFocusChanged] tells the screen when the seek bar gains or loses the focus: the screen owns
 * the D-pad seeking (see [playbackKeyAction]).
 */
internal class TransportActions(
    val onPlayPause: () -> Unit,
    val onSeekBy: (Long) -> Unit,
    val onTimelineFocusChanged: (Boolean) -> Unit,
    /** Touch seek: the fraction (0..1) of the timeline that was tapped or dragged to. */
    val onSeekToFraction: (Float) -> Unit = {},
    val onPrevious: (() -> Unit)?,
    val onNext: (() -> Unit)?,
    val onToggleMute: () -> Unit,
    val onOpenSettings: (subtitles: Boolean) -> Unit,
    val onOpenSources: () -> Unit,
    val onInteraction: () -> Unit,
    /** Skips the intro/outro interval (AniSkip) currently playing, when the request carries some. */
    val onSkipActive: (() -> Unit)? = null,
)

/** Bottom controls: title, timeline, then playback on the left and settings on the right. */
@Composable
internal fun TransportBar(
    state: PlayerUiState,
    title: String,
    season: Season?,
    episode: Episode?,
    actions: TransportActions,
    playFocusRequester: FocusRequester,
    timelineFocusRequester: FocusRequester,
    sourcesFocusRequester: FocusRequester,
    stepSeconds: Int,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 700.dp
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (compact) 22.dp else 48.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CinemaTitle(title, season, episode)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                TimeText(PlaybackFormatting.formatTime(state.positionMs), DfxOnSurface)
                SeekBar(
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    onFocusChanged = actions.onTimelineFocusChanged,
                    onSeekToFraction = actions.onSeekToFraction,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(timelineFocusRequester)
                        // The buttons sit on the sides: without this, Down skips past Play.
                        .focusProperties { down = playFocusRequester },
                )
                val remainingMs = if (PlaybackFormatting.isKnownDuration(state.durationMs)) {
                    (state.durationMs - state.positionMs).coerceAtLeast(0L)
                } else {
                    state.durationMs
                }
                val sign = if (PlaybackFormatting.isKnownDuration(state.durationMs)) "−" else ""
                TimeText("$sign${PlaybackFormatting.formatDuration(remainingMs)}", DfxMuted)
            }
            // A single track leaves nothing to choose, and the panel has no audio section for it.
            Row(
                Modifier.fillMaxWidth().height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
            ) {
                PlayerButton(
                    icon = if (state.isPlaying) PlayerIcons.Pause else PlayerIcons.Play,
                    label = if (state.isPlaying) stringResource(R.string.pause) else stringResource(R.string.play_start),
                    modifier = Modifier.focusRequester(playFocusRequester),
                    onFocused = actions.onInteraction,
                    onClick = actions.onPlayPause,
                )
                PlayerButton(
                    PlayerIcons.Replay,
                    stringResource(R.string.player_rewind_seconds, stepSeconds),
                    badge = "$stepSeconds",
                    onFocused = actions.onInteraction,
                    onClick = { actions.onSeekBy(-stepSeconds * 1000L) },
                )
                PlayerButton(
                    PlayerIcons.Forward,
                    stringResource(R.string.player_forward_seconds, stepSeconds),
                    badge = "$stepSeconds",
                    onFocused = actions.onInteraction,
                    onClick = { actions.onSeekBy(stepSeconds * 1000L) },
                )
                PlayerButton(
                    if (state.isMuted) PlayerIcons.VolumeOff else PlayerIcons.Volume,
                    if (state.isMuted) stringResource(R.string.player_unmute) else stringResource(R.string.player_mute),
                    onFocused = actions.onInteraction,
                    onClick = actions.onToggleMute,
                )
                actions.onPrevious?.let {
                    PlayerButton(PlayerIcons.Previous, stringResource(R.string.previous_episode), onFocused = actions.onInteraction, onClick = it)
                }
                actions.onNext?.let {
                    PlayerButton(PlayerIcons.Next, stringResource(R.string.next_episode), onFocused = actions.onInteraction, onClick = it)
                }
                // Saved AniSkip intervals of an offline anime episode: offered while the interval plays.
                val activeSkip = state.request?.skipTimes?.activeAt(state.positionMs)
                if (activeSkip != null && actions.onSkipActive != null) {
                    PlayerSkipButton(
                        text = stringResource(
                            if (activeSkip.kind == SkipKind.OUTRO) R.string.player_skip_outro else R.string.player_skip_intro,
                        ),
                        onFocused = actions.onInteraction,
                        onClick = actions.onSkipActive,
                    )
                }
                Spacer(Modifier.weight(1f))
                PlayerButton(
                    PlayerIcons.Subtitles,
                    stringResource(R.string.settings_subtitles),
                    onFocused = actions.onInteraction,
                    onClick = { actions.onOpenSettings(true) },
                )
                PlayerButton(
                    PlayerIcons.Settings,
                    stringResource(R.string.settings_title),
                    onFocused = actions.onInteraction,
                    onClick = { actions.onOpenSettings(false) },
                )
                PlayerButton(
                    PlayerIcons.Sources,
                    stringResource(R.string.sources),
                    modifier = Modifier.focusRequester(sourcesFocusRequester),
                    onFocused = actions.onInteraction,
                    onClick = actions.onOpenSources,
                )
            }
        }
    }
}

/** Text pill offered during an intro/outro interval ("Passer l'intro"). */
@Composable
private fun PlayerSkipButton(text: String, onFocused: () -> Unit, onClick: () -> Unit) {
    Button(
        modifier = Modifier
            .height(36.dp)
            .semantics { contentDescription = text }
            .onFocusChanged { if (it.isFocused) onFocused() }
            .touchTap(onClick = onClick),
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(percent = 50)),
        colors = ButtonDefaults.colors(
            containerColor = DfxPrimary,
            contentColor = OnEmber,
            focusedContainerColor = DfxOnSurface,
            focusedContentColor = DfxBackground,
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.08f),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Round icon button: a solid light disc marks the selection, readable over any picture. */
@Composable
private fun PlayerButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    Button(
        modifier = modifier.size(48.dp).semantics { contentDescription = label }.onFocusChanged { if (it.isFocused) onFocused() }.touchTap(onClick = onClick),
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = DfxOnSurface,
            focusedContainerColor = DfxOnSurface,
            focusedContentColor = DfxBackground,
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.12f),
        contentPadding = PaddingValues(0.dp),
    ) {
        PlayerGlyph(icon, badge)
    }
}

/** The icon of a transport button, with the skip length inside the circular arrows. */
@Composable
private fun PlayerGlyph(icon: ImageVector, badge: String?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
        if (badge != null) {
            Text(badge, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold))
        }
    }
}

/**
 * Bar for a video driven by keys alone (web player): nothing on it takes the focus, which stays on the
 * page. [menu] says which button or panel line is selected.
 */
@Composable
internal fun RemoteTransportBar(
    playback: EmbedPlayback,
    isMuted: Boolean,
    title: String,
    season: Season?,
    episode: Episode?,
    menu: WebMenu,
    rows: List<WebRow> = WebRow.entries,
    values: (WebRow) -> String?,
    stepSeconds: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.4f to Color.Black.copy(alpha = 0.8f),
                    0.75f to Color.Black.copy(alpha = 0.96f),
                    1f to Color.Black,
                ),
            )
            .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        menu.row?.let { WebSettingsList(it, rows, values, Modifier.align(Alignment.End)) }
        CinemaTitle(title, season, episode)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            TimeText(PlaybackFormatting.formatTime(playback.positionMs), DfxOnSurface)
            SeekBar(
                positionMs = playback.positionMs,
                durationMs = playback.durationMs,
                onFocusChanged = {},
                modifier = Modifier.weight(1f),
                focusable = false,
            )
            val remaining = (playback.durationMs - playback.positionMs).coerceAtLeast(0L)
            TimeText("−${PlaybackFormatting.formatDuration(remaining)}", DfxMuted)
        }
        Row(
            Modifier.fillMaxWidth().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WebButtonGlyph(menu, WebButton.PLAY, if (playback.isPlaying) PlayerIcons.Pause else PlayerIcons.Play)
            WebButtonGlyph(menu, WebButton.MUTE, if (isMuted) PlayerIcons.VolumeOff else PlayerIcons.Volume)
            WebButtonGlyph(menu, WebButton.STEP_BACK, PlayerIcons.Replay, "$stepSeconds")
            WebButtonGlyph(menu, WebButton.STEP_FORWARD, PlayerIcons.Forward, "$stepSeconds")
            Spacer(Modifier.weight(1f))
            WebButtonGlyph(menu, WebButton.SUBTITLES, PlayerIcons.Subtitles)
            WebButtonGlyph(menu, WebButton.SETTINGS, PlayerIcons.Settings)
            WebButtonGlyph(menu, WebButton.SOURCES, PlayerIcons.Sources)
        }
    }
}

@Composable
private fun WebButtonGlyph(menu: WebMenu, button: WebButton, icon: ImageVector, badge: String? = null) {
    val selected = menu.button == button && menu.row == null
    Box(
        Modifier.size(if (selected) 54.dp else 48.dp).clip(CircleShape).background(if (selected) DfxOnSurface else Color.Transparent),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) DfxBackground else DfxOnSurface) {
            PlayerGlyph(icon, badge)
        }
    }
}

@Composable
private fun WebSettingsList(
    selected: WebRow,
    rows: List<WebRow>,
    values: (WebRow) -> String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .width(380.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(DfxSurface)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        rows.forEach { row ->
            val active = row == selected
            val color = if (active) DfxBackground else DfxOnSurface
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) DfxOnSurface else Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val name = when (row) {
                    WebRow.SERVER -> stringResource(R.string.player_server)
                    WebRow.QUALITY -> stringResource(R.string.player_video_quality)
                    WebRow.SUBTITLES -> stringResource(R.string.settings_subtitles)
                    WebRow.LANGUAGE -> stringResource(R.string.settings_subtitle_language)
                    WebRow.AUDIO -> stringResource(R.string.player_audio_language)
                    WebRow.SPEED -> stringResource(R.string.player_speed)
                    WebRow.FIT -> stringResource(R.string.player_tab_image)
                    WebRow.STEP -> stringResource(R.string.player_step)
                    WebRow.SOURCE -> stringResource(R.string.sources)
                }
                Text(name, style = MaterialTheme.typography.bodyMedium, color = color)
                Text(
                    if (row == WebRow.SOURCE) "›" else values(row)?.let { "‹ $it ›" } ?: if (row == WebRow.SUBTITLES) stringResource(R.string.player_handled_by_page) else stringResource(R.string.player_not_offered),
                    style = MaterialTheme.typography.bodyMedium,
                    color = color,
                )
            }
        }
    }
}

@Composable
private fun TimeText(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 16.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
        ),
        color = color,
    )
}

/**
 * Focusable timeline. It only draws and reports its focus: left/right seeking (accelerating while the
 * key is held) is done by the screen, which owns the player. Inert while the duration is unknown.
 */
@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    focusable: Boolean = true,
    onSeekToFraction: ((Float) -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val currentSeek by rememberUpdatedState(onSeekToFraction)
    Canvas(
        modifier = modifier
            .height(34.dp)
            .then(
                if (onSeekToFraction == null) {
                    Modifier
                } else {
                    // Touch: a tap or a drag along the bar moves the playback position.
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures { offset -> currentSeek?.invoke(touchFraction(offset.x, size.width.toFloat(), 8.dp.toPx())) }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                currentSeek?.invoke(touchFraction(change.position.x, size.width.toFloat(), 8.dp.toPx()))
                            }
                        }
                },
            )
            .clip(RoundedCornerShape(8.dp))
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .focusable(focusable)
            .then(if (focused) Modifier.border(2.dp, DfxFocus, RoundedCornerShape(8.dp)) else Modifier),
    ) {
        val inset = 8.dp.toPx()
        val trackHeight = if (focused) 8.dp.toPx() else 6.dp.toPx()
        val trackWidth = (size.width - inset * 2).coerceAtLeast(0f)
        val progressWidth = trackWidth * PlaybackFormatting.fraction(positionMs, durationMs)
        val trackTop = (size.height - trackHeight) / 2
        drawRoundRect(Bone.copy(alpha = 0.2f), Offset(inset, trackTop), Size(trackWidth, trackHeight), CornerRadius(trackHeight / 2))
        if (progressWidth > 0f) {
            drawRoundRect(DfxPrimary, Offset(inset, trackTop), Size(progressWidth, trackHeight), CornerRadius(trackHeight / 2))
        }
        drawCircle(
            color = Bone,
            radius = 9.dp.toPx(),
            center = Offset(inset + progressWidth, size.height / 2),
        )
    }
}

/** Discreet reminder, shown for a few seconds after the controls hide, that the remote still controls playback. */
@Composable
internal fun ControlsHint(modifier: Modifier = Modifier) {
    Text(
        text = CONTROLS_HINT,
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
        color = DfxSecondaryText,
        modifier = modifier
            .clip(CircleShape)
            .background(DfxSurface.copy(alpha = 0.6f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/** Dimmed overlay with a spinner while the stream loads or an episode is searched. */
@Composable
internal fun LoadingOverlay(label: String) {
    Box(Modifier.fillMaxSize().background(DfxBackground.copy(alpha = 0.42f)), contentAlignment = Alignment.Center) {
        DarkFlixLoadingIndicator(label = label)
    }
}

/** Small message at the bottom of the screen. */
@Composable
internal fun NoticeBanner(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = DfxOnSurface,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DfxSurface.copy(alpha = 0.95f))
            .border(1.dp, DfxOutline, RoundedCornerShape(12.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .width(560.dp),
    )
}

internal val CONTROLS_HINT: String get() = AppStrings.get(Texts.player_controls_hint)

/** Where a touch at [x] falls on a timeline of [width] pixels with [inset] pixels of margin, from 0 to 1. */
internal fun touchFraction(x: Float, width: Float, inset: Float): Float {
    val track = (width - inset * 2).coerceAtLeast(1f)
    return ((x - inset) / track).coerceIn(0f, 1f)
}
