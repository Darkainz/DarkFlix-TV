package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.backdropUrls
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.home.CatalogRowUi
import com.darkflix.tv.ui.home.HeroItem
import com.darkflix.tv.ui.home.HomeViewModel
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void

@Composable
fun HomeScreen(container: DesktopContainer, navigator: Navigator, entry: Entry) {
    val viewModel = entryViewModel(entry) {
        HomeViewModel(container.providerManager, container.library, container.providerSettings.changes)
    }
    val state by viewModel.uiState.collectAsState()
    val open = { media: Media -> viewModel.open(media) { navigator.push(Route.Details(media.id)) } }

    if (state.isEverythingEmpty) {
        Message(
            title = AppStrings.get(Texts.home_empty_title),
            message = AppStrings.get(if (state.hasCatalogSources) Texts.home_empty_no_content else Texts.home_empty_no_sources),
            action = AppStrings.get(Texts.open_settings),
            onAction = { navigator.switchTo(Route.Settings) },
        )
        return
    }

    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
            val hero = state.hero
            if (hero != null) {
                item(key = "hero", contentType = "hero") {
                    Hero(
                        hero = hero,
                        favorite = state.favorites.dataOrNull?.any { it.id == hero.media.id } == true,
                        viewModel = viewModel,
                        onDetails = { open(hero.media) },
                    )
                }
            } else if (state.isLoading) {
                // Same key and height as the hero, which takes its place without moving the rows.
                item(key = "hero", contentType = "hero") { HeroPlaceholder() }
            }
            val continuing = state.continueWatching.dataOrNull
            if (!continuing.isNullOrEmpty()) {
                item(key = "continue", contentType = "posters") {
                    HomeRow(AppStrings.get(Texts.library_tab_continue)) {
                        ScrollingRow(continuing, key = { it.media.id }) { item ->
                            PosterCard(
                                item.media, { open(item.media) }, Modifier.width(CARD_WIDTH),
                                progress = item.progress.fraction, caption = MediaFormat.progressLabel(item.progress),
                            )
                        }
                    }
                }
            }
            // Before the first state arrives, the rows to come are already there, loading.
            val rows = state.catalogRows.ifEmpty {
                HomeViewModel.HOME_SECTIONS.map { CatalogRowUi(it, HomeViewModel.sectionTitle(it), UiState.Loading) }
            }
            items(rows.filter { it.state != UiState.Empty }, key = { it.section.name }, contentType = { "posters" }) { row ->
                HomeRow(row.title, onSeeAll = { navigator.push(Route.Browse(row.section)) }) {
                    StateContent(row.state, empty = "", onRetry = { viewModel.retry(row.section) }, loading = { RowPlaceholder() }) { items ->
                        ScrollingRow(items, key = { it.id }) { PosterCard(it, { open(it) }, Modifier.width(CARD_WIDTH)) }
                    }
                }
            }
            val favorites = state.favorites.dataOrNull
            if (!favorites.isNullOrEmpty()) {
                item(key = "favorites", contentType = "posters") {
                    HomeRow(AppStrings.get(Texts.favorites)) {
                        ScrollingRow(favorites, key = { it.id }) { PosterCard(it, { open(it) }, Modifier.width(CARD_WIDTH)) }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun HomeRow(title: String, onSeeAll: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SectionTitle(title)
            if (onSeeAll != null) PillButton(AppStrings.get(Texts.see_all), onSeeAll)
        }
        content()
    }
}

@Composable
private fun Hero(hero: HeroItem, favorite: Boolean, viewModel: HomeViewModel, onDetails: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // It moves to the next featured title on its own, except while the mouse is on it.
    LaunchedEffect(hovered) { viewModel.setHeroRotationActive(!hovered) }
    DisposableEffect(viewModel) { onDispose { viewModel.setHeroRotationActive(false) } }
    Backdrop(hero.media, Modifier.hoverable(interaction).height(HERO_HEIGHT)) {
        Text(AppStrings.get(Texts.home_featured), style = EyebrowStyle, color = Ember)
        Text(hero.media.title, style = MaterialTheme.typography.displayMedium, color = Bone, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(MediaFormat.metadataLine(hero.media), style = MaterialTheme.typography.labelLarge, color = BoneSoft)
        Text(hero.media.synopsis, style = MaterialTheme.typography.bodyLarge, color = BoneSoft, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(AppStrings.get(Texts.details), onDetails, primary = true, icon = Icons.Filled.Info)
            PillButton(
                AppStrings.get(if (favorite) Texts.in_my_list else Texts.my_list),
                { viewModel.open(hero.media) { viewModel.toggleFavorite(hero.media) } },
                icon = if (favorite) Icons.Filled.Check else Icons.Filled.Add,
            )
        }
    }
}

private val HERO_HEIGHT = 380.dp

@Composable
private fun HeroPlaceholder() {
    Box(Modifier.fillMaxWidth().height(HERO_HEIGHT).background(Umbra), contentAlignment = Alignment.BottomStart) {
        Loading(AppStrings.get(Texts.home_loading))
    }
}

/** The wide picture of a title, darkened towards the text laid over its lower left. */
@Composable
fun Backdrop(media: Media, modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth()) {
        RemoteImage(backdropUrls(media), null, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Void, Void.copy(alpha = 0.75f), Color.Transparent))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Void))))
        Column(
            Modifier.align(Alignment.BottomStart).padding(28.dp).widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}
