package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppLanguage
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.update.UpdateState
import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.playback.SEEK_STEPS_SECONDS
import com.darkflix.tv.ui.settings.Choice
import com.darkflix.tv.ui.settings.SettingsViewModel
import com.darkflix.tv.ui.setup.TmdbSetupViewModel
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Error
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Success

class Confirmation(val title: TextKey, val message: TextKey, val confirm: TextKey, val action: () -> Unit)

@Composable
fun ConfirmDialog(confirmation: Confirmation, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.get(confirmation.title), style = MaterialTheme.typography.headlineMedium) },
        text = { Text(AppStrings.get(confirmation.message), style = MaterialTheme.typography.bodyMedium, color = Mist) },
        confirmButton = {
            PillButton(AppStrings.get(confirmation.confirm), { confirmation.action(); onDismiss() }, primary = true)
        },
        dismissButton = { PillButton(AppStrings.get(Texts.cancel), onDismiss) },
    )
}

private enum class Tab(val label: TextKey) {
    SOURCES(Texts.settings_tab_sources),
    PLAYBACK(Texts.settings_tab_playback),
    LANGUAGE(Texts.settings_tab_language),
    DATA(Texts.settings_tab_data),
    ABOUT(Texts.settings_tab_about),
}

private class Edit(val title: String, val initial: String, val hint: String?, val secret: Boolean, val save: (String) -> Unit)

private val version: String by lazy {
    object {}.javaClass.getResource("/version.txt")!!.readText().trim()
}

