package com.darkflix.tv.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.components.AnimePosterCard
import com.darkflix.tv.ui.components.RailDestination
import com.darkflix.tv.ui.components.TvNavigationRail
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

@Composable
fun LibraryScreen(
    title: String,
    destination: RailDestination,
    items: List<Media>,
    onOpenHome: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMyList: () -> Unit,
    onOpenHistory: () -> Unit,
    onAnimeSelected: (String) -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        TvNavigationRail(
            selected = destination,
            onSelectHome = onOpenHome,
            onSelectSearch = onOpenSearch,
            onSelectSettings = onOpenSettings,
            onSelectList = onOpenMyList,
            onSelectHistory = onOpenHistory,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TvScreenHeader(title = title)
            if (items.isEmpty()) {
                Text(
                    text = "Aucun élément enregistré pour le moment",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkFlixTextSecondary,
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp),
                ) {
                    items(items, key = { it.id }) { anime ->
                        AnimePosterCard(
                            anime = anime,
                            onClick = { onAnimeSelected(anime.id) },
                        )
                    }
                }
            }
        }
    }
}
