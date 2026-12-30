package com.darkflix.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.darkflix.tv.ui.downloads.DownloadFormatting
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass10
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Success
import kotlinx.coroutines.delay

private enum class DialogStep { LANGUAGE, QUALITY, MISSING_LANGUAGE }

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
 * the providers are probed it shows a loading panel; afterwards the user explicitly picks one of the
 * available language tracks (the last saved preference is preselected) and one of the real heights
 * advertised for that language, then confirms with the button. When providers gave no language at
 * all, only resolutions are listed. For episodes lacking the chosen language, a dedicated step
 * asks their fallback language before confirming. An outside press or Back never dismisses the
 * dialog: only "Annuler" or "Confirmer" closes it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadQualityDialog(
    state: DownloadQualityUiState,
    onLanguage: (String) -> Unit,
    onSelect: (DownloadQuality) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedMissing by remember(state.missingLanguageEpisodes, state.missingLanguageOptions) {
        mutableStateOf<String?>(null)
    }
    var selectedQuality by remember { mutableStateOf<DownloadQuality?>(null) }
    LaunchedEffect(state.options) {
        if (state.options.isEmpty()) {
            selectedQuality = null
        } else if (selectedQuality == null || state.options.none { it.height == selectedQuality?.height }) {
            selectedQuality = state.options.first()
        }
    }
    val askingMissing = state.askingMissingLanguage
    val canConfirm = when {
        state.preparing -> false
        askingMissing -> selectedMissing != null
        state.needsLanguage -> false
        else -> selectedQuality != null && state.options.any { it.height == selectedQuality?.height }
    }

    // With a remote the focus starts on the choice to make, not on "Annuler". It only moves when the
    // dialog changes step, so probe results streaming in never steal it.
    val phone = LocalFormFactor.current == FormFactor.PHONE
    val choiceFocus = remember { FocusRequester() }
    val step = when {
        state.preparing -> null
        askingMissing -> DialogStep.MISSING_LANGUAGE
        state.languages.isNotEmpty() -> DialogStep.LANGUAGE
        state.options.isNotEmpty() -> DialogStep.QUALITY
        else -> null
    }
    LaunchedEffect(step) {
        if (phone || step == null) return@LaunchedEffect
        repeat(FocusMemory.RETRY_FRAMES) {
            if (choiceFocus.requestFocusSafely()) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    DarkFlixDialog(
        title = stringResource(R.string.download_quality_title),
        onDismiss = onDismiss,
        dismissOnBackPress = false,
        dismissOnClickOutside = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                state.preparing -> DownloadDialogLoadingPanel(
                    title = stringResource(R.string.download_quality_probing),
                    hint = stringResource(R.string.download_quality_probing_hint),
                )
                askingMissing -> MissingLanguageSection(
                    state = state,
                    selected = selectedMissing,
                    onSelect = { selectedMissing = it },
                    choiceFocus = choiceFocus,
                )
                else -> {
                    if (state.languages.isNotEmpty()) {
                        DownloadDialogSection(
                            title = stringResource(R.string.download_language_title),
                            hint = if (state.needsLanguage) stringResource(R.string.download_language_hint) else null,
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val focused = state.languages
                                    .indexOfFirst { it.equals(state.selectedLanguage, ignoreCase = true) }
                                    .coerceAtLeast(0)
                                state.languages.forEachIndexed { index, language ->
                                    val selected = state.selectedLanguage?.equals(language, ignoreCase = true) == true
                                    DarkFlixChip(
                                        modifier = if (index == focused) Modifier.focusRequester(choiceFocus) else Modifier,
                                        text = language,
                                        selected = selected,
                                        onClick = { if (!selected) onLanguage(language) },
                                    )
                                }
                            }
                        }
                    }
                    if (!state.needsLanguage) {
                        DownloadDialogSection(
                            title = stringResource(R.string.download_quality_label),
                            hint = if (state.options.isNotEmpty()) {
                                stringResource(R.string.download_dialog_choose_quality_hint)
                            } else {
                                null
                            },
                        ) {
                            state.options.forEachIndexed { index, quality ->
                                DownloadQualityOption(
                                    quality = quality,
                                    selected = selectedQuality?.height == quality.height,
                                    recommended = index == 0,
                                    estimatedBytes = state.estimates[quality],
                                    onClick = { selectedQuality = quality },
                                    // Only when there is no language to choose first.
                                    modifier = if (index == 0 && state.languages.isEmpty()) {
                                        Modifier.focusRequester(choiceFocus)
                                    } else {
                                        Modifier
                                    },
                                )
                            }
                            val total = selectedQuality?.let { state.estimates[it] }
                            val free = state.freeBytes
                            if (total != null && free != null) DownloadTotalLine(total, free)
                            if (state.probingQuality) {
                                DialogLoadingLine(stringResource(R.string.download_quality_resolutions))
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DarkFlixButton(
                    text = stringResource(R.string.cancel),
                    onClick = onDismiss,
                )
                DarkFlixButton(
                    text = stringResource(R.string.download_confirm),
                    onClick = {
                        if (askingMissing) {
                            selectedMissing?.let(onLanguage)
                        } else {
                            selectedQuality?.let(onSelect)
                        }
                    },
                    style = DarkFlixButtonStyle.Primary,
                    enabled = canConfirm,
                )
            }
        }
    }
}

@Composable
private fun DownloadDialogSection(
    title: String,
    hint: String? = null,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = BoneSoft,
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelMedium,
                color = Mist,
            )
        }
        content()
    }
}