@Composable
fun SettingsScreen(container: DesktopContainer, entry: Entry) {
    val viewModel = entryViewModel(entry) {
        SettingsViewModel(
            providerManager = container.providerManager,
            library = container.library,
            providerChanges = container.providerSettings.changes,
            playerSettings = container.playerPreferences.settings,
            updatePlayer = container.playerPreferences::update,
            versionName = version,
            markSetupCompleted = container.setupState::markTmdbSetupCompleted,
            language = container.appLanguage.language,
            storeLanguage = container.appLanguage::set,
        )
    }
    val state by viewModel.uiState.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.SOURCES) }
    var editing by remember { mutableStateOf<Edit?>(null) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 16.dp)) {
        Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(AppStrings.get(Texts.settings_title))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tab.entries.forEach { PillButton(AppStrings.get(it.label), { tab = it }, selected = tab == it) }
            }
            when (tab) {
                Tab.SOURCES -> {
                    Hint(AppStrings.get(Texts.settings_sources_subtitle))
                    state.sourcesMessage?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Success) }
                    state.providers.forEach { provider ->
                        Panel {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(provider.name, style = MaterialTheme.typography.titleMedium, color = Bone)
                                    Hint(provider.description)
                                    Hint(provider.statusLine)
                                }
                                Switch(provider.enabled, { viewModel.setProviderEnabled(provider.id, it) })
                            }
                            provider.fields.forEach { field ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(field.field.label, style = MaterialTheme.typography.labelMedium, color = Bone)
                                        field.field.hint?.takeIf { it.isNotBlank() }?.let { Hint(it) }
                                    }
                                    PillButton(field.displayValue, {
                                        editing = Edit(
                                            "${provider.name} · ${field.field.label}", field.editableValue.orEmpty(),
                                            field.field.hint, field.field.secret,
                                        ) { viewModel.setConfigValue(provider.id, field.field.key, it) }
                                    })
                                }
                            }
                        }
                    }
                }
                Tab.PLAYBACK -> {
                    val player = state.player
                    fun change(transform: (PlayerSettings) -> PlayerSettings) = viewModel.updatePlayerSettings(transform)
                    Choose(Texts.settings_autoplay_next, onOff(player.autoplayNextEpisode)) {
                        change { it.copy(autoplayNextEpisode = !it.autoplayNextEpisode) }
                    }
                    Choose(Texts.settings_ad_block, onOff(player.adBlockEnabled)) { change(SettingsViewModel::toggleAdBlock) }
                    Choose(Texts.settings_audio_language, label(SettingsViewModel.LANGUAGE_CHOICES, player.preferredAudioLanguage)) {
                        change { it.copy(preferredAudioLanguage = SettingsViewModel.next(SettingsViewModel.LANGUAGE_CHOICES, it.preferredAudioLanguage)) }
                    }
                    Choose(Texts.settings_subtitles, onOff(player.subtitlesEnabled)) {
                        change { it.copy(subtitlesEnabled = !it.subtitlesEnabled) }
                    }
                    Choose(Texts.settings_subtitle_language, label(SettingsViewModel.LANGUAGE_CHOICES, player.preferredSubtitleLanguage)) {
                        change { it.copy(preferredSubtitleLanguage = SettingsViewModel.next(SettingsViewModel.LANGUAGE_CHOICES, it.preferredSubtitleLanguage)) }
                    }
                    Choose(Texts.settings_max_quality, label(SettingsViewModel.QUALITY_CHOICES, player.maxVideoHeight)) {
                        change { it.copy(maxVideoHeight = SettingsViewModel.next(SettingsViewModel.QUALITY_CHOICES, it.maxVideoHeight)) }
                    }
                    Choose(Texts.player_step, "${player.seekStepSeconds} s") {
                        change { it.copy(seekStepSeconds = SEEK_STEPS_SECONDS[(SEEK_STEPS_SECONDS.indexOf(it.seekStepSeconds) + 1) % SEEK_STEPS_SECONDS.size]) }
                    }
                }
                Tab.LANGUAGE -> {
                    Hint(AppStrings.get(Texts.settings_language_subtitle))
                    SettingsViewModel.APP_LANGUAGES.forEach { language ->
                        val label = AppStrings.get(
                            when (language) {
                                AppLanguage.FRENCH -> Texts.settings_language_french
                                AppLanguage.ENGLISH -> Texts.settings_language_english
                                AppLanguage.SYSTEM -> Texts.settings_language_system
                            },
                        )
                        // The app rebuilds its screens by itself when the language changes.
                        PillButton(label, { viewModel.setLanguage(language) }, selected = state.language == language)
                    }
                    Hint(AppStrings.get(Texts.settings_language_metadata_hint))
                }
                Tab.DATA -> {
                    state.message?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = Success)
                        LaunchedEffect(it) { kotlinx.coroutines.delay(4_000); viewModel.dismissMessage() }
                    }
                    Action(Texts.settings_clear_cache, Texts.settings_clear_cache_hint) {
                        confirm = Confirmation(Texts.confirm_clear_cache_title, Texts.confirm_clear_cache_message, Texts.confirm_clear, viewModel::clearCache)
                    }
                    Action(Texts.settings_clear_history, Texts.settings_clear_history_hint) {
                        confirm = Confirmation(Texts.confirm_clear_history_title, Texts.confirm_clear_history_message, Texts.confirm_erase, viewModel::clearHistory)
                    }
                    Action(Texts.settings_clear_searches, null) {
                        confirm = Confirmation(Texts.confirm_clear_searches_title, Texts.confirm_clear_searches_message, Texts.confirm_erase, viewModel::clearSearchHistory)
                    }
                    Action(Texts.settings_remove_token, Texts.settings_remove_token_hint) {
                        confirm = Confirmation(Texts.confirm_remove_token_title, Texts.confirm_remove_token_message, Texts.confirm_remove, viewModel::removeTmdbToken)
                    }
                }
                Tab.ABOUT -> {
                    Panel {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(AppStrings.get(Texts.settings_version), style = MaterialTheme.typography.titleMedium, color = Bone)
                            Text(state.versionName, style = MaterialTheme.typography.titleMedium, color = Mist)
                        }
                    }
                    if (container.updates.supported) {
                        val update by container.updates.state.collectAsState()
                        Choose(Texts.settings_updates, updateStatus(update)) { container.updates.check() }
                    }
                }
            }
        }
    }

    editing?.let { edit ->
        var value by remember(edit) { mutableStateOf(edit.initial) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(edit.title, style = MaterialTheme.typography.headlineMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    edit.hint?.takeIf { it.isNotBlank() }?.let { Hint(it) }
                    OutlinedTextField(
                        value, { value = it }, singleLine = true, modifier = Modifier.width(420.dp),
                        visualTransformation = if (edit.secret) PasswordVisualTransformation() else VisualTransformation.None,
                    )
                }
            },
            confirmButton = { PillButton(AppStrings.get(Texts.save), { edit.save(value); editing = null }, primary = true) },
            dismissButton = { PillButton(AppStrings.get(Texts.cancel), { editing = null }) },
        )
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

