package com.darkflix.tv.ui.settings

import android.content.ContextWrapper
import android.content.Context
import android.app.Activity
import com.darkflix.tv.core.AppLanguageStore
import com.darkflix.tv.core.AppLanguage
import com.darkflix.tv.R
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.darkflix.tv.ui.components.DarkFlixChip
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.darkflix.tv.ui.components.ConfirmDialog
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.SettingsRow
import com.darkflix.tv.ui.components.TextInputDialog
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.data.update.AppUpdateManager
import com.darkflix.tv.data.update.AppUpdateState
import com.darkflix.tv.ui.setup.TmdbToken
import com.darkflix.tv.playback.VideoEnhancementCapability
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Corona
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Error
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Success
import com.darkflix.tv.ui.theme.Void
import kotlinx.coroutines.launch

/** Field being edited in the text input dialog. */
private data class EditingField(val providerId: String, val field: ConfigFieldUi, val providerName: String)

/** Data action waiting for confirmation. */
private enum class DataAction(@param:StringRes val title: Int, @param:StringRes val message: Int, @param:StringRes val confirm: Int) {
    CACHE(R.string.confirm_clear_cache_title, R.string.confirm_clear_cache_message, R.string.confirm_clear),
    HISTORY(R.string.confirm_clear_history_title, R.string.confirm_clear_history_message, R.string.confirm_erase),
    SEARCHES(R.string.confirm_clear_searches_title, R.string.confirm_clear_searches_message, R.string.confirm_erase),
    TMDB_TOKEN(R.string.confirm_remove_token_title, R.string.confirm_remove_token_message, R.string.confirm_remove),
}

private enum class SettingsCategory(@param:StringRes val label: Int) {
    SOURCES(R.string.settings_tab_sources),
    PLAYBACK(R.string.settings_tab_playback),
    LANGUAGE(R.string.settings_tab_language),
    DATA(R.string.settings_tab_data),
    ABOUT(R.string.settings_tab_about),
}

private enum class SettingsFocusPane { HEADER, CATEGORIES, SETTINGS }

