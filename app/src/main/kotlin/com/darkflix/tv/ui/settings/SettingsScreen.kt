package com.darkflix.tv.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.components.RailDestination
import com.darkflix.tv.ui.components.TvNavigationRail
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceVariant
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

@Composable
fun SettingsScreen(
    onOpenHome: () -> Unit,
    onOpenSearch: () -> Unit,
    onBack: () -> Unit,
) {
    val entries = listOf(
        "Version" to "0.1.0 · Prototype",
        "Catalogue" to "Données fictives locales",
        "Métadonnées" to "Kitsu · TMDB · Images d’épisode",
        "Crédits des images" to "This product uses the TMDB API but is not endorsed or certified by TMDB.",
        "Stockage local" to "En mémoire · V2",
        "Lecture vidéo" to "Simulation · V3",
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        TvNavigationRail(
            selected = RailDestination.SETTINGS,
            onSelectHome = onOpenHome,
            onSelectSearch = onOpenSearch,
            onSelectSettings = {},
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DarkFlixBackground)
                .padding(horizontal = 36.dp, vertical = 28.dp),
        ) {
            TvScreenHeader(
                title = "Réglages",
                subtitle = "État des modules DarkFlix TV",
                onBack = onBack,
            )

            Spacer(modifier = Modifier.height(22.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(entries) { (label, value) ->
                    Card(
                        onClick = {},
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
                                border = BorderStroke(2.dp, DarkFlixFocusBorder),
                                shape = RoundedCornerShape(14.dp),
                            ),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleMedium,
                                color = DarkFlixTextPrimary,
                            )
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = DarkFlixTextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}
