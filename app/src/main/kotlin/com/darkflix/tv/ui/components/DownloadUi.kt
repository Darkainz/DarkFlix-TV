package com.darkflix.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.R
import com.darkflix.tv.core.Notice
import com.darkflix.tv.core.NoticeCenter
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadQualityUiState
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Success
import kotlinx.coroutines.delay

/** User-facing label of a download [status], shown on episode badges and download cards. */
@Composable
fun downloadStatusLabel(status: DownloadStatus): String = stringResource(
    when (status) {
        DownloadStatus.QUEUED -> R.string.download_status_queued
        DownloadStatus.DOWNLOADING -> R.string.download_status_downloading
        DownloadStatus.PAUSED -> R.string.download_status_paused
        DownloadStatus.COMPLETED -> R.string.download_status_completed
        DownloadStatus.FAILED -> R.string.download_status_failed
    },
)

/**
 * Asks in which language and quality to keep a film, a season or the picked episodes offline. While
 * the providers are probed it shows a loading line; afterwards the user explicitly picks one of the
 * available language tracks (the last saved preference is preselected), then one of the real heights
 * advertised for that language. When providers gave no language at all, only resolutions are listed.
 */
@Composable
fun DownloadQualityDialog(
    state: DownloadQualityUiState,
    onLanguage: (String) -> Unit,
    onSelect: (DownloadQuality) -> Unit,
    onDismiss: () -> Unit,
) {
    DarkFlixDialog(title = stringResource(R.string.download_quality_title), onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.preparing) {
                DialogLoadingLine(stringResource(R.string.download_quality_probing))
            } else if (state.askingMissingLanguage) {
                val episodeLabels = mutableListOf<String>()
                for (number in state.missingLanguageEpisodes) {
                    episodeLabels += stringResource(R.string.episode_short, number)
                }
                val episodes = episodeLabels.joinToString(", ")
                Text(
                    text = stringResource(R.string.download_language_missing_title, episodes),
                    style = MaterialTheme.typography.labelLarge,
                    color = Mist,
                )
                Text(
                    text = stringResource(R.string.download_language_missing_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = Mist,
                )
                state.missingLanguageOptions.forEach { language ->
                    DarkFlixButton(
                        text = language,
                        onClick = { onLanguage(language) },
                        style = DarkFlixButtonStyle.Secondary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                if (state.languages.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.download_language_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = Mist,
                    )
                    state.languages.forEach { language ->
                        val selected = state.selectedLanguage?.equals(language, ignoreCase = true) == true
                        DarkFlixButton(
                            text = if (selected) "✓ $language" else language,
                            onClick = { onLanguage(language) },
                            style = if (selected) DarkFlixButtonStyle.Primary else DarkFlixButtonStyle.Secondary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.needsLanguage) {
                        Text(
                            text = stringResource(R.string.download_language_hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = Mist,
                        )
                    }
                }
                if (!state.needsLanguage) {
                    if (state.options.isNotEmpty() || state.probingQuality) {
                        Text(
                            text = stringResource(R.string.download_quality_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = Mist,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    state.options.forEachIndexed { index, quality ->
                        DarkFlixButton(
                            text = quality.label,
                            onClick = { onSelect(quality) },
                            style = if (index == 0) DarkFlixButtonStyle.Primary else DarkFlixButtonStyle.Secondary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.probingQuality) {
                        DialogLoadingLine(stringResource(R.string.download_quality_resolutions))
                    }
                }
            }
        }
    }
}

/** Loading line shown inside the download dialog while sources or resolutions are probed. */
@Composable
private fun DialogLoadingLine(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DarkFlixLoadingIndicator(modifier = Modifier.size(20.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = Mist,
        )
    }
}

/**
 * Compact percentage pill shown at the top-left of an episode thumbnail ("56 %", "100 %"). Small on
 * purpose: it must stay readable without covering the artwork or the other badges.
 */
@Composable
fun DownloadPercentBadge(
    percent: Int,
    completed: Boolean,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(R.string.download_progress_percent, percent),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
        color = if (completed) Color.Black else OnEmber,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (completed) Success else Ember)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * Short in-app notice ("Téléchargement lancé") shown above every screen for about five seconds.
 * Purely passive: it never takes the focus away from the screen.
 */
@Composable
fun DownloadNoticeOverlay(notices: NoticeCenter, modifier: Modifier = Modifier) {
    val notice by notices.current.collectAsStateWithLifecycle()
    var lastShown by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(notice?.id) {
        val active = notice ?: return@LaunchedEffect
        lastShown = active
        delay(active.durationMillis)
        notices.dismiss(active.id)
    }
    AnimatedVisibility(
        visible = notice != null,
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 },
        exit = fadeOut(tween(220)),
    ) {
        val message = (notice ?: lastShown)?.message.orEmpty()
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(Ember)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = OnEmber,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.labelLarge,
                color = OnEmber,
                maxLines = 2,
            )
        }
    }
}