/** Réglages: Sources, Lecture, Langue, Données, À propos. */
@Composable
internal fun SettingsScreen(viewModel: SettingsViewModel, appUpdates: AppUpdateManager, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val updateState by appUpdates.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<EditingField?>(null) }
    var pendingAction by remember { mutableStateOf<DataAction?>(null) }
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.SOURCES) }
    var focusedPane by remember { mutableStateOf(SettingsFocusPane.CATEGORIES) }
    val categoryFocus = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val firstSettingFocus = remember { FocusRequester() }

    val settingsListState = rememberLazyListState()
    val activity = LocalContext.current.findActivity()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { categoryFocus.getValue(selectedCategory).requestFocusSafely() }
    LaunchedEffect(selectedCategory) { settingsListState.scrollToItem(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || editing != null || pendingAction != null) {
                    false
                } else {
                    when {
                        focusedPane == SettingsFocusPane.CATEGORIES &&
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (!firstSettingFocus.requestFocusSafely()) {
                                // The first row was scrolled out of composition: bring it back, then retry.
                                scope.launch {
                                    settingsListState.scrollToItem(0)
                                    var attempts = 0
                                    while (!firstSettingFocus.requestFocusSafely() && attempts++ < 3) {
                                        withFrameNanos { }
                                    }
                                }
                            }
                            true
                        }
                        focusedPane == SettingsFocusPane.SETTINGS &&
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> {
                            categoryFocus.getValue(selectedCategory).requestFocusSafely()
                            true
                        }
                        else -> false
                    }
                }
            }
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = DarkFlixSpacing.ScreenVertical),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
        ) {
            DarkFlixButton(
                text = stringResource(R.string.back),
                onClick = onBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                modifier = Modifier.onFocusChanged {
                    if (it.isFocused) focusedPane = SettingsFocusPane.HEADER
                },
            )
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineLarge, color = Bone)
        }

        val phone = LocalFormFactor.current == FormFactor.PHONE
        if (phone) {
            // A phone has no room for a side list: the categories become a row of chips above the content.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsCategory.entries.forEach { category ->
                    DarkFlixChip(
                        text = stringResource(category.label),
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                    )
                }
            }
        }
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = if (phone) 4.dp else 22.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (!phone) Column(
                modifier = Modifier.width(SETTINGS_CATEGORY_WIDTH),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsCategory.entries.forEach { category ->
                    SettingsCategoryButton(
                        text = stringResource(category.label),
                        selected = selectedCategory == category,
                        modifier = Modifier.focusRequester(categoryFocus.getValue(category)),
                        onFocus = {
                            selectedCategory = category
                            focusedPane = SettingsFocusPane.CATEGORIES
                        },
                        onClick = { selectedCategory = category },
                    )
                }
            }

            LazyColumn(
                state = settingsListState,
                modifier = Modifier.weight(1f).fillMaxSize(),
                contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "category-heading") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(selectedCategory.label).uppercase(),
                            style = MaterialTheme.typography.displaySmall.copy(fontSize = 26.sp),
                            color = Bone,
                        )
                        val subtitle = when (selectedCategory) {
                            SettingsCategory.SOURCES -> state.sourcesMessage
                                ?: stringResource(R.string.settings_sources_subtitle)
                            SettingsCategory.LANGUAGE -> stringResource(R.string.settings_language_subtitle)
                            SettingsCategory.DATA -> state.message
                            else -> null
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = BoneSoft)
                        }
                    }
                }
                when (selectedCategory) {
                    SettingsCategory.SOURCES -> state.providers.forEachIndexed { index, provider ->
                        item(key = "provider:${provider.id}") {
                            ProviderBlock(
                                provider = provider,
                                toggleModifier = if (index == 0) Modifier.focusRequester(firstSettingFocus) else Modifier,
                                onRowFocused = { focusedPane = SettingsFocusPane.SETTINGS },
                                onToggle = { viewModel.setProviderEnabled(provider.id, !provider.enabled) },
                                onEditField = { field ->
                                    viewModel.dismissSourcesMessage()
                                    editing = EditingField(provider.id, field, provider.name)
                                },
                                onRemoveToken = { pendingAction = DataAction.TMDB_TOKEN },
                            )
                        }
                    }
                    SettingsCategory.PLAYBACK -> item(key = "playback") {
                        PlaybackSettings(state, viewModel, firstSettingFocus) {
                            focusedPane = SettingsFocusPane.SETTINGS
                        }
                    }
                    SettingsCategory.LANGUAGE -> item(key = "language") {
                        LanguageSettings(state.language, firstSettingFocus, { focusedPane = SettingsFocusPane.SETTINGS }) { choice ->
                            if (viewModel.setLanguage(choice)) activity?.let(AppLanguageStore::restart)
                        }
                    }
                    SettingsCategory.DATA -> item(key = "data") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SettingsRow(
                                title = stringResource(R.string.settings_clear_cache),
                                description = stringResource(R.string.settings_clear_cache_hint),
                                modifier = Modifier.focusRequester(firstSettingFocus).onFocusChanged {
                                    if (it.isFocused) focusedPane = SettingsFocusPane.SETTINGS
                                },
                                onClick = { pendingAction = DataAction.CACHE },
                            )
                            SettingsRow(
                                title = stringResource(R.string.settings_clear_history),
                                description = stringResource(R.string.settings_clear_history_hint),
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) focusedPane = SettingsFocusPane.SETTINGS
                                },
                                onClick = { pendingAction = DataAction.HISTORY },
                            )
                            SettingsRow(
                                title = stringResource(R.string.settings_clear_searches),
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) focusedPane = SettingsFocusPane.SETTINGS
                                },
                                onClick = { pendingAction = DataAction.SEARCHES },
                            )
                        }
                    }
                    SettingsCategory.ABOUT -> item(key = "about") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SettingsRow(
                                title = stringResource(R.string.settings_version),
                                value = state.versionName,
                                modifier = Modifier.focusRequester(firstSettingFocus).onFocusChanged {
                                    if (it.isFocused) focusedPane = SettingsFocusPane.SETTINGS
                                },
                                onClick = {},
                            )
                            SettingsRow(
                                title = stringResource(R.string.settings_updates),
                                description = stringResource(R.string.settings_updates_hint),
                                value = updateState.label(),
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) focusedPane = SettingsFocusPane.SETTINGS
                                },
                                onClick = { appUpdates.checkForUpdates(forcePrompt = true) },
                            )
                            SettingsRow(
                                title = stringResource(R.string.settings_movie_data),
                                description = stringResource(R.string.tmdb_attribution),
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) focusedPane = SettingsFocusPane.SETTINGS
                                },
                                onClick = {},
                            )
                        }
                    }

                }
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
            title = stringResource(action.title),
            message = stringResource(action.message),
            confirmLabel = stringResource(action.confirm),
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

