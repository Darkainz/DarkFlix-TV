package com.darkflix.tv.ui.home

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.data.library.ContinueWatchingItem
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.ui.components.ContinueWatchingCard
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.Eclipse
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FullScreenMessage
import com.darkflix.tv.ui.components.InlineError
import com.darkflix.tv.ui.components.LocalHomeListState
import com.darkflix.tv.ui.components.LocalHomeTopBarContent
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.MediaPosterCard
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.components.RowSkeleton
import com.darkflix.tv.ui.components.SeeAllCard
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.alignToViewportTop
import com.darkflix.tv.ui.components.backdropUrls
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.components.resolvePlayAction
import com.darkflix.tv.ui.components.badgeLabel
import com.darkflix.tv.ui.theme.Corona
import com.darkflix.tv.ui.theme.DarkFlixEyebrowStyle
import com.darkflix.tv.ui.theme.Void
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Dusk
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist

/**
 * Home: the hero follows the focused title in its featured rows, then stored progress and catalog
 * shelves. Every row loads on its own and hides itself when empty.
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
    val topBarContent = LocalHomeTopBarContent.current

    when {
        state.isEverythingEmpty -> Box(Modifier.fillMaxSize()) {
            EmptyHome(hasCatalogSources = state.hasCatalogSources, onOpenSettings = onOpenSettings)
            topBarContent?.invoke()
        }
        state.hero == null && state.isLoading -> Box(Modifier.fillMaxSize()) {
            LoadingScreen(stringResource(R.string.home_loading))
            topBarContent?.invoke()
        }
        else -> HomeContent(
            state = state,
            focus = focus,
            topBarContent = topBarContent,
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
        title = stringResource(R.string.home_empty_title),
        message = stringResource(if (hasCatalogSources) R.string.home_empty_no_content else R.string.home_empty_no_sources),
        primaryLabel = stringResource(R.string.open_settings),
        onPrimary = onOpenSettings,
        primaryFocus = settingsFocus,
    )
    LaunchedEffect(Unit) { settingsFocus.requestFocusSafely() }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    focus: FocusMemory,
    topBarContent: (@Composable () -> Unit)?,
    viewModel: HomeViewModel,
    onOpenDetails: (String) -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onSeeAll: (CatalogSection, String) -> Unit,
) {
    val hero = state.hero
    LaunchedEffect(hero != null) { if (hero != null) focus.restore() }

    val heroRows = state.featuredRows.map { row -> row.map { it.media } }
    val heroPage = hero?.media?.let { media ->
        heroRows.indexOfFirst { row -> row.any { it.id == media.id } }.takeIf { it >= 0 }
    }
    val favoriteIds = state.favorites.dataOrNull.orEmpty().mapTo(mutableSetOf()) { it.id }

    val listState = LocalHomeListState.current ?: rememberLazyListState()
    val rotation = rememberHeroAutoRotation(viewModel, listState)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val heroHeight = if (LocalFormFactor.current == FormFactor.PHONE) maxHeight * 0.42f else maxHeight * 0.6f
        val topBarHeight = DarkFlixSpacing.TopBarTop + DarkFlixSpacing.TopBarHeight
        val viewportHeightPx = with(LocalDensity.current) { maxHeight.toPx() }

        val favoritesTitle = stringResource(R.string.favorites)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { rotation.listHasFocus = it.hasFocus },
            contentPadding = PaddingValues(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
        ) {
            item(key = "hero", contentType = "hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = heroHeight + topBarHeight)
                        .alignToViewportTop(viewportHeightPx)
                        .onFocusChanged { rotation.heroHasFocus = it.hasFocus }
                        .onPreviewKeyEvent { event ->
                            // Any remote key while focus is in the banner (or the top bar above it) holds the title.
                            if (event.type == KeyEventType.KeyDown) viewModel.onHeroInteraction()
                            false
                        },
                ) {
                    DisposableEffect(Unit) { onDispose { rotation.heroHasFocus = false } }
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .padding(top = topBarHeight),
                    ) {
                        HeroBackdrop(hero?.media, Modifier.fillMaxSize())
                    }
                    Column {
                        topBarContent?.invoke()
                        if (hero != null) {
                            HeroBanner(
                                hero = hero,
                                focus = focus,
                                minHeight = heroHeight,
                                pageIndex = heroPage,
                                pageCount = heroRows.size,
                                isFavorite = hero.media.id in favoriteIds,
                                onPlay = { viewModel.open(hero.media) { onPlay(hero.playAction.target) } },
                                onToggleFavorite = { viewModel.toggleFavorite(hero.media) },
                                onDetails = { viewModel.open(hero.media) { onOpenDetails(hero.media.id) } },
                            )
                        }
                    }
                }
            }
            continueWatchingRow(state.continueWatching, focus, viewModel, onPlay)
            val heroSections = state.catalogRows
                .filter { it.state is UiState.Content }
                .take(HomeUiState.FEATURED_CATALOG_ROWS)
                .mapTo(mutableSetOf()) { it.section }
            state.catalogRows.forEach { row ->
                catalogRow(
                    row = row,
                    focus = focus,
                    viewModel = viewModel,
                    onOpenDetails = onOpenDetails,
                    onSeeAll = onSeeAll,
                    updatesHero = row.section in heroSections,
                )
            }
            mediaRow(
                key = "favorites",
                title = favoritesTitle,
                state = state.favorites,
                focus = focus,
                viewModel = viewModel,
                onOpenDetails = onOpenDetails,
                updatesHero = false,
            )
        }
    }
}

/** Focus facts the screen reports so the hero knows when it may change title on its own. */
private class HeroAutoRotationState {
    var heroHasFocus by mutableStateOf(false)
    var listHasFocus by mutableStateOf(false)
}

