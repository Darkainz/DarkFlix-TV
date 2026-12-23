package com.darkflix.tv.ui.home

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.data.library.ContinueWatchingItem
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.PlayAction
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.resolvePlayAction
import com.darkflix.tv.ui.components.toUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A home row fed by the providers. */
data class CatalogRowUi(val section: CatalogSection, val title: String, val state: UiState<List<Media>>)

/** Item shown in the hero banner: the focused title, with its progress when it is being watched. */
data class HeroItem(val media: Media, val progress: WatchProgress? = null) {
    /** "Lecture" / "Reprendre" button of the hero. */
    val playAction: PlayAction get() = resolvePlayAction(media, listOfNotNull(progress))
}

/** Title chosen for the hero by focus or by rotation; [immediate] skips the focus debounce. */
private data class HeroPick(val media: Media, val immediate: Boolean)

/** Whole home screen. Rows load independently; [isEverythingEmpty] drives the "configure sources" state. */
data class HomeUiState(
    val continueWatching: UiState<List<ContinueWatchingItem>> = UiState.Loading,
    val catalogRows: List<CatalogRowUi> = emptyList(),
    val favorites: UiState<List<Media>> = UiState.Loading,
    val hero: HeroItem? = null,
    val hasCatalogSources: Boolean = true,
) {
    private val allRows: List<UiState<*>> get() = listOf(continueWatching, favorites) + catalogRows.map { it.state }

    val isLoading: Boolean get() = catalogRows.isEmpty() || allRows.any { it is UiState.Loading }

    /**
     * Rows that drive the hero, one page each in its indicator: "Continuer à regarder", then the first
     * [FEATURED_CATALOG_ROWS] catalogue rows that have content.
     */
    val featuredRows: List<List<HeroItem>> get() = buildList {
        continueWatching.dataOrNull?.takeIf { it.isNotEmpty() }?.let { items ->
            add(items.map { HeroItem(it.media, it.progress) })
        }
        catalogRows
            .filter { it.state is UiState.Content }
            .take(FEATURED_CATALOG_ROWS)
            .forEach { row -> add(row.state.dataOrNull.orEmpty().map { HeroItem(it) }) }
    }

    /** Titles the hero cycles through on its own: the first few of each featured row, in order. */
    val rotationItems: List<HeroItem> get() =
        featuredRows.flatMap { it.take(ROTATION_ITEMS_PER_ROW) }.distinctBy { it.media.id }

    companion object {
        const val FEATURED_CATALOG_ROWS = 2
        const val ROTATION_ITEMS_PER_ROW = 3
    }

    /** Nothing at all to show: no source answered and the library is empty. */
    val isEverythingEmpty: Boolean get() = !isLoading && allRows.none { it is UiState.Content }
}

/**
 * Home: "Continuer à regarder", one row per [CatalogSection] (each loaded independently, with its own
 * retry) and "Favoris". Rows reload when the user changes the provider settings.
 */
