package com.darkflix.tv.ui.player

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.PlayerAvailability
import com.darkflix.tv.domain.model.PlayerOption
import com.darkflix.tv.playback.PlaybackSessionManager
import com.darkflix.tv.playback.PlaybackSessionState
import com.darkflix.tv.data.catalog.AnimeSamaPlaybackProvider
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixError
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSuccess
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceElevated
import com.darkflix.tv.ui.theme.DarkFlixSurfaceVariant
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PlayerSelectionScreen(
    animeTitle: String,
    seasonTitle: String,
    episodeTitle: String,
    options: List<PlayerOption>,
    sessionManager: PlaybackSessionManager,
    onBack: () -> Unit,
    onOpenTestPlayback: () -> Unit = {},
    seasonUrl: String? = null,
    episodeNumber: Int = 1,
    playbackProvider: AnimeSamaPlaybackProvider? = null,
    onPlaybackResolved: (url: String, directMp4: Boolean) -> Unit = { _, _ -> },
) {
    var sessionState by remember { mutableStateOf<PlaybackSessionState>(PlaybackSessionState.Idle) }
    var realOptions by remember(seasonUrl, episodeNumber) { mutableStateOf<List<PlayerOption>>(options) }
    var isLoading by remember(seasonUrl, episodeNumber) { mutableStateOf(playbackProvider != null && seasonUrl != null) }
    var loadError by remember(seasonUrl, episodeNumber) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(seasonUrl, episodeNumber, playbackProvider) {
        if (playbackProvider != null && seasonUrl != null) {
            isLoading = true
            loadError = false
            try {
                val loaded = playbackProvider.listReaders(seasonUrl, episodeNumber)
                realOptions = loaded.ifEmpty { options }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                realOptions = emptyList()
                loadError = true
            } finally {
                isLoading = false
            }
        }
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
                title = "Choix du lecteur",
                subtitle = "$animeTitle · $seasonTitle · $episodeTitle",
                onBack = onBack,
            )

            Spacer(modifier = Modifier.height(22.dp))

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                // Left summary & state panel (Stremio-style split layout)
                Column(
                    modifier = Modifier
                        .width(340.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(DarkFlixSurface)
                            .border(1.dp, DarkFlixSubtleBorder, RoundedCornerShape(16.dp))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = animeTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = DarkFlixTextPrimary,
                        )
                        Text(
                            text = "$seasonTitle · $episodeTitle",
                            style = MaterialTheme.typography.titleMedium,
                            color = DarkFlixPrimary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Si un lecteur ne fonctionne pas, essayez-en un autre.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DarkFlixTextSecondary,
                        )
                    }

                    val feedbackState = sessionState
                    when (feedbackState) {
                            PlaybackSessionState.Idle -> {
                                StatusCard(
                                    backgroundColor = DarkFlixSurfaceElevated,
                                    borderColor = DarkFlixSubtleBorder,
                                    title = "Prototype prêt",
                                    message = if (isLoading) {
                                        "Récupération des lecteurs disponibles…"
                                    } else if (loadError) {
                                        "Impossible de charger les lecteurs. Réessayez plus tard."
                                    } else if (realOptions.isEmpty()) {
                                        "Aucun lecteur disponible pour cet épisode"
                                    } else {
                                        "Sélectionnez un lecteur disponible"
                                    },
                                    loading = isLoading,
                                )
                            }
                            is PlaybackSessionState.SimulatedReady -> {
                                StatusCard(
                                    backgroundColor = DarkFlixPrimaryContainer.copy(alpha = 0.8f),
                                    borderColor = DarkFlixSuccess,
                                    title = "Lecteur sélectionné",
                                    message = "${feedbackState.option.label} · résolution du flux en cours",
                                    loading = true,
                                )
                            }
                            is PlaybackSessionState.Error -> {
                                StatusCard(
                                    backgroundColor = DarkFlixSurfaceVariant,
                                    borderColor = DarkFlixError,
                                    title = "Lecteur indisponible",
                                    message = feedbackState.message,
                                )
                        }
                    }
                }

                // Right source options list
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    items(realOptions, key = { it.id }) { option ->
                        val isAvailable = option.availability == PlayerAvailability.AVAILABLE
                        val statusColor = if (isAvailable) DarkFlixSuccess else DarkFlixError

                        Card(
                            onClick = {
                                sessionState = sessionManager.prepareSimulatedSession(option)
                                if (option.availability == PlayerAvailability.AVAILABLE &&
                                    playbackProvider != null &&
                                    seasonUrl != null &&
                                    option.referenceId != null
                                ) {
                                    scope.launch {
                                        try {
                                            val resolved = withContext(Dispatchers.IO) {
                                                playbackProvider.resolvePlayback(
                                                    seasonUrl,
                                                    episodeNumber,
                                                    option.referenceId,
                                                )
                                            }
                                            if (resolved != null) {
                                                val nativeMedia3 =
                                                    resolved.lowercase().contains(".mp4") ||
                                                        resolved.lowercase().contains(".m3u8")
                                                onPlaybackResolved(resolved, nativeMedia3)
                                            } else {
                                                sessionState = PlaybackSessionState.Error(
                                                    "Ce lecteur n’a pas fourni de flux disponible.",
                                                )
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            sessionState = PlaybackSessionState.Error(
                                                "Impossible de résoudre ce lecteur. Essayez-en un autre.",
                                            )
                                        }
                                    }
                                } else if (option.availability == PlayerAvailability.AVAILABLE) {
                                    onOpenTestPlayback()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = CardDefaults.shape(shape = RoundedCornerShape(14.dp)),
                            colors = CardDefaults.colors(
                                containerColor = DarkFlixSurface,
                                focusedContainerColor = DarkFlixSurfaceVariant,
                            ),
                            scale = CardDefaults.scale(focusedScale = 1.01f),
                            border = CardDefaults.border(
                                border = Border(
                                    border = BorderStroke(1.dp, DarkFlixSubtleBorder.copy(alpha = 0.6f)),
                                    shape = RoundedCornerShape(14.dp),
                                ),
                                focusedBorder = Border(
                                    border = BorderStroke(2.5.dp, DarkFlixFocusBorder),
                                    shape = RoundedCornerShape(14.dp),
                                ),
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(statusColor),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = DarkFlixTextPrimary,
                                    )
                                    Text(
                                        text = option.statusNote,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = DarkFlixTextMuted,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(statusColor.copy(alpha = 0.16f))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = if (isAvailable) "Disponible" else "Indisponible",
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                                        color = statusColor,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    backgroundColor: Color,
    borderColor: Color,
    title: String,
    message: String,
    loading: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(backgroundColor)
            .border(1.5.dp, borderColor.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = DarkFlixTextPrimary,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                DarkFlixLoadingIndicator(modifier = Modifier.size(26.dp))
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = DarkFlixTextSecondary,
            )
        }
    }
}
