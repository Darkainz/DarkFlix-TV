package com.liliwatch.tv.ui.search

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.liliwatch.tv.data.search.AnimeCatalogAvailability
import com.liliwatch.tv.data.search.AnimeSearchPhase
import com.liliwatch.tv.data.search.AnimeSearchState
import com.liliwatch.tv.ui.components.AnimePosterCard
import com.liliwatch.tv.ui.components.LiliLoadingIndicator
import com.liliwatch.tv.ui.components.RailDestination
import com.liliwatch.tv.ui.components.TvNavigationRail
import com.liliwatch.tv.ui.components.TvScreenHeader
import com.liliwatch.tv.ui.theme.LiliBackground
import com.liliwatch.tv.ui.theme.LiliFocusBorder
import com.liliwatch.tv.ui.theme.LiliPrimary
import com.liliwatch.tv.ui.theme.LiliPrimaryContainer
import com.liliwatch.tv.ui.theme.LiliSubtleBorder
import com.liliwatch.tv.ui.theme.LiliSurface
import com.liliwatch.tv.ui.theme.LiliSurfaceElevated
import com.liliwatch.tv.ui.theme.LiliTextMuted
import com.liliwatch.tv.ui.theme.LiliTextPrimary
import com.liliwatch.tv.ui.theme.LiliTextSecondary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException

