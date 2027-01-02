package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.playback.HttpDeadLinkChecker
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlaybackTarget
import com.darkflix.tv.playback.PlaybackTargetLoader
import com.darkflix.tv.playback.PlaybackTargetResult
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.PickPreference
import com.darkflix.tv.playback.PickReason
import com.darkflix.tv.playback.SourcePick
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.key
import com.darkflix.tv.playback.sameAs
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Sources of one provider, best first. */
data class SourceGroup(
    val providerId: String,
    val providerName: String,
    val sources: List<StreamSource>,
    /** What "Automatique" would play, or null when nothing can be. */
    val auto: StreamSource? = null,
    val reason: PickReason? = null,
)

/** A provider that failed to answer, for display. */
data class ProviderFailureUi(val providerName: String, val message: String)

/** Everything the source picker renders. */
data class SourcesUiState(
    val loadingTarget: Boolean = true,
    /** Set when the title or the episode cannot be found. */
    val targetError: String? = null,
    val target: PlaybackTarget? = null,
    val groups: List<SourceGroup> = emptyList(),
    val pendingProviders: Int = 0,
    val searching: Boolean = false,
    val failures: List<ProviderFailureUi> = emptyList(),
    val progress: WatchProgress? = null,
    /** True: start at the saved position; false: start over. */
    val resume: Boolean = true,
    /** [StreamSource.key] of the source being resolved. */
    val resolvingKey: String? = null,
    val resolveError: String? = null,
    /** Session ready to play; consumed by the screen with [SourcesViewModel.onPlayHandled]. */
    val playSessionKey: String? = null,
    /** A source that needs the viewer to complete its verification before resolving. */
    val verificationSource: StreamSource? = null,
) {
    val allSources: List<StreamSource> get() = groups.flatMap { it.sources }
    val isEmpty: Boolean get() = !loadingTarget && targetError == null && !searching && groups.isEmpty()
    val resumePositionMs: Long get() = progress?.resumePositionMs ?: 0L
    val startPositionMs: Long get() = if (resume) resumePositionMs else 0L
}

/**
 * Source picker logic: rebuilds the target from navigation ids, collects the streams of every enabled
 * provider progressively, then resolves the chosen source and prepares a [PlaybackRequest].
 */