@OptIn(FlowPreview::class)
class HomeViewModel(
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    settingsChanges: Flow<Int>,
    private val heroDebounceMillis: Long = HERO_DEBOUNCE_MILLIS,
    private val heroRotationMillis: Long = HERO_ROTATION_MILLIS,
) : ViewModel() {

    private val rows = MutableStateFlow(HOME_SECTIONS.associateWith<CatalogSection, UiState<List<Media>>> { UiState.Loading })
    private val sourcesAvailable = MutableStateFlow(hasCatalogSources())
    private val picked = MutableStateFlow<HeroPick?>(null)
    private val jobs = mutableMapOf<CatalogSection, Job>()
    private val rotationActive = MutableStateFlow(false)
    private val rotationRestarts = MutableStateFlow(0)

    private val continueWatching = library.continueWatching
        .map { it.toUiState() }
        .catch { emit(UiState.Error(GENERIC_ERROR_MESSAGE)) }

    private val favorites = library.favorites
        .map { it.toUiState() }
        .catch { emit(UiState.Error(GENERIC_ERROR_MESSAGE)) }

    /** Focus picks wait out fast scrolling; rotation picks show at once, so OK always opens what is on screen. */
    private val heroPick = picked.debounce { if (it == null || it.immediate) 0L else heroDebounceMillis }

    /** Rebuilt only when a row changes, so a new hero alone leaves the rows untouched and skippable. */
    private val catalogRows = rows.map { catalog ->
        HOME_SECTIONS.map { CatalogRowUi(it, sectionTitle(it), catalog.getValue(it)) }
    }

    val uiState: StateFlow<HomeUiState> = combine(catalogRows, continueWatching, favorites, heroPick, sourcesAvailable) {
            catalog, continuing, favs, pick, available ->
        HomeUiState(
            continueWatching = continuing,
            catalogRows = catalog,
            favorites = favs,
            hero = pick?.let { liveHero(it.media, continuing) } ?: defaultHero(continuing, catalog, favs),
            hasCatalogSources = available,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), HomeUiState())

    init {
        HOME_SECTIONS.forEach { load(it, forceRefresh = false) }
        viewModelScope.launch {
            settingsChanges.drop(1).collect {
                sourcesAvailable.value = hasCatalogSources()
                HOME_SECTIONS.forEach { load(it, forceRefresh = false) }
            }
        }
        viewModelScope.launch {
            // Every restart (user input in the banner) cancels the pending step and waits a full interval again.
            combine(rotationActive, rotationRestarts) { active, _ -> active }.collectLatest { active ->
                if (!active) return@collectLatest
                while (true) {
                    delay(heroRotationMillis)
                    advanceHero()
                }
            }
        }
    }

    /**
     * Lets the hero move to the next featured title on its own every [HERO_ROTATION_MILLIS]. The screen
     * turns it on only while it is in front and the hero is visible and not being browsed through the
     * rows. Only the shown title changes: focus is never moved.
     */
    fun setHeroRotationActive(active: Boolean) {
        rotationActive.value = active
    }

    /** The user is navigating in the banner: hold the current title for another full interval. */
    fun onHeroInteraction() {
        rotationRestarts.update { it + 1 }
    }

    private fun advanceHero() {
        val state = uiState.value
        val items = state.rotationItems
        if (items.size < 2) return
        val current = items.indexOfFirst { it.media.id == state.hero?.media?.id }
        picked.value = HeroPick(items[(current + 1) % items.size].media, immediate = true)
    }

    /** Reloads one row from the providers, bypassing the cache. */
    fun retry(section: CatalogSection) = load(section, forceRefresh = true)

    /**
     * The hero follows the focused card, after a short delay so fast scrolling does not flicker. Its
     * resume point is read live from "Continuer à regarder", never frozen at focus time.
     */
    fun onItemFocused(media: Media) {
        picked.value = HeroPick(media, immediate = false)
    }

    /** Adds or removes [media] from the user's list. */
    fun toggleFavorite(media: Media) {
        viewModelScope.launch { attempt { library.toggleFavorite(media) } }
    }

    /** Registers [media] in the library so the destination screen can load it by id, then navigates. */
    fun open(media: Media, navigate: () -> Unit) {
        viewModelScope.launch {
            library.remember(media)
            navigate()
        }
    }

    private fun load(section: CatalogSection, forceRefresh: Boolean) {
        jobs[section]?.cancel()
        jobs[section] = viewModelScope.launch {
            if (forceRefresh || rows.value[section] !is UiState.Content) setRow(section, UiState.Loading)
            val state = try {
                val result = providerManager.catalog(section, forceRefresh)
                when {
                    result.items.isNotEmpty() -> UiState.Content(result.items)
                    result.failures.isNotEmpty() -> UiState.Error(failureMessage(result.failures.values.first().message))
                    else -> UiState.Empty
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                UiState.Error(GENERIC_ERROR_MESSAGE)
            }
            setRow(section, state)
        }
    }

    private fun setRow(section: CatalogSection, state: UiState<List<Media>>) {
        rows.update { it + (section to state) }
    }

    private fun hasCatalogSources(): Boolean =
        providerManager.statuses().any { it.enabled && ProviderCapability.CATALOG in it.info.capabilities }

    /** The picked title with its current progress, so "Reprendre" never offers a stale episode or position. */
    private fun liveHero(media: Media, continuing: UiState<List<ContinueWatchingItem>>): HeroItem =
        HeroItem(media, continuing.dataOrNull?.firstOrNull { it.media.id == media.id }?.progress)

    private fun defaultHero(
        continuing: UiState<List<ContinueWatchingItem>>,
        catalogRows: List<CatalogRowUi>,
        favs: UiState<List<Media>>,
    ): HeroItem? {
        continuing.dataOrNull?.firstOrNull()?.let { return HeroItem(it.media, it.progress) }
        catalogRows.firstNotNullOfOrNull { it.state.dataOrNull?.firstOrNull() }?.let { return HeroItem(it) }
        return favs.dataOrNull?.firstOrNull()?.let { HeroItem(it) }
    }

    companion object {
        const val HERO_DEBOUNCE_MILLIS = 300L
        const val HERO_ROTATION_MILLIS = 8_000L
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Catalogue rows, in display order (between "Continuer à regarder" and "Favoris"). */
        val HOME_SECTIONS = listOf(
            CatalogSection.TRENDING,
            CatalogSection.NEW_RELEASES,
            CatalogSection.MOVIES,
            CatalogSection.SERIES,
            CatalogSection.ANIME,
            CatalogSection.DOCUMENTARIES,
            CatalogSection.CARTOONS,
        )

        /** Title of a home section, in the app language. */
        fun sectionTitle(section: CatalogSection): String = AppStrings.get(
            when (section) {
                CatalogSection.TRENDING -> R.string.section_trending
                CatalogSection.NEW_RELEASES -> R.string.section_new_releases
                CatalogSection.MOVIES -> R.string.section_movies
                CatalogSection.SERIES -> R.string.section_series
                CatalogSection.ANIME -> R.string.section_anime
                CatalogSection.DOCUMENTARIES -> R.string.section_documentaries
                CatalogSection.CARTOONS -> R.string.section_cartoons
            },
        )

        private fun failureMessage(providerMessage: String) = AppStrings.get(R.string.row_failed, providerMessage)
    }
}
