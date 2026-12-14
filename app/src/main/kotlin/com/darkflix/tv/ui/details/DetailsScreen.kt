package com.darkflix.tv.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FocusedMessage
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.LongTextDialog
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.components.SectionHeader
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.backdropUrls
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.isLoadableImageUrl
import com.darkflix.tv.ui.components.isPlayableDirectly
import com.darkflix.tv.ui.components.posterUrls
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

/**
 * Details of a title: full-bleed backdrop, poster, metadata, synopsis ("Plus" opens it whole),
 * Lecture/Reprendre, Ma liste, Épisodes, then seasons, cast and sources. Everything sits in a
 * LazyColumn so every row is reachable with the D-pad.
 */
@Composable
fun DetailsScreen(
    viewModel: DetailsViewModel,
    onBack: () -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onOpenEpisodes: (seasonId: String?) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Outside any branch: the dialog must survive recompositions of the content (legacy bug).
    var synopsisOpen by rememberSaveable { mutableStateOf(false) }

    when (val media = state.media) {
        UiState.Loading -> LoadingScreen("Chargement de la fiche…")
        is UiState.Error -> FocusedMessage(
            title = "Fiche indisponible",
            message = media.message,
            actionLabel = "Réessayer",
            onAction = viewModel::reload,
            secondaryLabel = "Retour",
            onSecondary = onBack,
        )
        UiState.Empty -> FocusedMessage(
            title = "Fiche indisponible",
            message = "Aucune information pour ce titre.",
            actionLabel = "Retour",
            onAction = onBack,
        )
        is UiState.Content -> DetailsContent(
            media = media.data,
            state = state,
            onPlay = onPlay,
            onToggleFavorite = viewModel::toggleFavorite,
            onOpenEpisodes = onOpenEpisodes,
            onOpenSynopsis = { synopsisOpen = true },
        )
    }

    val synopsis = state.media.let { (it as? UiState.Content)?.data }
    if (synopsisOpen && synopsis != null) {
        LongTextDialog(title = synopsis.title, text = synopsis.synopsis, onDismiss = { synopsisOpen = false })
    }
}

@Composable
private fun DetailsContent(
    media: Media,
    state: DetailsUiState,
    onPlay: (PlayTarget) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEpisodes: (String?) -> Unit,
    onOpenSynopsis: () -> Unit,
) {
    val focus = rememberFocusMemory()
    LaunchedEffect(Unit) { focus.restore() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        DetailsBackdrop(media)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 72.dp, bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
        ) {
            item(key = "header") {
                DetailsHeader(
                    media = media,
                    state = state,
                    focus = focus,
                    onPlay = onPlay,
                    onToggleFavorite = onToggleFavorite,
                    onOpenEpisodes = onOpenEpisodes,
                    onOpenSynopsis = onOpenSynopsis,
                )
            }
            if (!media.isPlayableDirectly && media.seasons.isNotEmpty()) {
                item(key = "seasons") { SeasonsRow(media.seasons, focus, onOpenEpisodes) }
            }
            if (media.cast.isNotEmpty()) {
                item(key = "cast") { CastRow(media.cast, focus) }
            }
            if (state.sourceNames.isNotEmpty()) {
                item(key = "sources") { SourcesLine(state.sourceNames) }
            }
        }
    }
}

@Composable
private fun DetailsBackdrop(media: Media) {
    Box(modifier = Modifier.fillMaxSize()) {
        val urls = backdropUrls(media)
        if (urls.isNotEmpty()) {
            FallbackImage(urls = urls, contentDescription = null, fallbackLabel = "", modifier = Modifier.fillMaxSize())
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to DarkFlixBackground,
                        0.55f to DarkFlixBackground.copy(alpha = 0.75f),
                        1f to DarkFlixBackground.copy(alpha = 0.25f),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.4f to DarkFlixBackground.copy(alpha = 0f), 1f to DarkFlixBackground)),
        )
    }
}

@Composable
private fun DetailsHeader(
    media: Media,
    state: DetailsUiState,
    focus: FocusMemory,
    onPlay: (PlayTarget) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEpisodes: (String?) -> Unit,
    onOpenSynopsis: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        FallbackImage(
            urls = posterUrls(media),
            contentDescription = "Affiche de ${media.title}",
            fallbackLabel = media.title,
            modifier = Modifier
                .width(POSTER_WIDTH)
                .height(POSTER_WIDTH * 1.5f)
                .clip(DarkFlixShapes.Card),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 160.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = media.title,
                style = MaterialTheme.typography.displayLarge,
                color = DarkFlixTextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = MediaFormat.metadataLine(media), style = MaterialTheme.typography.labelLarge, color = DarkFlixTextSecondary)
            Text(
                text = media.synopsis.ifBlank { "Aucun synopsis disponible." },
                style = MaterialTheme.typography.bodyLarge,
                color = if (media.synopsis.isBlank()) DarkFlixTextMuted else DarkFlixTextSecondary,
                maxLines = SYNOPSIS_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            ActionsRow(media, state, focus, onPlay, onToggleFavorite, onOpenEpisodes, onOpenSynopsis)
            StatusLine(state)
        }
    }
}

