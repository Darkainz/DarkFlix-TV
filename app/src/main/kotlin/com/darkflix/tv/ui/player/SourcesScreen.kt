package com.darkflix.tv.ui.player

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import com.darkflix.tv.ui.theme.isTv
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.components.touchTap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.darkflix.tv.core.appContainer
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.key
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.DarkFlixSettingsRowTitleStyle
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import java.util.Locale

/**
 * Source picker for a movie (seasonId/episodeId null) or an episode: lists the streams found by every
 * enabled provider, then prepares a [com.darkflix.tv.playback.PlaybackRequest] and calls [onPlay] with
 * the key returned by [com.darkflix.tv.playback.PlaybackSessionStore.put].
 *
 * CONTRACT: this signature is wired by the navigation. Keep it.
 */
@Composable
fun SourcesScreen(
    mediaId: String,
    seasonId: String?,
    episodeId: String?,
    onBack: () -> Unit,
    onPlay: (sessionKey: String) -> Unit,
) {
    val container = appContainer()
    val viewModel: SourcesViewModel = viewModel(
        key = "sources:$mediaId:$seasonId:$episodeId",
        factory = SourcesViewModel.factory(mediaId, seasonId, episodeId, container),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.refreshProgress() }
    LaunchedEffect(state.playSessionKey) {
        val key = state.playSessionKey ?: return@LaunchedEffect
        viewModel.onPlayHandled()
        onPlay(key)
    }
    BackHandler {
        when {
            state.resolvingKey != null -> viewModel.cancelResolve()
            state.verificationSource != null -> viewModel.cancelVerification()
            else -> onBack()
        }
    }

    // Once the user has pressed a key, the focus is theirs: the end of the search no longer moves it.
    var userNavigated by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(DfxBackground).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) userNavigated = true
            false
        },
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (LocalFormFactor.current.isTv) 56.dp else 20.dp, vertical = if (LocalFormFactor.current.isTv) 36.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            val target = state.target
            TitleBlock(
                title = target?.media?.title ?: stringResource(R.string.sources),
                headline = target?.let { PlaybackFormatting.episodeHeadline(it.season, it.episode) }.orEmpty(),
            )
            when {
                state.loadingTarget -> CenteredLoading(stringResource(R.string.preparing))
                state.targetError != null -> MessagePanel(
                    title = stringResource(R.string.playback_impossible),
                    message = state.targetError.orEmpty(),
                    actionLabel = stringResource(R.string.retry),
                    onAction = viewModel::load,
                    secondaryLabel = stringResource(R.string.back),
                    onSecondary = onBack,
                )
                else -> SourcesContent(state, viewModel, userNavigated, onBack)
            }
        }
        if (state.resolvingKey != null) {
            Box(
                Modifier.fillMaxSize().background(DfxBackground.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                DarkFlixLoadingIndicator(label = stringResource(R.string.sources_preparing_cancel))
            }
        }
        state.verificationSource?.let { source ->
            ManualVerificationDialog(
                source = source,
                error = state.resolveError,
                onVerified = viewModel::resolveAfterVerification,
                onRetry = viewModel::retryVerification,
                onDismiss = viewModel::cancelVerification,
            )
        }
    }
}

