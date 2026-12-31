package com.darkflix.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.darkflix.tv.core.AndroidAppContainer
import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.core.appContainer
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.ui.browse.BrowseScreen
import com.darkflix.tv.ui.browse.BrowseViewModel
import com.darkflix.tv.ui.components.DownloadNoticeOverlay
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.components.TopLevelDestination
import com.darkflix.tv.ui.components.TopLevelScaffold
import com.darkflix.tv.ui.details.DetailsScreen
import com.darkflix.tv.ui.details.DetailsViewModel
import com.darkflix.tv.ui.downloads.DownloadsScreen
import com.darkflix.tv.ui.downloads.DownloadsViewModel
import com.darkflix.tv.ui.episodes.EpisodesScreen
import com.darkflix.tv.ui.episodes.EpisodesViewModel
import com.darkflix.tv.ui.home.HomeScreen
import com.darkflix.tv.ui.home.HomeViewModel
import com.darkflix.tv.ui.library.LibraryTab
import com.darkflix.tv.ui.library.LibraryScreen
import com.darkflix.tv.ui.library.LibraryViewModel
import com.darkflix.tv.ui.player.PlayerScreen
import com.darkflix.tv.ui.player.SourcesScreen
import com.darkflix.tv.ui.search.SearchScreen
import com.darkflix.tv.ui.search.SearchViewModel
import com.darkflix.tv.ui.settings.SettingsScreen
import com.darkflix.tv.ui.settings.SettingsViewModel
import com.darkflix.tv.ui.setup.TmdbSetupScreen
import com.darkflix.tv.ui.setup.TmdbSetupViewModel
import com.darkflix.tv.ui.setup.needsTmdbSetup
import com.darkflix.tv.ui.update.AppUpdatePrompt

/**
 * The whole app navigation: one back stack of [NavKey] routes (ids only), one ViewModel per entry
 * (scoped to the entry by the view-model decorator) and saveable state that survives back navigation.
 * Dependencies come from the [AppContainer]; nothing is constructed here.
 */
@Composable
fun DarkFlixNavigation() {
    val container = appContainer()
    val setupNeeded = remember { needsTmdbSetup(container.providerSettings, container.setupState) }
    val startRoute: NavKey = remember { if (setupNeeded) SetupRoute else HomeRoute }
    val backStack = rememberNavBackStack(startRoute)
    val navigator = remember(backStack) { Navigator(backStack) }
    val topRoute = backStack.lastOrNull()

    Box(Modifier.fillMaxSize()) {
        NavDisplay(
            backStack = backStack,
            onBack = navigator::pop,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entryProvider {
                entry<SetupRoute> { SetupEntry(container, navigator) }
                entry<HomeRoute> { HomeEntry(container, navigator) }
                entry<SearchRoute> { SearchEntry(container, navigator) }
                entry<BrowseRoute> { route -> BrowseEntry(route, container, navigator) }
                entry<LibraryRoute> { route -> LibraryEntry(route, container, navigator) }
                entry<DownloadsRoute> { DownloadsEntry(container, navigator) }
                entry<SettingsRoute> { SettingsEntry(container, navigator) }
                entry<DetailsRoute> { route -> DetailsEntry(route, container, navigator) }
                entry<EpisodesRoute> { route -> EpisodesEntry(route, container, navigator) }
                entry<SourcesRoute> { route ->
                    SourcesScreen(
                        mediaId = route.mediaId,
                        seasonId = route.seasonId,
                        episodeId = route.episodeId,
                        onBack = navigator::pop,
                        onPlay = { sessionKey ->
                            navigator.push(PlayerRoute(sessionKey, route.mediaId, route.seasonId, route.episodeId))
                        },
                    )
                }
                entry<PlayerRoute> { route ->
                    PlayerScreen(
                        sessionKey = route.sessionKey,
                        onBack = navigator::pop,
                        onChooseSource = { navigator.replaceTop(SourcesRoute(route.mediaId, route.seasonId, route.episodeId)) },
                        onEpisodeChanged = { seasonId, episodeId ->
                            navigator.replaceTop(PlayerRoute(route.sessionKey, route.mediaId, seasonId.takeIf { it.isNotBlank() }, episodeId))
                        },
                    )
                }
            },
        )
        // Short notice ("Téléchargement lancé") above every screen, passive: it never takes focus.
        DownloadNoticeOverlay(
            notices = container.notices,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 84.dp),
        )
    }
    AppUpdatePrompt(
        manager = container.appUpdates,
        visible = topRoute == HomeRoute || topRoute == SettingsRoute,
    )
}

/** Back-stack operations shared by every entry. */
private class Navigator(private val backStack: NavBackStack<NavKey>) {