@Composable
private fun MissingLanguageSection(
    state: DownloadQualityUiState,
    selected: String?,
    onSelect: (String) -> Unit,
    choiceFocus: FocusRequester,
) {
    val episodeLabels = state.missingLanguageEpisodes.map { number ->
        stringResource(R.string.episode_short, number)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.download_language_missing_header).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = Ember,
            )
            Text(
                text = stringResource(R.string.download_language_missing_title, episodeLabels.joinToString(", ")),
                style = MaterialTheme.typography.titleMedium,
                color = Bone,
            )
            Text(
                text = stringResource(R.string.download_language_missing_hint),
                style = MaterialTheme.typography.labelMedium,
                color = Mist,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.missingLanguageOptions.forEachIndexed { index, language ->
                DarkFlixChip(
                    modifier = if (index == 0) Modifier.focusRequester(choiceFocus) else Modifier,
                    text = language,
                    selected = selected == language,
                    onClick = { onSelect(language) },
                )
            }
        }
    }
}

@Composable
private fun DownloadQualityOption(
    quality: DownloadQuality,
    selected: Boolean,
    recommended: Boolean,
    estimatedBytes: Long?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = DarkFlixShapes.Card,
        focusedScale = DarkFlixFocus.CardScale,
        containerColor = if (selected) Ember.copy(alpha = 0.16f) else Glass08,
        focusedContainerColor = if (selected) Ember.copy(alpha = 0.24f) else Glass15,
        baseRingWidth = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (selected) Ember else Glass10),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = OnEmber,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = quality.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = Bone,
                )
                estimatedBytes?.let(DownloadFormatting::formatBytes)?.let { size ->
                    Text(
                        text = stringResource(R.string.download_size_estimate, size),
                        style = MaterialTheme.typography.labelSmall,
                        color = Mist,
                    )
                }
                if (quality.height == null) {
                    Text(
                        text = stringResource(
                            if (quality.unknown) {
                                R.string.download_quality_unknown_hint
                            } else {
                                R.string.download_quality_best_hint
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = Mist,
                    )
                }
            }
            if (recommended) {
                DarkFlixBadge(
                    text = stringResource(R.string.download_quality_recommended),
                    containerColor = Ember,
                    contentColor = OnEmber,
                )
            }
        }
    }
}

/** Estimated size of every picked episode against the room left, flagged when it does not fit. */
@Composable
private fun DownloadTotalLine(totalBytes: Long, freeBytes: Long) {
    val total = DownloadFormatting.formatBytes(totalBytes) ?: return
    val free = DownloadFormatting.formatBytes(freeBytes) ?: return
    val fits = totalBytes <= freeBytes
    Text(
        text = stringResource(
            if (fits) R.string.download_size_total else R.string.download_size_total_too_big,
            total,
            free,
        ),
        style = MaterialTheme.typography.labelMedium,
        color = if (fits) Mist else Ember,
    )
}

@Composable
private fun DownloadDialogLoadingPanel(title: String, hint: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DarkFlixShapes.Card)
            .background(Glass08)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DialogLoadingLine(title)
        Text(
            text = hint,
            style = MaterialTheme.typography.labelMedium,
            color = Mist,
        )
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
