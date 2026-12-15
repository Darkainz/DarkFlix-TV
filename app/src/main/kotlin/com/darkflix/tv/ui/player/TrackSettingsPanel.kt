package com.darkflix.tv.ui.player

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
)

/** Side panel: speed, subtitles, audio track and video quality. */
@Composable
internal fun TrackSettingsPanel(
    state: PlayerUiState,
    actions: TrackSettingsActions,
    firstFocus: FocusRequester,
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

        DfxSettingsSection("Vitesse de lecture") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SPEEDS.forEachIndexed { index, speed ->
                    DfxSettingsOption(
                        text = "${speed}x",
                        selected = state.speed == speed,
                        modifier = Modifier.weight(1f).then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier),
                        onClick = { actions.onSpeed(speed) },
                    )
                }
            }
        }

        DfxSettingsSection("Sous-titres") {
            DfxSettingsOption("Désactivés", selected = state.subtitlesOff, onClick = { actions.onSubtitle(null) })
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

        Text(
            "D-pad pour naviguer · OK pour choisir · Retour pour fermer",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = DfxMuted,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
