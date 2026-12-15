package com.darkflix.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.components.ConfirmDialog
import com.darkflix.tv.ui.components.SettingsRow
import com.darkflix.tv.ui.components.TextInputDialog
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.setup.TmdbToken
import com.darkflix.tv.ui.theme.DarkFlixAccentOrange
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixSuccess
import com.darkflix.tv.ui.theme.DarkFlixSurfaceElevated
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

/** Field being edited in the text input dialog. */
private data class EditingField(val providerId: String, val field: ConfigFieldUi, val providerName: String)

/** Data action waiting for confirmation. */
private enum class DataAction(val title: String, val message: String, val confirm: String) {
    CACHE(
        "Vider le cache ?",
        "Les données mises en cache seront supprimées et récupérées lors de leur prochaine consultation.",
        "Vider",
    ),
    HISTORY(
        "Effacer l’historique ?",
        "Les positions de lecture, « Continuer à regarder » et les titres vus récemment seront supprimés. " +
            "Cette action est définitive.",
        "Effacer",
    ),
    SEARCHES("Effacer les recherches récentes ?", "La liste des recherches récentes sera vidée.", "Effacer"),
    TMDB_TOKEN(
        "Supprimer le jeton TMDB ?",
        "Le jeton sera effacé de cet appareil. Le catalogue TMDB ne sera plus disponible tant qu’un nouveau jeton n’aura pas été saisi.",
        "Supprimer",
    ),
}

/** Réglages: Sources, Lecture, Données, À propos. */
@Composable
fun SettingsScreen(viewModel: SettingsViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<EditingField?>(null) }
    var pendingAction by remember { mutableStateOf<DataAction?>(null) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { firstFocus.requestFocusSafely() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = DarkFlixSpacing.ScreenHorizontal,
            end = DarkFlixSpacing.ScreenHorizontal,
            top = DarkFlixSpacing.ScreenVertical,
            bottom = 64.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "title") {
            Text("Réglages", style = MaterialTheme.typography.headlineLarge, color = DarkFlixTextPrimary)
        }
        section(
            "sources",
            "Sources",
            state.sourcesMessage ?: "Activez les sources de contenu et renseignez leurs paramètres.",
        )
        state.providers.forEachIndexed { index, provider ->
            item(key = "provider:${provider.id}") {
                ProviderBlock(
                    provider = provider,
                    toggleModifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                    onToggle = { viewModel.setProviderEnabled(provider.id, !provider.enabled) },
                    onEditField = { field ->
                        viewModel.dismissSourcesMessage()
                        editing = EditingField(provider.id, field, provider.name)
                    },
                    onRemoveToken = { pendingAction = DataAction.TMDB_TOKEN },
                )
            }
        }
        section("playback", "Lecture", null)
        item(key = "playback") { PlaybackSettings(state, viewModel) }
        section("data", "Données", state.message)
        item(key = "data") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsRow(
                    title = "Vider le cache",
                    description = "Rangées d’accueil, recherches et métadonnées mises en cache.",
                    onClick = { pendingAction = DataAction.CACHE },
                )
                SettingsRow(
                    title = "Effacer l’historique",
                    description = "Positions de lecture et titres vus récemment.",
                    onClick = { pendingAction = DataAction.HISTORY },
                )
                SettingsRow(title = "Effacer les recherches récentes", onClick = { pendingAction = DataAction.SEARCHES })
            }
        }
        section("about", "À propos", null)
        item(key = "about") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsRow(title = "Version", value = state.versionName, onClick = {})
                SettingsRow(title = "Données de films et séries", description = TMDB_ATTRIBUTION, onClick = {})
            }
        }
    }

    editing?.let { current ->
        TextInputDialog(
            title = "${current.providerName} · ${current.field.field.label}",
            initialValue = current.field.editableValue.orEmpty(),
            hint = current.field.field.hint,
            secret = current.field.field.secret,
            onConfirm = { value -> viewModel.setConfigValue(current.providerId, current.field.field.key, value) },
            onDismiss = { editing = null },
        )
    }
    pendingAction?.let { action ->
        ConfirmDialog(
            title = action.title,
            message = action.message,
            confirmLabel = action.confirm,
            onConfirm = {
                when (action) {
                    DataAction.CACHE -> viewModel.clearCache()
                    DataAction.HISTORY -> viewModel.clearHistory()
                    DataAction.SEARCHES -> viewModel.clearSearchHistory()
                    DataAction.TMDB_TOKEN -> viewModel.removeTmdbToken()
                }
            },
            onDismiss = { pendingAction = null },
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(key: String, title: String, subtitle: String?) {
    item(key = "section:$key") {
        Column(modifier = Modifier.padding(top = 22.dp, bottom = 4.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = DarkFlixTextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = DarkFlixTextSecondary)
            }
        }
    }
}

@Composable
private fun ProviderBlock(
    provider: ProviderSettingsUi,
    toggleModifier: Modifier,
    onToggle: () -> Unit,
    onEditField: (ConfigFieldUi) -> Unit,
    onRemoveToken: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DarkFlixShapes.Card)
            .background(DarkFlixSurfaceElevated.copy(alpha = 0.5f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsRow(
            title = provider.name,
            description = provider.description.ifBlank { null },
            checked = provider.enabled,
            onClick = onToggle,
            modifier = toggleModifier,
        )
        Text(
            text = provider.statusLine,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !provider.enabled -> DarkFlixTextMuted
                provider.fields.all { it.isSet } -> DarkFlixSuccess
                else -> DarkFlixAccentOrange
            },
            modifier = Modifier.padding(start = 20.dp),
        )
        provider.fields.forEach { field ->
            SettingsRow(
                title = field.field.label,
                description = field.field.hint.ifBlank { null },
                value = field.displayValue,
                onClick = { onEditField(field) },
                modifier = Modifier
                    .padding(start = 20.dp)
                    .widthIn(max = 1200.dp),
            )
        }
        // The TMDB token is never displayed, so removing it needs its own explicit action.
        if (provider.id == TmdbToken.PROVIDER_ID && provider.fields.any { it.field.key == TmdbToken.KEY && it.isSet }) {
            SettingsRow(
                title = "Supprimer le jeton",
                description = "Efface le jeton enregistré sur cet appareil.",
                onClick = onRemoveToken,
                modifier = Modifier
                    .padding(start = 20.dp)
                    .widthIn(max = 1200.dp),
            )
        }
    }
}