private fun updateStatus(state: UpdateState): String = when (state) {
    UpdateState.Idle -> ""
    UpdateState.Checking -> AppStrings.get(Texts.update_checking)
    UpdateState.UpToDate -> AppStrings.get(Texts.update_up_to_date)
    UpdateState.CheckFailed -> AppStrings.get(Texts.update_unavailable)
    is UpdateState.Available -> AppStrings.get(Texts.update_available, state.version)
    is UpdateState.Downloading -> "${AppStrings.get(Texts.update_downloading)} ${state.percent} %"
    is UpdateState.Ready -> AppStrings.get(Texts.update_ready)
    is UpdateState.Installing -> AppStrings.get(Texts.pc_update_installing_short)
    is UpdateState.DownloadFailed -> AppStrings.get(Texts.update_download_failed)
}

private fun onOff(on: Boolean): String = AppStrings.get(if (on) Texts.pc_on else Texts.pc_off)

private fun <T> label(choices: List<Choice<T>>, value: T): String = choices.firstOrNull { it.value == value }?.label.orEmpty()

/** A setting that moves to its next value when clicked. */
@Composable
private fun Choose(title: TextKey, value: String, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth()) { active ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (active) com.darkflix.tv.ui.theme.Glass15 else Glass08).padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(AppStrings.get(title), style = MaterialTheme.typography.titleMedium, color = Bone)
            Text(value, style = MaterialTheme.typography.titleMedium, color = Mist)
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Mist)

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Glass08).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun Action(title: TextKey, hint: TextKey?, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth()) { active ->
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (active) com.darkflix.tv.ui.theme.Glass15 else Glass08).padding(14.dp),
        ) {
            Text(AppStrings.get(title), style = MaterialTheme.typography.titleMedium, color = Bone)
            if (hint != null) Hint(AppStrings.get(hint))
        }
    }
}

/** First launch: the TMDB token, or go on without it. */
@Composable
fun SetupScreen(container: DesktopContainer, entry: Entry, onFinished: () -> Unit) {
    val viewModel = entryViewModel(entry) { TmdbSetupViewModel(container.providerSettings, container.setupState) }
    val state by viewModel.uiState.collectAsState()
    LaunchedEffect(state.outcome) { if (state.outcome != null) onFinished() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Text(AppStrings.get(Texts.setup_tagline), style = MaterialTheme.typography.headlineLarge, color = Bone)
        Text(AppStrings.get(Texts.setup_title), style = MaterialTheme.typography.headlineMedium, color = Bone)
        Text(AppStrings.get(Texts.setup_intro), style = MaterialTheme.typography.bodyMedium, color = Mist, modifier = Modifier.width(520.dp))
        OutlinedTextField(
            state.token, viewModel::onTokenChange, singleLine = true, modifier = Modifier.width(520.dp),
            placeholder = { Text(AppStrings.get(Texts.setup_placeholder), color = Mist) },
            visualTransformation = PasswordVisualTransformation(),
        )
        state.message?.let { Text(it.text, style = MaterialTheme.typography.labelMedium, color = if (it.isError) Error else Success) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(AppStrings.get(Texts.save), { if (state.canSave) viewModel.save() }, primary = true)
            PillButton(AppStrings.get(Texts.setup_skip), viewModel::skip)
        }
        Text(AppStrings.get(Texts.setup_privacy), style = MaterialTheme.typography.bodySmall, color = Mist, modifier = Modifier.width(520.dp))
    }
}
