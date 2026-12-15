package com.darkflix.tv.ui.home

import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.data.library.ContinueWatchingItem
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.ui.components.ContinueWatchingCard
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FullScreenMessage
import com.darkflix.tv.ui.components.InlineError
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.MediaPosterCard
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.components.RowSkeleton
import com.darkflix.tv.ui.components.SectionHeader
import com.darkflix.tv.ui.components.SeeAllCard
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.backdropUrls
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.components.resolvePlayAction
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

/**
 * Home: hero banner following the focused title, then "Continuer à regarder", the catalogue rows and
 * "Favoris". Every row loads on its own and hides itself when empty.
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenDetails: (mediaId: String) -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onSeeAll: (section: CatalogSection, title: String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focus = rememberFocusMemory()

    when {
        state.isEverythingEmpty -> EmptyHome(hasCatalogSources = state.hasCatalogSources, onOpenSettings = onOpenSettings)
        state.hero == null && state.isLoading -> LoadingScreen("Chargement de l’accueil…")
        else -> HomeContent(
            state = state,
            focus = focus,
            viewModel = viewModel,
            onOpenDetails = onOpenDetails,
            onPlay = onPlay,
            onSeeAll = onSeeAll,
        )
    }
}

/** Nothing to show anywhere: explain how to enable or configure sources. */
@Composable
private fun EmptyHome(hasCatalogSources: Boolean, onOpenSettings: () -> Unit) {
    val settingsFocus = remember { FocusRequester() }
    FullScreenMessage(
        title = "Rien à afficher pour l’instant",
        message = if (hasCatalogSources) {
            "Aucune source n’a renvoyé de contenu. Vérifiez votre connexion, puis activez ou configurez " +
                "des sources dans Réglages › Sources."
        } else {
            "Aucune source de catalogue n’est activée. Ouvrez Réglages › Sources pour activer et configurer " +
                "vos sources (TMDB, Internet Archive, votre serveur Jellyfin…)."
        },
        primaryLabel = "Ouvrir les réglages",
        onPrimary = onOpenSettings,
        primaryFocus = settingsFocus,
    )
    LaunchedEffect(Unit) { settingsFocus.requestFocusSafely() }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    focus: FocusMemory,
    viewModel: HomeViewModel,
    onOpenDetails: (String) -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onSeeAll: (CatalogSection, String) -> Unit,
) {
    val hero = state.hero
    LaunchedEffect(hero != null) { if (hero != null) focus.restore() }

    Box(modifier = Modifier.fillMaxSize()) {
        HeroBackdrop(hero?.media)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
        ) {
            item(key = "hero") {
                if (hero != null) {
                    HeroBanner(
                        hero = hero,
                        focus = focus,
                        onPlay = { viewModel.open(hero.media) { onPlay(hero.playAction.target) } },
                        onDetails = { viewModel.open(hero.media) { onOpenDetails(hero.media.id) } },
                    )
                }
            }
            continueWatchingRow(state.continueWatching, focus, viewModel, onPlay)
            state.catalogRows.forEach { row ->
                catalogRow(row, focus, viewModel, onOpenDetails, onSeeAll)
            }
            mediaRow(
                key = "favorites",
                title = "Favoris",
                state = state.favorites,
                focus = focus,
                viewModel = viewModel,
                onOpenDetails = onOpenDetails,
            )
        }
    }
}

/** Full-width artwork of the hero title, faded into the background. */
@Composable
private fun HeroBackdrop(media: Media?) {
    Crossfade(targetState = media, label = "hero-backdrop") { current ->
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(HERO_HEIGHT),
        ) {
            if (current != null && backdropUrls(current).isNotEmpty()) {
                FallbackImage(
                    urls = backdropUrls(current),
                    contentDescription = null,
                    fallbackLabel = "",
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.horizontalGradient(0f to DarkFlixBackground, 0.65f to DarkFlixBackground.copy(alpha = 0.2f))),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(0.45f to DarkFlixBackground.copy(alpha = 0f), 1f to DarkFlixBackground)),
            )
        }
    }
}