@Composable
private fun PlaybackSettings(state: SettingsUiState, viewModel: SettingsViewModel) {
    val player = state.player
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsRow(
            title = "Langue audio préférée",
            value = SettingsViewModel.labelOf(SettingsViewModel.LANGUAGE_CHOICES, player.preferredAudioLanguage),
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(preferredAudioLanguage = SettingsViewModel.next(SettingsViewModel.LANGUAGE_CHOICES, it.preferredAudioLanguage))
                }
            },
        )
        SettingsRow(
            title = "Sous-titres",
            description = "Afficher les sous-titres quand la source en propose.",
            checked = player.subtitlesEnabled,
            onClick = { viewModel.updatePlayerSettings { it.copy(subtitlesEnabled = !it.subtitlesEnabled) } },
        )
        SettingsRow(
            title = "Langue des sous-titres",
            value = SettingsViewModel.labelOf(SettingsViewModel.LANGUAGE_CHOICES, player.preferredSubtitleLanguage),
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(preferredSubtitleLanguage = SettingsViewModel.next(SettingsViewModel.LANGUAGE_CHOICES, it.preferredSubtitleLanguage))
                }
            },
        )
        SettingsRow(
            title = "Qualité maximale",
            value = SettingsViewModel.labelOf(SettingsViewModel.QUALITY_CHOICES, player.maxVideoHeight),
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(maxVideoHeight = SettingsViewModel.next(SettingsViewModel.QUALITY_CHOICES, it.maxVideoHeight))
                }
            },
        )
        SettingsRow(
            title = "Lecture automatique de l’épisode suivant",
            checked = player.autoplayNextEpisode,
            onClick = { viewModel.updatePlayerSettings { it.copy(autoplayNextEpisode = !it.autoplayNextEpisode) } },
        )
        SettingsRow(
            title = SettingsViewModel.AD_BLOCK_TITLE,
            description = SettingsViewModel.AD_BLOCK_HINT,
            checked = player.adBlockEnabled,
            onClick = { viewModel.updatePlayerSettings(SettingsViewModel::toggleAdBlock) },
        )
    }
}

/** TMDB attribution required by its terms of use. */
const val TMDB_ATTRIBUTION = "Ce produit utilise l’API TMDB mais n’est ni approuvé ni certifié par TMDB."