@Composable
private fun SourcesContent(
    state: SourcesUiState,
    viewModel: SourcesViewModel,
    userNavigated: Boolean,
    onBack: () -> Unit,
) {
    // "Lecture auto" holds the initial focus: with dozens of sources a card focused far down the list
    // would leave the button out of reach. One press down goes to the sources.
    val autoFocus = remember { FocusRequester() }
    // Not saveable on purpose: coming back from the player focuses it again.
    var initialFocusDone by remember { mutableStateOf(false) }
    val hasAutomaticSource = state.allSources.any { it.isReadyToPlay }

    LaunchedEffect(hasAutomaticSource) {
        if (hasAutomaticSource && !initialFocusDone && !userNavigated) {
            initialFocusDone = runCatching { autoFocus.requestFocus() }.isSuccess
        }
    }

    // The providers whose players are all listed. Saved, so that coming back finds them open.
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }

    state.progress?.let { progress ->
        ResumeChoice(
            resumeLabel = stringResource(R.string.sources_resume_at, PlaybackFormatting.formatTime(progress.resumePositionMs)),
            resume = state.resume,
            onResume = viewModel::setResume,
        )
    }
    if (hasAutomaticSource) {
        DarkFlixButton(
            text = stringResource(R.string.sources_autoplay),
            onClick = viewModel::playAuto,
            modifier = Modifier.focusRequester(autoFocus),
            style = DarkFlixButtonStyle.Primary,
        )
    }
    StatusLine(state)
    state.resolveError?.let { Text(it, color = DfxErrorText, style = MaterialTheme.typography.bodyMedium) }

    if (state.isEmpty) {
        MessagePanel(
            title = stringResource(R.string.sources_none_title),
            message = stringResource(R.string.sources_none_message),
            actionLabel = stringResource(R.string.retry),
            onAction = viewModel::load,
            secondaryLabel = stringResource(R.string.back),
            onSecondary = onBack,
        )
        if (state.failures.isNotEmpty()) FailureList(state.failures)
        return
    }

    // Captured as a value: see SourceList.
    val open = expanded
    SourceList {
        state.groups.forEach { group ->
            item(key = "provider:${group.providerId}") {
                ProviderCard(
                    group = group,
                    expanded = group.providerId in open,
                    resolving = state.resolvingKey == SourcesViewModel.autoKey(group.providerId),
                    onAuto = { viewModel.selectProviderAuto(group.providerId) },
                    onToggle = {
                        expanded = if (group.providerId in open) open - group.providerId else open + group.providerId
                    },
                )
            }
            if (group.providerId !in open) return@forEach
            items(group.sources, key = { it.key }) { source ->
                SourceCard(
                    source = source,
                    resolving = state.resolvingKey == source.key,
                    modifier = Modifier,
                    providerName = group.providerName,
                    onClick = { viewModel.select(source) },
                )
            }
        }
        if (state.failures.isNotEmpty()) {
            item(key = "failures") { FailureList(state.failures) }
        }
    }
}