@Composable
private fun HeroBanner(
    hero: HeroItem,
    focus: FocusMemory,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
) {
    val media = hero.media
    Column(
        modifier = Modifier
            // Width in dp, not an end margin: a fixed 640 dp margin left only ~190 dp on a 960 dp wide
            // (1080p at xhdpi) screen, which squeezed the synopsis and cut the "Détails" button.
            .widthIn(max = HERO_TEXT_MAX_WIDTH)
            .height(HERO_CONTENT_HEIGHT)
            .padding(start = DarkFlixSpacing.ScreenHorizontal, top = 64.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = media.title,
            style = MaterialTheme.typography.displayLarge,
            color = DarkFlixTextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = MediaFormat.metadataLine(media)
        if (meta.isNotBlank()) {
            Text(text = meta, style = MaterialTheme.typography.labelLarge, color = DarkFlixTextSecondary, maxLines = 1)
        }
        if (media.synopsis.isNotBlank()) {
            Text(
                text = media.synopsis,
                style = MaterialTheme.typography.bodyLarge,
                color = DarkFlixTextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val action = hero.playAction
            DarkFlixButton(
                text = if (action.isResume) "Reprendre" else "Lecture",
                onClick = onPlay,
                icon = Icons.Filled.PlayArrow,
                style = DarkFlixButtonStyle.Primary,
                modifier = Modifier.focusMemory(focus, HERO_PLAY_KEY, isDefault = true),
            )
            DarkFlixButton(
                text = "Détails",
                onClick = onDetails,
                icon = Icons.Filled.Info,
                modifier = Modifier.focusMemory(focus, "hero-details"),
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.continueWatchingRow(
    state: UiState<List<ContinueWatchingItem>>,
    focus: FocusMemory,
    viewModel: HomeViewModel,
    onPlay: (PlayTarget) -> Unit,
) {
    val items = (state as? UiState.Content)?.data ?: return
    item(key = "continue") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionHeader("Continuer à regarder")
            LazyRow(
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ItemGap),
            ) {
                items(items, key = { it.media.id }) { item ->
                    ContinueWatchingCard(
                        media = item.media,
                        progress = item.progress,
                        onClick = {
                            val target = resolvePlayAction(item.media, listOf(item.progress)).target
                            viewModel.open(item.media) { onPlay(target) }
                        },
                        onFocused = { viewModel.onItemFocused(item.media, item.progress) },
                        modifier = Modifier.focusMemory(focus, "continue:${item.media.id}"),
                    )
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.catalogRow(
    row: CatalogRowUi,
    focus: FocusMemory,
    viewModel: HomeViewModel,
    onOpenDetails: (String) -> Unit,
    onSeeAll: (CatalogSection, String) -> Unit,
) {
    mediaRow(
        key = "row:${row.section.name}",
        title = row.title,
        state = row.state,
        focus = focus,
        viewModel = viewModel,
        onOpenDetails = onOpenDetails,
        onRetry = { viewModel.retry(row.section) },
        onSeeAll = { onSeeAll(row.section, row.title) },
    )
}

/** A poster row with its skeleton, its inline error, and nothing at all when empty. */
private fun androidx.compose.foundation.lazy.LazyListScope.mediaRow(
    key: String,
    title: String,
    state: UiState<List<Media>>,
    focus: FocusMemory,
    viewModel: HomeViewModel,
    onOpenDetails: (String) -> Unit,
    onRetry: (() -> Unit)? = null,
    onSeeAll: (() -> Unit)? = null,
) {
    if (state is UiState.Empty) return
    item(key = key) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionHeader(title)
            when (state) {
                UiState.Loading -> RowSkeleton(modifier = Modifier.padding(vertical = 8.dp))
                is UiState.Error -> if (onRetry != null) {
                    InlineError(message = state.message, onRetry = onRetry)
                } else {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DarkFlixTextSecondary,
                        modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
                    )
                }
                is UiState.Content -> LazyRow(
                    modifier = Modifier.focusRestorer(),
                    contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ItemGap),
                ) {
                    items(state.data, key = { it.id }) { media ->
                        MediaPosterCard(
                            media = media,
                            onClick = { viewModel.open(media) { onOpenDetails(media.id) } },
                            onFocused = { viewModel.onItemFocused(media) },
                            modifier = Modifier.focusMemory(focus, "$key:${media.id}"),
                        )
                    }
                    if (onSeeAll != null) {
                        item(key = "see-all") {
                            SeeAllCard(onClick = onSeeAll, modifier = Modifier.focusMemory(focus, "$key:see-all"))
                        }
                    }
                }
                UiState.Empty -> Unit
            }
        }
    }
}

private const val HERO_PLAY_KEY = "hero-play"
private val HERO_HEIGHT = 520.dp
private val HERO_CONTENT_HEIGHT = 380.dp
/** Text column of the hero banner: wide enough for the synopsis and both buttons, narrow enough to show the backdrop. */
private val HERO_TEXT_MAX_WIDTH = 560.dp
