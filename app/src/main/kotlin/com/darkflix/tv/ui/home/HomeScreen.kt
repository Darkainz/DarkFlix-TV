package com.darkflix.tv.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.CatalogRow
import com.darkflix.tv.ui.components.AnimePosterCard
import com.darkflix.tv.ui.components.RailDestination
import com.darkflix.tv.ui.components.StylizedPosterArtwork
import com.darkflix.tv.ui.components.TvNavigationRail
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceVariant
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

@Composable
fun HomeScreen(
    rows: List<CatalogRow>,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMyList: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenCatalog: () -> Unit = {},
    onAnimeSelected: (String) -> Unit,
) {
    val defaultAnime = remember(rows) { rows.firstOrNull()?.items?.firstOrNull() }
    val heroAnime = remember(defaultAnime) { mutableStateOf(defaultAnime) }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        TvNavigationRail(
            selected = RailDestination.HOME,
            onSelectHome = {},
            onSelectSearch = onOpenSearch,
            onSelectSettings = onOpenSettings,
            onSelectCatalog = onOpenCatalog,
            onSelectList = onOpenMyList,
            onSelectHistory = onOpenHistory,
        )

        Column(modifier = Modifier.fillMaxSize()) {
            HomeTopBar(onOpenSearch = onOpenSearch)

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "hero") {
                    heroAnime.value?.let { featured ->
                        HeroBanner(
                            anime = featured,
                            onOpenDetails = { onAnimeSelected(featured.id) },
                        )
                    }
                }

                if (rows.isEmpty()) {
                    item(key = "empty-catalog") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 56.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Votre catalogue est vide",
                                style = MaterialTheme.typography.headlineSmall,
                                color = DarkFlixTextPrimary,
                            )
                            Text(
                                text = "Recherchez un anime pour afficher les fiches et les saisons disponibles.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = DarkFlixTextSecondary,
                            )
                        }
                    }
                } else {
                    items(rows, key = { it.id }) { row ->
                        CatalogShelf(
                            title = row.title,
                            items = row.items,
                            onAnimeSelected = onAnimeSelected,
                            onFocused = { anime ->
                                if (row.id == "row-featured") heroAnime.value = anime
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeTopBar(onOpenSearch: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            onClick = onOpenSearch,
            modifier = Modifier
                .width(520.dp)
                .height(48.dp),
            shape = CardDefaults.shape(shape = RoundedCornerShape(10.dp)),
            colors = CardDefaults.colors(
                containerColor = DarkFlixSurface,
                focusedContainerColor = DarkFlixSurfaceVariant,
            ),
            border = CardDefaults.border(
                focusedBorder = Border(
                    border = BorderStroke(2.dp, DarkFlixFocusBorder),
                    shape = RoundedCornerShape(10.dp),
                ),
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = DarkFlixTextSecondary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = "Rechercher un anime",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkFlixTextMuted,
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Card(
            onClick = {},
            modifier = Modifier.size(44.dp),
            shape = CardDefaults.shape(shape = CircleShape),
            colors = CardDefaults.colors(
                containerColor = DarkFlixSurface,
                focusedContainerColor = DarkFlixSurfaceVariant,
            ),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Notifications,
                    contentDescription = "Notifications",
                    tint = DarkFlixTextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Card(
            onClick = onOpenSearch,
            modifier = Modifier.size(44.dp),
            shape = CardDefaults.shape(shape = CircleShape),
            colors = CardDefaults.colors(
                containerColor = DarkFlixPrimary,
                focusedContainerColor = DarkFlixFocusBorder,
            ),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "K",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun HeroBanner(
    anime: Media,
    onOpenDetails: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(560.dp)
                        .background(DarkFlixSurface)
                        .padding(start = 28.dp, end = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "À la une",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(DarkFlixPrimary)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                        Text(
                            text = anime.title,
                            style = MaterialTheme.typography.displaySmall,
                            color = DarkFlixTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = anime.synopsis,
                            style = MaterialTheme.typography.bodyLarge,
                            color = DarkFlixTextSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Clip,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Card(
                                onClick = onOpenDetails,
                                modifier = Modifier
                                    .width(150.dp)
                                    .height(44.dp),
                                shape = CardDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                colors = CardDefaults.colors(
                                    containerColor = DarkFlixPrimary,
                                    focusedContainerColor = DarkFlixFocusBorder,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = "Regarder",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                    )
                                }
                            }
                            Card(
                                onClick = {},
                                modifier = Modifier
                                    .width(150.dp)
                                    .height(44.dp),
                                shape = CardDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                colors = CardDefaults.colors(
                                    containerColor = DarkFlixSurfaceVariant,
                                    focusedContainerColor = DarkFlixPrimaryContainer,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = null,
                                        tint = DarkFlixTextPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = "Ma liste",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = DarkFlixTextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
                        .border(
                            width = 1.dp,
                            color = DarkFlixPrimary.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp),
                        ),
                ) {
                    StylizedPosterArtwork(
                        anime = anime,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogShelf(
    title: String,
    items: List<Media>,
    onAnimeSelected: (String) -> Unit,
    onFocused: (Media) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(DarkFlixPrimary),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = DarkFlixTextPrimary,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "Voir tout",
                style = MaterialTheme.typography.bodyMedium,
                color = DarkFlixTextMuted,
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
        ) {
            items(items, key = { it.id }) { anime ->
                AnimePosterCard(
                    anime = anime,
                    onClick = { onAnimeSelected(anime.id) },
                    onFocused = { onFocused(anime) },
                )
            }
        }
    }
}
