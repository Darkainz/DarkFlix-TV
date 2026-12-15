package com.darkflix.tv.ui.player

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.TrackOptions
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator

/** Top bar: brand, title, "S1 · E3 · Titre", source, and a "En pause" chip. */
@Composable
internal fun PlayerTopBar(title: String, headline: String, sourceLabel: String?, isPaused: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 28.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TitleBlock(title = title, headline = headline)
            if (!sourceLabel.isNullOrBlank()) {
                Text(sourceLabel, style = MaterialTheme.typography.bodySmall, color = DfxMuted, maxLines = 1)
            }
        }
        if (isPaused) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(DfxSurface.copy(alpha = 0.9f))
                    .border(1.dp, DfxOutline, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(DfxPrimary))
                Text("En pause", style = MaterialTheme.typography.labelMedium, color = DfxOnSurface)
            }
        }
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
    val onPrevious: (() -> Unit)?,
    val onNext: (() -> Unit)?,
    val onOpenSettings: () -> Unit,
    val onInteraction: () -> Unit,
)

/** Bottom controls: timeline, -10 / play / +30, episodes and the settings button. */
@Composable
internal fun TransportBar(
    state: PlayerUiState,
    actions: TransportActions,
    playFocusRequester: FocusRequester,
    timelineFocusRequester: FocusRequester,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 700.dp
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (compact) 22.dp else 48.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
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
                    modifier = Modifier.weight(1f).focusRequester(timelineFocusRequester),
                )
                TimeText(PlaybackFormatting.formatDuration(state.durationMs), DfxMuted)
            }
            Box(Modifier.fillMaxWidth().height(if (compact) 48.dp else 56.dp)) {
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OptionalTransportButton("◀|", "Épisode précédent", compact, actions.onPrevious, actions.onInteraction)
                    TransportButton("−10", "Reculer de 10 secondes", compact = compact, onFocused = actions.onInteraction) {
                        actions.onSeekBy(-REWIND_MS)
                    }
                    TransportButton(
                        glyph = if (state.isPlaying) PAUSE_GLYPH else PLAY_GLYPH,
                        label = if (state.isPlaying) "Pause" else "Lecture",
                        primary = true,
                        compact = compact,
                        modifier = Modifier.focusRequester(playFocusRequester),
                        onFocused = actions.onInteraction,
                        onClick = actions.onPlayPause,
                    )
                    TransportButton("+30", "Avancer de 30 secondes", compact = compact, onFocused = actions.onInteraction) {
                        actions.onSeekBy(FORWARD_MS)
                    }
                    OptionalTransportButton("|▶", "Épisode suivant", compact, actions.onNext, actions.onInteraction)
                }
                SettingsButton(
                    compact = compact,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    onFocused = actions.onInteraction,
                    onClick = actions.onOpenSettings,
                )
            }
            val quality = state.videoHeight?.let(TrackOptions::qualityLabel) ?: "Détection…"
            val mode = state.selectedQuality?.let(TrackOptions::qualityLabel) ?: "Auto"
            Text(
                text = "$quality · $mode" + if (state.speed != 1f) " · ${state.speed}x" else "",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = DfxMuted,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

@Composable
private fun TimeText(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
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
) {
    var focused by remember { mutableStateOf(false) }
    Canvas(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .focusable()
            .then(if (focused) Modifier.border(2.dp, DfxFocus, RoundedCornerShape(8.dp)) else Modifier),
    ) {
        val inset = 8.dp.toPx()
        val trackHeight = if (focused) 8.dp.toPx() else 6.dp.toPx()
        val trackWidth = (size.width - inset * 2).coerceAtLeast(0f)
        val progressWidth = trackWidth * PlaybackFormatting.fraction(positionMs, durationMs)
        val trackTop = (size.height - trackHeight) / 2
        drawRoundRect(DfxSurfaceHigh, Offset(inset, trackTop), Size(trackWidth, trackHeight), CornerRadius(trackHeight / 2))
        if (progressWidth > 0f) {
            drawRoundRect(DfxPrimary, Offset(inset, trackTop), Size(progressWidth, trackHeight), CornerRadius(trackHeight / 2))
        }
        drawCircle(
            color = if (focused) DfxFocus else DfxPrimary,
            radius = if (focused) 9.dp.toPx() else 6.dp.toPx(),
            center = Offset(inset + progressWidth, size.height / 2),
        )
    }
}

@Composable
private fun OptionalTransportButton(
    glyph: String,
    label: String,
    compact: Boolean,
    onClick: (() -> Unit)?,
    onFocused: () -> Unit,
) {
    if (onClick != null) {
        TransportButton(glyph, label, compact = compact, onFocused = onFocused, onClick = onClick)
    } else {
        Spacer(Modifier.size(if (compact) 34.dp else 42.dp))
    }
}

@Composable
private fun TransportButton(
    glyph: String,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    compact: Boolean = false,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val size = when {
        primary && compact -> 46.dp
        primary -> 56.dp
        compact -> 34.dp
        else -> 42.dp
    }
    Button(
        modifier = modifier.size(size).semantics { contentDescription = label }.onFocusChanged { if (it.isFocused) onFocused() },
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) DfxPrimary else DfxSurfaceContainer,
            contentColor = if (primary) Color.White else DfxSecondaryText,
            focusedContainerColor = if (primary) DfxPrimary else DfxSurfaceHigh,
            focusedContentColor = DfxOnSurface,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(border = BorderStroke(2.dp, DfxFocus), shape = CircleShape)),
        contentPadding = PaddingValues(0.dp),
    ) {
        when (glyph) {
            PLAY_GLYPH -> Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(if (compact) 22.dp else 26.dp))
            PAUSE_GLYPH -> PauseBars(Modifier.size(if (compact) 16.dp else 18.dp))
            else -> Text(
                text = glyph,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = if (compact) 12.sp else 14.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PauseBars(modifier: Modifier) {
    Canvas(modifier) {
        val barWidth = size.width * 0.28f
        val gap = size.width * 0.18f
        val left = (size.width - (barWidth * 2f + gap)) / 2f
        drawRoundRect(Color.White, Offset(left, 0f), Size(barWidth, size.height), CornerRadius(barWidth / 3))
        drawRoundRect(Color.White, Offset(left + barWidth + gap, 0f), Size(barWidth, size.height), CornerRadius(barWidth / 3))
    }
}

@Composable
private fun SettingsButton(compact: Boolean, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    Button(
        modifier = modifier.size(if (compact) 42.dp else 48.dp).onFocusChanged { if (it.isFocused) onFocused() },
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = CircleShape),
        colors = ButtonDefaults.colors(
            containerColor = DfxSurfaceContainer,
            contentColor = DfxOnSurface,
            focusedContainerColor = DfxSurfaceHigh,
            focusedContentColor = DfxOnSurface,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(border = BorderStroke(2.dp, DfxFocus), shape = CircleShape)),
        contentPadding = PaddingValues(0.dp),
    ) {
        Icon(Icons.Filled.Settings, contentDescription = "Réglages de lecture", modifier = Modifier.size(22.dp))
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

internal const val CONTROLS_HINT = "D-pad · OK pour contrôler"
private const val PLAY_GLYPH = "play"
private const val PAUSE_GLYPH = "pause"
internal const val REWIND_MS = 10_000L
internal const val FORWARD_MS = 30_000L