    fun push(key: NavKey) {
        backStack.add(key)
    }

    /** Back: pops the top entry; on the root the system handles it (the app closes). */
    fun pop() {
        if (backStack.size > 1) backStack.removeLastOrNull()
    }

    /** Ends the first-launch set-up: the stack becomes Home alone, so Back cannot return to the set-up screen. */
    fun finishSetup() {
        backStack.add(HomeRoute)
        while (backStack.size > 1) backStack.removeAt(0)
    }

    /**
     * Top-level switch from the top bar: the stack becomes Home (+ [target]), so Back from any top-level
     * screen returns to Home and Back from Home leaves the app.
     */
    fun switchTopLevel(target: NavKey) {
        if (backStack.lastOrNull() == target) return
        while (backStack.size > 1) backStack.removeLastOrNull()
        if (target != HomeRoute) backStack.add(target)
    }

    fun switchTopLevel(destination: TopLevelDestination) = switchTopLevel(destination.route())

    /** Replaces the top entry by [key], without stacking a duplicate of the entry below. */
    fun replaceTop(key: NavKey) {
        if (backStack.size > 1) backStack.removeLastOrNull()
        if (backStack.lastOrNull() != key) backStack.add(key)
    }

    fun play(target: PlayTarget) = when (target) {
        is PlayTarget.Sources -> push(SourcesRoute(target.mediaId, target.seasonId, target.episodeId))
        is PlayTarget.Episodes -> push(EpisodesRoute(target.mediaId, target.seasonId))
    }

    fun openDetails(mediaId: String) = push(DetailsRoute(mediaId))

    /** Hands an offline [PlaybackRequest] to the player through a fresh session key. */
    fun playOffline(container: AppContainer, request: PlaybackRequest) {
        val sessionKey = container.playbackSessions.put(request)
        push(
            PlayerRoute(
                sessionKey = sessionKey,
                mediaId = request.media.id,
                seasonId = request.season?.id,
                episodeId = request.episode?.id,
            ),
        )
    }
}

/** Route of a top-bar destination. */
private fun TopLevelDestination.route(): NavKey = when (this) {
    TopLevelDestination.HOME -> HomeRoute
    TopLevelDestination.SEARCH -> SearchRoute
    TopLevelDestination.MOVIES -> BrowseRoute(CatalogSection.MOVIES.name, label)
    TopLevelDestination.SERIES -> BrowseRoute(CatalogSection.SERIES.name, label)
    TopLevelDestination.ANIME -> BrowseRoute(CatalogSection.ANIME.name, label)
    TopLevelDestination.LIBRARY -> LibraryRoute()
    TopLevelDestination.DOWNLOADS -> DownloadsRoute
    TopLevelDestination.SETTINGS -> SettingsRoute
}

/** Top-bar tab highlighted for a browse section (none for sections without a tab). */
private fun browseDestination(section: String): TopLevelDestination? = when (section) {
    CatalogSection.MOVIES.name -> TopLevelDestination.MOVIES
    CatalogSection.SERIES.name -> TopLevelDestination.SERIES
    CatalogSection.ANIME.name -> TopLevelDestination.ANIME
    else -> null
}

@Composable
private fun SetupEntry(container: AppContainer, navigator: Navigator) {
    val viewModel: TmdbSetupViewModel = viewModel(
        key = "setup",
        factory = viewModelFactory {
            initializer { TmdbSetupViewModel(container.providerSettings, container.setupState) }
        },
    )
    TmdbSetupScreen(viewModel = viewModel, onFinished = navigator::finishSetup)
}

@Composable
private fun HomeEntry(container: AppContainer, navigator: Navigator) {
    val viewModel: HomeViewModel = viewModel(
        key = "home",
        factory = viewModelFactory {
            initializer {
                HomeViewModel(container.providerManager, container.library, container.providerSettings.changes)
            }
        },
    )
    TopLevelScaffold(TopLevelDestination.HOME, navigator::switchTopLevel) {
        HomeScreen(
            viewModel = viewModel,
            onOpenDetails = navigator::openDetails,
            onPlay = navigator::play,
            onSeeAll = { section, title -> navigator.push(BrowseRoute(section.name, title)) },
            onOpenSettings = { navigator.switchTopLevel(SettingsRoute) },
        )
    }
}

@Composable
private fun SearchEntry(container: AppContainer, navigator: Navigator) {
    val viewModel: SearchViewModel = viewModel(
        key = "search",
        factory = viewModelFactory { initializer { SearchViewModel(container.providerManager, container.library) } },
    )
    TopLevelScaffold(TopLevelDestination.SEARCH, navigator::switchTopLevel) {
        SearchScreen(viewModel = viewModel, onOpenDetails = navigator::openDetails)
    }
}