/**
 * Turns the hero's automatic rotation on only while the home screen is resumed (not behind another
 * screen, not in the background), the hero is scrolled into view and the user is not browsing the
 * rows below, where the hero follows the focused card instead. Rotation only swaps the shown title,
 * it never requests focus.
 */
@Composable
private fun rememberHeroAutoRotation(viewModel: HomeViewModel, listState: LazyListState): HeroAutoRotationState {
    val rotation = remember { HeroAutoRotationState() }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val heroOnScreen by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    val browsingRows = rotation.listHasFocus && !rotation.heroHasFocus
    val active = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && heroOnScreen && !browsingRows
    LaunchedEffect(active) { viewModel.setHeroRotationActive(active) }
    DisposableEffect(viewModel) { onDispose { viewModel.setHeroRotationActive(false) } }
    return rotation
}

/** Full-width artwork of the hero title, faded into the background. */
@Composable
private fun HeroBackdrop(media: Media?, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        if (media != null && backdropUrls(media).isNotEmpty()) {
            FallbackImage(
                urls = backdropUrls(media),
                contentDescription = null,
                fallbackLabel = "",
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Void, Dusk))),
            )
            Eclipse(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 80.dp)
                    .size(180.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Void,
                        0.35f to Void,
                        1f to Void.copy(alpha = 0f),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.45f to Void.copy(alpha = 0f), 1f to Void)),
        )
    }
}

/**
 * Text and buttons of the hero. [minHeight] is its share of the screen: on a short one (a phone in
 * landscape) the banner grows to its content instead of squeezing the synopsis and the buttons away.
 */
