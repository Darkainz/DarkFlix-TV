package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.badgeLabel
import com.darkflix.tv.ui.components.episodeThumbnailUrls
import com.darkflix.tv.ui.components.isPlayableDirectly
import com.darkflix.tv.ui.components.progressFor
import com.darkflix.tv.ui.details.DetailsViewModel
import com.darkflix.tv.ui.episodes.EpisodesViewModel
import com.darkflix.tv.ui.episodes.episodeTitle
import com.darkflix.tv.ui.episodes.seasonLabel
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist

@Composable
private fun ScrollingPage(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), content = content)
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) =
    PillButton(AppStrings.get(Texts.back), onClick, icon = Icons.AutoMirrored.Filled.ArrowBack)

@Composable
fun DetailsScreen(container: DesktopContainer, navigator: Navigator, entry: Entry, mediaId: String) {
    val viewModel = entryViewModel(entry) { DetailsViewModel(mediaId, container.providerManager, container.library) }
    val state by viewModel.uiState.collectAsState()
    when (val media = state.media) {
        UiState.Loading -> Loading(AppStrings.get(Texts.details_loading))
        UiState.Empty -> Message(AppStrings.get(Texts.details_no_info), action = AppStrings.get(Texts.back), onAction = navigator::back)
        is UiState.Error -> Message(
            AppStrings.get(Texts.details_unavailable), media.message,
            action = AppStrings.get(Texts.retry), onAction = viewModel::reload,
        )
        is UiState.Content -> ScrollingPage {
            val title = media.data
            item(key = "header") {
                Backdrop(title, Modifier.heightIn(min = 420.dp)) {
                    BackButton(navigator::back)
                    Text("— " + title.badgeLabel.uppercase(), style = EyebrowStyle, color = Ember, modifier = Modifier.padding(top = 80.dp))
                    Text(title.title, style = MaterialTheme.typography.displayMedium, color = Bone, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(MediaFormat.metadataLine(title), style = MaterialTheme.typography.labelLarge, color = BoneSoft)
                }
            }
            item(key = "body") {
                Column(Modifier.padding(horizontal = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (title.synopsis.isNotBlank()) {
                        ExpandableText(title.synopsis, MaterialTheme.typography.bodyLarge, BoneSoft, collapsedLines = 4, Modifier.width(620.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.playAction?.let { action ->
                            PillButton(action.label, { navigator.play(action.target) }, primary = true, icon = Icons.Filled.PlayArrow)
                        }
                        if (!title.isPlayableDirectly) {
                            PillButton(
                                AppStrings.get(Texts.episodes), { navigator.push(Route.Episodes(mediaId, null)) },
                                icon = Icons.AutoMirrored.Filled.List,
                            )
                        }
                        PillButton(
                            AppStrings.get(if (state.isFavorite) Texts.in_my_list else Texts.my_list),
                            viewModel::toggleFavorite,
                            icon = if (state.isFavorite) Icons.Filled.Check else Icons.Filled.Add,
                        )
                    }
                    if (state.refreshing) Loading(AppStrings.get(Texts.details_updating))
                    state.metadataNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Mist) }
                }
            }
            if (title.cast.isNotEmpty()) {
                item(key = "cast") {
                    Column(Modifier.padding(horizontal = 28.dp)) {
                        SectionTitle(AppStrings.get(Texts.details_cast))
                        ScrollingRow(title.cast.distinctBy { it.name + it.role }, key = { it.name + it.role }) { person ->
                            Column(Modifier.width(120.dp)) {
                                RemoteImage(
                                    listOfNotNull(person.photoUrl), person.name,
                                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)), fallback = person.name,
                                )
                                Text(person.name, style = MaterialTheme.typography.labelMedium, color = Bone, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(person.role.orEmpty(), style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            item(key = "sources") {
                if (state.sourceNames.isNotEmpty()) {
                    Text(
                        AppStrings.get(Texts.details_sources_label) + " " + state.sourceNames.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = Mist, modifier = Modifier.padding(28.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun EpisodesScreen(
    container: DesktopContainer,
    entry: Entry,
    mediaId: String,
    seasonId: String?,
    onBack: () -> Unit,
    onPlay: (seasonId: String?, episodeId: String) -> Unit,
) {
    val viewModel = entryViewModel(entry) { EpisodesViewModel(mediaId, seasonId, container.providerManager, container.library) }
    val state by viewModel.uiState.collectAsState()
    when (val media = state.media) {
        UiState.Loading -> Loading(AppStrings.get(Texts.episodes_loading))
        UiState.Empty -> Message(
            AppStrings.get(Texts.episodes_no_season), AppStrings.get(Texts.episodes_no_season_message),
            action = AppStrings.get(Texts.back), onAction = onBack,
        )
        is UiState.Error -> Message(
            AppStrings.get(Texts.episodes_unavailable), media.message,
            action = AppStrings.get(Texts.retry), onAction = viewModel::reload,
        )
        is UiState.Content -> ScrollingPage {
            item(key = "header") {
                Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BackButton(onBack)
                    Text(media.data.title, style = MaterialTheme.typography.headlineLarge, color = Bone)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.seasons.forEach {
                            PillButton(seasonLabel(it), { viewModel.selectSeason(it.id) }, selected = it.id == state.selectedSeasonId)
                        }
                    }
                }
            }
            when (val episodes = state.selectedEpisodes) {
                is UiState.Content -> items(episodes.data, key = { it.id }, contentType = { "episode" }) { episode ->
                    val progress = progressFor(episode, state.selectedSeason, state.progress)
                    EpisodeRow(
                        episode,
                        thumbnails = episodeThumbnailUrls(episode, state.selectedSeason, media.data),
                        fraction = progress?.fraction,
                        watched = progress?.completed == true,
                        onClick = { onPlay(state.selectedSeasonId, episode.id) },
                    )
                }
                else -> item(key = "state") {
                    Box(Modifier.padding(horizontal = 28.dp)) {
                        StateContent(episodes, empty = AppStrings.get(Texts.season_no_episodes), onRetry = viewModel::retrySeason) {}
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: Episode, thumbnails: List<String>, fraction: Float?, watched: Boolean, onClick: () -> Unit) {
    Pressable(onClick, Modifier.padding(horizontal = 28.dp, vertical = 5.dp).fillMaxWidth()) { active ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (active) Glass15 else Glass08).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.width(180.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp))) {
                RemoteImage(thumbnails, null, Modifier.fillMaxSize())
                if (fraction != null && !watched) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Glass15)) {
                        Box(Modifier.fillMaxWidth(fraction).padding(vertical = 2.dp).background(Ember))
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(episodeTitle(episode), style = MaterialTheme.typography.titleMedium, color = Bone)
                val facts = listOfNotNull(
                    MediaFormat.runtime(episode.durationMinutes),
                    if (watched) AppStrings.get(Texts.episode_watched) else null,
                    if (!watched && fraction != null) AppStrings.get(Texts.episode_in_progress) else null,
                )
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Ember)
                ExpandableText(episode.summary, MaterialTheme.typography.bodyMedium, Mist, collapsedLines = 3)
            }
        }
    }
}