@Composable
fun SearchScreen(
    onOpenHome: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    onAnimeSelected: (String) -> Unit,
    onSearch: (String) -> kotlinx.coroutines.flow.Flow<AnimeSearchState>,
) {
    var query by remember { mutableStateOf("") }
    var isFieldFocused by remember { mutableStateOf(false) }
    var searchState by remember { mutableStateOf(AnimeSearchState(AnimeSearchPhase.IDLE)) }
    var retryAttempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(query, retryAttempt) {
        if (query.trim().length < 2) {
            searchState = AnimeSearchState(AnimeSearchPhase.IDLE)
            return@LaunchedEffect
        }
        searchState = AnimeSearchState(
            phase = AnimeSearchPhase.SEARCHING_KITSU,
            message = "Recherche des titres sur Kitsu…",
        )
        delay(350)
        try {
            onSearch(query.trim()).collect { state ->
                searchState = state
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            searchState = AnimeSearchState(
                phase = AnimeSearchPhase.ERROR,
                message = "La recherche a échoué. Vérifie ta connexion puis réessaie.",
            )
        } catch (_: SerializationException) {
            searchState = AnimeSearchState(
                phase = AnimeSearchPhase.ERROR,
                message = "Les résultats reçus n’ont pas pu être lus. Réessaie.",
            )
        } catch (_: SQLiteException) {
            searchState = AnimeSearchState(
                phase = AnimeSearchPhase.ERROR,
                message = "Le cache local est indisponible. Réessaie dans un instant.",
            )
        }
    }
    val results = searchState.candidates
    val isSearching = searchState.phase == AnimeSearchPhase.SEARCHING_KITSU ||
        searchState.phase == AnimeSearchPhase.VERIFYING_ANIME_SAMA
    val searchFailed = searchState.phase == AnimeSearchPhase.ERROR
    val quickFilters = listOf(
        "Tous" to "",
        "One Piece" to "One Piece",
        "Sci-Fi" to "Sci-Fi",
        "Action" to "Action",
        "Fantasy" to "Fantasy",
        "Mystère" to "Mystère",
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(LiliBackground),
    ) {
        TvNavigationRail(
            selected = RailDestination.SEARCH,
            onSelectHome = onOpenHome,
            onSelectSearch = {},
            onSelectSettings = onOpenSettings,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LiliBackground)
                .padding(horizontal = 36.dp, vertical = 28.dp),
        ) {
            TvScreenHeader(
                title = "Rechercher un anime",
                subtitle = when {
                    searchState.phase == AnimeSearchPhase.SEARCHING_KITSU -> "Identification des titres sur Kitsu…"
                    searchState.phase == AnimeSearchPhase.VERIFYING_ANIME_SAMA -> "Vérification réelle sur Anime-Sama…"
                    searchFailed -> "Recherche indisponible"
                    else -> "Kitsu identifie · Anime-Sama vérifie la disponibilité"
                },
                onBack = onBack,
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(LiliSurface)
                        .border(
                            width = if (isFieldFocused) 2.dp else 1.dp,
                            color = if (isFieldFocused) LiliFocusBorder else LiliSubtleBorder,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = if (isFieldFocused) LiliPrimary else LiliTextMuted,
                        modifier = Modifier.size(22.dp),
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Titre ou genre",
                                style = MaterialTheme.typography.bodyLarge,
                                color = LiliTextMuted,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = LiliTextPrimary),
                            cursorBrush = SolidColor(LiliPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { isFieldFocused = it.isFocused },
                        )
                    }
                }

                if (query.isNotEmpty()) {
                    Button(
                        onClick = { query = "" },
                        shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                        colors = ButtonDefaults.colors(
                            containerColor = LiliSurfaceElevated,
                            contentColor = LiliTextPrimary,
                            focusedContainerColor = LiliPrimaryContainer,
                            focusedContentColor = LiliTextPrimary,
                        ),
                    ) {
                        Text(text = "Effacer", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(quickFilters) { (label, filterValue) ->
                    val active = query.equals(filterValue, ignoreCase = true)
                    Button(
                        onClick = { query = filterValue },
                        shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                        colors = ButtonDefaults.colors(
                            containerColor = if (active) LiliPrimaryContainer else LiliSurfaceElevated,
                            contentColor = LiliTextPrimary,
                            focusedContainerColor = LiliPrimary,
                            focusedContentColor = LiliBackground,
                        ),
                        border = ButtonDefaults.border(
                            focusedBorder = Border(
                                border = BorderStroke(2.dp, LiliFocusBorder),
                                shape = RoundedCornerShape(10.dp),
                            ),
                        ),
                    ) {
                        Text(text = label, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${results.size} résultat${if (results.size > 1) "s" else ""}",
                    style = MaterialTheme.typography.titleMedium,
                    color = LiliTextSecondary,
                )
                if (isSearching) {
                    LiliLoadingIndicator(modifier = Modifier.size(24.dp))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (results.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(LiliSurface)
                        .padding(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSearching) {
                        LiliLoadingIndicator(
                            label = "Recherche en cours…",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (searchFailed) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = searchState.message
                                    ?: "La recherche a échoué. Vérifie ta connexion puis réessaie.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = LiliTextSecondary,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { retryAttempt++ },
                                colors = ButtonDefaults.colors(
                                    containerColor = LiliPrimaryContainer,
                                    contentColor = LiliTextPrimary,
                                    focusedContainerColor = LiliPrimary,
                                    focusedContentColor = LiliBackground,
                                ),
                            ) {
                                Text("Réessayer")
                            }
                        }
                    } else {
                        Text(
                            text = when {
                                query.trim().length < 2 -> "Saisis au moins 2 caractères pour lancer la recherche."
                                else -> searchState.message ?: "Aucun anime confirmé pour \"$query\"."
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = LiliTextSecondary,
                        )
                    }
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    items(results, key = { it.anime.id }) { result ->
                        AnimePosterCard(
                            anime = result.anime,
                            statusLabel = result.availability.displayLabel(),
                            onClick = {
                                if (result.availability == AnimeCatalogAvailability.AVAILABLE) {
                                    onAnimeSelected(result.anime.id)
                                }
                            },
                        )
                    }
                }
            }
            if (searchFailed && results.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = searchState.message.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LiliTextSecondary,
                    )
                    Button(
                        onClick = { retryAttempt++ },
                        colors = ButtonDefaults.colors(
                            containerColor = LiliPrimaryContainer,
                            contentColor = LiliTextPrimary,
                            focusedContainerColor = LiliPrimary,
                            focusedContentColor = LiliBackground,
                        ),
                    ) {
                        Text("Réessayer")
                    }
                }
            }
        }
    }
}

private fun AnimeCatalogAvailability.displayLabel(): String = when (this) {
    AnimeCatalogAvailability.VERIFYING -> "Vérification…"
    AnimeCatalogAvailability.AVAILABLE -> "Disponible"
    AnimeCatalogAvailability.NO_EPISODES -> "Aucun épisode"
    AnimeCatalogAvailability.NOT_FOUND -> "Non trouvé"
    AnimeCatalogAvailability.NOT_VERIFIED -> "À vérifier"
    AnimeCatalogAvailability.CHECK_FAILED -> "Vérification impossible"
}
