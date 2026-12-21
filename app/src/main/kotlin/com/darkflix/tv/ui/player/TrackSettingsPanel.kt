package com.darkflix.tv.ui.player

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.playback.TrackKey
import com.darkflix.tv.playback.TrackOptions

/** Callbacks of the settings panel. */
internal class TrackSettingsActions(
    val onSpeed: (Float) -> Unit,
    val onQuality: (Int?) -> Unit,
    val onAudio: (TrackKey) -> Unit,
    val onSubtitle: (TrackKey?) -> Unit,
    val onSettings: ((PlayerSettings) -> PlayerSettings) -> Unit,
    val onChooseSource: () -> Unit,
)

/** Side panel: playback, track, audio and picture settings. */
@Composable
internal fun TrackSettingsPanel(
    state: PlayerUiState,
    actions: TrackSettingsActions,
    firstFocus: FocusRequester,
    settings: PlayerSettings,
    subtitlesFirst: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .background(DfxSurface)
            .border(BorderStroke(1.dp, DfxOutline), RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
            .padding(horizontal = 24.dp, vertical = 22.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("RÉGLAGES", style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = DfxPrimary)
            Text("Lecture", style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp), color = DfxOnSurface)
        }

        val focusedSpeed = PLAYBACK_SPEEDS.firstOrNull { it == state.speed } ?: 1f
        DfxSettingsSection("Vitesse de lecture") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PLAYBACK_SPEEDS.forEach { speed ->
                    DfxSettingsOption(
                        text = speedLabel(speed),
                        selected = state.speed == speed,
                        modifier = Modifier.weight(1f).then(if (speed == focusedSpeed && !subtitlesFirst) Modifier.focusRequester(firstFocus) else Modifier),
                        onClick = { actions.onSpeed(speed) },
                    )
                }
            }
        }

        DfxSettingsSection("Sous-titres") {
            DfxSettingsOption(
                "Désactivés",
                selected = state.subtitlesOff,
                modifier = if (subtitlesFirst) Modifier.focusRequester(firstFocus) else Modifier,
                onClick = { actions.onSubtitle(null) },
            )
            state.subtitleOptions.forEach { option ->
                DfxSettingsOption(option.label, selected = option.selected, onClick = { actions.onSubtitle(option.key) })
            }
            if (state.subtitleOptions.isEmpty()) {
                Text("Aucun sous-titre pour cette source.", color = DfxMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (state.audioOptions.size > 1) {
            DfxSettingsSection("Piste audio") {
                state.audioOptions.forEach { option ->
                    DfxSettingsOption(option.label, selected = option.selected, onClick = { actions.onAudio(option.key) })
                }
            }
        }

        DfxSettingsSection("Qualité vidéo") {
            val current = state.videoHeight?.let(TrackOptions::qualityLabel) ?: "détection…"
            DfxSettingsOption("Auto · $current", selected = state.selectedQuality == null, onClick = { actions.onQuality(null) })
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
            if (state.qualities.size == 1) {
                Text("Ce flux ne propose qu’une résolution.", color = DfxMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        ChoiceSection("Format de l’image", VideoFit.entries, settings.videoFit, { it.label }) { fit ->
            actions.onSettings { it.copy(videoFit = fit) }
        }
        ChoiceSection("Saut", SEEK_STEPS_SECONDS, settings.seekStepSeconds, { "$it s" }) { step ->
            actions.onSettings { it.copy(seekStepSeconds = step) }
        }
        ChoiceSection(
            "Amplification du volume",
            VOLUME_BOOSTS_DB,
            settings.volumeBoostDb,
            { if (it == 0) "Non" else "+$it dB" },
        ) { boost ->
            actions.onSettings { it.copy(volumeBoostDb = boost) }
        }
        ChoiceGridSection("Amélioration audio", AudioEnhancerMode.entries, settings.audioEnhancerMode, { it.label }) { mode ->
            actions.onSettings { it.copy(audioEnhancerMode = mode) }
        }
        if (settings.audioEnhancerMode == AudioEnhancerMode.CUSTOM) {
            AdjustmentControl(
                "Graves",
                "${settings.customAudioEnhancer.bassDb.formatAdjustment()} dB",
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(bassDb = (it.customAudioEnhancer.bassDb - 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(bassDb = (it.customAudioEnhancer.bassDb + 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
            )
            AdjustmentControl(
                "Médiums",
                "${settings.customAudioEnhancer.midDb.formatAdjustment()} dB",
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(midDb = (it.customAudioEnhancer.midDb - 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(midDb = (it.customAudioEnhancer.midDb + 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
            )
            AdjustmentControl(
                "Aigus",
                "${settings.customAudioEnhancer.trebleDb.formatAdjustment()} dB",
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(trebleDb = (it.customAudioEnhancer.trebleDb - 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
                { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(trebleDb = (it.customAudioEnhancer.trebleDb + 1f).coerceIn(AudioEnhancerSettings.MIN_BAND_DB, AudioEnhancerSettings.MAX_BAND_DB))) } },
            )
            // The compressor is a DynamicsProcessing effect, which only exists from Android 9.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                AdjustmentControl(
                    "Seuil du compresseur",
                    "${settings.customAudioEnhancer.compressorThresholdDb.formatAdjustment()} dB",
                    { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorThresholdDb = (it.customAudioEnhancer.compressorThresholdDb - 2f).coerceIn(-40f, 0f))) } },
                    { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorThresholdDb = (it.customAudioEnhancer.compressorThresholdDb + 2f).coerceIn(-40f, 0f))) } },
                )
                AdjustmentControl(
                    "Ratio du compresseur",
                    settings.customAudioEnhancer.compressorRatio.formatAdjustment(),
                    { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorRatio = (it.customAudioEnhancer.compressorRatio - 0.5f).coerceIn(1f, 8f))) } },
                    { actions.onSettings { it.copy(customAudioEnhancer = it.customAudioEnhancer.copy(compressorRatio = (it.customAudioEnhancer.compressorRatio + 0.5f).coerceIn(1f, 8f))) } },
                )
            }
        }
        ChoiceGridSection("Profil d’image SDR", VideoPictureMode.entries, settings.videoPictureMode, { it.label }) { mode ->
            actions.onSettings { it.copy(videoPictureMode = mode) }
        }
        if (settings.videoPictureMode == VideoPictureMode.CUSTOM) {
            AdjustmentControl(
                "Contraste",
                settings.customVideoPicture.contrast.formatAdjustment(),
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(contrast = (it.customVideoPicture.contrast - 0.05f).coerceIn(0.5f, 1.5f))) } },
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(contrast = (it.customVideoPicture.contrast + 0.05f).coerceIn(0.5f, 1.5f))) } },
            )
            AdjustmentControl(
                "Saturation",
                settings.customVideoPicture.saturation.formatAdjustment(),
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(saturation = (it.customVideoPicture.saturation - 0.1f).coerceIn(0f, 2f))) } },
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(saturation = (it.customVideoPicture.saturation + 0.1f).coerceIn(0f, 2f))) } },
            )
            AdjustmentControl(
                "Luminosité",
                settings.customVideoPicture.brightness.formatAdjustment(),
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(brightness = (it.customVideoPicture.brightness - 0.05f).coerceIn(0.7f, 1.3f))) } },
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(brightness = (it.customVideoPicture.brightness + 0.05f).coerceIn(0.7f, 1.3f))) } },
            )
            AdjustmentControl(
                "Sépia",
                settings.customVideoPicture.sepia.formatAdjustment(),
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(sepia = (it.customVideoPicture.sepia - 0.05f).coerceIn(0f, 0.5f))) } },
                { actions.onSettings { it.copy(customVideoPicture = it.customVideoPicture.copy(sepia = (it.customVideoPicture.sepia + 0.05f).coerceIn(0f, 0.5f))) } },
            )
        }
        ChoiceSection(
            "Accentuation vidéo",
            VideoEnhancement.entries,
            settings.videoEnhancement,
            {
                when (it) {
                    VideoEnhancement.OFF -> "Désactivée"
                    VideoEnhancement.STANDARD -> "Standard"
                    VideoEnhancement.AUTO -> "Auto"
                }
            },
        ) { mode ->
            actions.onSettings { it.copy(videoEnhancement = mode) }
        }
        Text(
            "Accentuation : ${state.activeVideoEnhancement.label}. Image : ${state.activeVideoPicture.label}. " +
                "Le traitement vidéo s’applique uniquement aux flux SDR compatibles.",
            color = DfxMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        DfxSettingsSection("Source") {
            DfxSettingsOption("Changer de source", onClick = actions.onChooseSource)
        }

        Text(
            "D-pad pour naviguer · OK pour choisir · Retour pour fermer",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = DfxMuted,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

internal val PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

internal fun speedLabel(speed: Float): String = "${speed.toString().removeSuffix(".0")}x"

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