@Composable
private fun BrowseEntry(route: BrowseRoute, container: AppContainer, navigator: Navigator) {
    val viewModel: BrowseViewModel = viewModel(
        key = "browse:${route.section}",
        factory = viewModelFactory {
            initializer { BrowseViewModel(route.section, container.providerManager, container.library) }
        },
    )
    TopLevelScaffold(browseDestination(route.section), navigator::switchTopLevel) {
        BrowseScreen(
            title = route.title,
            viewModel = viewModel,
            onOpenDetails = navigator::openDetails,
            onOpenSettings = { navigator.switchTopLevel(SettingsRoute) },
        )
    }
}

@Composable
private fun LibraryEntry(route: LibraryRoute, container: AppContainer, navigator: Navigator) {
    val initialTab = LibraryTab.entries.firstOrNull { it.name == route.tab } ?: LibraryTab.FAVORITES
    val viewModel: LibraryViewModel = viewModel(
        key = "library",
        factory = viewModelFactory { initializer { LibraryViewModel(initialTab, container.library) } },
    )
    TopLevelScaffold(TopLevelDestination.LIBRARY, navigator::switchTopLevel) {
        LibraryScreen(
            viewModel = viewModel,
            onOpenDetails = navigator::openDetails,
            onPlay = navigator::play,
        )
    }
}

@Composable
private fun DownloadsEntry(container: AppContainer, navigator: Navigator) {
    val viewModel: DownloadsViewModel = viewModel(
        key = "downloads",
        factory = viewModelFactory {
            initializer { DownloadsViewModel(container.downloads, container.library) }
        },
    )
    TopLevelScaffold(TopLevelDestination.DOWNLOADS, navigator::switchTopLevel) {
        DownloadsScreen(
            viewModel = viewModel,
            onPlayDownload = { request -> navigator.playOffline(container, request) },
        )
    }
}

@Composable
private fun SettingsEntry(container: AndroidAppContainer, navigator: Navigator) {
    val viewModel: SettingsViewModel = viewModel(
        key = "settings",
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    providerManager = container.providerManager,
                    library = container.library,
                    providerChanges = container.providerSettings.changes,
                    playerSettings = container.playerPreferences.settings,
                    updatePlayer = container.playerPreferences::update,
                    versionName = BuildConfig.VERSION_NAME,
                    markSetupCompleted = container.setupState::markTmdbSetupCompleted,
                    language = container.appLanguage.language,
                    storeLanguage = container.appLanguage::set,
                )
            }
        },
    )
    TopLevelScaffold(TopLevelDestination.SETTINGS, navigator::switchTopLevel) {
        SettingsScreen(
            viewModel = viewModel,
            appUpdates = container.appUpdates,
            onBack = navigator::pop,
        )
    }
}

@Composable
private fun DetailsEntry(route: DetailsRoute, container: AppContainer, navigator: Navigator) {
    val viewModel: DetailsViewModel = viewModel(
        key = "details:${route.mediaId}",
        factory = viewModelFactory {
            initializer {
                DetailsViewModel(
                    mediaId = route.mediaId,
                    providerManager = container.providerManager,
                    library = container.library,
                    downloads = container.downloads,
                    notices = container.notices,
                    downloadLanguage = container.downloadLanguage,
                    workScope = container.applicationScope,
                )
            }
        },
    )
    DetailsScreen(
        viewModel = viewModel,
        onBack = navigator::pop,
        onPlay = navigator::play,
        onOpenEpisodes = { seasonId -> navigator.push(EpisodesRoute(route.mediaId, seasonId)) },
    )
}

@Composable
private fun EpisodesEntry(route: EpisodesRoute, container: AppContainer, navigator: Navigator) {
    val viewModel: EpisodesViewModel = viewModel(
        key = "episodes:${route.mediaId}:${route.initialSeasonId}",
        factory = viewModelFactory {
            initializer {
                EpisodesViewModel(
                    mediaId = route.mediaId,
                    initialSeasonId = route.initialSeasonId,
                    providerManager = container.providerManager,
                    library = container.library,
                    downloads = container.downloads,
                    workScope = container.applicationScope,
                    notices = container.notices,
                    downloadLanguage = container.downloadLanguage,
                )
            }
        },
    )
    EpisodesScreen(
        viewModel = viewModel,
        onBack = navigator::pop,
        onPlayEpisode = { seasonId, episodeId -> navigator.push(SourcesRoute(route.mediaId, seasonId, episodeId)) },
    )
}