@Composable
internal fun HeroBanner(
    hero: HeroItem,
    focus: FocusMemory,
    minHeight: Dp,
    pageIndex: Int?,
    pageCount: Int,
    isFavorite: Boolean,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDetails: () -> Unit,
) {
    val media = hero.media
    val typeAndGenres = listOfNotNull(
        media.badgeLabel,
        media.genres.take(3).joinToString(", ").takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    val rating = MediaFormat.rating(media.rating)
    val duration = when {
        media.seasons.isNotEmpty() -> pluralStringResource(R.plurals.season_count, media.seasons.size, media.seasons.size)
        else -> MediaFormat.runtime(media.runtimeMinutes)
    }
    val metadata = listOfNotNull(media.releaseYear?.toString(), duration).joinToString(" · ")
    val phone = LocalFormFactor.current == FormFactor.PHONE

    Box(modifier = Modifier.fillMaxWidth().heightIn(min = minHeight)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .widthIn(max = HERO_TEXT_MAX_WIDTH)
                .heightIn(min = minHeight)
                .padding(
                    start = DarkFlixSpacing.ScreenHorizontal,
                    end = if (phone) DarkFlixSpacing.ScreenHorizontal else 0.dp,
                    // A short screen needs every dp for the buttons to stay above the bottom bar.
                    top = if (minHeight < HERO_SHORT_HEIGHT) HERO_CONTENT_TOP_SHORT else HERO_CONTENT_TOP,
                ),
            verticalArrangement = Arrangement.spacedBy(HERO_CONTENT_GAP),
        ) {
            Text(
                text = stringResource(R.string.home_featured),
                style = DarkFlixEyebrowStyle,
                color = Ember,
                maxLines = 1,
            )
            if (typeAndGenres.isNotBlank()) {
                Text(
                    text = typeAndGenres,
                    style = MaterialTheme.typography.bodySmall,
                    color = Mist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = media.title.uppercase(),
                style = if (phone) {
                    MaterialTheme.typography.displayLarge.copy(fontSize = 34.sp, lineHeight = 36.sp)
                } else {
                    MaterialTheme.typography.displayLarge
                },
                color = Bone,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (rating != null || metadata.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (rating != null) {
                        Text(text = rating, style = MaterialTheme.typography.labelLarge, color = Corona, maxLines = 1)
                    }
                    if (metadata.isNotBlank()) {
                        Text(text = metadata, style = MaterialTheme.typography.labelLarge, color = BoneSoft, maxLines = 1)
                    }
                }
            }
            if (media.synopsis.isNotBlank()) {
                Text(
                    text = media.synopsis,
                    style = MaterialTheme.typography.bodyLarge,
                    color = BoneSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val action = hero.playAction
                DarkFlixButton(
                    text = stringResource(if (action.isResume) R.string.play_resume else R.string.play_start),
                    onClick = onPlay,
                    icon = Icons.Filled.PlayArrow,
                    style = DarkFlixButtonStyle.Primary,
                    modifier = Modifier.focusMemory(focus, HERO_PLAY_KEY, isDefault = true),
                )
                DarkFlixButton(
                    text = if (phone) "" else stringResource(if (isFavorite) R.string.in_my_list else R.string.add_to_my_list),
                    onClick = onToggleFavorite,
                    icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    modifier = Modifier.focusMemory(focus, "hero-favorite"),
                )
                DarkFlixButton(
                    text = if (phone) "" else stringResource(R.string.details),
                    onClick = onDetails,
                    icon = Icons.Filled.Info,
                    modifier = Modifier.focusMemory(focus, "hero-details"),
                )
            }
        }
        if (pageIndex != null && pageCount > 0) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = DarkFlixSpacing.ScreenHorizontal, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                repeat(pageCount) { index ->
                    Box(
                        modifier = Modifier
                            .size(width = 18.dp, height = 3.dp)
                            .clip(CircleShape)
                            .background(if (index == pageIndex) Ember else Glass15),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.headlineMedium,
        color = Bone,
        modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun androidx.compose.foundation.lazy.LazyListScope.continueWatchingRow(
    state: UiState<List<ContinueWatchingItem>>,
    focus: FocusMemory,
    viewModel: HomeViewModel,
    onPlay: (PlayTarget) -> Unit,
) {
    val items = (state as? UiState.Content)?.data ?: return
    if (items.isEmpty()) return
    item(key = "continue", contentType = "row") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeSectionHeader(stringResource(R.string.play_resume))
            LazyRow(
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            ) {
                items(items, key = { it.media.id }, contentType = { "continue-card" }) { item ->
                    ContinueWatchingCard(
                        media = item.media,
                        progress = item.progress,
                        onClick = {
                            val target = resolvePlayAction(item.media, listOf(item.progress)).target
                            viewModel.open(item.media) { onPlay(target) }
                        },
                        onFocused = { viewModel.onItemFocused(item.media) },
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
    updatesHero: Boolean,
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
        updatesHero = updatesHero,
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
    updatesHero: Boolean = true,
) {
    if (state is UiState.Empty) return
    item(key = key, contentType = "row") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeSectionHeader(title)
            when (state) {
                UiState.Loading -> RowSkeleton(modifier = Modifier.padding(vertical = 8.dp))
                is UiState.Error -> if (onRetry != null) {
                    InlineError(message = state.message, onRetry = onRetry)
                } else {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = BoneSoft,
                        modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
                    )
                }
                is UiState.Content -> LazyRow(
                    modifier = Modifier.focusRestorer(),
                    contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
                ) {
                    items(state.data, key = { it.id }, contentType = { "poster" }) { media ->
                        MediaPosterCard(
                            media = media,
                            onClick = { viewModel.open(media) { onOpenDetails(media.id) } },
                            onFocused = if (updatesHero) ({ viewModel.onItemFocused(media) }) else null,
                            modifier = Modifier.focusMemory(focus, "$key:${media.id}"),
                        )
                    }
                    if (onSeeAll != null) {
                        item(key = "see-all", contentType = "see-all") {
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
private val HERO_CONTENT_TOP = 24.dp
private val HERO_CONTENT_TOP_SHORT = 8.dp
/** Below this share of the screen the banner is on a phone held in landscape. */
private val HERO_SHORT_HEIGHT = 200.dp
private val HERO_CONTENT_GAP = 6.dp
private val HERO_TEXT_MAX_WIDTH = 500.dp
