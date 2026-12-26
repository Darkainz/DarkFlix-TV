package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import com.darkflix.tv.core.Texts
import com.darkflix.tv.playback.AudioEnhancerSettings
import com.darkflix.tv.playback.VideoFit
import com.darkflix.tv.playback.VOLUME_BOOSTS_DB
import com.darkflix.tv.playback.SEEK_STEPS_SECONDS
import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.playback.VideoEnhancement
import com.darkflix.tv.playback.AudioEnhancerMode
import com.darkflix.tv.playback.VideoPictureMode
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.playback.TrackKey
import com.darkflix.tv.playback.TrackOptions
import com.darkflix.tv.ui.components.touchTap
import com.darkflix.tv.ui.theme.OnEmber

/** Callbacks of the settings panel. */
internal class TrackSettingsActions(
    val onSpeed: (Float) -> Unit,
    val onQuality: (Int?) -> Unit,
    val onAudio: (TrackKey) -> Unit,
    val onSubtitle: (TrackKey?) -> Unit,
    val onSettings: ((PlayerSettings) -> PlayerSettings) -> Unit,
    val onChooseSource: () -> Unit,
)

/**
 * Side panel: the settings of the playing stream, grouped in tabs (source, image, audio, subtitles,
 * playback). Moving the focus along the tab row selects the tab, so Left/Right browses them.
 *
 * [firstFocus] lands on the selected tab, or on the first subtitle choice when [subtitlesFirst] opened the
 * panel from the subtitles button.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TrackSettingsPanel(
    state: PlayerUiState,
    actions: TrackSettingsActions,
    firstFocus: FocusRequester,
    settings: PlayerSettings,
    subtitlesFirst: Boolean,
    tab: SettingsTab,
    onTab: (SettingsTab) -> Unit,
    capabilities: PlayerCapabilities,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .background(DfxSurface)
            .border(BorderStroke(1.dp, DfxOutline), RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.player_settings_heading), style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = DfxPrimary)
            Text(
                sourceTitle(state.request?.source) ?: stringResource(R.string.play_start),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                color = DfxOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val subtitleFocus = subtitlesFirst && tab == SettingsTab.SUBTITLES
        // A phone is narrower than the five tabs: the row scrolls to the focused one.
        // Focus entering the row from the content lands on the selected tab: the focus selects a tab, so
        // landing on another one would swap the content under the viewer.
        val selectedTabFocus = remember { FocusRequester() }
        Row(
            // The padding sits inside the scroll: a focused tab grows and its ring must not be clipped.
            Modifier
                .fillMaxWidth()
                .focusProperties { enter = { selectedTabFocus } }
                .focusGroup()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SettingsTab.entries.forEach { entry ->
                DfxSettingsTab(
                    text = entry.label,
                    selected = entry == tab,
                    onSelect = { onTab(entry) },
                    modifier = if (entry == tab) {
                        Modifier
                            .focusRequester(selectedTabFocus)
                            .then(if (subtitleFocus) Modifier else Modifier.focusRequester(firstFocus))
                    } else {
                        Modifier
                    },
                )
            }
        }

        // Each tab starts at its top: the scroll position is not carried over from another tab.
        key(tab) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                when (tab) {
                    SettingsTab.SOURCE -> SourceTab(actions)
                    SettingsTab.IMAGE -> ImageTab(state, actions, settings, capabilities)
                    SettingsTab.AUDIO -> AudioTab(state, actions, settings, capabilities)
                    SettingsTab.SUBTITLES -> SubtitlesTab(state, actions, if (subtitleFocus) firstFocus else null)
                    SettingsTab.PLAYBACK -> PlaybackTab(state, actions, settings)
                }
            }
        }

        Text(
            stringResource(R.string.player_panel_hint),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = DfxMuted,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SourceTab(actions: TrackSettingsActions) {
    DfxSettingsSection(stringResource(R.string.player_tab_source)) {
        DfxSettingsOption(stringResource(R.string.change_source), onClick = actions.onChooseSource)
    }
}

@Composable
private fun ImageTab(
    state: PlayerUiState,
    actions: TrackSettingsActions,
    settings: PlayerSettings,
    capabilities: PlayerCapabilities,
) {
    DfxSettingsSection(stringResource(R.string.player_video_quality)) {
        val current = state.videoHeight?.let(TrackOptions::qualityLabel) ?: stringResource(R.string.player_detecting)
        DfxSettingsOption(stringResource(R.string.quality_auto) + " · $current", selected = state.selectedQuality == null, onClick = { actions.onQuality(null) })
        state.qualities.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { height ->
                    DfxSettingsOption(
                        text = TrackOptions.qualityLabel(height),
                        selected = state.selectedQuality == height,
                        modifier = Modifier.weight(1f),
                        onClick = { actions.onQuality(height) },
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (!capabilities.qualityChoice && state.qualities.size == 1) {
            Text(stringResource(R.string.player_single_resolution), color = DfxMuted, style = MaterialTheme.typography.bodySmall)
        }
    }

    ChoiceSection(stringResource(R.string.player_image_format), VideoFit.entries, settings.videoFit, { it.label }) { fit ->
        actions.onSettings { it.copy(videoFit = fit) }
    }
    ChoiceGridSection(stringResource(R.string.player_sdr_profile), VideoPictureMode.entries, settings.videoPictureMode, { it.label }) { mode ->
        actions.onSettings { it.copy(videoPictureMode = mode) }
    }
    if (settings.videoPictureMode == VideoPictureMode.CUSTOM) {
        AdjustmentControl(
            stringResource(R.string.player_contrast),
            settings.customVideoPicture.contrast.formatAdjustment(),
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(contrast = (it.customVideoPicture.contrast - 0.05f).coerceIn(0.5f, 1.5f))) } },
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(contrast = (it.customVideoPicture.contrast + 0.05f).coerceIn(0.5f, 1.5f))) } },
        )
        AdjustmentControl(
            stringResource(R.string.player_saturation),
            settings.customVideoPicture.saturation.formatAdjustment(),
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(saturation = (it.customVideoPicture.saturation - 0.1f).coerceIn(0f, 2f))) } },
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(saturation = (it.customVideoPicture.saturation + 0.1f).coerceIn(0f, 2f))) } },
        )
        AdjustmentControl(
            stringResource(R.string.player_brightness),
            settings.customVideoPicture.brightness.formatAdjustment(),
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(brightness = (it.customVideoPicture.brightness - 0.05f).coerceIn(0.7f, 1.3f))) } },
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(brightness = (it.customVideoPicture.brightness + 0.05f).coerceIn(0.7f, 1.3f))) } },
        )
        AdjustmentControl(
            stringResource(R.string.player_sepia),
            settings.customVideoPicture.sepia.formatAdjustment(),
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(sepia = (it.customVideoPicture.sepia - 0.05f).coerceIn(0f, 0.5f))) } },
            { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(sepia = (it.customVideoPicture.sepia + 0.05f).coerceIn(0f, 0.5f))) } },
        )
    }
    ChoiceSection(
        stringResource(R.string.player_enhancement),
        VideoEnhancement.entries,
        settings.videoEnhancement,
        {
            AppStrings.get(
                when (it) {
                    VideoEnhancement.OFF -> Texts.video_enhancement_off
                    VideoEnhancement.STANDARD -> Texts.player_standard
                    VideoEnhancement.AUTO -> Texts.quality_auto
                },
            )
        },
    ) { mode ->
        actions.onSettings { it.copy(videoEnhancement = mode) }
    }
    Text(
        stringResource(R.string.player_enhancement_status, state.activeVideoEnhancement.label, state.activeVideoPicture.label),
        color = DfxMuted,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun AudioTab(
    state: PlayerUiState,
    actions: TrackSettingsActions,
    settings: PlayerSettings,
    capabilities: PlayerCapabilities,
) {
    if (capabilities.audioTrackChoice) {
        DfxSettingsSection(stringResource(R.string.player_audio_track)) {
            state.audioOptions.forEach { option ->
                DfxSettingsOption(option.label, selected = option.selected, onClick = { actions.onAudio(option.key) })
            }
        }
    }
    ChoiceSection(
        stringResource(R.string.player_volume_boost),
        VOLUME_BOOSTS_DB,
        settings.volumeBoostDb,
        { if (it == 0) AppStrings.get(Texts.no) else "+$it dB" },
    ) { boost ->
        actions.onSettings { it.copy(volumeBoostDb = boost) }
    }
    ChoiceGridSection(stringResource(R.string.player_audio_enhancement), AudioEnhancerMode.entries, settings.audioEnhancerMode, { it.label }) { mode ->
        actions.onSettings { it.copy(audioEnhancerMode = mode) }
    }
    if (settings.audioEnhancerMode == AudioEnhancerMode.CUSTOM) {
        AdjustmentControl(
            stringResource(R.string.player_bass),
            "${settings.customAudioEnhancer.bassDb.formatAdjustment()} dB",
            { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(bassDb = (it.customAudioEnhancer.bassDb - 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
            { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(bassDb = (it.customAudioEnhancer.bassDb + 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
        )
        AdjustmentControl(
            stringResource(R.string.player_mid),
            "${settings.customAudioEnhancer.midDb.formatAdjustment()} dB",
            { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(midDb = (it.customAudioEnhancer.midDb - 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
            { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(midDb = (it.customAudioEnhancer.midDb + 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
        )
        AdjustmentControl(
            stringResource(R.string.player_treble),
            "${settings.customAudioEnhancer.trebleDb.formatAdjustment()} dB",
            { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(trebleDb = (it.customAudioEnhancer.trebleDb - 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
            { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(trebleDb = (it.customAudioEnhancer.trebleDb + 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
        )
        if (capabilities.compressor) {
            AdjustmentControl(
                stringResource(R.string.player_compressor_threshold),
                "${settings.customAudioEnhancer.compressorThresholdDb.formatAdjustment()} dB",
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorThresholdDb = (it.customAudioEnhancer.compressorThresholdDb - 2f).coerceIn(-40f, 0f))) } },
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorThresholdDb = (it.customAudioEnhancer.compressorThresholdDb + 2f).coerceIn(-40f, 0f))) } },
            )
            AdjustmentControl(
                stringResource(R.string.player_compressor_ratio),
                settings.customAudioEnhancer.compressorRatio.formatAdjustment(),
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorRatio = (it.customAudioEnhancer.compressorRatio - 0.5f).coerceIn(1f, 8f))) } },
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorRatio = (it.customAudioEnhancer.compressorRatio + 0.5f).coerceIn(1f, 8f))) } },
            )
        }
    }
}

@Composable
private fun SubtitlesTab(state: PlayerUiState, actions: TrackSettingsActions, firstFocus: FocusRequester?) {
    DfxSettingsSection(stringResource(R.string.settings_subtitles)) {
        DfxSettingsOption(
            stringResource(R.string.player_subtitles_off),
            selected = state.subtitlesOff,
            modifier = if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier,
            onClick = { actions.onSubtitle(null) },
        )
        state.subtitleOptions.forEach { option ->
            DfxSettingsOption(option.label, selected = option.selected, onClick = { actions.onSubtitle(option.key) })
        }
        if (state.subtitleOptions.isEmpty()) {
            Text(stringResource(R.string.player_no_subtitles), color = DfxMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PlaybackTab(state: PlayerUiState, actions: TrackSettingsActions, settings: PlayerSettings) {
    DfxSettingsSection(stringResource(R.string.player_playback_speed)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PLAYBACK_SPEEDS.forEach { speed ->
                DfxSettingsOption(
                    text = speedLabel(speed),
                    selected = state.speed == speed,
                    modifier = Modifier.weight(1f),
                    onClick = { actions.onSpeed(speed) },
                )
            }
        }
    }
    ChoiceSection(stringResource(R.string.player_step), SEEK_STEPS_SECONDS, settings.seekStepSeconds, { AppStrings.get(Texts.seconds_short, it) }) { step ->
        actions.onSettings { it.copy(seekStepSeconds = step) }
    }
}

internal val PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

internal fun speedLabel(speed: Float): String = "${speed.toString().removeSuffix(".0")}x"

/** A tab of the panel: the focus selects it, so the remote browses the tabs with Left and Right. */
@Composable
private fun DfxSettingsTab(text: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Button(
        modifier = modifier
            .height(40.dp)
            .onFocusChanged { if (it.isFocused) onSelect() }
            .touchTap(onClick = onSelect),
        onClick = onSelect,
        shape = ButtonDefaults.shape(shape = shape),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) DfxSurfaceHigh else DfxSurface,
            contentColor = if (selected) DfxPrimary else DfxSecondaryText,
            focusedContainerColor = DfxPrimary,
            focusedContentColor = OnEmber,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(border = BorderStroke(2.dp, DfxFocus), shape = shape)),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            maxLines = 1,
        )
    }
}

@Composable
private fun <T> ChoiceSection(title: String, values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    DfxSettingsSection(title) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            values.forEach { value ->
                DfxSettingsOption(
                    text = label(value),
                    selected = value == selected,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelect(value) },
                )
            }
        }
    }
}

@Composable
private fun <T> ChoiceGridSection(
    title: String,
    values: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    DfxSettingsSection(title) {
        values.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { value ->
                    DfxSettingsOption(
                        text = label(value),
                        selected = value == selected,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(value) },
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun AdjustmentControl(label: String, value: String, onDecrease: () -> Unit, onIncrease: () -> Unit) {
    DfxSettingsSection(label) {
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DfxSettingsOption("−", modifier = Modifier.weight(1f), onClick = onDecrease)
            Text(
                value,
                modifier = Modifier.weight(1.2f),
                color = DfxOnSurface,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            DfxSettingsOption("+", modifier = Modifier.weight(1f), onClick = onIncrease)
        }
    }
}

private fun Float.formatAdjustment(): String = "%.2f".format(this)
