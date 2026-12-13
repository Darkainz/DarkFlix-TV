package com.darkflix.tv.ui.details

import com.darkflix.tv.ui.components.accentColor
import com.darkflix.tv.ui.components.badgeLabel
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.catalogVersionOption
import com.darkflix.tv.ui.components.GenrePill
import com.darkflix.tv.ui.components.AnimeArtwork
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceElevated
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary
import com.darkflix.tv.data.metadata.KitsuMetadata
import com.darkflix.tv.data.metadata.MetadataProvider
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import java.io.IOException

@Composable
fun DetailsScreen(
    anime: Media?,
    onBack: () -> Unit,
    onSelectSeason: (String) -> Unit,
    metadataProvider: MetadataProvider,
    isFavorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    onViewed: () -> Unit = {},
    onLanguageChanged: (String) -> Unit = {},
    detailsStatus: String? = null,
) {
    val accent = anime?.accentColor ?: DarkFlixPrimary
    var metadata by remember(anime?.id) { mutableStateOf<KitsuMetadata?>(null) }
    var metadataLoading by remember(anime?.id) { mutableStateOf(anime != null) }
    var metadataLoadFailed by remember(anime?.id) { mutableStateOf(false) }
    var seasonContentFilter by remember(anime?.id) { mutableStateOf("Tout") }
    var showFullSynopsis by remember(anime?.id) { mutableStateOf(false) }
    val versionOptions = remember(anime?.availableLanguages, anime?.seasons) {
        (anime?.availableLanguages.orEmpty() + anime?.seasons.orEmpty().map { it.language })
            .mapNotNull(::catalogVersionOption)
            .distinct()
    }
    var selectedVersion by remember(anime?.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(anime?.id) {
        if (anime != null) {
            metadataLoading = true
            metadataLoadFailed = false
            try {
                metadata = metadataProvider.search(anime.title)
                onViewed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                metadata = null
                metadataLoadFailed = true
            } catch (_: SerializationException) {
                metadata = null
                metadataLoadFailed = true
            } finally {
                metadataLoading = false
            }
        }
    }
    val currentVersion = anime?.seasons
        ?.firstOrNull()
        ?.language
        ?.let(::catalogVersionOption)
    LaunchedEffect(anime?.id, versionOptions, currentVersion) {
        selectedVersion = currentVersion?.takeIf { it in versionOptions }
            ?: versionOptions.firstOrNull()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 48.dp, vertical = 28.dp),
        ) {
            TvScreenHeader(
                title = anime?.title ?: "Fiche introuvable",
                subtitle = if (anime != null) {
                    buildList {
                        anime.releaseYear?.let { add(it.toString()) }
                        add("${anime.seasons.size} saison${if (anime.seasons.size > 1) "s" else ""}")
                        add("${anime.seasons.sumOf { it.episodes.size }} épisodes")
                    }.joinToString(" · ")
                } else {
                    null
                },
                onBack = onBack,
            )

            Spacer(modifier = Modifier.height(28.dp))

            val loadingMessage = detailsStatus?.takeIf { it.startsWith("Chargement") }
            if (metadataLoading || loadingMessage != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DarkFlixLoadingIndicator(modifier = Modifier.size(26.dp))
                    Text(
                        text = loadingMessage ?: "Chargement des informations…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DarkFlixTextSecondary,
                    )
                }
            } else {
                detailsStatus?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DarkFlixTextSecondary,
                    )
                }
            }

            if (anime == null) {
                Text(
                    text = "Cette fiche anime est introuvable.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkFlixTextSecondary,
                )
                return
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(236.dp)
                        .height(344.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.5.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(18.dp)),
                ) {
                    AnimeArtwork(
                        anime = anime,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = anime.badgeLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        Text(
                            text = anime.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = DarkFlixTextPrimary,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        anime.genres.forEach { genre ->
                            GenrePill(text = genre, accentColor = anime.accentColor)
                        }
                    }

                    val alternativeTitles = metadata?.alternativeTitles
                        ?.takeIf { it.isNotEmpty() }
                        ?: anime.alternativeTitles
                    if (alternativeTitles.isNotEmpty()) {
                        Text(
                            text = "Titres alternatifs : ${alternativeTitles.joinToString(", ")}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DarkFlixTextSecondary,
                        )
                    }
                    if (metadataLoadFailed) {
                        Text(
                            text = "Les métadonnées Kitsu sont temporairement indisponibles.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DarkFlixTextMuted,
                        )
                    }

                    val fullSynopsis = anime.synopsis
                    fullSynopsis
                        .takeIf { it.isNotBlank() }
                        ?.let { synopsis ->
                            Text(
                                text = synopsis,
                                style = MaterialTheme.typography.bodyLarge,
                                color = DarkFlixTextPrimary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Button(
                                onClick = { showFullSynopsis = true },
                                shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                                colors = ButtonDefaults.colors(
                                    containerColor = DarkFlixSurfaceElevated,
                                    contentColor = DarkFlixTextPrimary,
                                    focusedContainerColor = DarkFlixPrimary,
                                    focusedContentColor = DarkFlixBackground,
                                ),
                            ) {
                                Text("Lire la bio complète")
                            }
                        }
                    if (fullSynopsis.isBlank()) {
                        Text(
                            text = "Résumé en français indisponible pour le moment.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DarkFlixTextMuted,
                        )
                    }

                    Text(
                        text = "Version",
                        style = MaterialTheme.typography.titleMedium,
                        color = DarkFlixTextSecondary,
                    )
                    if (versionOptions.isEmpty()) {
                        Text(
                            text = "VF et VOSTFR ne sont pas confirmées pour cet anime.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DarkFlixTextMuted,
                        )
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            versionOptions.forEach { version ->
                                Button(
                                    onClick = {
                                        onLanguageChanged(version)
                                    },
                                    shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                                    colors = ButtonDefaults.colors(
                                        containerColor = if (selectedVersion == version) {
                                            DarkFlixPrimaryContainer
                                        } else {
                                            DarkFlixSurfaceElevated
                                        },
                                        contentColor = DarkFlixTextPrimary,
                                        focusedContainerColor = DarkFlixPrimary,
                                        focusedContentColor = DarkFlixBackground,
                                    ),
                                ) {
                                    Text(text = version, style = MaterialTheme.typography.labelLarge)
                                }
                            }

                            if (showFullSynopsis) {
                                val fullSynopsis = anime.synopsis
                                Dialog(onDismissRequest = { showFullSynopsis = false }) {
                                    Column(
                                        modifier = Modifier
                                            .width(720.dp)
                                            .heightIn(max = 600.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(DarkFlixSurface)
                                            .verticalScroll(rememberScrollState())
                                            .padding(28.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        Text(
                                            text = "Résumé — ${anime.title}",
                                            style = MaterialTheme.typography.headlineSmall,
                                            color = DarkFlixTextPrimary,
                                        )
                                        Text(
                                            text = fullSynopsis,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = DarkFlixTextSecondary,
                                        )
                                        Button(
                                            onClick = { showFullSynopsis = false },
                                            colors = ButtonDefaults.colors(
                                                containerColor = DarkFlixPrimary,
                                                contentColor = DarkFlixBackground,
                                            ),
                                        ) {
                                            Text("Fermer")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val firstSeason = anime.seasons.firstOrNull()
                    if (firstSeason != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { onSelectSeason(firstSeason.id) },
                                shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                                colors = ButtonDefaults.colors(
                                    containerColor = DarkFlixPrimary,
                                    contentColor = DarkFlixBackground,
                                    focusedContainerColor = DarkFlixFocusBorder,
                                    focusedContentColor = DarkFlixBackground,
                                ),
                                border = ButtonDefaults.border(
                                    focusedBorder = Border(
                                        border = BorderStroke(2.dp, DarkFlixPrimaryContainer),
                                        shape = RoundedCornerShape(10.dp),
                                    ),
                                ),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = "Voir les épisodes (${firstSeason.title})",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                            Button(
                                onClick = onToggleFavorite,
                                shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                                colors = ButtonDefaults.colors(
                                    containerColor = if (isFavorite) DarkFlixPrimaryContainer else DarkFlixSurfaceElevated,
                                    contentColor = DarkFlixTextPrimary,
                                    focusedContainerColor = DarkFlixPrimary,
                                    focusedContentColor = DarkFlixBackground,
                                ),
                            ) {
                                Text(
                                    text = if (isFavorite) "Retirer de ma liste" else "Ajouter à ma liste",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "Saisons disponibles (${anime.seasons.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = DarkFlixTextSecondary,
                    )
                    if (anime.seasons.isEmpty()) {
                        Text(
                            text = "Aucune saison n’a été confirmée par le catalogue.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DarkFlixTextMuted,
                        )
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("Tout", "Série", "Film", "OAV")) { filter ->
                            Button(
                                onClick = { seasonContentFilter = filter },
                                shape = ButtonDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                colors = ButtonDefaults.colors(
                                    containerColor = if (seasonContentFilter == filter) DarkFlixPrimaryContainer else DarkFlixSurfaceElevated,
                                    contentColor = DarkFlixTextPrimary,
                                    focusedContainerColor = DarkFlixPrimary,
                                    focusedContentColor = DarkFlixBackground,
                                ),
                            ) {
                                Text(text = filter, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    val filteredSeasons = anime.seasons.filter { season ->
                        (seasonContentFilter == "Tout" || season.contentType == seasonContentFilter) &&
                            (selectedVersion == null ||
                                catalogVersionOption(season.language) == selectedVersion)
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(filteredSeasons, key = { it.id }) { season ->
                            Button(
                                onClick = { onSelectSeason(season.id) },
                                shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                                colors = ButtonDefaults.colors(
                                    containerColor = DarkFlixSurfaceElevated,
                                    contentColor = DarkFlixTextPrimary,
                                    focusedContainerColor = DarkFlixPrimaryContainer,
                                    focusedContentColor = DarkFlixTextPrimary,
                                ),
                                border = ButtonDefaults.border(
                                    border = Border(
                                        border = BorderStroke(1.dp, DarkFlixSubtleBorder),
                                        shape = RoundedCornerShape(10.dp),
                                    ),
                                    focusedBorder = Border(
                                        border = BorderStroke(2.dp, DarkFlixFocusBorder),
                                        shape = RoundedCornerShape(10.dp),
                                    ),
                                ),
                            ) {
                                Text(
                                    text = "${season.title} · ${season.language}",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