@Composable
private fun AppUpdateState.label(): String = when (this) {
    AppUpdateState.Checking -> stringResource(R.string.update_checking)
    AppUpdateState.UpToDate -> stringResource(R.string.update_up_to_date)
    AppUpdateState.CheckFailed -> stringResource(R.string.update_unavailable)
    is AppUpdateState.Available -> stringResource(R.string.update_available, release.versionName)
    is AppUpdateState.Deferred -> stringResource(R.string.update_deferred)
    is AppUpdateState.Downloading -> stringResource(R.string.update_downloading)
    is AppUpdateState.ReadyToInstall -> stringResource(R.string.update_ready)
    is AppUpdateState.DownloadFailed -> stringResource(R.string.update_download_failed)
}

/**
 * The "Langue" tab: one row per language, the current one checked. Each language is named in itself
 * (Français, English), so it can be found whatever the language on screen.
 */
@Composable
private fun LanguageSettings(
    current: AppLanguage,
    firstFocus: FocusRequester,
    onRowFocused: () -> Unit,
    onChoose: (AppLanguage) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsViewModel.APP_LANGUAGES.forEachIndexed { index, language ->
            val focus = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
            SettingsRow(
                title = stringResource(
                    when (language) {
                        AppLanguage.FRENCH -> R.string.settings_language_french
                        AppLanguage.ENGLISH -> R.string.settings_language_english
                        AppLanguage.SYSTEM -> R.string.settings_language_system
                    },
                ),
                description = when (language) {
                    AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system_hint)
                    AppLanguage.FRENCH -> stringResource(R.string.settings_language_metadata_hint)
                    AppLanguage.ENGLISH -> null
                },
                checked = language == current,
                modifier = focus.onFocusChanged { if (it.isFocused) onRowFocused() },
                onClick = { onChoose(language) },
            )
        }
    }
}

@Composable
private fun SettingsCategoryButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            },
        shape = DarkFlixShapes.Pill,
        focusedScale = 1f,
        containerColor = if (selected) Bone else Glass08,
        focusedContainerColor = if (selected) Bone else Ember,
        focusedGlowAlpha = 0.35f,
        baseRingWidth = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = when {
                selected -> Void
                focused -> OnEmber
                else -> Mist
            },
            maxLines = 1,
            modifier = Modifier.align(Alignment.CenterStart).fillMaxWidth().padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun ProviderBlock(
    provider: ProviderSettingsUi,
    toggleModifier: Modifier,
    onRowFocused: () -> Unit,
    onToggle: () -> Unit,
    onEditField: (ConfigFieldUi) -> Unit,
    onRemoveToken: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DarkFlixShapes.Card)
            .background(Glass08.copy(alpha = 0.04f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsRow(
            title = provider.name,
            description = provider.description.ifBlank { null },
            checked = provider.enabled,
            onClick = onToggle,
            modifier = toggleModifier.onFocusChanged { if (it.isFocused) onRowFocused() },
        )
        Text(
            text = provider.statusLine,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !provider.enabled -> Mist
                provider.fields.all { it.isSet } -> Success
                else -> Corona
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
                    .widthIn(max = 1200.dp)
                    .onFocusChanged { if (it.isFocused) onRowFocused() },
            )
        }
        if (provider.id == TmdbToken.PROVIDER_ID && provider.fields.any { it.field.key == TmdbToken.KEY && it.isSet }) {
            SettingsRow(
                title = stringResource(R.string.settings_remove_token),
                description = stringResource(R.string.settings_remove_token_hint),
                onClick = onRemoveToken,
                modifier = Modifier
                    .padding(start = 20.dp)
                    .widthIn(max = 1200.dp)
                    .onFocusChanged { if (it.isFocused) onRowFocused() },
            )
        }
    }
}