@Composable
private fun ActionsRow(
    media: Media,
    state: DetailsUiState,
    focus: FocusMemory,
    onPlay: (PlayTarget) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEpisodes: (String?) -> Unit,
    onOpenSynopsis: () -> Unit,
) {
    Row(
        modifier = Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val action = state.playAction
        if (action != null) {
            DarkFlixButton(
                text = action.label,
                onClick = { onPlay(action.target) },
                icon = Icons.Filled.PlayArrow,
                style = DarkFlixButtonStyle.Primary,
                modifier = Modifier.focusMemory(focus, "play", isDefault = true),
            )
        }
        DarkFlixButton(
            text = if (state.isFavorite) "Dans ma liste" else "Ma liste",
            onClick = onToggleFavorite,
            icon = if (state.isFavorite) Icons.Filled.Check else Icons.Filled.Add,
            modifier = Modifier.focusMemory(focus, "favorite"),
        )
        if (!media.isPlayableDirectly) {
            DarkFlixButton(
                text = "Épisodes",
                onClick = { onOpenEpisodes(null) },
                icon = Icons.AutoMirrored.Filled.List,
                modifier = Modifier.focusMemory(focus, "episodes"),
            )
        }
        if (media.synopsis.length > SYNOPSIS_PREVIEW_CHARS) {
            DarkFlixButton(
                text = "Plus",
                onClick = onOpenSynopsis,
                icon = Icons.Filled.Info,
                modifier = Modifier.focusMemory(focus, "synopsis"),
            )
        }
    }
}

@Composable
private fun StatusLine(state: DetailsUiState) {
    when {
        state.refreshing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DarkFlixLoadingIndicator(modifier = Modifier.size(20.dp))
            Text("Mise à jour des informations…", style = MaterialTheme.typography.labelMedium, color = DarkFlixTextMuted)
        }
        state.metadataNote != null ->
            Text(state.metadataNote, style = MaterialTheme.typography.labelMedium, color = DarkFlixTextMuted)
    }
}

@Composable
private fun SeasonsRow(seasons: List<Season>, focus: FocusMemory, onOpenEpisodes: (String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("Saisons", trailing = "${seasons.size}")
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ItemGap),
        ) {
            items(seasons, key = { it.id }) { season ->
                DarkFlixCard(
                    onClick = { onOpenEpisodes(season.id) },
                    modifier = Modifier
                        .width(SEASON_CARD_WIDTH)
                        .focusMemory(focus, "season:${season.id}"),
                    focusedScale = DarkFlixFocus.CardScale,
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = season.title.ifBlank { "Saison ${season.number}" },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val count = season.episodeCount ?: season.episodes.size.takeIf { it > 0 }
                        Text(
                            text = count?.let { if (it > 1) "$it épisodes" else "$it épisode" } ?: season.contentType,
                            style = MaterialTheme.typography.labelMedium,
                            color = DarkFlixTextMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CastRow(cast: List<CastMember>, focus: FocusMemory) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("Distribution")
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ItemGap),
        ) {
            items(cast.take(MAX_CAST).withIndex().toList(), key = { it.index }) { (index, member) ->
                // Focusable so the D-pad can scroll the row; there is no person screen.
                DarkFlixCard(
                    onClick = {},
                    modifier = Modifier
                        .width(CAST_CARD_WIDTH)
                        .focusMemory(focus, "cast:$index"),
                    focusedScale = DarkFlixFocus.ChipScale,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FallbackImage(
                            urls = listOfNotNull(member.photoUrl).filter(::isLoadableImageUrl),
                            contentDescription = member.name,
                            fallbackLabel = "",
                            modifier = Modifier
                                .size(DarkFlixSizes.CastPhoto)
                                .clip(CircleShape),
                        )
                        Text(
                            text = member.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = member.role.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = DarkFlixTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcesLine(names: List<String>) {
    Row(
        modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Sources :", style = MaterialTheme.typography.labelLarge, color = DarkFlixTextSecondary)
        names.forEach { DarkFlixBadge(it) }
    }
}

private const val SYNOPSIS_LINES = 4
private const val SYNOPSIS_PREVIEW_CHARS = 220
private const val MAX_CAST = 20
private val POSTER_WIDTH = 220.dp
private val SEASON_CARD_WIDTH = 220.dp
private val CAST_CARD_WIDTH = 150.dp
