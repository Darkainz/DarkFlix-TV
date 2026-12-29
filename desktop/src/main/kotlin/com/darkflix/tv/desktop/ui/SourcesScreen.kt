package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.key
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.player.SourcesViewModel
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist

/** The sources of a film or an episode; choosing one opens the player through [onPlay]. */
@Composable
fun SourcesScreen(
    container: DesktopContainer,
    entry: Entry,
    mediaId: String,
    seasonId: String?,
    episodeId: String?,
    onBack: () -> Unit,
    onPlay: (sessionKey: String) -> Unit,
) {
    val viewModel = remember(entry) {
        ViewModelProvider.create(entry.store, SourcesViewModel.factory(mediaId, seasonId, episodeId, container))[SourcesViewModel::class]
    }
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshProgress() }
    LaunchedEffect(state.playSessionKey) {
        val key = state.playSessionKey ?: return@LaunchedEffect
        viewModel.onPlayHandled()
        onPlay(key)
    }
    // A column, not a lazy list: groups that arrive above the others must stay visible.
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(28.dp).widthIn(max = 760.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PillButton(AppStrings.get(Texts.back), onBack, icon = Icons.AutoMirrored.Filled.ArrowBack)
            val target = state.target
            if (state.loadingTarget) Loading()
            state.targetError?.let { Message(it, action = AppStrings.get(Texts.retry), onAction = viewModel::load) }
            if (target != null) {
                Text(target.media.title, style = MaterialTheme.typography.headlineLarge, color = Bone)
                PlaybackFormatting.episodeHeadline(target.season, target.episode).takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium, color = Mist)
                }
                if (state.resumePositionMs > 0L) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(
                            AppStrings.get(Texts.sources_resume_at, PlaybackFormatting.formatTime(state.resumePositionMs)),
                            { viewModel.setResume(true) }, selected = state.resume,
                        )
                        PillButton(AppStrings.get(Texts.sources_restart), { viewModel.setResume(false) }, selected = !state.resume)
                    }
                }
                PillButton(AppStrings.get(Texts.sources_autoplay), viewModel::playAuto, primary = true, icon = Icons.Filled.PlayArrow)
                if (state.searching || state.resolvingKey != null) Loading()
                state.resolveError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Ember) }
                if (state.isEmpty) Message(AppStrings.get(Texts.sources_none_title), AppStrings.get(Texts.sources_none_message))
            }
            state.groups.forEach { group ->
                Text("${group.providerName} · ${group.sources.size}", style = MaterialTheme.typography.titleMedium, color = Mist)
                group.sources.forEach { source ->
                    SourceRow(source, resolving = state.resolvingKey == source.key) { viewModel.select(source) }
                }
            }
            if (state.failures.isNotEmpty()) {
                Text(AppStrings.get(Texts.sources_failed), style = MaterialTheme.typography.titleMedium, color = Mist)
                state.failures.forEach {
                    Text("${it.providerName} · ${it.message}", style = MaterialTheme.typography.bodySmall, color = Mist)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun SourceRow(source: StreamSource, resolving: Boolean, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth()) { active ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (active) Glass15 else Glass08).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(source.label, style = MaterialTheme.typography.titleMedium, color = if (source.isPlayable) Bone else Mist)
                val detail = source.unavailabilityReason?.takeIf { it.isNotBlank() } ?: source.qualityLabel
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Mist)
            }
            PlaybackFormatting.languageLabel(source.language)?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = Ember)
            }
            if (resolving) {
                Loading()
            } else if (source.isPlayable) {
                Text(AppStrings.get(Texts.sources_play), style = MaterialTheme.typography.labelMedium, color = Bone)
            }
        }
    }
}