class SourcesViewModel(
    private val mediaId: String,
    private val seasonId: String?,
    private val episodeId: String?,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    private val sessions: PlaybackSessionStore,
    /** Preferred audio language, used to rank sources ("fr", "ja"...). */
    private val preferredLanguage: () -> String?,
    /** What played or failed before: it reorders the list and drives "Lecture auto". */
    private val memory: SourceMemory = SourceMemory.None,
    private val isOnline: () -> Boolean = { true },
    /** A failure is only remembered against a source on a network known to reach the Internet. */
    private val isValidated: () -> Boolean = isOnline,
    /** True when the host of a web source says its file is gone: "Lecture auto" then skips it. */
    private val isDeadLink: suspend (StreamSource) -> Boolean = { false },
    /** Highest quality wanted, for a provider's "Automatique"; null for no limit. */
    private val maxHeight: () -> Int? = { null },
    /** What this device can play: nothing else is picked automatically. */
    private val supports: (StreamSource) -> Boolean = { true },
) : ViewModel() {
    private val loader = PlaybackTargetLoader(library::media, providerManager)
    private val _state = MutableStateFlow(SourcesUiState())
    val state: StateFlow<SourcesUiState> = _state.asStateFlow()
    private var searchJob: Job? = null
    private var resolveJob: Job? = null

    init {
        load()
    }

    /** Loads the target then searches its sources; also used by "Réessayer". */
    fun load() {
        searchJob?.cancel()
        _state.value = SourcesUiState()
        searchJob = viewModelScope.launch {
            when (val result = loader.load(mediaId, seasonId, episodeId)) {
                PlaybackTargetResult.MediaNotFound -> _state.update {
                    it.copy(loadingTarget = false, targetError = AppStrings.get(Texts.sources_title_not_found))
                }
                is PlaybackTargetResult.EpisodeNotFound -> _state.update {
                    it.copy(loadingTarget = false, targetError = result.message)
                }
                is PlaybackTargetResult.Found -> {
                    val target = result.target
                    _state.update { it.copy(loadingTarget = false, target = target, searching = true) }
                    refreshProgress()
                    collectStreams(target)
                }
            }
        }
    }

    /** Re-reads the saved position (the user may come back from the player). */
    fun refreshProgress() {
        val target = _state.value.target ?: return
        viewModelScope.launch {
            val seasonNumber = target.season?.number ?: target.episode?.seasonNumber
            val progress = library.progress(target.media.id, seasonNumber, target.episode?.number)
            _state.update { it.copy(progress = progress?.takeIf { p -> p.resumePositionMs > 0L }) }
        }
    }

    fun setResume(resume: Boolean) = _state.update { it.copy(resume = resume) }

    /**
     * "Lecture auto": waits for the search (a short while once something is playable), ranks every source
     * with what played or failed before, and opens a session on the first one that resolves. The other
     * sources stay as alternatives in that order, so the player can move down the list on its own.
     */
    fun playAuto() {
        val current = _state.value
        val target = current.target ?: return
        if (current.resolvingKey != null) return
        _state.update { it.copy(resolvingKey = AUTO_KEY, resolveError = null) }
        resolveJob = viewModelScope.launch {
            _state.first { !it.searching || it.allSources.any { source -> source.isReadyToPlay && supports(source) } }
            withTimeoutOrNull(AUTO_WAIT_MS) { _state.first { !it.searching } }
            val ranked = SourceRanking.rank(
                _state.value.allSources.filter { it.isReadyToPlay && supports(it) },
                preferredLanguage(),
                memory::score,
                memory::height,
            )
            // Asked all at once and in the background: a dead page would otherwise cost up to 25 seconds
            // each, and a native source at the top of the list never waits for them.
            val dead = mutableSetOf<String>()
            val checks = ranked.filter(::canCheckLink).take(MAX_LINK_CHECKS).associate { source ->
                source.key to async { if (isDeadLink(source)) dead += source.key }
            }
            var lastError: String? = null
            val failed = mutableSetOf<String>()
            var attempts = 0
            for (candidate in ranked) {
                if (attempts >= MAX_AUTO_ATTEMPTS) break
                checks[candidate.key]?.await()
                if (candidate.key in dead) continue
                attempts++
                when (val resolved = providerManager.resolve(candidate)) {
                    is ProviderResult.Success -> {
                        // A web page that shows nothing hands over to the next one: those must be alive too.
                        // The checks started together and have the same short limit, so little is left to wait.
                        if (candidate.kind == StreamKind.WEB_EMBED) checks.values.awaitAll()
                        checks.values.forEach { it.cancel() }
                        val rest = ranked.filter { !it.sameAs(candidate) && it.key !in failed && it.key !in dead }
                        openSession(target, resolved.value, rest, auto = true)
                        return@launch
                    }
                    is ProviderResult.Failure -> {
                        if (!isOnline()) {
                            _state.update { it.copy(resolvingKey = null, resolveError = AppStrings.get(Texts.no_internet)) }
                            return@launch
                        }
                        if (isValidated()) memory.recordFailure(candidate)
                        failed += candidate.key
                        lastError = AppStrings.get(Texts.provider_failure, candidate.label, resolved.error.message)
                    }
                    ProviderResult.Unsupported -> failed += candidate.key
                }
            }
            checks.values.forEach { it.cancel() }
            _state.update {
                it.copy(
                    resolvingKey = null,
                    resolveError = lastError ?: AppStrings.get(Texts.sources_none_prepared),
                )
            }
        }
    }

    /**
     * A web source whose page is known before it is resolved. Others (Anime-Sama) carry a shared catalogue
     * page until then: asking it proves nothing about the video and only loads that site.
     */
    private fun canCheckLink(source: StreamSource): Boolean =
        source.kind == StreamKind.WEB_EMBED && (source.resolverKey == null || source.resolverKey == source.url)

    private suspend fun openSession(
        target: PlaybackTarget,
        source: StreamSource,
        alternatives: List<StreamSource>,
        auto: Boolean,
    ) {
        val request = PlaybackRequest(
            media = target.media,
            season = target.season,
            episode = target.episode,
            source = source,
            alternatives = alternatives.filter { it.isReadyToPlay },
            startPositionMs = _state.value.startPositionMs,
            auto = auto,
        )
        markViewed(target)
        val key = sessions.put(request)
        _state.update { it.copy(resolvingKey = null, playSessionKey = key) }
    }

    /**
     * "Automatique" for one provider: its best player, or the next ones when it cannot be prepared,
     * [MAX_PROVIDER_ATTEMPTS] at most. It is the viewer's choice of a provider: the session does not leave
     * it by itself.
     */
    fun selectProviderAuto(providerId: String) {
        val current = _state.value
        val target = current.target ?: return
        if (current.resolvingKey != null) return
        val own = current.groups.firstOrNull { it.providerId == providerId } ?: return
        val candidates = SourcePick.order(own.sources, pickPreference(), memory::score, memory::height)
        if (candidates.isEmpty()) return
        _state.update { it.copy(resolvingKey = autoKey(providerId), resolveError = null) }
        resolveJob = viewModelScope.launch {
            var attempts = 0
            var checked = 0
            val failed = mutableSetOf<String>()
            for (candidate in candidates) {
                if (attempts >= MAX_PROVIDER_ATTEMPTS) break
                if (checked < MAX_LINK_CHECKS && canCheckLink(candidate)) {
                    checked++
                    if (isDeadLink(candidate)) continue
                }
                attempts++
                when (val resolved = providerManager.resolve(candidate)) {
                    is ProviderResult.Success -> {
                        val rest = (candidates + _state.value.allSources.filter { it.isPlayable })
                            .distinctBy { it.key }
                            .filter { !it.sameAs(candidate) && it.key !in failed }
                        openSession(target, resolved.value, rest, auto = false)
                        return@launch
                    }
                    is ProviderResult.Failure -> {
                        if (!isOnline()) {
                            _state.update { it.copy(resolvingKey = null, resolveError = AppStrings.get(Texts.no_internet)) }
                            return@launch
                        }
                        if (isValidated()) memory.recordFailure(candidate)
                        failed += candidate.key
                    }
                    ProviderResult.Unsupported -> failed += candidate.key
                }
            }
            _state.update {
                it.copy(resolvingKey = null, resolveError = AppStrings.get(Texts.player_provider_none, own.providerName))
            }
        }
    }

    private fun pickPreference() = PickPreference(preferredLanguage(), maxHeight(), supports)

    /** Resolves [source] and opens a playback session with every other source as alternatives. */
    fun select(source: StreamSource) {
        val current = _state.value
        if (current.target == null || current.resolvingKey != null || !source.isPlayable) return
        if (source.manualVerification != null) {
            prepareVerification(source)
            return
        }
        resolveAndPlay(source)
    }

    /** Looks up what the check of [source] needs, then shows it to the viewer. */
    private fun prepareVerification(source: StreamSource) {
        _state.update { it.copy(verificationSource = null, resolvingKey = source.key, resolveError = null) }
        resolveJob = viewModelScope.launch {
            val prepared = providerManager.prepareVerification(source)
            _state.update {
                when (prepared) {
                    is ProviderResult.Success -> it.copy(resolvingKey = null, verificationSource = prepared.value)
                    is ProviderResult.Failure -> it.copy(
                        resolvingKey = null,
                        resolveError = AppStrings.get(Texts.provider_failure, source.label, prepared.error.message),
                    )
                    ProviderResult.Unsupported -> it.copy(
                        resolvingKey = null,
                        resolveError = AppStrings.get(Texts.source_not_supported, source.label),
                    )
                }
            }
        }
    }

    /** The check did not load or has expired: everything it needs is looked up again. */
    fun retryVerification() {
        if (_state.value.resolvingKey != null) return
        _state.value.verificationSource?.let(::prepareVerification)
    }

    /** The viewer has passed the check: [token] is its proof, good for one link. */
    fun resolveAfterVerification(token: String) {
        val source = _state.value.verificationSource ?: return
        if (token.isBlank() || _state.value.resolvingKey != null) return
        _state.update { it.copy(verificationSource = null, resolvingKey = source.key, resolveError = null) }
        resolveJob = viewModelScope.launch {
            when (val resolved = providerManager.resolveAfterVerification(source, token)) {
                is ProviderResult.Success -> {
                    val target = _state.value.target ?: return@launch
                    openSession(
                        target,
                        resolved.value,
                        _state.value.allSources.filter { it.isPlayable && !it.sameAs(source) },
                        auto = false,
                    )
                }
                is ProviderResult.Failure -> _state.update {
                    it.copy(
                        resolvingKey = null,
                        verificationSource = source,
                        resolveError = AppStrings.get(Texts.provider_failure, source.label, resolved.error.message),
                    )
                }
                ProviderResult.Unsupported -> _state.update {
                    it.copy(
                        resolvingKey = null,
                        verificationSource = source,
                        resolveError = AppStrings.get(Texts.source_not_supported, source.label),
                    )
                }
            }
        }
    }

    fun cancelVerification() = _state.update { it.copy(verificationSource = null, resolveError = null) }

    private fun resolveAndPlay(source: StreamSource) {
        val target = _state.value.target ?: return
        if (_state.value.resolvingKey != null) return
        _state.update { it.copy(resolvingKey = source.key, resolveError = null) }
        resolveJob = viewModelScope.launch {
            when (val resolved = providerManager.resolve(source)) {
                is ProviderResult.Success -> openSession(
                    target,
                    resolved.value,
                    _state.value.allSources.filter { it.isPlayable && !it.sameAs(source) },
                    auto = false,
                )
                is ProviderResult.Failure -> _state.update {
                    it.copy(resolvingKey = null, resolveError = AppStrings.get(Texts.provider_failure, source.label, resolved.error.message))
                }
                ProviderResult.Unsupported -> _state.update {
                    it.copy(resolvingKey = null, resolveError = AppStrings.get(Texts.source_not_supported, source.label))
                }
            }
        }
    }

    fun cancelResolve() {
        resolveJob?.cancel()
        _state.update { it.copy(resolvingKey = null) }
    }

    fun onPlayHandled() = _state.update { it.copy(playSessionKey = null) }

    private suspend fun collectStreams(target: PlaybackTarget) {
        val language = preferredLanguage()
        providerManager.streams(target.media, target.season, target.episode).collect { progress ->
            val preference = pickPreference()
            val groups = SourceRanking.groupByProvider(progress.sources, language, memory::score, memory::height).map { (providerId, sources) ->
                val pickable = SourcePick.order(sources, preference, memory::score, memory::height)
                SourceGroup(
                    providerId = providerId,
                    providerName = providerName(providerId),
                    sources = sources,
                    auto = pickable.firstOrNull(),
                    reason = pickable.takeIf { it.isNotEmpty() }
                        ?.let { SourcePick.reason(it, preference, memory::score, memory::height) },
                )
            }
            val failures = progress.failures.map { (providerId, error) -> ProviderFailureUi(providerName(providerId), error.message) }
            _state.update {
                it.copy(
                    groups = groups,
                    failures = failures,
                    pendingProviders = progress.pendingProviders.size,
                    searching = !progress.done,
                )
            }
        }
        _state.update { it.copy(searching = false, pendingProviders = 0) }
    }

    private suspend fun markViewed(target: PlaybackTarget) {
        try {
            library.markViewed(target.media)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The history is a convenience: playback must start even if it cannot be written.
        }
    }

    private fun providerName(id: String): String = providerManager.provider(id)?.info?.displayName ?: id

    companion object {
        /** [SourcesUiState.resolvingKey] while "Lecture auto" works: no source card carries this key. */
        const val AUTO_KEY = "auto"

        /** [SourcesUiState.resolvingKey] while one provider's "Automatique" works. */
        fun autoKey(providerId: String) = "$AUTO_KEY:$providerId"

        /** How long "Lecture auto" keeps waiting for slower providers once something is playable. */
        private const val AUTO_WAIT_MS = 6_000L
        private const val MAX_AUTO_ATTEMPTS = 6

        /** As many as the player tries by itself within one provider. */
        private const val MAX_PROVIDER_ATTEMPTS = 3

        /** Web sources checked before "Lecture auto" starts: a few more than it may try, for the fallbacks. */
        private const val MAX_LINK_CHECKS = 10

        fun factory(
            mediaId: String,
            seasonId: String?,
            episodeId: String?,
            container: AppContainer,
            supports: (StreamSource) -> Boolean = { true },
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SourcesViewModel(
                    mediaId = mediaId,
                    seasonId = seasonId,
                    episodeId = episodeId,
                    providerManager = container.providerManager,
                    library = container.library,
                    sessions = container.playbackSessions,
                    preferredLanguage = { container.playerPreferences.settings.value.preferredAudioLanguage },
                    memory = container.sourceMemory,
                    isOnline = container::isOnline,
                    isValidated = container::isNetworkValidated,
                    isDeadLink = HttpDeadLinkChecker(container.httpClient)::isDead,
                    maxHeight = { container.playerPreferences.settings.value.maxVideoHeight },
                    supports = supports,
                )
            }
        }
    }
}