@Composable
private fun PlaybackSettings(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    firstFocus: FocusRequester,
    onRowFocused: () -> Unit,
) {
    val player = state.player
    val context = LocalContext.current
    val videoEnhancementSupported = remember(context) { VideoEnhancementCapability.isSupported(context) }
    val firstRowModifier = Modifier.focusRequester(firstFocus).onFocusChanged {
        if (it.isFocused) onRowFocused()
    }
    val rowModifier = Modifier.onFocusChanged { if (it.isFocused) onRowFocused() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsRow(
            title = stringResource(R.string.settings_audio_language),
            value = SettingsViewModel.labelOf(SettingsViewModel.LANGUAGE_CHOICES, player.preferredAudioLanguage),
            modifier = firstRowModifier,
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(preferredAudioLanguage = SettingsViewModel.next(SettingsViewModel.LANGUAGE_CHOICES, it.preferredAudioLanguage))
                }
            },
        )
        SettingsRow(
            title = stringResource(R.string.settings_subtitles),
            description = stringResource(R.string.settings_subtitles_hint),
            checked = player.subtitlesEnabled,
            modifier = rowModifier,
            onClick = { viewModel.updatePlayerSettings { it.copy(subtitlesEnabled = !it.subtitlesEnabled) } },
        )
        SettingsRow(
            title = stringResource(R.string.settings_subtitle_language),
            value = SettingsViewModel.labelOf(SettingsViewModel.LANGUAGE_CHOICES, player.preferredSubtitleLanguage),
            modifier = rowModifier,
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(preferredSubtitleLanguage = SettingsViewModel.next(SettingsViewModel.LANGUAGE_CHOICES, it.preferredSubtitleLanguage))
                }
            },
        )
        SettingsRow(
            title = stringResource(R.string.settings_max_quality),
            value = SettingsViewModel.labelOf(SettingsViewModel.QUALITY_CHOICES, player.maxVideoHeight),
            modifier = rowModifier,
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(maxVideoHeight = SettingsViewModel.next(SettingsViewModel.QUALITY_CHOICES, it.maxVideoHeight))
                }
            },
        )
        SettingsRow(
            title = stringResource(R.string.settings_video_enhancement),
            description = if (videoEnhancementSupported) {
                stringResource(R.string.settings_video_enhancement_hint)
            } else {
                stringResource(R.string.settings_video_enhancement_unsupported)
            },
            value = SettingsViewModel.labelOf(SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES, player.videoEnhancement),
            modifier = rowModifier,
            onClick = {
                viewModel.updatePlayerSettings {
                    it.copy(
                        videoEnhancement = SettingsViewModel.next(
                            SettingsViewModel.VIDEO_ENHANCEMENT_CHOICES,
                            it.videoEnhancement,
                        ),
                    )
                }
            },
        )
        SettingsRow(
            title = stringResource(R.string.settings_autoplay_next),
            checked = player.autoplayNextEpisode,
            modifier = rowModifier,
            onClick = { viewModel.updatePlayerSettings { it.copy(autoplayNextEpisode = !it.autoplayNextEpisode) } },
        )
        SettingsRow(
            title = SettingsViewModel.AD_BLOCK_TITLE,
            description = SettingsViewModel.AD_BLOCK_HINT,
            checked = player.adBlockEnabled,
            modifier = rowModifier,
            onClick = { viewModel.updatePlayerSettings(SettingsViewModel::toggleAdBlock) },
        )
    }
}


private val SETTINGS_CATEGORY_WIDTH = 210.dp

/** The activity behind a composable's context (it may be wrapped, e.g. for the language). */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
