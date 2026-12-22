package com.darkflix.tv.ui.player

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
        if (state.resolvingKey != null) viewModel.cancelResolve() else onBack()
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
                title = target?.media?.title ?: "Sources",
                headline = target?.let { PlaybackFormatting.episodeHeadline(it.season, it.episode) }.orEmpty(),
            )
            when {
                state.loadingTarget -> CenteredLoading("Préparation…")
                state.targetError != null -> MessagePanel(
                    title = "Lecture impossible",
                    message = state.targetError.orEmpty(),
                    actionLabel = "Réessayer",
                    onAction = viewModel::load,
                    secondaryLabel = "Retour",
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
                DarkFlixLoadingIndicator(label = "Préparation de la source… (Retour pour annuler)")
            }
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
    val hasPlayable = state.allSources.any { it.isPlayable }

    LaunchedEffect(hasPlayable) {
        if (hasPlayable && !initialFocusDone && !userNavigated) {
            initialFocusDone = runCatching { autoFocus.requestFocus() }.isSuccess
        }
    }

    state.progress?.let { progress ->
        ResumeChoice(
            resumeLabel = "Reprendre à ${PlaybackFormatting.formatTime(progress.resumePositionMs)}",
            resume = state.resume,
            onResume = viewModel::setResume,
        )
    }
    if (hasPlayable) {
        DarkFlixButton(
            text = "Lecture auto",
            onClick = viewModel::playAuto,
            modifier = Modifier.focusRequester(autoFocus),
            style = DarkFlixButtonStyle.Primary,
        )
    }
    StatusLine(state)
    state.resolveError?.let { Text(it, color = DfxErrorText, style = MaterialTheme.typography.bodyMedium) }

    if (state.isEmpty) {
        MessagePanel(
            title = "Aucune source disponible",
            message = "Aucune source n’a été trouvée pour ce titre. Activez une source dans les Réglages, puis réessayez.",
            actionLabel = "Réessayer",
            onAction = viewModel::load,
            secondaryLabel = "Retour",
            onSecondary = onBack,
        )
        if (state.failures.isNotEmpty()) FailureList(state.failures)
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 48.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        state.groups.forEach { group ->
            item(key = "header:${group.providerId}") {
                Text(
                    text = "${group.providerName} · ${group.sources.size} source${if (group.sources.size > 1) "s" else ""}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = DfxSecondaryText,
                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                )
            }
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

@Composable
private fun StatusLine(state: SourcesUiState) {
    val count = state.allSources.count { it.isPlayable }
    val unavailable = state.allSources.size - count
    val text = when {
        state.searching -> {
            val pending = state.pendingProviders
            val found = if (state.allSources.isNotEmpty()) {
                "$count disponible${if (count > 1) "s" else ""} · $unavailable indisponible${if (unavailable > 1) "s" else ""} · "
            } else {
                ""
            }
            "${found}recherche sur $pending source${if (pending > 1) "s" else ""}…"
        }
        count > 0 -> "$count source${if (count > 1) "s" else ""} disponible${if (count > 1) "s" else ""}" +
            if (unavailable > 0) " · $unavailable indisponible${if (unavailable > 1) "s" else ""}" else ""
        unavailable > 0 -> "$unavailable source${if (unavailable > 1) "s" else ""} indisponible${if (unavailable > 1) "s" else ""}"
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
        ChoiceChip(text = "Recommencer", selected = !resume, onClick = { onResume(false) })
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
                        resolving -> "Préparation…"
                        source.isPlayable -> "Lire"
                        else -> "Indisponible"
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
    Uri.parse(source.url).host?.takeIf { it.isNotBlank() },
).joinToString(" · ")

private fun sourceVersionBadge(language: String?): String? = when (language?.trim()?.uppercase(Locale.ROOT)) {
    "VF", "VFF", "VFQ", "VF1", "VF2", "TRUEFRENCH", "FRENCH" -> "VF"
    "VOSTFR" -> "VOSTFR"
    else -> null
}

@Composable
private fun FailureList(failures: List<ProviderFailureUi>) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Sources en erreur", style = MaterialTheme.typography.labelLarge, color = DfxMuted)
        failures.forEach { failure ->
            Text("${failure.providerName} : ${failure.message}", style = MaterialTheme.typography.bodySmall, color = DfxErrorText)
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