/**
 * One provider: what is known of its best player, "Automatique" to play it, and "Voir tous les lecteurs"
 * for its list.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProviderCard(
    group: SourceGroup,
    expanded: Boolean,
    resolving: Boolean,
    onAuto: () -> Unit,
    onToggle: () -> Unit,
) {
    val count = group.sources.size
    Column(
        Modifier
            .fillMaxWidth()
            .widthIn(max = 1100.dp)
            .background(Glass08, DarkFlixShapes.SettingsRow)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "${group.providerName} · " + pluralStringResource(R.plurals.source_player_count, count, count),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = DfxOnSurface,
        )
        val auto = group.auto
        val facts = if (auto == null) {
            val toVerify = group.sources.any { it.isPlayable && it.manualVerification != null }
            stringResource(if (toVerify) R.string.source_verification_required else R.string.source_none_usable)
        } else {
            listOfNotNull(sourceSummary(auto).takeIf { it.isNotBlank() }, group.reason?.let { pickReasonText(it) })
                .joinToString(" · ")
        }
        if (facts.isNotBlank()) Text(facts, style = MaterialTheme.typography.bodySmall, color = Mist)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (auto != null) {
                DarkFlixButton(
                    text = if (resolving) stringResource(R.string.preparing) else stringResource(R.string.source_auto),
                    onClick = onAuto,
                )
            }
            DarkFlixButton(
                text = stringResource(if (expanded) R.string.source_hide_players else R.string.source_show_players),
                onClick = onToggle,
            )
        }
    }
}

@Composable
private fun StatusLine(state: SourcesUiState) {
    val count = state.allSources.count { it.isPlayable }
    val unavailable = state.allSources.size - count
    val text = when {
        state.searching -> {
            val pending = state.pendingProviders
            val found = if (state.allSources.isNotEmpty()) {
                pluralStringResource(R.plurals.sources_available_short, count, count) + " · " +
                    pluralStringResource(R.plurals.sources_unavailable_short, unavailable, unavailable) + " · "
            } else {
                ""
            }
            found + pluralStringResource(R.plurals.sources_searching, pending, pending)
        }
        count > 0 -> pluralStringResource(R.plurals.sources_available, count, count) +
            if (unavailable > 0) " · " + pluralStringResource(R.plurals.sources_unavailable_short, unavailable, unavailable) else ""
        unavailable > 0 -> pluralStringResource(R.plurals.sources_unavailable, unavailable, unavailable)
        else -> null
    }
    if (text != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = DfxMuted)
        }
    }
}

@Composable
private fun ResumeChoice(resumeLabel: String, resume: Boolean, onResume: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        ChoiceChip(text = resumeLabel, selected = resume, onClick = { onResume(true) })
        ChoiceChip(text = stringResource(R.string.sources_restart), selected = !resume, onClick = { onResume(false) })
    }
}

@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Surface(
        onClick = onClick,
        modifier = Modifier.touchTap(onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) DfxPrimary else DfxSurfaceContainer,
            contentColor = if (selected) OnEmber else Color.White,
            focusedContainerColor = if (selected) DfxPrimary else DfxSurfaceHigh,
            focusedContentColor = if (selected) OnEmber else Color.White,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, DfxFocus), shape = shape)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(
            text = if (selected) "✓  $text" else text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SourceCard(
    source: StreamSource,
    providerName: String,
    resolving: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    // Same focus treatment as a settings row. An unavailable source stays focusable (its reason can be
    // read) but is dimmed and ignores OK.
    DarkFlixCard(
        onClick = { if (source.isPlayable) onClick() },
        modifier = modifier.fillMaxWidth().widthIn(max = 1100.dp),
        shape = DarkFlixShapes.SettingsRow,
        focusedScale = 1f,
        containerColor = Glass08,
        focusedContainerColor = Glass15,
        focusedGlowAlpha = 0.35f,
        baseRingWidth = 0.dp,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .alpha(if (source.isPlayable) 1f else 0.5f)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = source.label.ifBlank { providerName },
                    style = DarkFlixSettingsRowTitleStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                source.unavailabilityReason?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Mist)
                }
                if (source.manualVerification != null) {
                    Text(
                        text = stringResource(R.string.source_verification_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = Mist,
                    )
                }
                sourceMetadata(source).takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Mist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                sourceVersionBadge(source.language)?.let {
                    DarkFlixBadge(text = it, containerColor = Ember, contentColor = OnEmber)
                }
                Text(
                    text = when {
                        resolving -> stringResource(R.string.preparing)
                        source.manualVerification != null -> stringResource(R.string.source_verify)
                        source.isPlayable -> stringResource(R.string.sources_play)
                        else -> stringResource(R.string.unavailable)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = DfxSecondaryText,
                )
            }
        }
    }
}

/** Only facts carried by the source are displayed; the host is derived from its actual URL. */
private fun sourceMetadata(source: StreamSource): String = listOfNotNull(
    source.language
        ?.takeIf { sourceVersionBadge(it) == null }
        ?.let(PlaybackFormatting::languageLabel),
    source.qualityLabel?.trim()?.takeIf { it.isNotEmpty() },
    Uri.parse(source.url).host?.takeIf { it.isNotBlank() && source.manualVerification == null },
).joinToString(" · ")

internal fun sourceVersionBadge(language: String?): String? = when (language?.trim()?.uppercase(Locale.ROOT)) {
    "VF", "VFF", "VFQ", "VF1", "VF2", "TRUEFRENCH", "FRENCH" -> "VF"
    "VOSTFR" -> "VOSTFR"
    else -> null
}

@Composable
private fun FailureList(failures: List<ProviderFailureUi>) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.sources_failed), style = MaterialTheme.typography.labelLarge, color = DfxMuted)
        failures.forEach { failure ->
            Text(stringResource(R.string.provider_failure, failure.providerName, failure.message), style = MaterialTheme.typography.bodySmall, color = DfxErrorText)
        }
    }
}

@Composable
private fun CenteredLoading(label: String) {
    Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
        DarkFlixLoadingIndicator(label = label)
    }
}

@Composable
private fun MessagePanel(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(title, message) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
        PlayerDialog(
            title = title,
            message = message,
            actions = listOf(
                DialogAction(actionLabel, primary = true, onClick = onAction),
                DialogAction(secondaryLabel, onClick = onSecondary),
            ),
            firstActionModifier = Modifier.focusRequester(focus),
        )
    }
}
