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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Plurals
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.desktop.playback.DesktopPlayerViewModel
import com.darkflix.tv.playback.PickReason
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.key
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.player.SourceGroup
import com.darkflix.tv.ui.player.SourcesViewModel
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import java.util.Locale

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
        val factory = SourcesViewModel.factory(mediaId, seasonId, episodeId, container, DesktopPlayerViewModel::canPlay)
        ViewModelProvider.create(entry.store, factory)[SourcesViewModel::class]
    }
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshProgress() }
    LaunchedEffect(state.playSessionKey) {
        val key = state.playSessionKey ?: return@LaunchedEffect
        viewModel.onPlayHandled()
        onPlay(key)
    }
    // The providers whose players are all listed. Saved, so that coming back from the player finds them open.
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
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
                val open = group.providerId in expanded
                ProviderCard(
                    group = group,
                    expanded = open,
                    resolving = state.resolvingKey == SourcesViewModel.autoKey(group.providerId),
                    onAuto = { viewModel.selectProviderAuto(group.providerId) },
                    onToggle = { expanded = if (open) expanded - group.providerId else expanded + group.providerId },
                )
                if (open) {
                    group.sources.forEach { source ->
                        SourceRow(source, resolving = state.resolvingKey == source.key) { viewModel.select(source) }
                    }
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

/**
 * One provider: what is known of its best player, "Automatique" to play it, and "Voir tous les lecteurs"
 * for its list.
 */
@Composable
private fun ProviderCard(
    group: SourceGroup,
    expanded: Boolean,
    resolving: Boolean,
    onAuto: () -> Unit,
    onToggle: () -> Unit,
) {
    val count = group.sources.size
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).background(Glass08).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "${group.providerName} · " + AppStrings.plural(Plurals.source_player_count, count, count),
            style = MaterialTheme.typography.titleMedium, color = Bone,
        )
        val auto = group.auto
        val facts = if (auto == null) {
            AppStrings.get(Texts.source_none_usable)
        } else {
            listOfNotNull(sourceSummary(auto).takeIf { it.isNotBlank() }, group.reason?.let(::pickReasonText))
                .joinToString(" · ")
        }
        if (facts.isNotBlank()) Text(facts, style = MaterialTheme.typography.bodySmall, color = Mist)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (auto != null) {
                PillButton(AppStrings.get(if (resolving) Texts.preparing else Texts.source_auto), onAuto)
            }
            PillButton(AppStrings.get(if (expanded) Texts.source_hide_players else Texts.source_show_players), onToggle)
        }
    }
}

@Composable
private fun SourceRow(source: StreamSource, resolving: Boolean, onClick: () -> Unit) {
    val supported = DesktopPlayerViewModel.canPlay(source)
    val playable = source.isPlayable && supported
    Pressable({ if (supported) onClick() }, Modifier.fillMaxWidth().padding(start = 16.dp)) { active ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (active) Glass15 else Glass08).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(source.label, style = MaterialTheme.typography.titleMedium, color = if (playable) Bone else Mist)
                val detail = source.unavailabilityReason?.takeIf { it.isNotBlank() }
                    ?: if (supported) source.qualityLabel else AppStrings.get(Texts.source_unsupported_here)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Mist)
            }
            PlaybackFormatting.languageLabel(source.language)?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = Ember)
            }
            if (resolving) {
                Loading()
            } else if (playable) {
                Text(AppStrings.get(Texts.sources_play), style = MaterialTheme.typography.labelMedium, color = Bone)
            }
        }
    }
}

/** The language and quality a source is known to have; nothing is guessed. */
internal fun sourceSummary(source: StreamSource): String = listOfNotNull(
    versionBadge(source.language) ?: source.language?.let(PlaybackFormatting::languageLabel),
    source.qualityLabel?.trim()?.takeIf { it.isNotEmpty() },
).joinToString(" · ")

/** The French versions, written as the Android app writes them. */
private fun versionBadge(language: String?): String? = when (language?.trim()?.uppercase(Locale.ROOT)) {
    "VF", "VFF", "VFQ", "VF1", "VF2", "TRUEFRENCH", "FRENCH" -> "VF"
    "VOSTFR" -> "VOSTFR"
    else -> null
}

/** Why "Automatique" takes the player it takes. */
internal fun pickReasonText(reason: PickReason): String = AppStrings.get(
    when (reason) {
        PickReason.ONLY -> Texts.source_reason_only
        PickReason.LANGUAGE -> Texts.source_reason_language
        PickReason.QUALITY -> Texts.source_reason_quality
        PickReason.RELIABILITY -> Texts.source_reason_reliability
        PickReason.PLAYER -> Texts.source_reason_player
        PickReason.DEFAULT -> Texts.source_reason_default
    },
)
